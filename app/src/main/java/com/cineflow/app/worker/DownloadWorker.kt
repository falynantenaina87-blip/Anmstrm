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
import com.cineflow.app.data.local.DownloadPreferences
import com.cineflow.app.data.local.DownloadStatus
import com.cineflow.app.data.model.DownloadQuality
import com.cineflow.app.data.model.GroupedEpisode
import com.cineflow.app.data.model.LangueCode
import com.cineflow.app.data.model.ResolvedLecteur
import com.cineflow.app.data.model.StatutLecteur
import com.cineflow.app.data.repository.AnalyticsRepository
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
            .setContentTitle(title.ifBlank { "Animstream" })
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

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val episodeKey = inputData.getString("EPISODE_KEY")
        val title = if (!episodeKey.isNullOrBlank()) {
            runCatching {
                AppDatabase.getDatabase(applicationContext).downloadDao().getDownloadById(episodeKey)?.title
            }.getOrNull()
        } else null
        return createForegroundInfo(title ?: "Animstream", "Téléchargement en arrière-plan…")
    }

    private suspend fun safeSetForeground(title: String, detailText: String) {
        if (isStopped) return
        try {
            setForeground(createForegroundInfo(title, detailText))
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
        }
    }

    private fun safeSetForegroundAsync(title: String, detailText: String) {
        if (isStopped) return
        runCatching {
            setForegroundAsync(createForegroundInfo(title, detailText))
        }
    }

    private fun formatTransferSpeed(bytesDelta: Long, elapsedMs: Long): String {
        if (bytesDelta <= 0L || elapsedMs <= 0L) return ""
        val bytesPerSec = (bytesDelta * 1000.0) / elapsedMs
        val mbPerSec = bytesPerSec / (1024.0 * 1024.0)
        return if (mbPerSec >= 1.0) {
            String.format("%.1f Mo/s", mbPerSec)
        } else {
            val kbPerSec = (bytesPerSec / 1024.0).toInt().coerceAtLeast(1)
            "$kbPerSec Ko/s"
        }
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
            withTimeoutOrNull(4_500L) {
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

        safeSetForeground(entity.title, "Détection du flux vidéo…")
        CineFlowDownloadService.ensureNotificationChannel(applicationContext)

        val preservedProgress = entity.progress.coerceIn(0, 99)

        // Vérifier si le mode Wi-Fi uniquement est actif sans connexion Wi-Fi
        if (DownloadPreferences.isWifiOnly(applicationContext) && !DownloadPreferences.isWifiConnected(applicationContext)) {
            dao.updateError(
                id = episodeKey,
                status = DownloadStatus.QUEUED.name,
                progress = preservedProgress,
                errorMessage = "En attente du Wi-Fi"
            )
            safeSetForeground(entity.title, "En attente de connexion Wi-Fi…")
            DownloadQueueManager.schedulePendingWork(applicationContext, forceReplace = true)
            return Result.success()
        }

        // 1. Vérifier si un téléchargement direct ou Media3 existe déjà sur disque
        val existingDirectFile = DirectDownloader.getCompletedFileIfExists(applicationContext, episodeKey)
        if (existingDirectFile != null) {
            dao.updateDownloadState(
                id = episodeKey,
                status = DownloadStatus.COMPLETED.name,
                progress = 100,
                streamUrl = entity.streamUrl,
                localPath = existingDirectFile.absolutePath,
                referer = entity.referer,
                userAgent = entity.userAgent,
                origin = entity.origin,
                cookie = entity.cookie
            )
            dao.updateProgressAndSize(
                id = episodeKey,
                status = DownloadStatus.COMPLETED.name,
                progress = 100,
                fileSize = CineFlowDownloadService.formatFileSize(existingDirectFile.length())
            )
            runCatching {
                val workId = episodeKey.substringBefore("::S").ifBlank { entity.filmId.ifBlank { entity.title } }
                AnalyticsRepository.trackEpisodeDownloaded(
                    applicationContext,
                    workId,
                    entity.title,
                    episodeKey,
                    entity.posterUrl
                )
            }
            DownloadQueueManager.schedulePendingWork(applicationContext)
            return Result.success()
        }

        val existingDl = CineFlowDownloadService.getExistingDownload(applicationContext, episodeKey)
        if (existingDl != null && existingDl.state == Download.STATE_COMPLETED) {
            dao.updateProgressAndSize(
                id = episodeKey,
                status = DownloadStatus.COMPLETED.name,
                progress = 100,
                fileSize = CineFlowDownloadService.formatFileSize(existingDl.bytesDownloaded)
            )
            runCatching {
                val workId = episodeKey.substringBefore("::S").ifBlank { entity.filmId.ifBlank { entity.title } }
                AnalyticsRepository.trackEpisodeDownloaded(
                    applicationContext,
                    workId,
                    entity.title,
                    episodeKey,
                    entity.posterUrl
                )
            }
            DownloadQueueManager.schedulePendingWork(applicationContext)
            return Result.success()
        }

        // Vérification de sécurité : au moins 150 Mo d'espace libre requis avant d'écrire
        val minFreeBytes = 150L * 1024L * 1024L
        if (applicationContext.filesDir.usableSpace in 1L until minFreeBytes) {
            dao.updateError(
                id = episodeKey,
                status = DownloadStatus.ERROR.name,
                progress = preservedProgress,
                errorMessage = "Espace de stockage insuffisant (< 150 Mo libres)"
            )
            DownloadQueueManager.schedulePendingWork(applicationContext)
            return Result.failure()
        }

        // Passer honnêtement à l'état DETECTING sans jamais inventer 2% ou 5%
        dao.updateProgress(episodeKey, DownloadStatus.DETECTING.name, preservedProgress)

        DownloadPowerLocks.acquire(applicationContext)
        return try {
            val targetQuality = DownloadQuality.fromLabel(entity.targetQuality)
            val extractor = WebViewStreamExtractor(applicationContext)
            val strictLang = LangueCode.fromRaw(entity.language).toDownloadLanguageOrNull()
            val fallbackList = runCatching {
                json.decodeFromString<List<ResolvedLecteur>>(entity.fallbackLecteursJson)
            }.getOrDefault(emptyList())
            val scopedFallbackList = if (strictLang != null) {
                fallbackList.filter { it.langue.matchesDownloadLanguage(strictLang) }
            } else {
                fallbackList
            }

            val rawPrimaryLecteur = ResolvedLecteur(
                id = entity.id,
                filmId = entity.filmId,
                nomServeur = entity.serverName,
                urlIframe = entity.iframeUrl,
                langue = LangueCode.fromRaw(entity.language),
                statut = StatutLecteur.ACTIF,
                qualite = entity.targetQuality
            )
            val matchingScopedPrimary = scopedFallbackList.firstOrNull {
                it.urlIframe.trim().equals(rawPrimaryLecteur.urlIframe.trim(), ignoreCase = true)
            }
            val primaryLecteur = if (matchingScopedPrimary != null) {
                matchingScopedPrimary
            } else if (strictLang == null || rawPrimaryLecteur.langue.matchesDownloadLanguage(strictLang)) {
                rawPrimaryLecteur
            } else {
                scopedFallbackList.firstOrNull() ?: rawPrimaryLecteur
            }

            if (strictLang != null && scopedFallbackList.isEmpty() && !primaryLecteur.langue.matchesDownloadLanguage(strictLang)) {
                dao.updateError(
                    id = episodeKey,
                    status = DownloadStatus.ERROR.name,
                    progress = preservedProgress,
                    errorMessage = "Aucune source ${strictLang.label} disponible pour cet épisode"
                )
                DownloadQueueManager.schedulePendingWork(applicationContext)
                return Result.failure()
            }

            val allLecteurs = if (scopedFallbackList.isNotEmpty()) scopedFallbackList else listOf(primaryLecteur)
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

            val failedLecteurIds = mutableSetOf<String>()
            // Toujours tenter le 1er lecteur en priorité, puis tous les autres lecteurs de la même langue en cas d'erreur HTTP
            val maxStreamAttempts = (allLecteurs.size + 1).coerceIn(3, 14)
            var sameServerRefreshedOnce = false

            for (streamAttempt in 1..maxStreamAttempts) {
                if (isStopped) return Result.success()

                dao.updateProgress(episodeKey, DownloadStatus.DETECTING.name, preservedProgress)
                var resolvedStream: StreamResult? = null
                val preferredLecteurId = StreamFreshnessStore.getPreferredLecteurId(applicationContext, episodeKey)

                val freshCached = if (streamAttempt == 1) {
                    StreamFreshnessStore.getFreshCachedStream(applicationContext, episodeKey, strictLang?.label)
                } else null

                val preDetectedFresh = freshCached == null &&
                    entity.streamUrl.isNotBlank() &&
                    entity.streamUrl.startsWith("http", ignoreCase = true) &&
                    !StreamFreshnessStore.isLikelyExpired(applicationContext, episodeKey, entity.streamUrl)

                // Zéro latence au démarrage : réutiliser le flux frais en cache / pré-détecté sans pré-test bloquant (repli auto sur 401/403/404/410)
                if (streamAttempt == 1 && freshCached != null) {
                    val matchedLecteur = allLecteurs.firstOrNull { it.id == freshCached.lecteurId }
                        ?: allLecteurs.firstOrNull { it.id == preferredLecteurId }
                        ?: primaryLecteur
                    if (strictLang == null || matchedLecteur.langue.matchesDownloadLanguage(strictLang)) {
                        resolvedStream = StreamResult(
                            streamUrl = freshCached.streamUrl,
                            referer = freshCached.referer,
                            userAgent = freshCached.userAgent,
                            origin = freshCached.origin,
                            cookie = freshCached.cookie,
                            usedLecteur = matchedLecteur,
                            detectedQualities = freshCached.detectedQualities,
                            qualityDetails = freshCached.qualityDetails
                        )
                    }
                } else if (streamAttempt == 1 && preDetectedFresh) {
                    val matchedLecteur = allLecteurs.firstOrNull { it.id == preferredLecteurId } ?: primaryLecteur
                    if (strictLang == null || matchedLecteur.langue.matchesDownloadLanguage(strictLang)) {
                        resolvedStream = StreamResult(
                            streamUrl = entity.streamUrl,
                            referer = entity.referer,
                            userAgent = entity.userAgent,
                            origin = entity.origin,
                            cookie = entity.cookie,
                            usedLecteur = matchedLecteur
                        )
                    }
                }

                if (resolvedStream == null) {
                    resolvedStream = extractor.extractWithFallback(
                        episode = pseudoEpisode,
                        primaryLecteur = primaryLecteur,
                        targetQuality = targetQuality,
                        timeoutPerServerMs = 9_000L,
                        maxCandidates = 12,
                        excludeLecteurIds = failedLecteurIds,
                        preferredLecteurId = preferredLecteurId,
                        strictLanguage = strictLang,
                        onAttempt = { idx, total, serverName ->
                            safeSetForegroundAsync(
                                entity.title,
                                "Détection du flux ($idx/$total • $serverName)…"
                            )
                        }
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
                    DownloadQueueManager.schedulePendingWork(applicationContext)
                    return Result.failure()
                }

                StreamFreshnessStore.recordExtraction(applicationContext, episodeKey, extracted.usedLecteur.id)
                val actualLanguageLabel = strictLang?.label
                    ?: extracted.usedLecteur.langue.toDownloadLanguageOrNull()?.label
                    ?: extracted.usedLecteur.langue.label
                val actualServerName = extracted.usedLecteur.nomServeur

                val cleanStreamUrl = extracted.streamUrl.trim()
                if (!cleanStreamUrl.startsWith("http://", ignoreCase = true) &&
                    !cleanStreamUrl.startsWith("https://", ignoreCase = true)
                ) {
                    failedLecteurIds.add(extracted.usedLecteur.id)
                    if (streamAttempt < maxStreamAttempts && allLecteurs.any { !failedLecteurIds.contains(it.id) }) {
                        continue
                    }
                    dao.updateError(
                        id = episodeKey,
                        status = DownloadStatus.ERROR.name,
                        progress = preservedProgress,
                        errorMessage = "URL de flux invalide"
                    )
                    DownloadQueueManager.schedulePendingWork(applicationContext)
                    return Result.failure()
                }

                if (!DirectDownloader.isAdaptiveStream(cleanStreamUrl)) {
                    val outTarget = DirectDownloader.getTargetFile(applicationContext, episodeKey)
                    dao.updateDownloadState(
                        id = episodeKey,
                        status = DownloadStatus.DOWNLOADING.name,
                        progress = preservedProgress,
                        streamUrl = cleanStreamUrl,
                        localPath = outTarget.absolutePath,
                        referer = extracted.referer,
                        userAgent = extracted.userAgent,
                        origin = extracted.origin,
                        cookie = extracted.cookie,
                        language = actualLanguageLabel,
                        serverName = actualServerName
                    )

                    safeSetForeground(entity.title, "Connexion au flux (0%)…")

                    var directFailover = false
                    var lastDirectError: Throwable? = null
                    var lastDirectReportAt = 0L
                    var lastDirectPct = preservedProgress

                    try {
                        val isSuperSpeed = DownloadPreferences.isSuperSpeed(applicationContext)
                        val result = DirectDownloader.parallel(
                            context = applicationContext,
                            taskId = episodeKey,
                            video = DirectVideoSource(
                                streamUrl = cleanStreamUrl,
                                referer = extracted.referer,
                                userAgent = extracted.userAgent,
                                origin = extracted.origin,
                                cookie = extracted.cookie
                            ),
                            isSuperSpeed = isSuperSpeed
                        ) { pct, bytes, totalBytes, speedBps ->
                            if (DownloadPreferences.isWifiOnly(applicationContext) && !DownloadPreferences.isWifiConnected(applicationContext)) {
                                throw CancellationException("En attente du Wi-Fi (Mode Wi-Fi uniquement actif)")
                            }
                            val dbRow = dao.getDownloadById(episodeKey)
                            if (dbRow == null || dbRow.status == DownloadStatus.PAUSED.name) {
                                throw CancellationException("Paused")
                            }
                            val now = System.currentTimeMillis()
                            if (pct != lastDirectPct || now - lastDirectReportAt >= 500L) {
                                lastDirectPct = pct
                                lastDirectReportAt = now
                                val speedLabel = if (speedBps > 0L) formatTransferSpeed(speedBps, 1_000L) else ""
                                val sizeLabel = CineFlowDownloadService.formatFileSize(
                                    if (totalBytes > 0L) totalBytes else bytes
                                )
                                val combinedMeta = listOf(speedLabel, sizeLabel)
                                    .filter { it.isNotBlank() }
                                    .joinToString(" • ")
                                dao.updateProgressAndSize(
                                    id = episodeKey,
                                    status = DownloadStatus.DOWNLOADING.name,
                                    progress = pct,
                                    fileSize = combinedMeta
                                )
                                val notifLabel = when {
                                    pct > 0 && speedLabel.isNotBlank() -> "Téléchargement $pct% • $speedLabel"
                                    pct > 0 -> "Téléchargement $pct%"
                                    combinedMeta.isNotBlank() -> "Téléchargement… $combinedMeta"
                                    else -> "Connexion au flux (0%)…"
                                }
                                safeSetForeground(entity.title, notifLabel)
                            }
                        }

                        CineFlowDownloadService.clearHeadersForDownload(episodeKey)
                        StreamFreshnessStore.clear(applicationContext, episodeKey)
                        dao.updateDownloadState(
                            id = episodeKey,
                            status = DownloadStatus.COMPLETED.name,
                            progress = 100,
                            streamUrl = cleanStreamUrl,
                            localPath = result.outputFile.absolutePath,
                            referer = extracted.referer,
                            userAgent = extracted.userAgent,
                            origin = extracted.origin,
                            cookie = extracted.cookie,
                            language = actualLanguageLabel,
                            serverName = actualServerName
                        )
                        dao.updateProgressAndSize(
                            id = episodeKey,
                            status = DownloadStatus.COMPLETED.name,
                            progress = 100,
                            fileSize = CineFlowDownloadService.formatFileSize(result.totalBytes)
                        )
                        runCatching {
                            val workId = episodeKey.substringBefore("::S").ifBlank { entity.filmId.ifBlank { entity.title } }
                            AnalyticsRepository.trackEpisodeDownloaded(
                                applicationContext,
                                workId,
                                entity.title,
                                episodeKey,
                                entity.posterUrl
                            )
                        }
                        DownloadQueueManager.schedulePendingWork(applicationContext)
                        return Result.success()
                    } catch (ce: CancellationException) {
                        if (ce.message?.contains("Wi-Fi") == true) {
                            dao.updateError(
                                id = episodeKey,
                                status = DownloadStatus.QUEUED.name,
                                progress = lastDirectPct,
                                errorMessage = "En attente du Wi-Fi"
                            )
                            safeSetForeground(entity.title, "En attente de connexion Wi-Fi…")
                            DownloadQueueManager.schedulePendingWork(applicationContext, forceReplace = true)
                            return Result.success()
                        }
                        val dbRow = runCatching { dao.getDownloadById(episodeKey) }.getOrNull()
                        if (dbRow?.status == DownloadStatus.PAUSED.name || dbRow?.status == DownloadStatus.QUEUED.name) {
                            return Result.success()
                        }
                        throw ce
                    } catch (err: Throwable) {
                        lastDirectError = err
                        val isAuthOrExpired = err is HttpStatusException && err.code in listOf(401, 403, 404, 410)
                        val isHttpOrRecoverableError = err is HttpStatusException || err is IOException
                        if (isHttpOrRecoverableError) {
                            StreamFreshnessStore.invalidateCachedStream(applicationContext, episodeKey, strictLang?.label)
                        }
                        val hasRemainingLecteurs = allLecteurs.any {
                            !failedLecteurIds.contains(it.id) && it.id != extracted.usedLecteur.id
                        }
                        if (streamAttempt < maxStreamAttempts && ((isAuthOrExpired && !sameServerRefreshedOnce) || hasRemainingLecteurs)) {
                            if (isAuthOrExpired && !sameServerRefreshedOnce) {
                                sameServerRefreshedOnce = true
                            } else {
                                failedLecteurIds.add(extracted.usedLecteur.id)
                            }
                            delay(400L)
                            directFailover = true
                        }
                    }

                    if (directFailover) {
                        continue
                    }

                    CineFlowDownloadService.clearHeadersForDownload(episodeKey)
                    dao.updateError(
                        id = episodeKey,
                        status = DownloadStatus.ERROR.name,
                        progress = lastDirectPct,
                        errorMessage = lastDirectError?.localizedMessage ?: "Échec du téléchargement direct"
                    )
                    DownloadQueueManager.schedulePendingWork(applicationContext)
                    return Result.failure()
                }

                if (DirectDownloader.isHlsStream(cleanStreamUrl)) {
                    dao.updateDownloadState(
                        id = episodeKey,
                        status = DownloadStatus.DOWNLOADING.name,
                        progress = preservedProgress,
                        streamUrl = cleanStreamUrl,
                        localPath = DirectDownloader.getTargetFile(applicationContext, episodeKey).absolutePath,
                        referer = extracted.referer,
                        userAgent = extracted.userAgent,
                        origin = extracted.origin,
                        cookie = extracted.cookie,
                        language = actualLanguageLabel,
                        serverName = actualServerName
                    )

                    safeSetForeground(entity.title, "Analyse de la playlist HLS…")

                    var hlsFailover = false
                    var lastHlsError: Throwable? = null
                    var lastHlsReportAt = 0L
                    var lastHlsPct = preservedProgress

                    try {
                        val isSuperSpeed = DownloadPreferences.isSuperSpeed(applicationContext)
                        val result = HlsDownloader.download(
                            context = applicationContext,
                            episodeKey = episodeKey,
                            m3u8Url = cleanStreamUrl,
                            headers = VideoHttpHeaders(
                                referer = extracted.referer,
                                userAgent = extracted.userAgent,
                                origin = extracted.origin,
                                cookie = extracted.cookie
                            ),
                            targetQuality = targetQuality,
                            isSuperSpeed = isSuperSpeed,
                            lecteurId = extracted.usedLecteur.id,
                            onPhaseMerging = {
                                DownloadQueueManager.schedulePendingWork(applicationContext)
                            }
                        ) { pct, bytes, totalBytes, speedBps ->
                            if (DownloadPreferences.isWifiOnly(applicationContext) && !DownloadPreferences.isWifiConnected(applicationContext)) {
                                throw CancellationException("En attente du Wi-Fi (Mode Wi-Fi uniquement actif)")
                            }
                            val dbRow = dao.getDownloadById(episodeKey)
                            if (dbRow == null || dbRow.status == DownloadStatus.PAUSED.name) {
                                throw CancellationException("Paused")
                            }
                            val now = System.currentTimeMillis()
                            if (pct != lastHlsPct || now - lastHlsReportAt >= 500L) {
                                lastHlsPct = pct
                                lastHlsReportAt = now
                                val speedLabel = if (speedBps > 0L) formatTransferSpeed(speedBps, 1_000L) else ""
                                val sizeLabel = CineFlowDownloadService.formatFileSize(
                                    if (totalBytes > 0L) totalBytes else bytes
                                )
                                val combinedMeta = listOf(speedLabel, sizeLabel)
                                    .filter { it.isNotBlank() }
                                    .joinToString(" • ")
                                dao.updateProgressAndSize(
                                    id = episodeKey,
                                    status = DownloadStatus.DOWNLOADING.name,
                                    progress = pct,
                                    fileSize = combinedMeta
                                )
                                val notifLabel = when {
                                    pct >= 99 -> "Fusion finale HLS…"
                                    pct > 0 && speedLabel.isNotBlank() -> "Téléchargement $pct% • $speedLabel"
                                    pct > 0 -> "Téléchargement $pct%"
                                    combinedMeta.isNotBlank() -> "Téléchargement… $combinedMeta"
                                    else -> "Connexion au flux HLS…"
                                }
                                safeSetForeground(entity.title, notifLabel)
                            }
                        }

                        CineFlowDownloadService.clearHeadersForDownload(episodeKey)
                        StreamFreshnessStore.clear(applicationContext, episodeKey)
                        dao.updateDownloadState(
                            id = episodeKey,
                            status = DownloadStatus.COMPLETED.name,
                            progress = 100,
                            streamUrl = cleanStreamUrl,
                            localPath = result.outputFile.absolutePath,
                            referer = extracted.referer,
                            userAgent = extracted.userAgent,
                            origin = extracted.origin,
                            cookie = extracted.cookie,
                            language = actualLanguageLabel,
                            serverName = actualServerName
                        )
                        dao.updateProgressAndSize(
                            id = episodeKey,
                            status = DownloadStatus.COMPLETED.name,
                            progress = 100,
                            fileSize = CineFlowDownloadService.formatFileSize(result.totalBytes)
                        )
                        runCatching {
                            val workId = episodeKey.substringBefore("::S").ifBlank { entity.filmId.ifBlank { entity.title } }
                            AnalyticsRepository.trackEpisodeDownloaded(
                                applicationContext,
                                workId,
                                entity.title,
                                episodeKey,
                                entity.posterUrl
                            )
                        }
                        DownloadQueueManager.schedulePendingWork(applicationContext)
                        return Result.success()
                    } catch (ce: CancellationException) {
                        if (ce.message?.contains("Wi-Fi") == true) {
                            dao.updateError(
                                id = episodeKey,
                                status = DownloadStatus.QUEUED.name,
                                progress = lastHlsPct,
                                errorMessage = "En attente du Wi-Fi"
                            )
                            safeSetForeground(entity.title, "En attente de connexion Wi-Fi…")
                            DownloadQueueManager.schedulePendingWork(applicationContext, forceReplace = true)
                            return Result.success()
                        }
                        val dbRow = runCatching { dao.getDownloadById(episodeKey) }.getOrNull()
                        if (dbRow?.status == DownloadStatus.PAUSED.name || dbRow?.status == DownloadStatus.QUEUED.name) {
                            return Result.success()
                        }
                        throw ce
                    } catch (err: Throwable) {
                        lastHlsError = err
                        val isAuthOrExpired = err is HttpStatusException && err.code in listOf(401, 403, 404, 410)
                        val isHttpOrRecoverableError = err is HttpStatusException || err is IOException
                        if (isHttpOrRecoverableError) {
                            StreamFreshnessStore.invalidateCachedStream(applicationContext, episodeKey, strictLang?.label)
                        }
                        val hasRemainingLecteurs = allLecteurs.any {
                            !failedLecteurIds.contains(it.id) && it.id != extracted.usedLecteur.id
                        }
                        if (streamAttempt < maxStreamAttempts && ((isAuthOrExpired && !sameServerRefreshedOnce) || hasRemainingLecteurs)) {
                            if (isAuthOrExpired && !sameServerRefreshedOnce) {
                                sameServerRefreshedOnce = true
                            } else {
                                failedLecteurIds.add(extracted.usedLecteur.id)
                            }
                            delay(400L)
                            hlsFailover = true
                        }
                    }

                    if (hlsFailover) {
                        continue
                    }

                    CineFlowDownloadService.clearHeadersForDownload(episodeKey)
                    dao.updateError(
                        id = episodeKey,
                        status = DownloadStatus.ERROR.name,
                        progress = lastHlsPct,
                        errorMessage = lastHlsError?.localizedMessage ?: "Échec du téléchargement HLS"
                    )
                    DownloadQueueManager.schedulePendingWork(applicationContext)
                    return Result.failure()
                }

                // Flux DASH (.mpd) : conservé via Media3 DownloadManager
                val manager = CineFlowDownloadService.getDownloadManager(applicationContext)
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

                dao.updateDownloadState(
                    id = episodeKey,
                    status = DownloadStatus.DOWNLOADING.name,
                    progress = preservedProgress,
                    streamUrl = cleanStreamUrl,
                    localPath = cleanStreamUrl,
                    referer = extracted.referer,
                    userAgent = extracted.userAgent,
                    origin = extracted.origin,
                    cookie = extracted.cookie,
                    language = actualLanguageLabel,
                    serverName = actualServerName
                )

                safeSetForeground(entity.title, "Connexion au flux (0%)…")

                withContext(Dispatchers.Main) {
                    manager.addDownload(downloadRequest)
                    manager.resumeDownloads()
                }

                runCatching<Unit> {
                    DownloadService.sendResumeDownloads(
                        applicationContext,
                        CineFlowDownloadService::class.java,
                        false
                    )
                }

                val startedAt = System.currentTimeMillis()
                var lastBytes = 0L
                var lastBytesAt = startedAt
                var lastSpeedAt = startedAt
                var lastSpeedBytes = 0L
                var currentSpeedLabel = ""
                var lastReportedPct = preservedProgress
                var lastReportedBytes = 0L
                var shouldFailover = false

                while (!isStopped) {
                    delay(800L)

                    val dbRow = dao.getDownloadById(episodeKey) ?: return Result.success()
                    if (dbRow.status == DownloadStatus.PAUSED.name) {
                        return Result.success()
                    }
                    if (dbRow.status == DownloadStatus.COMPLETED.name) {
                        CineFlowDownloadService.clearHeadersForDownload(episodeKey)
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
                            CineFlowDownloadService.clearHeadersForDownload(episodeKey)
                            StreamFreshnessStore.clear(applicationContext, episodeKey)
                            dao.updateProgressAndSize(
                                id = episodeKey,
                                status = DownloadStatus.COMPLETED.name,
                                progress = 100,
                                fileSize = CineFlowDownloadService.formatFileSize(snap.bytesDownloaded)
                            )
                            runCatching {
                                val workId = episodeKey.substringBefore("::S").ifBlank { entity.filmId.ifBlank { entity.title } }
                                AnalyticsRepository.trackEpisodeDownloaded(
                                    applicationContext,
                                    workId,
                                    entity.title,
                                    episodeKey,
                                    entity.posterUrl
                                )
                            }
                            DownloadQueueManager.schedulePendingWork(applicationContext)
                            return Result.success()
                        }
                        Download.STATE_FAILED -> {
                            StreamFreshnessStore.invalidateCachedStream(applicationContext, episodeKey, strictLang?.label)
                            val hasRemainingLecteurs = allLecteurs.any {
                                !failedLecteurIds.contains(it.id) && it.id != extracted.usedLecteur.id
                            }
                            val canRefreshOrFailover = streamAttempt < maxStreamAttempts &&
                                ((snap.bytesDownloaded > 0L && !sameServerRefreshedOnce) || hasRemainingLecteurs)
                            if (canRefreshOrFailover) {
                                if (snap.bytesDownloaded > 0L && !sameServerRefreshedOnce) {
                                    // Rafraîchir d'abord le même serveur gagnant (nouveau token)
                                    sameServerRefreshedOnce = true
                                } else {
                                    failedLecteurIds.add(extracted.usedLecteur.id)
                                }
                                runCatching<Unit> {
                                    withContext(Dispatchers.Main) { manager.removeDownload(episodeKey) }
                                }
                                delay(400L)
                                shouldFailover = true
                                break
                            }

                            CineFlowDownloadService.clearHeadersForDownload(episodeKey)
                            dao.updateError(
                                id = episodeKey,
                                status = DownloadStatus.ERROR.name,
                                progress = lastReportedPct,
                                errorMessage = "Lien expiré ou transfert interrompu (code ${snap.failureReason})"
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
                            val now = System.currentTimeMillis()
                            if (bytes > lastBytes) {
                                lastBytes = bytes
                                lastBytesAt = now
                            }

                            val speedElapsed = now - lastSpeedAt
                            if (bytes > lastSpeedBytes && speedElapsed >= 1_200L) {
                                currentSpeedLabel = formatTransferSpeed(bytes - lastSpeedBytes, speedElapsed)
                                lastSpeedAt = now
                                lastSpeedBytes = bytes
                            }

                            if (bytes == 0L && now - startedAt > 18_000L) {
                                runCatching<Unit> {
                                    withContext(Dispatchers.Main) {
                                        manager.removeDownload(episodeKey)
                                    }
                                }
                                val canRetryAnotherServer = streamAttempt < maxStreamAttempts &&
                                    allLecteurs.any { !failedLecteurIds.contains(it.id) && it.id != extracted.usedLecteur.id }

                                if (canRetryAnotherServer) {
                                    failedLecteurIds.add(extracted.usedLecteur.id)
                                    shouldFailover = true
                                    break
                                }

                                CineFlowDownloadService.clearHeadersForDownload(episodeKey)
                                dao.updateError(
                                    id = episodeKey,
                                    status = DownloadStatus.ERROR.name,
                                    progress = 0,
                                    errorMessage = "Le serveur vidéo ne répond pas (0 octet reçu)"
                                )
                                DownloadQueueManager.schedulePendingWork(applicationContext)
                                return Result.failure()
                            }

                            if (bytes > 0L && now - lastBytesAt > 75_000L) {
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

                            if (pct != lastReportedPct || (bytes > 0L && bytes - lastReportedBytes >= 524_288L)) {
                                lastReportedPct = pct
                                lastReportedBytes = bytes
                                val sizeLabel = CineFlowDownloadService.formatFileSize(
                                    if (snap.contentLength > 0L) snap.contentLength else bytes
                                )
                                val combinedMeta = listOf(currentSpeedLabel, sizeLabel)
                                    .filter { it.isNotBlank() }
                                    .joinToString(" • ")
                                dao.updateProgressAndSize(
                                    id = episodeKey,
                                    status = DownloadStatus.DOWNLOADING.name,
                                    progress = pct,
                                    fileSize = combinedMeta
                                )
                                val notifLabel = when {
                                    pct > 0 && currentSpeedLabel.isNotBlank() ->
                                        "Téléchargement $pct% • $currentSpeedLabel"
                                    pct > 0 ->
                                        "Téléchargement $pct%"
                                    combinedMeta.isNotBlank() ->
                                        "Téléchargement… $combinedMeta"
                                    else ->
                                        "Connexion au flux (0%)…"
                                }
                                safeSetForeground(entity.title, notifLabel)
                            }
                        }
                    }
                }

                if (!shouldFailover) {
                    return Result.success()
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
        } finally {
            DownloadPowerLocks.release()
        }
    }
}

/**
 * Worker de pré-détection en arrière-plan : détecte le flux vidéo et les qualités
 * des 2 prochains épisodes en file d'attente pendant que les 2 premiers téléchargent.
 */
@OptIn(UnstableApi::class)
class StreamPreDetectWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun doWork(): Result {
        val episodeKey = inputData.getString("EPISODE_KEY") ?: return Result.success()
        val dao = AppDatabase.getDatabase(applicationContext).downloadDao()
        val entity = dao.getDownloadById(episodeKey) ?: return Result.success()

        if (entity.status != DownloadStatus.QUEUED.name ||
            entity.preDetectStatus == "READY" ||
            !DownloadPreferences.isDownloadAllowed(applicationContext)
        ) {
            return Result.success()
        }

        dao.updatePreDetectStatus(episodeKey, "DETECTING")

        return try {
            val targetQuality = DownloadQuality.fromLabel(entity.targetQuality)
            val extractor = WebViewStreamExtractor(applicationContext)
            val strictLang = LangueCode.fromRaw(entity.language).toDownloadLanguageOrNull()
            val fallbackList = runCatching {
                json.decodeFromString<List<ResolvedLecteur>>(entity.fallbackLecteursJson)
            }.getOrDefault(emptyList())
            val scopedFallbackList = if (strictLang != null) {
                fallbackList.filter { it.langue.matchesDownloadLanguage(strictLang) }
            } else {
                fallbackList
            }

            val rawPrimaryLecteur = ResolvedLecteur(
                id = entity.id,
                filmId = entity.filmId,
                nomServeur = entity.serverName,
                urlIframe = entity.iframeUrl,
                langue = LangueCode.fromRaw(entity.language),
                statut = StatutLecteur.ACTIF,
                qualite = entity.targetQuality
            )
            val primaryLecteur = if (strictLang == null || rawPrimaryLecteur.langue.matchesDownloadLanguage(strictLang)) {
                rawPrimaryLecteur
            } else {
                scopedFallbackList.firstOrNull() ?: rawPrimaryLecteur
            }

            if (strictLang != null && scopedFallbackList.isEmpty() && !primaryLecteur.langue.matchesDownloadLanguage(strictLang)) {
                dao.updatePreDetectStatus(episodeKey, "FAILED")
                return Result.success()
            }

            val allLecteurs = if (scopedFallbackList.isNotEmpty()) scopedFallbackList else listOf(primaryLecteur)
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

            val qualityInfo = extractor.detectAvailableQualities(
                episode = pseudoEpisode,
                maxRobots = 12,
                languageFilter = strictLang
            )
            val bestFallback = qualityInfo.bestStream?.takeIf {
                strictLang == null || it.usedLecteur.langue.matchesDownloadLanguage(strictLang)
            }
            val extracted = bestFallback ?: extractor.extractWithFallback(
                episode = pseudoEpisode,
                primaryLecteur = primaryLecteur,
                targetQuality = targetQuality,
                timeoutPerServerMs = 8_500L,
                maxCandidates = 12,
                strictLanguage = strictLang
            )

            if (extracted != null && extracted.streamUrl.startsWith("http", ignoreCase = true)) {
                StreamFreshnessStore.recordExtraction(applicationContext, episodeKey, extracted.usedLecteur.id)
                val mergedQualities = (qualityInfo.qualities + extracted.detectedQualities)
                    .distinct()
                    .joinToString(",")
                val actualLanguageLabel = strictLang?.label
                    ?: extracted.usedLecteur.langue.toDownloadLanguageOrNull()?.label
                    ?: extracted.usedLecteur.langue.label
                dao.updatePreDetectionResult(
                    id = episodeKey,
                    preDetectStatus = "READY",
                    detectedQualities = mergedQualities,
                    streamUrl = extracted.streamUrl.trim(),
                    referer = extracted.referer,
                    userAgent = extracted.userAgent,
                    origin = extracted.origin,
                    cookie = extracted.cookie,
                    language = actualLanguageLabel,
                    serverName = extracted.usedLecteur.nomServeur
                )
            } else {
                dao.updatePreDetectStatus(episodeKey, "FAILED")
            }
            Result.success()
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            runCatching { dao.updatePreDetectStatus(episodeKey, "IDLE") }
            Result.success()
        }
    }
}

