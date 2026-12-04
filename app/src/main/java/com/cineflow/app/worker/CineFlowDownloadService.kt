package com.cineflow.app.worker

import android.app.Notification
import android.content.Context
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
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

@OptIn(UnstableApi::class)
class CineFlowDownloadService : DownloadService(
    FOREGROUND_NOTIFICATION_ID,
    DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL,
    CHANNEL_ID,
    R.string.app_name,
    0
) {
    override fun getDownloadManager(): DownloadManager =
        Companion.getDownloadManager(this)

    override fun getScheduler(): Scheduler =
        PlatformScheduler(this, JOB_ID)

    override fun getForegroundNotification(
        downloads: MutableList<Download>,
        notMetRequirements: Int
    ): Notification {
        return DownloadNotificationHelper(this, CHANNEL_ID).buildProgressNotification(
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

        fun registerHeadersForUrl(url: String, referer: String, userAgent: String, origin: String) {
            val host = android.net.Uri.parse(url).host.orEmpty()
            if (host.isBlank()) return
            headersByHost[host] = buildMap {
                if (referer.isNotBlank()) put("Referer", referer)
                if (userAgent.isNotBlank()) put("User-Agent", userAgent)
                if (origin.isNotBlank()) put("Origin", origin)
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

        fun getDownloadManager(context: Context): DownloadManager {
            return downloadManager ?: synchronized(this) {
                val appContext = context.applicationContext
                val dbProvider = StandaloneDatabaseProvider(appContext)
                val baseHttpFactory = DefaultHttpDataSource.Factory()
                    .setAllowCrossProtocolRedirects(true)

                val dynamicHeaderFactory = DataSource.Factory {
                    val upstream = baseHttpFactory.createDataSource()
                    object : DataSource by upstream {
                        override fun open(dataSpec: DataSpec): Long {
                            val host = dataSpec.uri.host.orEmpty()
                            headersByHost[host]?.forEach { (k, v) ->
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
                                        dao.updateProgress(episodeKey, DownloadStatus.ERROR.name, pct)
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
