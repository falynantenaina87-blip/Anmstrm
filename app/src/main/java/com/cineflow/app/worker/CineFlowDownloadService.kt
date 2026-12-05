package com.cineflow.app.worker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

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

    override fun onCreate() {
        ensureNotificationChannel(this)
        super.onCreate()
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

        @Volatile
        private var lastActiveHeaders: Map<String, String> = emptyMap()

        private val ioScope = CoroutineScope(Dispatchers.IO)

        @Volatile
        private var downloadCache: SimpleCache? = null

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

        private fun extractRootDomain(host: String): String {
            val parts = host.lowercase().trim().split(".").filter { it.isNotBlank() }
            return if (parts.size >= 2) "${parts[parts.size - 2]}.${parts[parts.size - 1]}" else host.lowercase()
        }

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
            }
        }

        private fun resolveHeadersForHost(context: Context, host: String): Map<String, String> {
            if (host.isNotBlank()) {
                headersByHost[host]?.let { return it }
                val root = extractRootDomain(host)
                headersByRootDomain[root]?.let { return it }

                if (Looper.myLooper() != Looper.getMainLooper()) {
                    val persisted = runCatching {
                        runBlocking(Dispatchers.IO) {
                            val all = AppDatabase.getDatabase(context).downloadDao().getAllDownloadsSync()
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
                        if (root.isNotBlank()) headersByRootDomain[root] = restored
                        lastActiveHeaders = restored
                        return restored
                    }
                }
            }
            return if (lastActiveHeaders.isNotEmpty()) lastActiveHeaders else mapOf("User-Agent" to DEFAULT_UA)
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

        fun getDownloadCache(context: Context): SimpleCache {
            return downloadCache ?: synchronized(this) {
                val cacheDir = File(context.applicationContext.filesDir, "offline_media")
                val dbProvider = StandaloneDatabaseProvider(context.applicationContext)
                SimpleCache(cacheDir, NoOpCacheEvictor(), dbProvider).also {
                    downloadCache = it
                }
            }
        }

        fun buildResilientDataSourceFactory(context: Context): DataSource.Factory {
            val appContext = context.applicationContext
            val baseHttpFactory = DefaultHttpDataSource.Factory()
                .setUserAgent(DEFAULT_UA)
                .setConnectTimeoutMs(25_000)
                .setReadTimeoutMs(45_000)
                .setAllowCrossProtocolRedirects(true)

            return DataSource.Factory {
                val upstream = baseHttpFactory.createDataSource()
                object : DataSource by upstream {
                    override fun open(dataSpec: DataSpec): Long {
                        val host = dataSpec.uri.host.orEmpty()
                        val keyHeaders = dataSpec.key?.let { headersByDownloadId[it] }
                        val resolved = keyHeaders ?: resolveHeadersForHost(appContext, host)
                        resolved.forEach { (k, v) ->
                            upstream.setRequestProperty(k, v)
                        }
                        return upstream.open(dataSpec)
                    }

                    override fun addTransferListener(transferListener: TransferListener) {
                        upstream.addTransferListener(transferListener)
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
                    Executors.newFixedThreadPool(4)
                ).apply {
                    maxParallelDownloads = 2
                    minRetryCount = 2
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
                            ioScope.launch {
                                runCatching {
                                    val safePct = computedPct.coerceIn(0, 100)

                                    when (download.state) {
                                        Download.STATE_COMPLETED -> {
                                            clearHeadersForDownload(episodeKey)
                                            dao.updateProgressAndSize(
                                                id = episodeKey,
                                                status = DownloadStatus.COMPLETED.name,
                                                progress = 100,
                                                fileSize = formatFileSize(download.bytesDownloaded).ifBlank { sizeLabel }
                                            )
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
