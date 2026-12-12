package com.cineflow.app.data.repository

import android.content.Context
import com.cineflow.app.data.FirebaseCommunityClient
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.FieldValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class MonetizationConfig(
    val enabled: Boolean = false,
    val providerLabel: String = "ShrinkMe.io",
    val passShortlinkUrl: String = "",
    val directLinkUrl: String = "",
    val passDurationHours: Int = 24,
    val requirePassForSeasonBatch: Boolean = true,
    val requirePassForSuperSpeed: Boolean = true,
    val freeActionsBeforePass: Int = 2,
    val updatedAt: Long = 0L
) {
    val isPassGateConfigured: Boolean
        get() = enabled && passShortlinkUrl.trim().startsWith("https://")
}

private suspend fun <T> Task<T>.awaitMonetizationResult(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { result ->
        if (cont.isActive) cont.resume(result)
    }
    addOnFailureListener { err ->
        if (cont.isActive) cont.resumeWithException(err)
    }
}

object MonetizationRepository {
    private const val COLLECTION_APP_CONFIG = "app_config"
    private const val DOC_MONETIZATION = "monetization"

    private fun cleanUrl(raw: String): String {
        val cleaned = raw.replace("\r", "").replace("\n", "").trim().take(500)
        return if (cleaned.startsWith("https://")) cleaned else ""
    }

    suspend fun fetchConfig(context: Context): MonetizationConfig = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context) ?: return@withContext MonetizationConfig()
        runCatching {
            val doc = db.collection(COLLECTION_APP_CONFIG)
                .document(DOC_MONETIZATION)
                .get()
                .awaitMonetizationResult()
            if (!doc.exists()) {
                MonetizationConfig()
            } else {
                MonetizationConfig(
                    enabled = doc.getBoolean("enabled") ?: false,
                    providerLabel = doc.getString("providerLabel")?.trim()?.take(50).orEmpty().ifBlank { "ShrinkMe.io" },
                    passShortlinkUrl = cleanUrl(doc.getString("passShortlinkUrl").orEmpty()),
                    directLinkUrl = cleanUrl(doc.getString("directLinkUrl").orEmpty()),
                    passDurationHours = (doc.getLong("passDurationHours")?.toInt() ?: 24).coerceIn(1, 72),
                    requirePassForSeasonBatch = doc.getBoolean("requirePassForSeasonBatch") ?: true,
                    requirePassForSuperSpeed = doc.getBoolean("requirePassForSuperSpeed") ?: true,
                    freeActionsBeforePass = (doc.getLong("freeActionsBeforePass")?.toInt() ?: 2).coerceIn(0, 50),
                    updatedAt = doc.getTimestamp("updatedAt")?.toDate()?.time ?: 0L
                )
            }
        }.getOrElse { MonetizationConfig() }
    }

    suspend fun saveConfigAsAdmin(
        context: Context,
        config: MonetizationConfig
    ): MonetizationConfig = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: throw IllegalStateException("Firebase n'est pas configuré.")

        val safeProvider = config.providerLabel
            .replace("\r", "")
            .replace("\n", "")
            .trim()
            .take(50)
            .ifBlank { "ShrinkMe.io" }

        val rawPassUrl = config.passShortlinkUrl.replace("\r", "").replace("\n", "").trim().take(500)
        if (rawPassUrl.isNotBlank() && !rawPassUrl.startsWith("https://")) {
            throw IllegalArgumentException("Le lien raccourci doit commencer par https://")
        }
        val rawDirectUrl = config.directLinkUrl.replace("\r", "").replace("\n", "").trim().take(500)
        if (rawDirectUrl.isNotBlank() && !rawDirectUrl.startsWith("https://")) {
            throw IllegalArgumentException("Le Direct Link doit commencer par https://")
        }
        if (config.enabled && rawPassUrl.isBlank()) {
            throw IllegalArgumentException("Renseignez d'abord l'URL raccourcie ShrinkMe/Exe.io avant d'activer le Pass.")
        }

        val safeHours = config.passDurationHours.coerceIn(1, 72)
        val safeFreeActions = config.freeActionsBeforePass.coerceIn(0, 50)

        val payload = hashMapOf<String, Any>(
            "enabled" to config.enabled,
            "providerLabel" to safeProvider,
            "passShortlinkUrl" to rawPassUrl,
            "directLinkUrl" to rawDirectUrl,
            "passDurationHours" to safeHours,
            "requirePassForSeasonBatch" to config.requirePassForSeasonBatch,
            "requirePassForSuperSpeed" to config.requirePassForSuperSpeed,
            "freeActionsBeforePass" to safeFreeActions,
            "updatedAt" to FieldValue.serverTimestamp()
        )

        db.collection(COLLECTION_APP_CONFIG)
            .document(DOC_MONETIZATION)
            .set(payload)
            .awaitMonetizationResult()

        config.copy(
            providerLabel = safeProvider,
            passShortlinkUrl = rawPassUrl,
            directLinkUrl = rawDirectUrl,
            passDurationHours = safeHours,
            freeActionsBeforePass = safeFreeActions,
            updatedAt = System.currentTimeMillis()
        )
    }
}
