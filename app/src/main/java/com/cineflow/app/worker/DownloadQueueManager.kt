package com.cineflow.app.worker

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadService
import androidx.work.*
import com.cineflow.app.data.local.AppDatabase
import com.cineflow.app.data.local.DownloadPreferences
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

    private fun clearEpisodeArtifacts(episodeKey: String) {
        runCatching { Http.cancelEpisodeCalls(episodeKey) }
        runCatching { workManager.cancelUniqueWork("dl_$episodeKey") }
        runCatching { workManager.cancelUniqueWork("predetect_$episodeKey") }
        CineFlowDownloadService.clearHeadersForDownload(episodeKey)
        StreamFreshnessStore.clear(context, episodeKey)
        HlsDownloader.deleteFiles(context, episodeKey)
        DirectDownloader.deleteFiles(context, episodeKey)
        OfflineVideoThumbnails.deleteThumbnail(context, episodeKey)
        runCatching {
            DownloadService.sendRemoveDownload(
                context, CineFlowDownloadService::class.java, episodeKey, false
            )
        }
    }

    fun enqueueEpisode(
        work: GroupedWork,
        episode: GroupedEpisode,
        lecteur: ResolvedLecteur,
        targetQuality: DownloadQuality = DownloadQuality.AUTO,
        preferredLanguage: LangueCode? = null
    ) {
        scope.launch {
            runCatching {
                val targetLang = preferredLanguage?.toDownloadLanguageOrNull()
                    ?: lecteur.langue.toDownloadLanguageOrNull()
                    ?: lecteur.langue

                val matchingAll = episode.lecteurs.filter { it.langue.matchesDownloadLanguage(targetLang) }
                val activeMatching = matchingAll.filter { it.statut == StatutLecteur.ACTIF }
                val scopedServers = (if (activeMatching.isNotEmpty()) activeMatching else matchingAll)
                    .sortedBy { if (it.langue == targetLang) 0 else 1 }

                val chosenLecteur = if (lecteur.langue.matchesDownloadLanguage(targetLang)) {
                    lecteur
                } else {
                    scopedServers.firstOrNull() ?: return@runCatching
                }

                val finalServers = if (scopedServers.any { it.id == chosenLecteur.id }) {
                    scopedServers
                } else {
                    listOf(chosenLecteur) + scopedServers
                }

                val existing = dao.getDownloadById(episode.key)
                val existingLang = existing?.let {
                    LangueCode.fromRaw(it.language).toDownloadLanguageOrNull() ?: LangueCode.fromRaw(it.language)
                }
                val isLanguageSwitch = existing != null && existingLang != targetLang
                val isQualitySwitch = existing != null &&
                    existing.status != DownloadStatus.COMPLETED.name &&
                    existing.targetQuality != targetQuality.label
                if (isLanguageSwitch || isQualitySwitch) {
                    clearEpisodeArtifacts(episode.key)
                }

                val activeServersJson = runCatching {
                    Json.encodeToString(finalServers)
                }.getOrDefault("[]")

                val cachedStream = if (!isQualitySwitch) {
                    StreamFreshnessStore.getFreshCachedStream(context, episode.key, targetLang.label)
                } else null

                val waitingWifiMsg = if (DownloadPreferences.isWifiOnly(context) && !DownloadPreferences.isWifiConnected(context)) {
                    "En attente du Wi-Fi"
                } else ""

                dao.insertDownload(
                    DownloadedEpisodeEntity(
                        id = episode.key,
                        filmId = chosenLecteur.filmId,
                        title = work.titreSerie,
                        episodeTitle = episode.episodeTitle,
                        seasonNumber = episode.saison,
                        episodeNumber = episode.episode,
                        language = targetLang.label,
                        serverName = chosenLecteur.nomServeur,
                        posterUrl = "",
                        iframeUrl = chosenLecteur.urlIframe,
                        fallbackLecteursJson = activeServersJson,
                        targetQuality = targetQuality.label,
                        streamUrl = cachedStream?.streamUrl.orEmpty(),
                        referer = cachedStream?.referer.orEmpty(),
                        userAgent = cachedStream?.userAgent.orEmpty(),
                        origin = cachedStream?.origin.orEmpty(),
                        cookie = cachedStream?.cookie.orEmpty(),
                        progress = 0,
                        status = DownloadStatus.QUEUED.name,
                        errorMessage = waitingWifiMsg,
                        preDetectStatus = if (cachedStream != null) "READY" else "IDLE",
                        detectedQualities = cachedStream?.detectedQualities?.joinToString(",").orEmpty()
                    )
                )
                scheduleNextIfSlotFree(forceReplace = isLanguageSwitch || isQualitySwitch)
            }
        }
    }

    fun enqueueSeasonBatch(
        work: GroupedWork,
        episodes: List<GroupedEpisode>,
        preferredLanguage: LangueCode = LangueCode.VF,
        targetQuality: DownloadQuality = DownloadQuality.AUTO
    ) {
        scope.launch {
            runCatching {
                val targetLang = preferredLanguage.toDownloadLanguageOrNull() ?: preferredLanguage

                val missingIds = episodes
                    .filter { !it.lecteursLoaded && it.lecteurs.isEmpty() }
                    .flatMap { it.sourceFilmIds }
                    .distinct()

                val hydratedEpisodes = if (missingIds.isNotEmpty()) {
                    val fetchedRows = runCatching { repository.fetchLecteursForFilmIds(missingIds) }
                        .getOrDefault(emptyList())
                    episodes.map { ep ->
                        val epIdSet = ep.sourceFilmIds.toSet()
                        val matching = fetchedRows.filter { epIdSet.contains(it.filmId.trim()) }
                        repository.mergeLecteursIntoEpisode(ep, matching)
                    }
                } else {
                    episodes
                }

                var hasReplacedExisting = false
                val entitiesToInsert = hydratedEpisodes.mapNotNull { ep ->
                    val matchingAll = ep.lecteurs.filter { it.langue.matchesDownloadLanguage(targetLang) }
                    val activeMatching = matchingAll.filter { it.statut == StatutLecteur.ACTIF }
                    val langFiltered = (if (activeMatching.isNotEmpty()) activeMatching else matchingAll)
                        .sortedBy { if (it.langue == targetLang) 0 else 1 }

                    if (langFiltered.isEmpty()) return@mapNotNull null

                    val existing = dao.getDownloadById(ep.key)
                    if (existing != null) {
                        val existingLang = LangueCode.fromRaw(existing.language).toDownloadLanguageOrNull()
                            ?: LangueCode.fromRaw(existing.language)
                        if (existingLang == targetLang && existing.status == DownloadStatus.COMPLETED.name) {
                            return@mapNotNull null
                        }
                        if (existingLang != targetLang || existing.targetQuality != targetQuality.label) {
                            clearEpisodeArtifacts(ep.key)
                            hasReplacedExisting = true
                        }
                    }

                    val cachedStream = StreamFreshnessStore.getFreshCachedStream(context, ep.key, targetLang.label)
                    val chosen = cachedStream?.let { cs ->
                        langFiltered.firstOrNull { it.id == cs.lecteurId }
                    } ?: (if (targetQuality != DownloadQuality.AUTO) {
                        langFiltered.firstOrNull { it.qualite.contains(targetQuality.label, ignoreCase = true) }
                    } else null) ?: langFiltered.first()

                    val scopedServersJson = runCatching { Json.encodeToString(langFiltered) }.getOrDefault("[]")

                    val waitingWifiMsg = if (DownloadPreferences.isWifiOnly(context) && !DownloadPreferences.isWifiConnected(context)) {
                        "En attente du Wi-Fi"
                    } else ""

                    DownloadedEpisodeEntity(
                        id = ep.key,
                        filmId = chosen.filmId,
                        title = work.titreSerie,
                        episodeTitle = ep.episodeTitle,
                        seasonNumber = ep.saison,
                        episodeNumber = ep.episode,
                        language = targetLang.label,
                        serverName = chosen.nomServeur,
                        posterUrl = "",
                        iframeUrl = chosen.urlIframe,
                        fallbackLecteursJson = scopedServersJson,
                        targetQuality = targetQuality.label,
                        streamUrl = cachedStream?.streamUrl.orEmpty(),
                        referer = cachedStream?.referer.orEmpty(),
                        userAgent = cachedStream?.userAgent.orEmpty(),
                        origin = cachedStream?.origin.orEmpty(),
                        cookie = cachedStream?.cookie.orEmpty(),
                        progress = 0,
                        status = DownloadStatus.QUEUED.name,
                        errorMessage = waitingWifiMsg,
                        preDetectStatus = if (cachedStream != null) "READY" else "IDLE",
                        detectedQualities = cachedStream?.detectedQualities?.joinToString(",").orEmpty()
                    )
                }

                if (entitiesToInsert.isNotEmpty()) {
                    entitiesToInsert.chunked(100).forEach { batch ->
                        dao.insertDownloads(batch)
                    }
                }
                scheduleNextIfSlotFree(forceReplace = hasReplacedExisting)
            }
        }
    }

    fun pauseDownload(episodeKey: String) {
        scope.launch {
            runCatching { Http.cancelEpisodeCalls(episodeKey) }
            runCatching { workManager.cancelUniqueWork("dl_$episodeKey") }
            runCatching { workManager.cancelUniqueWork("predetect_$episodeKey") }
            runCatching { dao.updateStatusKeepProgress(episodeKey, DownloadStatus.PAUSED.name) }
            runCatching {
                DownloadService.sendSetStopReason(
                    context, CineFlowDownloadService::class.java, episodeKey, 1, false
                )
            }
        }
    }

    fun resumeDownload(episodeKey: String) {
        scope.launch {
            runCatching {
                val directFile = DirectDownloader.getCompletedFileIfExists(context, episodeKey)
                if (directFile != null) {
                    val row = dao.getDownloadById(episodeKey)
                    if (row != null) {
                        dao.updateDownloadState(
                            id = episodeKey,
                            status = DownloadStatus.COMPLETED.name,
                            progress = 100,
                            streamUrl = row.streamUrl,
                            localPath = directFile.absolutePath,
                            referer = row.referer,
                            userAgent = row.userAgent,
                            origin = row.origin,
                            cookie = row.cookie
                        )
                    }
                    dao.updateProgressAndSize(
                        id = episodeKey,
                        status = DownloadStatus.COMPLETED.name,
                        progress = 100,
                        fileSize = CineFlowDownloadService.formatFileSize(directFile.length())
                    )
                    return@launch
                }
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
                dao.updateStatusKeepProgress(episodeKey, DownloadStatus.QUEUED.name)
                scheduleNextIfSlotFree(forceReplace = true)
            }
        }
    }

    fun resumeAllFailedOrPaused(onlyIds: Set<String>? = null) {
        scope.launch {
            runCatching {
                val all = dao.getAllDownloadsSync()
                val recoverable = all.filter { entity ->
                    (onlyIds == null || onlyIds.contains(entity.id)) &&
                        (entity.status == DownloadStatus.ERROR.name || entity.status == DownloadStatus.PAUSED.name)
                }
                recoverable.forEach { entity ->
                    StreamFreshnessStore.clear(context, entity.id)
                    dao.updateStatusKeepProgress(entity.id, DownloadStatus.QUEUED.name)
                }
                if (recoverable.isNotEmpty()) {
                    scheduleNextIfSlotFree(forceReplace = true)
                }
            }
        }
    }

    fun deleteDownload(episodeKey: String) {
        scope.launch {
            clearEpisodeArtifacts(episodeKey)
            runCatching { dao.deleteDownload(episodeKey) }
            runCatching { scheduleNextIfSlotFree() }
        }
    }

    fun onWifiOnlyModeChanged(enabled: Boolean) {
        DownloadPreferences.setWifiOnly(context, enabled)
        scope.launch {
            runCatching {
                val all = dao.getAllDownloadsSync()
                val isWifi = DownloadPreferences.isWifiConnected(context)
                if (enabled && !isWifi) {
                    all.forEach { item ->
                        if (item.status == DownloadStatus.DOWNLOADING.name || item.status == DownloadStatus.DETECTING.name) {
                            runCatching { Http.cancelEpisodeCalls(item.id) }
                            runCatching { workManager.cancelUniqueWork("dl_${item.id}") }
                            runCatching { workManager.cancelUniqueWork("predetect_${item.id}") }
                            runCatching {
                                DownloadService.sendSetStopReason(
                                    context, CineFlowDownloadService::class.java, item.id, 1, false
                                )
                            }
                            dao.updateError(
                                id = item.id,
                                status = DownloadStatus.QUEUED.name,
                                progress = item.progress.coerceIn(0, 99),
                                errorMessage = "En attente du Wi-Fi"
                            )
                        } else if (item.status == DownloadStatus.QUEUED.name) {
                            runCatching { workManager.cancelUniqueWork("dl_${item.id}") }
                            runCatching { workManager.cancelUniqueWork("predetect_${item.id}") }
                            dao.updateError(
                                id = item.id,
                                status = DownloadStatus.QUEUED.name,
                                progress = item.progress.coerceIn(0, 99),
                                errorMessage = "En attente du Wi-Fi"
                            )
                        }
                    }
                } else {
                    all.forEach { item ->
                        val isWaitingWifi = item.errorMessage.contains("Wi-Fi", ignoreCase = true)
                        if (item.status == DownloadStatus.QUEUED.name ||
                            (item.status == DownloadStatus.PAUSED.name && isWaitingWifi)
                        ) {
                            dao.updateStatusKeepProgress(item.id, DownloadStatus.QUEUED.name)
                        }
                    }
                }
                scheduleNextIfSlotFree(forceReplace = true)
            }
        }
    }

    internal suspend fun scheduleNextIfSlotFree(forceReplace: Boolean = false) {
        schedulePendingWork(context, forceReplace)
    }

    companion object {
        suspend fun schedulePendingWork(context: Context, forceReplace: Boolean = false) {
            runCatching {
                val appContext = context.applicationContext
                val dao = AppDatabase.getDatabase(appContext).downloadDao()
                val wm = WorkManager.getInstance(appContext)
                val pending = dao.getPendingDownloads()
                // Pendant la fusion locale HLS, le slot réseau est libre pour enchaîner le suivant
                val activeCount = pending.count {
                    (it.status == DownloadStatus.DOWNLOADING.name || it.status == DownloadStatus.DETECTING.name) &&
                        !HlsDownloader.isMerging(it.id)
                }
                val slotsAvailable = (2 - activeCount).coerceAtLeast(0)

                val queuedList = pending.filter { it.status == DownloadStatus.QUEUED.name }
                val promoted = queuedList.take(slotsAvailable)
                val promotedIds = promoted.map { it.id }.toSet()

                val isWifiOnly = com.cineflow.app.data.local.DownloadPreferences.isWifiOnly(appContext)
                val requiredNetworkType = if (isWifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED

                promoted.forEach { entity ->
                    val request = OneTimeWorkRequestBuilder<DownloadWorker>()
                        .setInputData(workDataOf("EPISODE_KEY" to entity.id))
                        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
                        .setConstraints(
                            Constraints.Builder()
                                .setRequiredNetworkType(requiredNetworkType)
                                .build()
                        )
                        .build()

                    runCatching {
                        wm.enqueueUniqueWork(
                            "dl_${entity.id}",
                            if (forceReplace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                            request
                        )
                    }
                }

                // Pré-détection simultanée des 2 prochains épisodes en liste d'attente
                queuedList
                    .filter { !promotedIds.contains(it.id) }
                    .take(2)
                    .filter { it.preDetectStatus == "IDLE" || it.preDetectStatus.isBlank() }
                    .forEach { queuedEntity ->
                        val preDetectReq = OneTimeWorkRequestBuilder<StreamPreDetectWorker>()
                            .setInputData(workDataOf("EPISODE_KEY" to queuedEntity.id))
                            .setConstraints(
                                Constraints.Builder()
                                    .setRequiredNetworkType(requiredNetworkType)
                                    .build()
                            )
                            .build()

                        runCatching {
                            wm.enqueueUniqueWork(
                                "predetect_${queuedEntity.id}",
                                ExistingWorkPolicy.KEEP,
                                preDetectReq
                            )
                        }
                    }
            }
        }
    }
}
