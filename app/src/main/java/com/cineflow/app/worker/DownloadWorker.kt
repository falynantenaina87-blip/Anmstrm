package com.cineflow.app.worker

import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.media3.common.C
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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

    private fun createForegroundInfo(title: String, detailText: String = "Détection du flux vidéo…"): ForegroundInfo {
        CineFlowDownloadService.ensureNotificationChannel(applicationContext)
        val notification = NotificationCompat.Builder(applicationContext, CineFlowDownloadService.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title.ifBlank { "CineFlow" })
            .setContentText(detailText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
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

        runCatching { setForeground(createForegroundInfo(entity.title, "Détection du flux vidéo…")) }
        CineFlowDownloadService.ensureNotificationChannel(applicationContext)

        val preservedProgress = entity.progress.coerceIn(0, 99)

        // 1. Vérifier si Media3 DownloadManager possède déjà un téléchargement complet ou en reprise
        val existingDl = CineFlowDownloadService.getExistingDownload(applicationContext, episodeKey)
        if (existingDl != null && existingDl.state == Download.STATE_COMPLETED) {
            dao.updateProgressAndSize(
                id = episodeKey,
                status = DownloadStatus.COMPLETED.name,
                progress = 100,
                fileSize = CineFlowDownloadService.formatFileSize(existingDl.bytesDownloaded)
            )
            DownloadQueueManager.schedulePendingWork(applicationContext)
            return Result.success()
        }

        // Passer honnêtement à l'état DETECTING sans jamais inventer 2% ou 5%
        dao.updateProgress(episodeKey, DownloadStatus.DETECTING.name, preservedProgress)

        return try {
            val targetQuality = DownloadQuality.fromLabel(entity.targetQuality)
            var resolvedStream: StreamResult? = null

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
                    timeoutPerServerMs = 10_000L,
                    maxCandidates = 4
                )
            }

            val extracted = resolvedStream ?: run {
                if (runAttemptCount < 1) {
                    dao.updateStatusKeepProgress(episodeKey, DownloadStatus.QUEUED.name)
                    return Result.retry()
                }
                dao.updateError(
                    id = episodeKey,
                    status = DownloadStatus.ERROR.name,
                    progress = preservedProgress,
                    errorMessage = "Impossible d'extraire ce flux vidéo (réessayez un autre serveur)"
                )
                DownloadQueueManager.schedulePendingWork(applicationContext)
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
                DownloadQueueManager.schedulePendingWork(applicationContext)
                return Result.failure()
            }

            CineFlowDownloadService.registerHeadersForUrl(
                url = cleanStreamUrl,
                referer = extracted.referer,
                userAgent = extracted.userAgent,
                origin = extracted.origin,
                cookie = extracted.cookie,
                episodeKey = episodeKey
            )

            val downloadRequest = buildQualityAwareDownloadRequest(
                episodeKey = episodeKey,
                streamUrl = cleanStreamUrl,
                targetQuality = targetQuality
            )

            // Rester à 0% (ou progression réelle déjà enregistrée) jusqu'à ce que des octets réels arrivent
            dao.updateDownloadState(
                id = episodeKey,
                status = DownloadStatus.DOWNLOADING.name,
                progress = preservedProgress,
                streamUrl = cleanStreamUrl,
                localPath = cleanStreamUrl,
                referer = extracted.referer,
                userAgent = extracted.userAgent,
                origin = extracted.origin,
                cookie = extracted.cookie
            )

            runCatching {
                setForeground(createForegroundInfo(entity.title, "Connexion au flux (0%)…"))
            }

            val manager = CineFlowDownloadService.getDownloadManager(applicationContext)
            withContext(Dispatchers.Main) {
                manager.addDownload(downloadRequest)
                manager.resumeDownloads()
            }

            // Démarrer également le service Media3 si possible pour notification système
            runCatching<Unit> {
                DownloadService.sendResumeDownloads(
                    applicationContext,
                    CineFlowDownloadService::class.java,
                    false
                )
            }

            // Boucle de supervision directe : maintient le worker DATA_SYNC actif tant que le fichier télécharge,
            // empêche le gel à 0%/2% en arrière-plan et remonte les erreurs réelles rapidement.
            val startedAt = System.currentTimeMillis()
            var lastBytes = 0L
            var lastBytesAt = startedAt
            var lastReportedPct = preservedProgress
            var lastReportedBytes = 0L

            while (!isStopped) {
                delay(800L)

                val dbRow = dao.getDownloadById(episodeKey) ?: return Result.success()
                if (dbRow.status == DownloadStatus.PAUSED.name) {
                    return Result.success()
                }
                if (dbRow.status == DownloadStatus.COMPLETED.name) {
                    DownloadQueueManager.schedulePendingWork(applicationContext)
                    return Result.success()
                }

                val snap = CineFlowDownloadService.getLiveDownloadSnapshot(applicationContext, episodeKey)
                if (snap == null) {
                    if (System.currentTimeMillis() - startedAt > 20_000L) {
                        dao.updateError(
                            id = episodeKey,
                            status = DownloadStatus.ERROR.name,
                            progress = lastReportedPct,
                            errorMessage = "Téléchargement non démarré par le moteur vidéo"
                        )
                        DownloadQueueManager.schedulePendingWork(applicationContext)
                        return Result.failure()
                    }
                    continue
                }

                when (snap.state) {
                    Download.STATE_COMPLETED -> {
                        dao.updateProgressAndSize(
                            id = episodeKey,
                            status = DownloadStatus.COMPLETED.name,
                            progress = 100,
                            fileSize = CineFlowDownloadService.formatFileSize(snap.bytesDownloaded)
                        )
                        DownloadQueueManager.schedulePendingWork(applicationContext)
                        return Result.success()
                    }
                    Download.STATE_FAILED -> {
                        dao.updateError(
                            id = episodeKey,
                            status = DownloadStatus.ERROR.name,
                            progress = lastReportedPct,
                            errorMessage = "Échec du transfert vidéo (code ${snap.failureReason})"
                        )
                        DownloadQueueManager.schedulePendingWork(applicationContext)
                        return Result.failure()
                    }
                    Download.STATE_STOPPED -> {
                        dao.updateStatusKeepProgress(episodeKey, DownloadStatus.PAUSED.name)
                        return Result.success()
                    }
                    else -> {
                        val bytes = snap.bytesDownloaded
                        if (bytes > lastBytes) {
                            lastBytes = bytes
                            lastBytesAt = System.currentTimeMillis()
                        }

                        val now = System.currentTimeMillis()
                        if (bytes == 0L && now - startedAt > 45_000L) {
                            runCatching<Unit> {
                                withContext(Dispatchers.Main) {
                                    manager.removeDownload(episodeKey)
                                }
                            }
                            dao.updateError(
                                id = episodeKey,
                                status = DownloadStatus.ERROR.name,
                                progress = 0,
                                errorMessage = "Le serveur vidéo ne répond pas (0 octet reçu)"
                            )
                            DownloadQueueManager.schedulePendingWork(applicationContext)
                            return Result.failure()
                        }

                        if (bytes > 0L && now - lastBytesAt > 60_000L) {
                            dao.updateError(
                                id = episodeKey,
                                status = DownloadStatus.ERROR.name,
                                progress = lastReportedPct,
                                errorMessage = "Flux interrompu (délai dépassé)"
                            )
                            DownloadQueueManager.schedulePendingWork(applicationContext)
                            return Result.retry()
                        }

                        val pct = when {
                            bytes <= 0L -> 0
                            snap.percentDownloaded != C.PERCENTAGE_UNSET.toFloat() && snap.percentDownloaded >= 0f ->
                                snap.percentDownloaded.toInt().coerceIn(0, 99)
                            snap.contentLength > 0L ->
                                ((bytes * 100L) / snap.contentLength).toInt().coerceIn(0, 99)
                            else -> 0
                        }

                        if (pct != lastReportedPct || (bytes > 0L && bytes - lastReportedBytes >= 262_144L)) {
                            lastReportedPct = pct
                            lastReportedBytes = bytes
                            val sizeLabel = CineFlowDownloadService.formatFileSize(
                                if (snap.contentLength > 0L) snap.contentLength else bytes
                            )
                            dao.updateProgressAndSize(
                                id = episodeKey,
                                status = DownloadStatus.DOWNLOADING.name,
                                progress = pct,
                                fileSize = sizeLabel
                            )
                            val notifLabel = if (pct > 0) "Téléchargement $pct%" else "Téléchargement… $sizeLabel"
                            runCatching { setForeground(createForegroundInfo(entity.title, notifLabel)) }
                        }
                    }
                }
            }

            Result.success()
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            if (runAttemptCount < 1) {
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
                    DownloadQueueManager.schedulePendingWork(applicationContext)
                }
                Result.failure()
            }
        }
    }
}
