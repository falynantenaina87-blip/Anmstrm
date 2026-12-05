package com.cineflow.app.worker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.annotation.OptIn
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
import java.util.concurrent.Executors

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
        private const val CHANNEL_ID = "cineflow_downloads"

        private val headersByHost = ConcurrentHashMap<String, Map<String, String>>()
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

        fun registerHeadersForUrl(
            url: String,
            referer: String,
            userAgent: String,
            origin: String,
            cookie: String = ""
        ) {
            val host = android.net.Uri.parse(url).host.orEmpty()
            if (host.isBlank()) return
            headersByHost[host] = buildMap {
                if (referer.isNotBlank()) put("Referer", referer)
                if (userAgent.isNotBlank()) put("User-Agent", userAgent)
                if (origin.isNotBlank()) put("Origin", origin)
                if (cookie.isNotBlank()) put("Cookie", cookie)
            }
        }

        private fun resolveHeadersForHost(context: Context, host: String): Map<String, String> {
            headersByHost[host]?.let { return it }
            if (host.isBlank()) return emptyMap()

            val persisted = runCatching {
                runBlocking(Dispatchers.IO) {
                    AppDatabase.getDatabase(context).downloadDao().getAllDownloadsSync()
                        .firstOrNull { android.net.Uri.parse(it.streamUrl).host.equals(host, ignoreCase = true) }
                }
            }.getOrNull() ?: return emptyMap()

            val restored = buildMap {
                if (persisted.referer.isNotBlank()) put("Referer", persisted.referer)
                if (persisted.userAgent.isNotBlank()) put("User-Agent", persisted.userAgent)
                if (persisted.origin.isNotBlank()) put("Origin", persisted.origin)
                if (persisted.cookie.isNotBlank()) put("Cookie", persisted.cookie)
            }
            if (restored.isNotEmpty()) {
                headersByHost[host] = restored
            }
            return restored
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

        fun getDownloadManager(context: Context): DownloadManager {
            return downloadManager ?: synchronized(this) {
                val appContext = context.applicationContext
                ensureNotificationChannel(appContext)
                val dbProvider = StandaloneDatabaseProvider(appContext)
                val baseHttpFactory = DefaultHttpDataSource.Factory()
                    .setConnectTimeoutMs(12_000)
                    .setReadTimeoutMs(20_000)
                    .setAllowCrossProtocolRedirects(true)

                val dynamicHeaderFactory = DataSource.Factory {
                    val upstream = baseHttpFactory.createDataSource()
                    object : DataSource by upstream {
                        override fun open(dataSpec: DataSpec): Long {
                            val host = dataSpec.uri.host.orEmpty()
                            resolveHeadersForHost(appContext, host).forEach { (k, v) ->
                                upstream.setRequestProperty(k, v)
                            }
                            return upstream.open(dataSpec)
                        }

                        override fun addTransferListener(transferListener: TransferListener) {
                            upstream.addTransferListener(transferListener)
                        }
                    }
                }

                DownloadManager(
                    appContext,
                    dbProvider,
                    getDownloadCache(appContext),
                    dynamicHeaderFactory,
                    Executors.newFixedThreadPool(2)
                ).apply {
                    maxParallelDownloads = 2
                    addListener(object : DownloadManager.Listener {
                        override fun onDownloadChanged(
                            downloadManager: DownloadManager,
                            download: Download,
                            finalException: Exception?
                        ) {
                            val episodeKey = download.request.id
                            val pct = download.percentDownloaded.toInt().coerceIn(0, 100)
                            val dao = AppDatabase.getDatabase(appContext).downloadDao()
                            ioScope.launch {
                                when (download.state) {
                                    Download.STATE_COMPLETED -> {
                                        dao.updateProgress(episodeKey, DownloadStatus.COMPLETED.name, 100)
                                        DownloadQueueManager(appContext).scheduleNextIfSlotFree()
                                    }
                                    Download.STATE_FAILED -> {
                                        val msg = finalException?.localizedMessage
                                            ?: "Échec du téléchargement (code ${download.failureReason})"
                                        dao.updateError(episodeKey, DownloadStatus.ERROR.name, pct, msg)
                                        DownloadQueueManager(appContext).scheduleNextIfSlotFree()
                                    }
                                    Download.STATE_DOWNLOADING -> {
                                        dao.updateProgress(episodeKey, DownloadStatus.DOWNLOADING.name, pct)
                                    }
                                    Download.STATE_STOPPED -> {
                                        dao.updateProgress(episodeKey, DownloadStatus.PAUSED.name, pct)
                                    }
                                    else -> Unit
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
