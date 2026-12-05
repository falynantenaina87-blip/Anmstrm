package com.cineflow.app.worker

import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadHelper
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.cineflow.app.data.local.AppDatabase
import com.cineflow.app.data.local.DownloadStatus
import com.cineflow.app.data.model.DownloadQuality
import com.cineflow.app.data.model.GroupedEpisode
import com.cineflow.app.data.model.LangueCode
import com.cineflow.app.data.model.ResolvedLecteur
import com.cineflow.app.data.model.StatutLecteur
import com.cineflow.app.extractor.StreamResult
import com.cineflow.app.extractor.WebViewStreamExtractor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.resume

@OptIn(UnstableApi::class)
class DownloadWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    private val json = Json { ignoreUnknownKeys = true }

    private fun createForegroundInfo(title: String): ForegroundInfo {
        CineFlowDownloadService.ensureNotificationChannel(applicationContext)
        val notification = NotificationCompat.Builder(applicationContext, CineFlowDownloadService.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("CineFlow")
            .setContentText("Préparation de $title…")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        val notifId = 2000 + (inputData.getString("EPISODE_KEY")?.hashCode()?.and(0x0FFF) ?: 1)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notifId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notifId, notification)
        }
    }

    private suspend fun isStreamUrlStillReachable(
        url: String,
        referer: String,
        userAgent: String,
        origin: String,
        cookie: String
    ): Boolean = withContext(Dispatchers.IO) {
        if (url.isBlank()) return@withContext false
        runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 7_000
                readTimeout = 7_000
                instanceFollowRedirects = true
                setRequestProperty("Range", "bytes=0-1")
                if (userAgent.isNotBlank()) setRequestProperty("User-Agent", userAgent)
                if (referer.isNotBlank()) setRequestProperty("Referer", referer)
                if (origin.isNotBlank()) setRequestProperty("Origin", origin)
                if (cookie.isNotBlank()) setRequestProperty("Cookie", cookie)
            }
            val code = conn.responseCode
            conn.disconnect()
            code in 200..299
        }.getOrDefault(false)
    }

    private suspend fun buildQualityAwareDownloadRequest(
        episodeKey: String,
        streamUrl: String,
        targetQuality: DownloadQuality
    ): DownloadRequest {
        val isAdaptive = streamUrl.contains(".m3u8", ignoreCase = true) ||
            streamUrl.contains(".mpd", ignoreCase = true)

        val baseBuilder = DownloadRequest.Builder(episodeKey, Uri.parse(streamUrl))
            .setData(episodeKey.toByteArray())

        when {
            streamUrl.contains(".m3u8", ignoreCase = true) ->
                baseBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
            streamUrl.contains(".mpd", ignoreCase = true) ->
                baseBuilder.setMimeType(MimeTypes.APPLICATION_MPD)
            else ->
                baseBuilder.setCustomCacheKey(episodeKey)
        }

        if (!isAdaptive || targetQuality == DownloadQuality.AUTO) {
            return baseBuilder.build()
        }

        val mediaItemBuilder = MediaItem.Builder().setUri(Uri.parse(streamUrl))
        if (streamUrl.contains(".m3u8", ignoreCase = true)) {
            mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
        } else {
            mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_MPD)
        }

        val preparedRequest = runCatching {
            withTimeoutOrNull(9_000L) {
                withContext(Dispatchers.Main) {
                    suspendCancellableCoroutine<DownloadRequest?> { cont ->
                        val dataSourceFactory = CineFlowDownloadService.buildResilientDataSourceFactory(applicationContext)
                        val helper = runCatching {
                            DownloadHelper.forMediaItem(
                                applicationContext,
                                mediaItemBuilder.build(),
                                DefaultRenderersFactory(applicationContext),
                                dataSourceFactory
                            )
                        }.getOrNull()

                        if (helper == null) {
                            if (cont.isActive) cont.resume(null)
                            return@suspendCancellableCoroutine
                        }

                        cont.invokeOnCancellation { runCatching { helper.release() } }

                        runCatching {
                            helper.prepare(object : DownloadHelper.Callback {
                                override fun onPrepared(helper: DownloadHelper) {
                                    val req = runCatching {
                                        val params = DefaultTrackSelector.Parameters.Builder(applicationContext)
                                            .setMaxVideoSize(Int.MAX_VALUE, targetQuality.maxHeight)
                                            .setForceLowestBitrate(targetQuality.maxHeight <= 480)
                                            .build()
                                        for (i in 0 until helper.periodCount) {
                                            helper.clearTrackSelections(i)
                                            helper.addTrackSelection(i, params)
                                        }
                                        helper.getDownloadRequest(episodeKey, episodeKey.toByteArray())
                                    }.getOrNull()
                                    runCatching { helper.release() }
                                    if (cont.isActive) cont.resume(req)
                                }

                                override fun onPrepareError(helper: DownloadHelper, e: IOException) {
                                    runCatching { helper.release() }
                                    if (cont.isActive) cont.resume(null)
                                }
                            })
                        }.onFailure {
                            runCatching { helper.release() }
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                }
            }
        }.getOrNull()

        return preparedRequest ?: baseBuilder.build()
    }

    override suspend fun doWork(): Result {
        val episodeKey = inputData.getString("EPISODE_KEY") ?: return Result.failure()
        val dao = AppDatabase.getDatabase(applicationContext).downloadDao()
        val entity = dao.getDownloadById(episodeKey) ?: return Result.failure()

        if (entity.status == DownloadStatus.PAUSED.name || entity.status == DownloadStatus.COMPLETED.name) {
            return Result.success()
        }

        runCatching { setForeground(createForegroundInfo(entity.title)) }
        CineFlowDownloadService.ensureNotificationChannel(applicationContext)

        // 1. Vérifier si Media3 DownloadManager possède déjà un téléchargement partiel valide
        val existingDl = CineFlowDownloadService.getExistingDownload(applicationContext, episodeKey)
        if (existingDl != null) {
            when (existingDl.state) {
                Download.STATE_COMPLETED -> {
                    dao.updateProgressAndSize(
                        id = episodeKey,
                        status = DownloadStatus.COMPLETED.name,
                        progress = 100,
                        fileSize = CineFlowDownloadService.formatFileSize(existingDl.bytesDownloaded)
                    )
                    return Result.success()
                }
                Download.STATE_DOWNLOADING -> {
                    dao.updateStatusKeepProgress(episodeKey, DownloadStatus.DOWNLOADING.name)
                    return Result.success()
                }
                Download.STATE_STOPPED -> {
                    if (entity.streamUrl.isNotBlank() && isStreamUrlStillReachable(
                            url = entity.streamUrl,
                            referer = entity.referer,
                            userAgent = entity.userAgent,
                            origin = entity.origin,
                            cookie = entity.cookie
                        )
                    ) {
                        CineFlowDownloadService.registerHeadersForUrl(
                            url = entity.streamUrl,
                            referer = entity.referer,
                            userAgent = entity.userAgent,
                            origin = entity.origin,
                            cookie = entity.cookie
                        )
                        dao.updateStatusKeepProgress(episodeKey, DownloadStatus.DOWNLOADING.name)
                        runCatching {
                            DownloadService.sendSetStopReason(
                                applicationContext, CineFlowDownloadService::class.java, episodeKey, 0, true
                            )
                        }.onFailure {
                            runCatching {
                                DownloadService.sendSetStopReason(
                                    applicationContext, CineFlowDownloadService::class.java, episodeKey, 0, false
                                )
                            }
                        }
                        return Result.success()
                    }
                }
                else -> Unit
            }
        }

        val preservedProgress = entity.progress.coerceIn(0, 99)
        dao.updateProgress(episodeKey, DownloadStatus.DOWNLOADING.name, maxOf(preservedProgress, 2))

        return try {
            val targetQuality = DownloadQuality.fromLabel(entity.targetQuality)
            var resolvedStream: StreamResult? = null

            // Réutiliser l'URL déjà extraite si elle répond toujours (évite de tout ré-extraire)
            if (entity.streamUrl.isNotBlank() && isStreamUrlStillReachable(
                    url = entity.streamUrl,
                    referer = entity.referer,
                    userAgent = entity.userAgent,
                    origin = entity.origin,
                    cookie = entity.cookie
                )
            ) {
                resolvedStream = StreamResult(
                    streamUrl = entity.streamUrl,
                    referer = entity.referer,
                    userAgent = entity.userAgent,
                    origin = entity.origin,
                    cookie = entity.cookie,
                    usedLecteur = ResolvedLecteur(
                        id = entity.id,
                        filmId = entity.filmId,
                        nomServeur = entity.serverName,
                        urlIframe = entity.iframeUrl,
                        langue = LangueCode.fromRaw(entity.language),
                        statut = StatutLecteur.ACTIF,
                        qualite = entity.targetQuality
                    )
                )
            }

            if (resolvedStream == null) {
                val extractor = WebViewStreamExtractor(applicationContext)
                val fallbackList = runCatching {
                    json.decodeFromString<List<ResolvedLecteur>>(entity.fallbackLecteursJson)
                }.getOrDefault(emptyList())

                val primaryLecteur = ResolvedLecteur(
                    id = entity.id,
                    filmId = entity.filmId,
                    nomServeur = entity.serverName,
                    urlIframe = entity.iframeUrl,
                    langue = LangueCode.fromRaw(entity.language),
                    statut = StatutLecteur.ACTIF,
                    qualite = entity.targetQuality
                )

                val allLecteurs = if (fallbackList.isNotEmpty()) fallbackList else listOf(primaryLecteur)
                val pseudoEpisode = GroupedEpisode(
                    key = episodeKey,
                    titreSerie = entity.title,
                    saison = entity.seasonNumber,
                    episode = entity.episodeNumber,
                    cleTri = "${entity.seasonNumber.toString().padStart(3, '0')}|${entity.episodeNumber.toString().padStart(4, '0')}",
                    episodeTitle = entity.episodeTitle,
                    synopsis = "",
                    duration = "",
                    availableLanguages = allLecteurs.map { it.langue }.distinct(),
                    lecteurs = allLecteurs
                )

                resolvedStream = extractor.extractWithFallback(
                    episode = pseudoEpisode,
                    primaryLecteur = primaryLecteur,
                    targetQuality = targetQuality,
                    timeoutPerServerMs = 14_000L,
                    maxCandidates = 6
                )
            }

            val extracted = resolvedStream ?: run {
                if (runAttemptCount < 2) {
                    dao.updateStatusKeepProgress(episodeKey, DownloadStatus.QUEUED.name)
                    return Result.retry()
                }
                dao.updateError(
                    id = episodeKey,
                    status = DownloadStatus.ERROR.name,
                    progress = preservedProgress,
                    errorMessage = "Impossible d'extraire ce flux vidéo (réessayez un autre serveur)"
                )
                return Result.failure()
            }

            val cleanStreamUrl = extracted.streamUrl.trim()
            if (!cleanStreamUrl.startsWith("http://", ignoreCase = true) &&
                !cleanStreamUrl.startsWith("https://", ignoreCase = true)
            ) {
                dao.updateError(
                    id = episodeKey,
                    status = DownloadStatus.ERROR.name,
                    progress = preservedProgress,
                    errorMessage = "URL de flux invalide"
                )
                return Result.failure()
            }

            CineFlowDownloadService.registerHeadersForUrl(
                url = cleanStreamUrl,
                referer = extracted.referer,
                userAgent = extracted.userAgent,
                origin = extracted.origin,
                cookie = extracted.cookie
            )

            val downloadRequest = buildQualityAwareDownloadRequest(
                episodeKey = episodeKey,
                streamUrl = cleanStreamUrl,
                targetQuality = targetQuality
            )

            dao.updateDownloadState(
                id = episodeKey,
                status = DownloadStatus.DOWNLOADING.name,
                progress = maxOf(preservedProgress, 5),
                streamUrl = cleanStreamUrl,
                localPath = cleanStreamUrl,
                referer = extracted.referer,
                userAgent = extracted.userAgent,
                origin = extracted.origin,
                cookie = extracted.cookie
            )

            val serviceSent = runCatching {
                DownloadService.sendAddDownload(
                    applicationContext,
                    CineFlowDownloadService::class.java,
                    downloadRequest,
                    true
                )
            }.recoverCatching {
                DownloadService.sendAddDownload(
                    applicationContext,
                    CineFlowDownloadService::class.java,
                    downloadRequest,
                    false
                )
            }.isSuccess

            if (!serviceSent) {
                val manager = CineFlowDownloadService.getDownloadManager(applicationContext)
                manager.addDownload(downloadRequest)
                manager.resumeDownloads()
            }
            Result.success()
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            if (runAttemptCount < 2) {
                runCatching { dao.updateStatusKeepProgress(episodeKey, DownloadStatus.QUEUED.name) }
                Result.retry()
            } else {
                runCatching {
                    dao.updateError(
                        id = episodeKey,
                        status = DownloadStatus.ERROR.name,
                        progress = preservedProgress,
                        errorMessage = t.localizedMessage ?: "Erreur lors du téléchargement"
                    )
                }
                Result.failure()
            }
        }
    }
}
