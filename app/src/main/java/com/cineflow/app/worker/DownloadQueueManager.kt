package com.cineflow.app.worker

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadService
import androidx.work.*
import com.cineflow.app.data.local.AppDatabase
import com.cineflow.app.data.local.DownloadStatus
import com.cineflow.app.data.local.DownloadedEpisodeEntity
import com.cineflow.app.data.model.*
import com.cineflow.app.data.repository.SupabaseCatalogRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.TimeUnit

@OptIn(UnstableApi::class)
class DownloadQueueManager(private val context: Context) {

    private val workManager = WorkManager.getInstance(context)
    private val dao = AppDatabase.getDatabase(context).downloadDao()
    private val repository = SupabaseCatalogRepository()
    private val scope = CoroutineScope(Dispatchers.IO)

    fun enqueueEpisode(
        work: GroupedWork,
        episode: GroupedEpisode,
        lecteur: ResolvedLecteur,
        targetQuality: DownloadQuality = DownloadQuality.AUTO
    ) {
        scope.launch {
            val activeServersJson = Json.encodeToString(
                episode.lecteurs.filter { it.statut == StatutLecteur.ACTIF }
            )
            dao.insertDownload(
                DownloadedEpisodeEntity(
                    id = episode.key,
                    filmId = lecteur.filmId,
                    title = work.titreSerie,
                    episodeTitle = episode.episodeTitle,
                    seasonNumber = episode.saison,
                    episodeNumber = episode.episode,
                    language = lecteur.langue.label,
                    serverName = lecteur.nomServeur,
                    posterUrl = work.posterUrl,
                    iframeUrl = lecteur.urlIframe,
                    fallbackLecteursJson = activeServersJson,
                    targetQuality = targetQuality.label,
                    status = DownloadStatus.QUEUED.name
                )
            )
            scheduleNextIfSlotFree()
        }
    }

    fun enqueueSeasonBatch(
        work: GroupedWork,
        episodes: List<GroupedEpisode>,
        preferredLanguage: LangueCode? = null,
        targetQuality: DownloadQuality = DownloadQuality.AUTO
    ) {
        scope.launch {
            val missingIds = episodes
                .filter { !it.lecteursLoaded && it.lecteurs.isEmpty() }
                .flatMap { it.sourceFilmIds }
                .distinct()

            val hydratedEpisodes = if (missingIds.isNotEmpty()) {
                val fetchedRows = repository.fetchLecteursForFilmIds(missingIds)
                episodes.map { ep ->
                    val epIdSet = ep.sourceFilmIds.toSet()
                    val matching = fetchedRows.filter { epIdSet.contains(it.filmId.trim()) }
                    repository.mergeLecteursIntoEpisode(ep, matching)
                }
            } else {
                episodes
            }

            for (ep in hydratedEpisodes) {
                val active = ep.lecteurs.filter { it.statut == StatutLecteur.ACTIF }
                val langFiltered = if (preferredLanguage != null) {
                    active.filter { it.langue == preferredLanguage }.ifEmpty { active }
                } else {
                    active
                }
                val chosen = (if (targetQuality != DownloadQuality.AUTO) {
                    langFiltered.firstOrNull { it.qualite.contains(targetQuality.label, ignoreCase = true) }
                } else null) ?: langFiltered.firstOrNull() ?: continue

                val activeServersJson = Json.encodeToString(active)

                dao.insertDownload(
                    DownloadedEpisodeEntity(
                        id = ep.key,
                        filmId = chosen.filmId,
                        title = work.titreSerie,
                        episodeTitle = ep.episodeTitle,
                        seasonNumber = ep.saison,
                        episodeNumber = ep.episode,
                        language = chosen.langue.label,
                        serverName = chosen.nomServeur,
                        posterUrl = work.posterUrl,
                        iframeUrl = chosen.urlIframe,
                        fallbackLecteursJson = activeServersJson,
                        targetQuality = targetQuality.label,
                        status = DownloadStatus.QUEUED.name
                    )
                )
            }
            scheduleNextIfSlotFree()
        }
    }

    fun pauseDownload(episodeKey: String) {
        scope.launch {
            workManager.cancelUniqueWork("dl_$episodeKey")
            dao.updateStatusKeepProgress(episodeKey, DownloadStatus.PAUSED.name)
            runCatching {
                DownloadService.sendSetStopReason(
                    context, CineFlowDownloadService::class.java, episodeKey, 1, false
                )
            }
        }
    }

    fun resumeDownload(episodeKey: String) {
        scope.launch {
            val existing = CineFlowDownloadService.getExistingDownload(context, episodeKey)
            if (existing != null && existing.state == Download.STATE_COMPLETED) {
                dao.updateProgressAndSize(
                    id = episodeKey,
                    status = DownloadStatus.COMPLETED.name,
                    progress = 100,
                    fileSize = CineFlowDownloadService.formatFileSize(existing.bytesDownloaded)
                )
                return@launch
            }
            // Conserver la progression actuelle au lieu de tout remettre à 0 %
            dao.updateStatusKeepProgress(episodeKey, DownloadStatus.QUEUED.name)
            scheduleNextIfSlotFree(forceReplace = true)
        }
    }

    fun deleteDownload(episodeKey: String) {
        scope.launch {
            workManager.cancelUniqueWork("dl_$episodeKey")
            runCatching {
                DownloadService.sendRemoveDownload(
                    context, CineFlowDownloadService::class.java, episodeKey, false
                )
            }
            dao.deleteDownload(episodeKey)
            scheduleNextIfSlotFree()
        }
    }

    internal suspend fun scheduleNextIfSlotFree(forceReplace: Boolean = false) {
        val pending = dao.getPendingDownloads()
        val activeCount = pending.count { it.status == DownloadStatus.DOWNLOADING.name }
        val slotsAvailable = (2 - activeCount).coerceAtLeast(0)

        pending
            .filter { it.status == DownloadStatus.QUEUED.name }
            .take(slotsAvailable)
            .forEach { entity ->
                val request = OneTimeWorkRequestBuilder<DownloadWorker>()
                    .setInputData(workDataOf("EPISODE_KEY" to entity.id))
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiredNetworkType(NetworkType.CONNECTED)
                            .build()
                    )
                    .build()

                workManager.enqueueUniqueWork(
                    "dl_${entity.id}",
                    if (forceReplace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                    request
                )
            }
    }
}
