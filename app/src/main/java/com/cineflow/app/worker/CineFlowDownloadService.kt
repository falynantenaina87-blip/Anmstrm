package com.cineflow.app.worker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.PlatformScheduler
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.media3.exoplayer.scheduler.Scheduler
import com.cineflow.app.R
import com.cineflow.app.data.local.AppDatabase
import com.cineflow.app.data.local.DownloadStatus
import com.cineflow.app.data.repository.AnalyticsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Stockage persistant partagé des sessions Cloudflare (cf_clearance + User-Agent associé)
 * et cookies CDN entre WebViewStreamExtractor et CineFlowDownloadService.
 */
object CloudflareSessionStore {
    private const val PREFS_NAME = "animstream_cf_sessions"
    private val memCookies = ConcurrentHashMap<String, String>()
    private val memUserAgents = ConcurrentHashMap<String, String>()

    fun extractRootDomain(host: String): String {
        val parts = host.lowercase().trim().split(".").filter { it.isNotBlank() }
        return if (parts.size >= 2) "${parts[parts.size - 2]}.${parts[parts.size - 1]}" else host.lowercase()
    }

    fun saveSession(context: Context, urlOrHost: String, cookie: String, userAgent: String) {
        val host = runCatching { Uri.parse(urlOrHost).host.orEmpty() }.getOrDefault("").ifBlank { urlOrHost }
        val root = extractRootDomain(host)
        if (root.isBlank()) return
        if (cookie.isNotBlank()) {
            memCookies[root] = cookie
        }
        if (userAgent.isNotBlank()) {
            memUserAgents[root] = userAgent
        }
        runCatching {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().apply {
                if (cookie.isNotBlank()) putString("ck_$root", cookie)
                if (userAgent.isNotBlank()) putString("ua_$root", userAgent)
                apply()
            }
        }
    }

    fun getCookie(context: Context, urlOrHost: String): String {
        val host = runCatching { Uri.parse(urlOrHost).host.orEmpty() }.getOrDefault("").ifBlank { urlOrHost }
        val root = extractRootDomain(host)
        if (root.isBlank()) return ""
        memCookies[root]?.let { return it }
        val stored = runCatching {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString("ck_$root", "")
                .orEmpty()
        }.getOrDefault("")
        if (stored.isNotBlank()) memCookies[root] = stored
        return stored
    }

    fun getUserAgent(context: Context, urlOrHost: String): String {
        val host = runCatching { Uri.parse(urlOrHost).host.orEmpty() }.getOrDefault("").ifBlank { urlOrHost }
        val root = extractRootDomain(host)
        if (root.isBlank()) return ""
        memUserAgents[root]?.let { return it }
        val stored = runCatching {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString("ua_$root", "")
                .orEmpty()
        }.getOrDefault("")
        if (stored.isNotBlank()) memUserAgents[root] = stored
        return stored
    }
}

/**
 * Suit l'âge des liens pré-détectés et le serveur gagnant par épisode sans modifier le schéma Room.
 * Permet de rafraîchir automatiquement tout lien expiré (token/expires/403) en moins d'une seconde.
 */
data class CachedStreamEntry(
    val streamUrl: String,
    val referer: String = "",
    val userAgent: String = "",
    val origin: String = "",
    val cookie: String = "",
    val lecteurId: String = "",
    val language: String = "",
    val detectedQualities: List<String> = emptyList(),
    val qualityDetails: List<DetectedQualityInfo> = emptyList(),
    val timestampMs: Long = System.currentTimeMillis()
)

object StreamFreshnessStore {
    private const val PREFS_NAME = "animstream_stream_freshness"
    private val memTimestamps = ConcurrentHashMap<String, Long>()
    private val memLecteurIds = ConcurrentHashMap<String, String>()
    private val memCachedStreams = ConcurrentHashMap<String, CachedStreamEntry>()

    private fun cacheKey(episodeKey: String, languageLabel: String?): String {
        val normLang = languageLabel?.trim()?.uppercase().orEmpty()
        return if (normLang.isBlank()) episodeKey else "${episodeKey}__$normLang"
    }

    fun hasExpiringTokenUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("token=") ||
            lower.contains("expires=") ||
            lower.contains("expiry=") ||
            lower.contains("md5=") ||
            lower.contains("sig=") ||
            lower.contains("hash=") ||
            lower.contains("e=") ||
            lower.contains("st=") ||
            lower.contains("get_video")
    }

    fun isTimestampExpired(timestampMs: Long, streamUrl: String): Boolean {
        if (timestampMs <= 0L || streamUrl.isBlank()) return true
        val ageMs = System.currentTimeMillis() - timestampMs
        val maxFreshMs = if (hasExpiringTokenUrl(streamUrl)) 120_000L else 300_000L
        return ageMs > maxFreshMs
    }

    fun recordExtraction(context: Context, episodeKey: String, lecteurId: String) {
        if (episodeKey.isBlank()) return
        val now = System.currentTimeMillis()
        memTimestamps[episodeKey] = now
        if (lecteurId.isNotBlank()) memLecteurIds[episodeKey] = lecteurId
        runCatching {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong("ts_$episodeKey", now)
                .apply {
                    if (lecteurId.isNotBlank()) putString("lec_$episodeKey", lecteurId)
                }
                .apply()
        }
    }

    private fun encodeQualityDetails(details: List<DetectedQualityInfo>): String {
        return details.joinToString(";;") { d ->
            val verifiedFlag = if (d.isVerified) "1" else "0"
            "${d.label.replace("|", "")}|${d.height}|${d.estimatedSizeBytes}|${d.sizeLabel.replace("|", "")}|$verifiedFlag"
        }
    }

    private fun decodeQualityDetails(raw: String): List<DetectedQualityInfo> {
        if (raw.isBlank()) return emptyList()
        return raw.split(";;").mapNotNull { chunk ->
            val parts = chunk.split("|")
            val label = parts.getOrNull(0)?.trim().orEmpty()
            val height = parts.getOrNull(1)?.toIntOrNull() ?: 0
            val estBytes = parts.getOrNull(2)?.toLongOrNull() ?: 0L
            val sizeLabel = parts.getOrNull(3)?.trim().orEmpty()
            val isVerified = parts.getOrNull(4)?.trim() == "1"
            if (label.isBlank() || height <= 0) null
            else DetectedQualityInfo(
                label = label,
                height = height,
                estimatedSizeBytes = estBytes,
                sizeLabel = sizeLabel,
                isVerified = isVerified
            )
        }
    }

    fun saveCachedStream(
        context: Context,
        episodeKey: String,
        languageLabel: String?,
        entry: CachedStreamEntry
    ) {
        if (episodeKey.isBlank() || entry.streamUrl.isBlank()) return
        val key = cacheKey(episodeKey, languageLabel)
        memCachedStreams[key] = entry
        recordExtraction(context, episodeKey, entry.lecteurId)
        runCatching {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString("url_$key", entry.streamUrl)
                .putString("ref_$key", entry.referer)
                .putString("ua_$key", entry.userAgent)
                .putString("org_$key", entry.origin)
                .putString("ck_$key", entry.cookie)
                .putString("lid_$key", entry.lecteurId)
                .putString("lng_$key", entry.language)
                .putString("qs_$key", entry.detectedQualities.joinToString(","))
                .putString("qd_$key", encodeQualityDetails(entry.qualityDetails))
                .putLong("cts_$key", entry.timestampMs)
                .apply()
        }
    }

    fun getFreshCachedStream(
        context: Context,
        episodeKey: String,
        languageLabel: String?
    ): CachedStreamEntry? {
        if (episodeKey.isBlank()) return null
        val key = cacheKey(episodeKey, languageLabel)
        val mem = memCachedStreams[key]
        if (mem != null) {
            if (!isTimestampExpired(mem.timestampMs, mem.streamUrl)) return mem
            memCachedStreams.remove(key)
            return null
        }

        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val url = prefs.getString("url_$key", "").orEmpty()
        val ts = prefs.getLong("cts_$key", 0L)
        if (url.isBlank() || isTimestampExpired(ts, url)) return null

        val restored = CachedStreamEntry(
            streamUrl = url,
            referer = prefs.getString("ref_$key", "").orEmpty(),
            userAgent = prefs.getString("ua_$key", "").orEmpty(),
            origin = prefs.getString("org_$key", "").orEmpty(),
            cookie = prefs.getString("ck_$key", "").orEmpty(),
            lecteurId = prefs.getString("lid_$key", "").orEmpty(),
            language = prefs.getString("lng_$key", "").orEmpty(),
            detectedQualities = prefs.getString("qs_$key", "").orEmpty()
                .split(",").map { it.trim() }.filter { it.isNotEmpty() },
            qualityDetails = decodeQualityDetails(prefs.getString("qd_$key", "").orEmpty()),
            timestampMs = ts
        )
        memCachedStreams[key] = restored
        return restored
    }

    fun invalidateCachedStream(context: Context, episodeKey: String, languageLabel: String? = null) {
        if (episodeKey.isBlank()) return
        val keys = if (languageLabel.isNullOrBlank()) {
            listOf(episodeKey, cacheKey(episodeKey, "VF"), cacheKey(episodeKey, "VOSTFR"))
        } else {
            listOf(cacheKey(episodeKey, languageLabel))
        }
        val editor = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
        keys.forEach { k ->
            memCachedStreams.remove(k)
            editor.remove("url_$k")
                .remove("ref_$k")
                .remove("ua_$k")
                .remove("org_$k")
                .remove("ck_$k")
                .remove("lid_$k")
                .remove("lng_$k")
                .remove("qs_$k")
                .remove("qd_$k")
                .remove("cts_$k")
        }
        editor.apply()
    }

    fun isLikelyExpired(context: Context, episodeKey: String, streamUrl: String): Boolean {
        if (episodeKey.isBlank() || streamUrl.isBlank()) return true
        val ts = memTimestamps[episodeKey] ?: runCatching {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getLong("ts_$episodeKey", 0L)
        }.getOrDefault(0L)
        if (ts <= 0L) return hasExpiringTokenUrl(streamUrl)
        return isTimestampExpired(ts, streamUrl)
    }

    fun getPreferredLecteurId(context: Context, episodeKey: String): String {
        if (episodeKey.isBlank()) return ""
        memLecteurIds[episodeKey]?.let { return it }
        return runCatching {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString("lec_$episodeKey", "")
                .orEmpty()
        }.getOrDefault("")
    }

    fun clear(context: Context, episodeKey: String) {
        if (episodeKey.isBlank()) return
        memTimestamps.remove(episodeKey)
        memLecteurIds.remove(episodeKey)
        invalidateCachedStream(context, episodeKey, null)
        runCatching {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove("ts_$episodeKey")
                .remove("lec_$episodeKey")
                .apply()
        }
    }
}

object DownloadPowerLocks {
    private val lockGuard = Any()
    private var refCount = 0
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null

    fun acquire(context: Context) {
        val appContext = context.applicationContext
        synchronized(lockGuard) {
            refCount++
            ensureLocksLocked(appContext)
        }
    }

    fun refresh(context: Context) {
        val appContext = context.applicationContext
        synchronized(lockGuard) {
            if (refCount > 0) {
                ensureLocksLocked(appContext)
            }
        }
    }

    fun release() {
        synchronized(lockGuard) {
            if (refCount > 0) refCount--
            if (refCount <= 0) {
                refCount = 0
                runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
                wifiLock = null
                runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
                wakeLock = null
            }
        }
    }

    private fun ensureLocksLocked(appContext: Context) {
        runCatching {
            val wm = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (wm != null) {
                if (wifiLock == null) {
                    val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                    } else {
                        @Suppress("DEPRECATION")
                        WifiManager.WIFI_MODE_FULL_HIGH_PERF
                    }
                    wifiLock = wm.createWifiLock(mode, "Animstream:DownloadWifiLock").apply {
                        setReferenceCounted(false)
                    }
                }
                if (wifiLock?.isHeld != true) {
                    wifiLock?.acquire()
                }
            }
        }
        runCatching {
            val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
            if (pm != null) {
                if (wakeLock == null) {
                    wakeLock = pm.newWakeLock(
                        PowerManager.PARTIAL_WAKE_LOCK,
                        "Animstream:DownloadWakeLock"
                    ).apply {
                        setReferenceCounted(false)
                    }
                }
                wakeLock?.acquire(2 * 60 * 60 * 1000L)
            }
        }
    }
}

@OptIn(UnstableApi::class)
class CineFlowDownloadService : DownloadService(
    FOREGROUND_NOTIFICATION_ID,
    DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL,
    CHANNEL_ID,
    R.string.download_channel_name,
    R.string.download_channel_description
) {
    private val notificationHelper by lazy {
        DownloadNotificationHelper(this, CHANNEL_ID)
    }

    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onCreate() {
        ensureNotificationChannel(this)
        super.onCreate()
        DownloadPowerLocks.acquire(applicationContext)
        registerWifiRecoveryCallback()
    }

    override fun onDestroy() {
        unregisterWifiRecoveryCallback()
        DownloadPowerLocks.release()
        super.onDestroy()
    }

    private fun registerWifiRecoveryCallback() {
        runCatching {
            val cm = applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    Handler(Looper.getMainLooper()).post {
                        runCatching {
                            getDownloadManager(applicationContext).resumeDownloads()
                        }
                    }
                    ioScope.launch {
                        DownloadQueueManager.schedulePendingWork(applicationContext)
                    }
                }
            }
            cm.registerNetworkCallback(request, cb)
            networkCallback = cb
        }
    }

    private fun unregisterWifiRecoveryCallback() {
        val cb = networkCallback ?: return
        runCatching {
            val cm = applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            cm?.unregisterNetworkCallback(cb)
        }
        networkCallback = null
    }

    override fun getDownloadManager(): DownloadManager =
        Companion.getDownloadManager(this)

    override fun getScheduler(): Scheduler? =
        runCatching { PlatformScheduler(this, JOB_ID) }.getOrNull()

    override fun getForegroundNotification(
        downloads: MutableList<Download>,
        notMetRequirements: Int
    ): Notification {
        ensureNotificationChannel(this)
        return notificationHelper.buildProgressNotification(
            this,
            android.R.drawable.stat_sys_download,
            null,
            "Téléchargement hors-ligne en cours",
            downloads,
            notMetRequirements
        )
    }

    companion object {
        private const val FOREGROUND_NOTIFICATION_ID = 1042
        private const val JOB_ID = 1043
        const val CHANNEL_ID = "cineflow_downloads"
        private const val DEFAULT_UA =
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

        private val headersByHost = ConcurrentHashMap<String, Map<String, String>>()
        private val headersByRootDomain = ConcurrentHashMap<String, Map<String, String>>()
        private val headersByDownloadId = ConcurrentHashMap<String, Map<String, String>>()
        private val lastDbSyncByEpisode = ConcurrentHashMap<String, Pair<Int, Long>>()

        @Volatile
        private var lastActiveHeaders: Map<String, String> = emptyMap()

        private val ioScope = CoroutineScope(Dispatchers.IO)

        @Volatile
        private var downloadCache: SimpleCache? = null

        @Volatile
        private var heavyPreFetchCache: SimpleCache? = null

        @Volatile
        private var downloadManager: DownloadManager? = null

        fun ensureNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
                if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                    val channel = NotificationChannel(
                        CHANNEL_ID,
                        context.getString(R.string.download_channel_name),
                        NotificationManager.IMPORTANCE_LOW
                    ).apply {
                        description = context.getString(R.string.download_channel_description)
                    }
                    manager.createNotificationChannel(channel)
                }
            }
        }

        private fun extractRootDomain(host: String): String =
            CloudflareSessionStore.extractRootDomain(host)

        fun registerHeadersForUrl(
            url: String,
            referer: String,
            userAgent: String,
            origin: String,
            cookie: String = "",
            episodeKey: String = ""
        ) {
            val map = buildMap {
                if (referer.isNotBlank()) put("Referer", referer)
                put("User-Agent", userAgent.ifBlank { DEFAULT_UA })
                if (origin.isNotBlank()) put("Origin", origin)
                if (cookie.isNotBlank()) put("Cookie", cookie)
            }
            lastActiveHeaders = map
            if (episodeKey.isNotBlank()) {
                headersByDownloadId[episodeKey] = map
            }
            val host = runCatching { Uri.parse(url).host.orEmpty() }.getOrDefault("")
            if (host.isNotBlank()) {
                headersByHost[host] = map
                val root = extractRootDomain(host)
                if (root.isNotBlank()) headersByRootDomain[root] = map
            }
            val refHost = runCatching { Uri.parse(referer).host.orEmpty() }.getOrDefault("")
            if (refHost.isNotBlank()) {
                val refRoot = extractRootDomain(refHost)
                if (refRoot.isNotBlank()) headersByRootDomain[refRoot] = map
            }
        }

        fun clearHeadersForDownload(episodeKey: String) {
            if (episodeKey.isNotBlank()) {
                headersByDownloadId.remove(episodeKey)
                lastDbSyncByEpisode.remove(episodeKey)
            }
        }

        private fun resolveHeadersForHost(context: Context, host: String): Map<String, String> {
            val cfCookie = CloudflareSessionStore.getCookie(context, host)
            val cfUa = CloudflareSessionStore.getUserAgent(context, host)

            val base = if (host.isNotBlank()) {
                headersByHost[host]
                    ?: headersByRootDomain[extractRootDomain(host)]
                    ?: run {
                        if (Looper.myLooper() != Looper.getMainLooper()) {
                            val persisted = runCatching {
                                runBlocking(Dispatchers.IO) {
                                    val all = AppDatabase.getDatabase(context).downloadDao().getAllDownloadsSync()
                                    val root = extractRootDomain(host)
                                    all.firstOrNull {
                                        val h = runCatching { Uri.parse(it.streamUrl).host.orEmpty() }.getOrDefault("")
                                        h.equals(host, ignoreCase = true) || extractRootDomain(h) == root
                                    } ?: all.firstOrNull { it.streamUrl.isNotBlank() && it.status == DownloadStatus.DOWNLOADING.name }
                                }
                            }.getOrNull()

                            if (persisted != null) {
                                val restored = buildMap {
                                    if (persisted.referer.isNotBlank()) put("Referer", persisted.referer)
                                    put("User-Agent", persisted.userAgent.ifBlank { DEFAULT_UA })
                                    if (persisted.origin.isNotBlank()) put("Origin", persisted.origin)
                                    if (persisted.cookie.isNotBlank()) put("Cookie", persisted.cookie)
                                }
                                headersByHost[host] = restored
                                val root = extractRootDomain(host)
                                if (root.isNotBlank()) headersByRootDomain[root] = restored
                                lastActiveHeaders = restored
                                restored
                            } else {
                                null
                            }
                        } else {
                            null
                        }
                    }
            } else {
                null
            } ?: if (lastActiveHeaders.isNotEmpty()) lastActiveHeaders else mapOf("User-Agent" to DEFAULT_UA)

            if (cfCookie.isBlank() && cfUa.isBlank()) return base

            return buildMap {
                putAll(base)
                if (cfUa.isNotBlank()) put("User-Agent", cfUa)
                if (cfCookie.isNotBlank()) {
                    val existing = base["Cookie"].orEmpty()
                    put("Cookie", listOf(existing, cfCookie).filter { it.isNotBlank() }.distinct().joinToString("; "))
                }
            }
        }

        fun formatFileSize(bytes: Long): String {
            if (bytes <= 0L) return ""
            val mb = bytes / (1024.0 * 1024.0)
            return if (mb >= 1024.0) {
                String.format("%.1f Go", mb / 1024.0)
            } else {
                String.format("%d Mo", mb.toInt().coerceAtLeast(1))
            }
        }

        /**
         * Cache hors-ligne illimité (NoOpCacheEvictor) pour les épisodes téléchargés.
         */
        fun getDownloadCache(context: Context): SimpleCache {
            return downloadCache ?: synchronized(this) {
                val cacheDir = File(context.applicationContext.filesDir, "offline_media")
                val dbProvider = StandaloneDatabaseProvider(context.applicationContext)
                SimpleCache(cacheDir, NoOpCacheEvictor(), dbProvider).also {
                    downloadCache = it
                }
            }
        }

        /**
         * Cache lourd (jusqu'à 4 Go) dédié au pré-tamponnage réseau Wi-Fi et à la fluidité lecture/reprise.
         */
        fun getHeavyStreamingCache(context: Context): SimpleCache {
            return heavyPreFetchCache ?: synchronized(this) {
                val baseDir = context.applicationContext.externalCacheDir ?: context.applicationContext.cacheDir
                val cacheDir = File(baseDir, "heavy_stream_cache_4gb")
                val dbProvider = StandaloneDatabaseProvider(context.applicationContext)
                SimpleCache(
                    cacheDir,
                    LeastRecentlyUsedCacheEvictor(4L * 1024L * 1024L * 1024L),
                    dbProvider
                ).also {
                    heavyPreFetchCache = it
                }
            }
        }

        fun buildResilientDataSourceFactory(context: Context): DataSource.Factory {
            val appContext = context.applicationContext
            val baseHttpFactory = DefaultHttpDataSource.Factory()
                .setUserAgent(DEFAULT_UA)
                .setConnectTimeoutMs(14_000)
                .setReadTimeoutMs(28_000)
                .setAllowCrossProtocolRedirects(true)
                .setKeepPostFor302Redirects(true)

            return DataSource.Factory {
                val upstream = baseHttpFactory.createDataSource()
                object : DataSource {
                    private var currentSpec: DataSpec? = null
                    private var currentPositionOffset: Long = 0L
                    private var resolvedHeaders: Map<String, String> = emptyMap()

                    private fun applyHeaders(dataSpec: DataSpec) {
                        val host = dataSpec.uri.host.orEmpty()
                        val keyHeaders = dataSpec.key?.let { headersByDownloadId[it] }
                        val resolved = keyHeaders ?: resolveHeadersForHost(appContext, host)
                        resolvedHeaders = resolved
                        upstream.setRequestProperty("Accept-Language", "fr-FR,fr;q=0.9,en-US;q=0.8,en;q=0.7")
                        upstream.setRequestProperty("Connection", "keep-alive")
                        resolved.forEach { (k, v) ->
                            upstream.setRequestProperty(k, v)
                        }
                    }

                    override fun open(dataSpec: DataSpec): Long {
                        currentSpec = dataSpec
                        currentPositionOffset = 0L
                        var lastErr: IOException? = null
                        for (attempt in 0..4) {
                            try {
                                applyHeaders(dataSpec)
                                return upstream.open(dataSpec)
                            } catch (io: IOException) {
                                lastErr = io
                                runCatching { upstream.close() }
                                if (attempt < 4) {
                                    runCatching { Thread.sleep(250L * (attempt + 1)) }
                                }
                            }
                        }
                        throw lastErr ?: IOException("Impossible d'ouvrir le flux vidéo")
                    }

                    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                        var lastErr: IOException? = null
                        for (attempt in 0..4) {
                            try {
                                val read = upstream.read(buffer, offset, length)
                                if (read > 0) {
                                    currentPositionOffset += read
                                }
                                return read
                            } catch (io: IOException) {
                                lastErr = io
                                val spec = currentSpec ?: throw io
                                // Reconnexion transparente à l'octet exact en cas de micro-coupure Wi-Fi
                                if (attempt < 4) {
                                    runCatching { upstream.close() }
                                    runCatching { Thread.sleep(280L * (attempt + 1)) }
                                    val resumedSpec = spec.buildUpon()
                                        .setPosition(spec.position + currentPositionOffset)
                                        .setLength(
                                            if (spec.length == C.LENGTH_UNSET.toLong()) C.LENGTH_UNSET.toLong()
                                            else (spec.length - currentPositionOffset).coerceAtLeast(0L)
                                        )
                                        .build()
                                    runCatching {
                                        applyHeaders(resumedSpec)
                                        upstream.open(resumedSpec)
                                    }.onFailure {
                                        if (it is IOException) lastErr = it
                                    }
                                }
                            }
                        }
                        throw lastErr ?: IOException("Coupure réseau pendant la lecture du flux")
                    }

                    override fun addTransferListener(transferListener: TransferListener) {
                        upstream.addTransferListener(transferListener)
                    }

                    override fun getUri(): Uri? = upstream.uri

                    override fun getResponseHeaders(): MutableMap<String, MutableList<String>> =
                        upstream.responseHeaders

                    override fun close() {
                        currentSpec = null
                        upstream.close()
                    }
                }
            }
        }

        fun getExistingDownload(context: Context, id: String): Download? {
            return runCatching {
                getDownloadManager(context).downloadIndex.getDownload(id)
            }.getOrNull()
        }

        fun getLiveDownloadSnapshot(context: Context, id: String): Download? {
            val manager = runCatching { getDownloadManager(context) }.getOrNull() ?: return null
            if (Looper.myLooper() == Looper.getMainLooper()) {
                return manager.currentDownloads.firstOrNull { it.request.id == id }
                    ?: runCatching { manager.downloadIndex.getDownload(id) }.getOrNull()
            }
            val latch = CountDownLatch(1)
            var live: Download? = null
            Handler(Looper.getMainLooper()).post {
                live = manager.currentDownloads.firstOrNull { it.request.id == id }
                latch.countDown()
            }
            latch.await(1500, TimeUnit.MILLISECONDS)
            return live ?: runCatching { manager.downloadIndex.getDownload(id) }.getOrNull()
        }

        fun getDownloadManager(context: Context): DownloadManager {
            downloadManager?.let { return it }
            val appContext = context.applicationContext
            if (Looper.myLooper() == Looper.getMainLooper()) {
                return buildOrGetDownloadManagerOnMain(appContext)
            }
            val latch = CountDownLatch(1)
            var result: DownloadManager? = null
            var initError: Throwable? = null
            Handler(Looper.getMainLooper()).post {
                runCatching { buildOrGetDownloadManagerOnMain(appContext) }
                    .onSuccess { result = it }
                    .onFailure { initError = it }
                latch.countDown()
            }
            latch.await(6, TimeUnit.SECONDS)
            return result ?: downloadManager ?: throw IllegalStateException(
                "Impossible d'initialiser DownloadManager",
                initError
            )
        }

        private fun buildOrGetDownloadManagerOnMain(appContext: Context): DownloadManager {
            return downloadManager ?: synchronized(this) {
                downloadManager?.let { return it }
                ensureNotificationChannel(appContext)
                val dbProvider = StandaloneDatabaseProvider(appContext)
                val dynamicHeaderFactory = buildResilientDataSourceFactory(appContext)

                DownloadManager(
                    appContext,
                    dbProvider,
                    getDownloadCache(appContext),
                    dynamicHeaderFactory,
                    Executors.newFixedThreadPool(8)
                ).apply {
                    maxParallelDownloads = 2
                    minRetryCount = 5
                    requirements = Requirements(Requirements.NETWORK)
                    addListener(object : DownloadManager.Listener {
                        override fun onDownloadChanged(
                            downloadManager: DownloadManager,
                            download: Download,
                            finalException: Exception?
                        ) {
                            val episodeKey = download.request.id
                            val rawPct = download.percentDownloaded
                            val computedPct = when {
                                download.bytesDownloaded <= 0L -> 0
                                rawPct != C.PERCENTAGE_UNSET.toFloat() && rawPct >= 0f ->
                                    rawPct.toInt().coerceIn(0, 100)
                                download.contentLength > 0L ->
                                    ((download.bytesDownloaded * 100L) / download.contentLength).toInt().coerceIn(0, 100)
                                else -> 0
                            }
                            val sizeLabel = formatFileSize(
                                if (download.contentLength > 0L) download.contentLength else download.bytesDownloaded
                            )
                            val dao = AppDatabase.getDatabase(appContext).downloadDao()
                            val safePct = computedPct.coerceIn(0, 100)

                            // Réduire la contention SQLite/Room lors des téléchargements rapides
                            if (download.state == Download.STATE_DOWNLOADING) {
                                val prev = lastDbSyncByEpisode[episodeKey]
                                if (prev != null && prev.first == safePct && (download.bytesDownloaded - prev.second) < 524_288L) {
                                    return
                                }
                                lastDbSyncByEpisode[episodeKey] = safePct to download.bytesDownloaded
                            }

                            ioScope.launch {
                                runCatching {
                                    when (download.state) {
                                        Download.STATE_COMPLETED -> {
                                            clearHeadersForDownload(episodeKey)
                                            dao.updateProgressAndSize(
                                                id = episodeKey,
                                                status = DownloadStatus.COMPLETED.name,
                                                progress = 100,
                                                fileSize = formatFileSize(download.bytesDownloaded).ifBlank { sizeLabel }
                                            )
                                            runCatching {
                                                val completedEntity = dao.getDownloadById(episodeKey)
                                                if (completedEntity != null) {
                                                    val workId = episodeKey.substringBefore("::S")
                                                        .ifBlank { completedEntity.filmId.ifBlank { completedEntity.title } }
                                                    AnalyticsRepository.trackEpisodeDownloaded(
                                                        appContext,
                                                        workId,
                                                        completedEntity.title,
                                                        episodeKey,
                                                        completedEntity.posterUrl
                                                    )
                                                }
                                            }
                                            DownloadQueueManager.schedulePendingWork(appContext)
                                        }
                                        Download.STATE_FAILED -> {
                                            val msg = finalException?.localizedMessage
                                                ?: "Téléchargement interrompu (code ${download.failureReason})"
                                            dao.updateError(episodeKey, DownloadStatus.ERROR.name, safePct, msg)
                                            DownloadQueueManager.schedulePendingWork(appContext)
                                        }
                                        Download.STATE_DOWNLOADING -> {
                                            dao.updateProgressAndSize(
                                                id = episodeKey,
                                                status = DownloadStatus.DOWNLOADING.name,
                                                progress = safePct,
                                                fileSize = sizeLabel
                                            )
                                        }
                                        Download.STATE_QUEUED -> {
                                            dao.updateProgressAndSize(
                                                id = episodeKey,
                                                status = DownloadStatus.QUEUED.name,
                                                progress = safePct,
                                                fileSize = sizeLabel
                                            )
                                        }
                                        Download.STATE_STOPPED -> {
                                            dao.updateProgressAndSize(
                                                id = episodeKey,
                                                status = DownloadStatus.PAUSED.name,
                                                progress = safePct,
                                                fileSize = sizeLabel
                                            )
                                        }
                                        else -> Unit
                                    }
                                }
                            }
                        }
                    })
                }.also {
                    downloadManager = it
                }
            }
        }
    }
}
