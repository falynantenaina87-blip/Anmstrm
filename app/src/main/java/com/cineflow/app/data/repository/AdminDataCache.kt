package com.cineflow.app.data.repository

import android.content.Context
import com.cineflow.app.data.FirebaseCommunityClient
import com.cineflow.app.data.local.AppDatabase
import com.cineflow.app.data.local.CachedWorkEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val ADMIN_EMAIL = "julianomail08@gmail.com"
private const val ADMIN_CACHE_TTL_MS = 15L * 60L * 1000L
private const val PURGE_TTL_MS = 24L * 60L * 60L * 1000L
private const val ADMIN_META_PREFS = "animstream_admin_cache_meta"
private const val KEY_CACHED_POSTER_COUNT = "cached_poster_count"
private const val KEY_LAST_PURGE_AT = "last_purge_at_ms"

data class AdminCachedState(
    val reports: List<AnimeReport> = emptyList(),
    val comments: List<AnimeComment> = emptyList(),
    val socialPosts: List<SocialPost> = emptyList(),
    val animeRequests: List<AnimeRequest> = emptyList(),
    val monetizationConfig: MonetizationConfig = MonetizationConfig(),
    val appUpdateConfig: AppUpdateConfig = AppUpdateConfig(),
    val aboutContactConfig: AboutContactConfig = AboutContactConfig(),
    val remoteControlConfig: RemoteControlConfig = RemoteControlConfig(),
    val broadcastConfig: BroadcastNotificationConfig = BroadcastNotificationConfig(),
    val analyticsServers: List<AnalyticsServerRecord> = emptyList(),
    val analyticsSnapshot: AdminAnalyticsSnapshot? = null,
    val catalogTotalCount: Int = 0,
    val roomPosterCount: Int = 0,
    val cachedPosterCount: Int = 0,
    val firestorePosterIds: Set<String> = emptySet(),
    val isLoadingData: Boolean = false,
    val isLoadingStats: Boolean = false,
    val isSyncingPosters: Boolean = false,
    val dataError: String? = null,
    val importError: String? = null,
    val lastLoadedAt: Long = 0L,
    val lastPosterSyncAt: Long = 0L,
    val lastPurgeAt: Long = 0L,
    val lastPurgedCount: Int = 0,
    val lastPurgeSeq: Int = 0
) {
    val hasAnyData: Boolean
        get() = lastLoadedAt > 0L || analyticsSnapshot != null || reports.isNotEmpty() || comments.isNotEmpty()
}

/**
 * Cache mémoire centralisé + préchargement parallèle en arrière-plan pour la console Admin.
 * Permet d'ouvrir la fenêtre Admin instantanément sans rien omettre, tout en respectant
 * les règles Firestore (ne précharge que si un compte Admin est déjà connecté).
 */
object AdminDataCache {
    private val cacheScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(AdminCachedState())
    val state: StateFlow<AdminCachedState> = _state.asStateFlow()

    @Volatile
    private var activeLoadJob: Job? = null

    fun isAdminEmail(email: String?): Boolean =
        email?.trim()?.equals(ADMIN_EMAIL, ignoreCase = true) == true

    fun isFresh(nowMs: Long = System.currentTimeMillis()): Boolean {
        val last = _state.value.lastLoadedAt
        return last > 0L && (nowMs - last) < ADMIN_CACHE_TTL_MS
    }

    /**
     * Hydrate uniquement les métadonnées locales (0 lecture Firestore au démarrage).
     * L'administration se charge à la demande lors de l'ouverture de l'écran Admin
     * afin d'économiser le quota quotidien Firestore.
     */
    fun preloadIfAdminSignedIn(context: Context) {
        hydrateLocalMeta(context.applicationContext)
    }

    private fun hydrateLocalMeta(appContext: Context) {
        val prefs = appContext.getSharedPreferences(ADMIN_META_PREFS, Context.MODE_PRIVATE)
        val savedPosterCount = prefs.getInt(KEY_CACHED_POSTER_COUNT, 0)
        val savedLastPurgeAt = prefs.getLong(KEY_LAST_PURGE_AT, 0L)
        _state.update { cur ->
            cur.copy(
                cachedPosterCount = if (cur.cachedPosterCount > 0) cur.cachedPosterCount else savedPosterCount,
                lastPurgeAt = if (cur.lastPurgeAt > 0L) cur.lastPurgeAt else savedLastPurgeAt
            )
        }
    }

    fun ensureLoaded(
        context: Context,
        forceRefresh: Boolean = false,
        forcePosterSync: Boolean = false,
        forcePurge: Boolean = false,
        errorMapper: (Throwable) -> String = { it.localizedMessage ?: "Une erreur est survenue." }
    ) {
        val appContext = context.applicationContext
        hydrateLocalMeta(appContext)
        if (activeLoadJob?.isActive == true) {
            return
        }
        if (!forceRefresh && !forcePosterSync && !forcePurge && isFresh()) {
            return
        }

        // Ne jamais relire les ~6 000 documents /anime_posters automatiquement :
        // uniquement sur clic manuel dans l'onglet Affiches (forcePosterSync = true).
        val shouldSyncPosters = forcePosterSync

        val shouldPurge = forcePurge ||
            _state.value.lastPurgeAt <= 0L ||
            (System.currentTimeMillis() - _state.value.lastPurgeAt) >= PURGE_TTL_MS

        activeLoadJob = cacheScope.launch {
            _state.update {
                it.copy(
                    isLoadingData = true,
                    isLoadingStats = true,
                    isSyncingPosters = shouldSyncPosters || it.isSyncingPosters,
                    dataError = null,
                    importError = if (shouldSyncPosters) null else it.importError
                )
            }

            try {
                coroutineScope {
                    // 1) Statistiques complètes (parallélisées en interne dans AnalyticsRepository)
                    val statsJob = launch {
                        runCatching { AnalyticsRepository.fetchAdminSnapshot(appContext) }
                            .onSuccess { snapshot ->
                                _state.update { it.copy(analyticsSnapshot = snapshot, isLoadingStats = false) }
                            }
                            .onFailure { err ->
                                _state.update {
                                    it.copy(
                                        isLoadingStats = false,
                                        dataError = it.dataError ?: errorMapper(err)
                                    )
                                }
                            }
                    }

                    // 2) Signalements & commentaires en parallèle
                    val communityJob = launch {
                        val reportsDef = async {
                            runCatching { CommunityRepository.fetchAllReportsForAdmin(appContext) }
                        }
                        val commentsDef = async {
                            runCatching { CommunityRepository.fetchRecentCommentsForAdmin(appContext) }
                        }
                        val rRes = reportsDef.await()
                        val cRes = commentsDef.await()
                        _state.update { cur ->
                            cur.copy(
                                reports = rRes.getOrElse { cur.reports },
                                comments = cRes.getOrElse { cur.comments },
                                dataError = cur.dataError
                                    ?: rRes.exceptionOrNull()?.let(errorMapper)
                                    ?: cRes.exceptionOrNull()?.let(errorMapper)
                            )
                        }
                    }

                    // 3) Social & requêtes d'animés en parallèle
                    val socialJob = launch {
                        val postsDef = async { runCatching { SocialRepository.fetchSocialPosts(appContext) } }
                        val reqsDef = async { runCatching { SocialRepository.fetchAnimeRequests(appContext) } }
                        val pRes = postsDef.await()
                        val qRes = reqsDef.await()
                        _state.update { cur ->
                            cur.copy(
                                socialPosts = pRes.getOrElse { cur.socialPosts },
                                animeRequests = qRes.getOrElse { cur.animeRequests },
                                dataError = cur.dataError
                                    ?: pRes.exceptionOrNull()?.let(errorMapper)
                                    ?: qRes.exceptionOrNull()?.let(errorMapper)
                            )
                        }
                    }

                    // 4) Configurations (dons, mise à jour, à propos/contact, pilotage distant, broadcast, santé lecteurs) en parallèle
                    val configsJob = launch {
                        val moneyDef = async { runCatching { MonetizationRepository.fetchConfig(appContext) } }
                        val updateDef = async { runCatching { AppUpdateRepository.fetchUpdateConfig(appContext) } }
                        val aboutDef = async { runCatching { AboutContactRepository.fetchConfig(appContext) } }
                        val remoteDef = async { runCatching { RemoteControlRepository.fetchRemoteConfig(appContext) } }
                        val broadcastDef = async { runCatching { RemoteControlRepository.fetchBroadcastConfig(appContext) } }
                        val serversDef = async { runCatching { RemoteControlRepository.fetchAnalyticsServersForAdmin(appContext) } }
                        val mRes = moneyDef.await()
                        val uRes = updateDef.await()
                        val aRes = aboutDef.await()
                        val rRes = remoteDef.await()
                        val bRes = broadcastDef.await()
                        val sRes = serversDef.await()
                        _state.update { cur ->
                            cur.copy(
                                monetizationConfig = mRes.getOrElse { cur.monetizationConfig },
                                appUpdateConfig = uRes.getOrElse { cur.appUpdateConfig },
                                aboutContactConfig = aRes.getOrElse { cur.aboutContactConfig },
                                remoteControlConfig = rRes.getOrElse { cur.remoteControlConfig },
                                broadcastConfig = bRes.getOrElse { cur.broadcastConfig },
                                analyticsServers = sRes.getOrElse { cur.analyticsServers }
                            )
                        }
                    }

                    // 5) Compteurs Room instantanés
                    val roomCountsJob = launch {
                        val db = AppDatabase.getDatabase(appContext)
                        val total = runCatching { db.cachedWorkDao().countAll() }.getOrDefault(0)
                        val withPoster = runCatching { db.cachedWorkDao().countWithPoster() }.getOrDefault(0)
                        _state.update { cur ->
                            cur.copy(
                                catalogTotalCount = total,
                                roomPosterCount = withPoster
                            )
                        }
                    }

                    // 6) Purge des éléments expirés (>10j) en parallèle sans bloquer l'affichage
                    if (shouldPurge) {
                        launch {
                            val purged = runCatching {
                                coroutineScope {
                                    val cDef = async { CommunityRepository.purgeExpiredDataAsAdmin(appContext) }
                                    val sDef = async { SocialRepository.purgeExpiredSocialDataAsAdmin(appContext) }
                                    cDef.await() + sDef.await()
                                }
                            }.getOrDefault(0)
                            val purgeNowMs = System.currentTimeMillis()
                            appContext.getSharedPreferences(ADMIN_META_PREFS, Context.MODE_PRIVATE)
                                .edit()
                                .putLong(KEY_LAST_PURGE_AT, purgeNowMs)
                                .apply()
                            _state.update { cur ->
                                cur.copy(
                                    lastPurgeAt = purgeNowMs,
                                    lastPurgedCount = purged,
                                    lastPurgeSeq = if (purged > 0) cur.lastPurgeSeq + 1 else cur.lastPurgeSeq
                                )
                            }
                        }
                    }

                    // 7) Index complet des affiches Firestore (/anime_posters) en parallèle + écriture Room groupée
                    val posterJob = if (shouldSyncPosters) {
                        launch {
                            runCatching { syncPosterIndexFromFirestoreInternal(appContext) }
                                .onFailure { err ->
                                    _state.update {
                                        it.copy(
                                            isSyncingPosters = false,
                                            importError = errorMapper(err)
                                        )
                                    }
                                }
                        }
                    } else {
                        null
                    }

                    // Fin du chargement principal dès que les sections rapides sont prêtes
                    statsJob.join()
                    communityJob.join()
                    socialJob.join()
                    configsJob.join()
                    roomCountsJob.join()

                    _state.update {
                        it.copy(
                            isLoadingData = false,
                            isLoadingStats = false,
                            lastLoadedAt = System.currentTimeMillis()
                        )
                    }

                    posterJob?.join()
                }
            } finally {
                _state.update {
                    it.copy(
                        isLoadingData = false,
                        isLoadingStats = false,
                        isSyncingPosters = false
                    )
                }
            }
        }
    }

    suspend fun syncPosterIndexFromFirestore(context: Context): Set<String> {
        val appContext = context.applicationContext
        _state.update { it.copy(isSyncingPosters = true, importError = null) }
        return try {
            syncPosterIndexFromFirestoreInternal(appContext)
        } finally {
            _state.update { it.copy(isSyncingPosters = false) }
        }
    }

    private suspend fun syncPosterIndexFromFirestoreInternal(appContext: Context): Set<String> {
        val db = AppDatabase.getDatabase(appContext)
        val initialTotal = runCatching { db.cachedWorkDao().countAll() }.getOrDefault(0)
        val initialRoomPoster = runCatching { db.cachedWorkDao().countWithPoster() }.getOrDefault(0)

        val entries = CommunityRepository.fetchAllPosterEntriesForAdmin(appContext)
        val worksBySanitizedId = runCatching {
            db.cachedWorkDao().getAllAtoZ().associateBy { CommunityRepository.sanitizeId(it.id) }
        }.getOrDefault(emptyMap())

        val nowMs = System.currentTimeMillis()
        val pendingUpdates = ArrayList<CachedWorkEntity>()

        for (entry in entries) {
            if (entry.posterUrl.isBlank()) continue
            val matchedRoom = worksBySanitizedId[entry.workId] ?: continue
            if (matchedRoom.posterUrl.isBlank()) {
                pendingUpdates.add(
                    matchedRoom.copy(
                        posterUrl = entry.posterUrl,
                        backdropUrl = entry.backdropUrl.ifBlank { entry.posterUrl },
                        synopsis = matchedRoom.synopsis.ifBlank { entry.synopsis },
                        tmdbId = matchedRoom.tmdbId ?: entry.tmdbId.takeIf { it > 0 },
                        rating = if (matchedRoom.rating <= 0.0 && entry.rating > 0.0) entry.rating else matchedRoom.rating,
                        releaseYear = if (entry.releaseYear > 1900) entry.releaseYear else matchedRoom.releaseYear,
                        updatedAt = nowMs
                    )
                )
            }
        }

        if (pendingUpdates.isNotEmpty()) {
            // Une seule transaction SQLite par lot au lieu de milliers d'UPDATE unitaires
            pendingUpdates.chunked(400).forEach { chunk ->
                runCatching { db.cachedWorkDao().insertAll(chunk) }
            }
        }

        val finalRoomPoster = if (pendingUpdates.isNotEmpty()) {
            runCatching { db.cachedWorkDao().countWithPoster() }.getOrDefault(initialRoomPoster)
        } else {
            initialRoomPoster
        }

        val ids = entries.asSequence()
            .filter { it.posterUrl.isNotBlank() }
            .map { it.workId }
            .toSet()

        appContext.getSharedPreferences(ADMIN_META_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_CACHED_POSTER_COUNT, ids.size)
            .apply()

        _state.update {
            it.copy(
                catalogTotalCount = initialTotal,
                roomPosterCount = finalRoomPoster,
                cachedPosterCount = ids.size,
                firestorePosterIds = ids,
                lastPosterSyncAt = System.currentTimeMillis(),
                isSyncingPosters = false
            )
        }
        return ids
    }

    fun updateState(transform: (AdminCachedState) -> AdminCachedState) {
        _state.update(transform)
    }

    fun clear() {
        activeLoadJob?.cancel()
        activeLoadJob = null
        _state.value = AdminCachedState()
    }
}
