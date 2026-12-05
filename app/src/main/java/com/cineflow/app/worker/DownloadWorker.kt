package com.cineflow.app.worker

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.cineflow.app.data.local.AppDatabase
import com.cineflow.app.data.local.DownloadStatus
import com.cineflow.app.data.model.GroupedEpisode
import com.cineflow.app.data.model.LangueCode
import com.cineflow.app.data.model.ResolvedLecteur
import com.cineflow.app.data.model.StatutLecteur
import com.cineflow.app.extractor.WebViewStreamExtractor
import kotlinx.serialization.json.Json

@OptIn(UnstableApi::class)
class DownloadWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun doWork(): Result {
        val episodeKey = inputData.getString("EPISODE_KEY") ?: return Result.failure()
        val dao = AppDatabase.getDatabase(applicationContext).downloadDao()
        val entity = dao.getDownloadById(episodeKey) ?: return Result.failure()

        if (entity.status == DownloadStatus.PAUSED.name) {
            return Result.success()
        }

        CineFlowDownloadService.ensureNotificationChannel(applicationContext)
        dao.updateProgress(episodeKey, DownloadStatus.DOWNLOADING.name, 2)

        return try {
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
                qualite = "HD"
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

            val extracted = extractor.extractWithFallback(
                episode = pseudoEpisode,
                primaryLecteur = primaryLecteur,
                timeoutPerServerMs = 8_000L,
                maxCandidates = 4
            ) ?: run {
                dao.updateError(
                    id = episodeKey,
                    status = DownloadStatus.ERROR.name,
                    progress = 0,
                    errorMessage = "Flux protégé (lecture en ligne uniquement)"
                )
                return Result.failure()
            }

            CineFlowDownloadService.registerHeadersForUrl(
                url = extracted.streamUrl,
                referer = extracted.referer,
                userAgent = extracted.userAgent,
                origin = extracted.origin,
                cookie = extracted.cookie
            )

            val requestBuilder = DownloadRequest.Builder(episodeKey, Uri.parse(extracted.streamUrl))
                .setData(episodeKey.toByteArray())

            when {
                extracted.streamUrl.contains(".m3u8", ignoreCase = true) ->
                    requestBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
                extracted.streamUrl.contains(".mpd", ignoreCase = true) ->
                    requestBuilder.setMimeType(MimeTypes.APPLICATION_MPD)
            }

            dao.updateDownloadState(
                id = episodeKey,
                status = DownloadStatus.DOWNLOADING.name,
                progress = 5,
                streamUrl = extracted.streamUrl,
                localPath = extracted.streamUrl,
                referer = extracted.referer,
                userAgent = extracted.userAgent,
                origin = extracted.origin,
                cookie = extracted.cookie
            )

            val downloadRequest = requestBuilder.build()
            try {
                DownloadService.sendAddDownload(
                    applicationContext,
                    CineFlowDownloadService::class.java,
                    downloadRequest,
                    true
                )
            } catch (_: Exception) {
                DownloadService.sendAddDownload(
                    applicationContext,
                    CineFlowDownloadService::class.java,
                    downloadRequest,
                    false
                )
            }
            Result.success()
        } catch (e: Exception) {
            dao.updateError(
                id = episodeKey,
                status = DownloadStatus.ERROR.name,
                progress = entity.progress,
                errorMessage = e.localizedMessage ?: "Erreur lors du téléchargement"
            )
            Result.failure()
        }
    }
}
