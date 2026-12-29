package com.cineflow.app.data.repository

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.cineflow.app.data.FirebaseCommunityClient
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.FieldValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class AppUpdateConfig(
    val latestVersionCode: Int = 1,
    val latestVersionName: String = "1.0.0",
    val minSupportedVersionCode: Int = 1,
    val apkUrl: String = "",
    val changelog: String = "",
    val forceUpdate: Boolean = false,
    val updatedAt: Long = 0L
) {
    fun isObsolete(currentVersionCode: Int): Boolean =
        minSupportedVersionCode > currentVersionCode ||
            (forceUpdate && latestVersionCode > currentVersionCode)

    fun isUpdateAvailable(currentVersionCode: Int): Boolean =
        latestVersionCode > currentVersionCode && apkUrl.trim().startsWith("https://")
}

private suspend fun <T> Task<T>.awaitUpdateResult(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { result ->
        if (cont.isActive) cont.resume(result)
    }
    addOnFailureListener { err ->
        if (cont.isActive) cont.resumeWithException(err)
    }
}

object AppUpdateRepository {
    private const val COLLECTION_APP_CONFIG = "app_config"
    private const val DOC_APP_UPDATE = "app_update"
    private const val CACHE_TTL_MS = 30L * 60L * 1000L

    @Volatile
    private var cachedConfig: AppUpdateConfig? = null

    @Volatile
    private var cachedAtMs: Long = 0L

    private fun cleanHttps(raw: String): String {
        val cleaned = raw.replace("\r", "").replace("\n", "").trim().take(500)
        return if (cleaned.startsWith("https://")) cleaned else ""
    }

    private fun cleanText(raw: String, maxLen: Int): String =
        raw.replace("\r", "").trim().take(maxLen)

    suspend fun fetchUpdateConfig(
        context: Context,
        forceRefresh: Boolean = false
    ): AppUpdateConfig = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val cached = cachedConfig
        if (!forceRefresh && cached != null && (now - cachedAtMs) in 0L until CACHE_TTL_MS) {
            return@withContext cached
        }
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: return@withContext cached ?: AppUpdateConfig()
        runCatching {
            val docRef = db.collection(COLLECTION_APP_CONFIG).document(DOC_APP_UPDATE)
            val doc = docRef.get().awaitUpdateResult()
            val cfg = if (!doc.exists()) {
                AppUpdateConfig()
            } else {
                val latestCode = (doc.getLong("latestVersionCode")?.toInt() ?: 1).coerceAtLeast(1)
                val minCode = (doc.getLong("minSupportedVersionCode")?.toInt() ?: 1).coerceAtLeast(1)
                val latestName = cleanText(doc.getString("latestVersionName").orEmpty(), 30).ifBlank { "1.0.0" }
                val apkUrl = cleanHttps(doc.getString("apkUrl").orEmpty())
                val changelog = cleanText(doc.getString("changelog").orEmpty(), 1000)
                val force = doc.getBoolean("forceUpdate") ?: false
                val updated = doc.getTimestamp("updatedAt")?.toDate()?.time ?: 0L

                AppUpdateConfig(
                    latestVersionCode = latestCode,
                    latestVersionName = latestName,
                    minSupportedVersionCode = minCode,
                    apkUrl = apkUrl,
                    changelog = changelog,
                    forceUpdate = force,
                    updatedAt = updated
                )
            }
            cachedConfig = cfg
            cachedAtMs = System.currentTimeMillis()
            cfg
        }.getOrElse { cached ?: AppUpdateConfig() }
    }

    suspend fun saveUpdateConfigAsAdmin(
        context: Context,
        config: AppUpdateConfig
    ): AppUpdateConfig = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: throw IllegalStateException("Firebase n'est pas configuré.")

        val rawUrl = config.apkUrl.replace("\r", "").replace("\n", "").trim().take(500)
        if (rawUrl.isNotBlank() && !rawUrl.startsWith("https://")) {
            throw IllegalArgumentException("L'URL de l'APK doit commencer par https://")
        }

        val safeName = cleanText(config.latestVersionName, 30).ifBlank { "1.0.0" }
        val safeChangelog = cleanText(config.changelog, 1000)
        val safeMinCode = config.minSupportedVersionCode.coerceIn(1, 1_000_000)
        val safeLatestCode = maxOf(config.latestVersionCode, safeMinCode).coerceIn(1, 1_000_000)

        val payload = hashMapOf<String, Any>(
            "latestVersionCode" to safeLatestCode,
            "latestVersionName" to safeName,
            "minSupportedVersionCode" to safeMinCode,
            "apkUrl" to rawUrl,
            "changelog" to safeChangelog,
            "forceUpdate" to config.forceUpdate,
            "updatedAt" to FieldValue.serverTimestamp()
        )

        db.collection(COLLECTION_APP_CONFIG)
            .document(DOC_APP_UPDATE)
            .set(payload)
            .awaitUpdateResult()

        val saved = config.copy(
            latestVersionCode = safeLatestCode,
            latestVersionName = safeName,
            minSupportedVersionCode = safeMinCode,
            apkUrl = rawUrl,
            changelog = safeChangelog,
            updatedAt = System.currentTimeMillis()
        )
        cachedConfig = saved
        cachedAtMs = System.currentTimeMillis()
        saved
    }
}

data class ApkDownloadProgress(
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val percent: Int = 0,
    val isComplete: Boolean = false,
    val error: String? = null
)

object InAppUpdateInstaller {
    private const val MAX_APK_BYTES = 250L * 1024L * 1024L

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    @Suppress("DEPRECATION")
    private fun extractPackageSignerHashes(
        packageInfo: android.content.pm.PackageInfo?
    ): Set<String> {
        if (packageInfo == null) return emptySet()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = packageInfo.signingInfo ?: return emptySet()
            val signers = if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory
            }
            signers?.map { sha256Hex(it.toByteArray()) }?.toSet().orEmpty()
        } else {
            packageInfo.signatures?.map { sha256Hex(it.toByteArray()) }?.toSet().orEmpty()
        }
    }

    @Suppress("DEPRECATION")
    fun verifyApkSigningCertificate(context: Context, apkFile: File): Boolean {
        if (!apkFile.exists() || apkFile.length() <= 0L || apkFile.length() > MAX_APK_BYTES) {
            return false
        }
        return runCatching {
            val pm = context.packageManager
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                PackageManager.GET_SIGNATURES
            }
            val installedInfo = pm.getPackageInfo(context.packageName, flags)
            val archiveInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, flags) ?: return@runCatching false
            if (archiveInfo.packageName != context.packageName) {
                return@runCatching false
            }
            val installedHashes = extractPackageSignerHashes(installedInfo)
            val archiveHashes = extractPackageSignerHashes(archiveInfo)
            installedHashes.isNotEmpty() && archiveHashes.isNotEmpty() && installedHashes.any { it in archiveHashes }
        }.getOrDefault(false)
    }

    suspend fun downloadApk(
        context: Context,
        urlStr: String,
        onProgress: (ApkDownloadProgress) -> Unit
    ): File? = withContext(Dispatchers.IO) {
        val cleanUrl = urlStr.replace("\r", "").replace("\n", "").trim()
        if (!cleanUrl.startsWith("https://")) {
            onProgress(ApkDownloadProgress(error = "URL de mise à jour non sécurisée (HTTPS requis)."))
            return@withContext null
        }
        runCatching {
            val url = URL(cleanUrl)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 12_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Animstream-Updater/1.0")
            }
            conn.connect()
            if (!conn.url?.protocol.equals("https", ignoreCase = true)) {
                conn.disconnect()
                onProgress(ApkDownloadProgress(error = "Redirection non sécurisée bloquée (HTTPS requis)."))
                return@withContext null
            }
            if (conn.responseCode !in 200..299) {
                conn.disconnect()
                onProgress(ApkDownloadProgress(error = "Erreur serveur HTTP ${conn.responseCode}"))
                return@withContext null
            }

            val totalBytes = conn.contentLength.toLong()
            if (totalBytes > MAX_APK_BYTES) {
                conn.disconnect()
                onProgress(ApkDownloadProgress(error = "Fichier APK trop volumineux (>250 Mo)."))
                return@withContext null
            }
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val outputFile = File(updatesDir, "animstream_latest.apk")
            if (outputFile.exists()) outputFile.delete()

            var downloadedBytes = 0L
            conn.inputStream.use { input ->
                FileOutputStream(outputFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var bytesRead: Int
                    var lastPercent = -1

                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        downloadedBytes += bytesRead
                        if (downloadedBytes > MAX_APK_BYTES) {
                            throw SecurityException("Taille de téléchargement dépassée.")
                        }
                        output.write(buffer, 0, bytesRead)
                        val pct = if (totalBytes > 0) ((downloadedBytes * 100) / totalBytes).toInt().coerceIn(0, 100) else 0
                        if (pct != lastPercent) {
                            lastPercent = pct
                            onProgress(
                                ApkDownloadProgress(
                                    bytesDownloaded = downloadedBytes,
                                    totalBytes = totalBytes,
                                    percent = pct
                                )
                            )
                        }
                    }
                }
            }
            conn.disconnect()
            if (!verifyApkSigningCertificate(context, outputFile)) {
                runCatching { outputFile.delete() }
                onProgress(ApkDownloadProgress(error = "Signature de l'APK invalide : installation bloquée par sécurité."))
                return@withContext null
            }
            onProgress(
                ApkDownloadProgress(
                    bytesDownloaded = downloadedBytes,
                    totalBytes = totalBytes,
                    percent = 100,
                    isComplete = true
                )
            )
            outputFile
        }.getOrElse { err ->
            onProgress(ApkDownloadProgress(error = err.localizedMessage ?: "Échec du téléchargement."))
            null
        }
    }

    fun canRequestPackageInstalls(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openManageUnknownAppSources(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }
        }
    }

    fun launchApkInstallation(context: Context, apkFile: File): Boolean {
        if (!apkFile.exists() || !verifyApkSigningCertificate(context, apkFile)) return false
        return runCatching {
            val apkUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrElse { false }
    }
}
