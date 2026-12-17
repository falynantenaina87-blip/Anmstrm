package com.cineflow.app.data.repository

import android.content.Context
import com.cineflow.app.data.FirebaseCommunityClient
import com.cineflow.app.data.local.VisitorIdentityManager
import com.cineflow.app.data.model.GroupedEpisode
import com.cineflow.app.data.model.GroupedWork
import com.cineflow.app.data.model.LangueCode
import com.google.android.gms.tasks.Task
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class CachedSpotlightSnapshot(
    val spotlight: DiscoverySpotlight,
    val updatedAtMs: Long
)

data class CachedEpisodesSnapshot(
    val seasons: List<Int>,
    val episodes: List<GroupedEpisode>,
    val updatedAtMs: Long
)

@Serializable
private data class LocalSpotlightItem(
    val id: String,
    val type: String,
    val titreSerie: String,
    val originalTitle: String = "",
    val posterUrl: String = "",
    val backdropUrl: String = "",
    val rating: Double = 0.0,
    val releaseYear: Int = 0,
    val tmdbId: Int? = null,
    val seasonsCount: Int = 1,
    val totalEpisodes: Int = 0
)

@Serializable
private data class LocalSpotlightPayload(
    val popular: List<LocalSpotlightItem> = emptyList(),
    val newest: List<LocalSpotlightItem> = emptyList(),
    val savedAtMs: Long = 0L
)

private suspend fun <T> Task<T>.awaitCacheTask(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { result ->
        if (cont.isActive) cont.resume(result)
    }
    addOnFailureListener { error ->
        if (cont.isActive) cont.resumeWithException(error)
    }
}

/**
 * Cache partagé dans Firebase Firestore pour :
 * 1) La page d'accueil (Populaires + Nouveautés) : `/catalog_cache/home_spotlight`
 *    (écrasée sur place lors des mises à jour automatiques en arrière-plan).
 * 2) Les listes d'épisodes par animé (métadonnées uniquement, SANS aucun lien de lecteur) :
 *    `/anime_episodes_cache/{workId}` pour un affichage quasi instantané sans requêter Supabase à chaque ouverture.
 */
object FirebaseCatalogCacheRepository {

    private const val COLLECTION_CATALOG_CACHE = "catalog_cache"
    private const val DOC_HOME_SPOTLIGHT = "home_spotlight"
    private const val COLLECTION_EPISODES_CACHE = "anime_episodes_cache"

    private const val PREFS_NAME = "animstream_firebase_cache_prefs"
    private const val KEY_LOCAL_SPOTLIGHT_JSON = "local_spotlight_json_v1"
    private const val KEY_LAST_SPOTLIGHT_PUSH_MS = "last_spotlight_push_ms_v1"
    private const val SPOTLIGHT_FIRESTORE_TTL_MS = 20L * 60L * 1000L
    private const val SPOTLIGHT_WRITE_COOLDOWN_MS = 5L * 60L * 1000L
    private const val SPOTLIGHT_CACHE_SCHEMA_VERSION = 3
    private const val EPISODE_CACHE_SCHEMA_VERSION = 3

    fun clearLocalSpotlightSnapshot(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_LOCAL_SPOTLIGHT_JSON)
            .remove(KEY_LAST_SPOTLIGHT_PUSH_MS)
            .apply()
    }

    private val localJson = Json { ignoreUnknownKeys = true }

    private fun normalizeHttpsUrl(raw: String): String {
        val clean = raw.replace("\r", "").replace("\n", "").trim()
        if (clean.length > 500) return ""
        return if (clean.startsWith("https://")) clean else ""
    }

    private fun normalizeMediaType(raw: String): String = when (raw.trim().lowercase()) {
        "film", "movie" -> "film"
        "serie", "series", "tv" -> "serie"
        else -> "anime"
    }

    private fun toLocalSpotlightItem(work: GroupedWork): LocalSpotlightItem = LocalSpotlightItem(
        id = work.id.trim().take(160),
        type = normalizeMediaType(work.type),
        titreSerie = work.titreSerie.trim().take(180).ifBlank { "Animé" },
        originalTitle = work.originalTitle.orEmpty().trim().take(180),
        posterUrl = normalizeHttpsUrl(work.posterUrl),
        backdropUrl = normalizeHttpsUrl(work.backdropUrl),
        rating = if (work.rating.isFinite()) work.rating.coerceIn(0.0, 10.0) else 0.0,
        releaseYear = work.releaseYear.coerceIn(0, 2100),
        tmdbId = work.tmdbId?.takeIf { it > 0 },
        seasonsCount = work.seasons.size.coerceIn(1, 100),
        totalEpisodes = maxOf(work.episodes.size, work.cachedEpisodesCount).coerceIn(0, 5000)
    )

    private fun LocalSpotlightItem.toGroupedWork(catalogById: Map<String, GroupedWork>): GroupedWork {
        val local = catalogById[id]
        return if (local != null) {
            local.copy(
                posterUrl = posterUrl.ifBlank { local.posterUrl },
                backdropUrl = backdropUrl.ifBlank { local.backdropUrl },
                rating = if (rating > 0.0) rating else local.rating,
                releaseYear = if (releaseYear > 1900) releaseYear else local.releaseYear,
                tmdbId = tmdbId ?: local.tmdbId
            )
        } else {
            GroupedWork(
                id = id,
                titreSerie = titreSerie,
                originalTitle = originalTitle.takeIf { it.isNotBlank() },
                type = normalizeMediaType(type),
                posterUrl = posterUrl,
                backdropUrl = backdropUrl.ifBlank { posterUrl },
                synopsis = "",
                releaseYear = releaseYear,
                rating = rating,
                genres = emptyList(),
                duration = null,
                tmdbId = tmdbId,
                seasons = (1..seasonsCount.coerceAtLeast(1)).toList(),
                episodes = emptyList(),
                hasExplicitYear = releaseYear > 1900,
                episodesCached = false,
                cachedEpisodesCount = totalEpisodes
            )
        }
    }

    private fun toFirestoreSpotlightMap(work: GroupedWork): HashMap<String, Any> {
        val item = toLocalSpotlightItem(work)
        return hashMapOf(
            "id" to item.id,
            "type" to item.type,
            "titreSerie" to item.titreSerie,
            "originalTitle" to item.originalTitle,
            "posterUrl" to item.posterUrl,
            "backdropUrl" to item.backdropUrl,
            "rating" to item.rating,
            "releaseYear" to item.releaseYear,
            "tmdbId" to (item.tmdbId ?: 0),
            "seasonsCount" to item.seasonsCount,
            "totalEpisodes" to item.totalEpisodes
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseSpotlightList(
        rawList: Any?,
        catalogById: Map<String, GroupedWork>
    ): List<GroupedWork> {
        val entries = rawList as? List<*> ?: return emptyList()
        return entries.mapNotNull { elem ->
            val map = elem as? Map<*, *> ?: return@mapNotNull null
            val id = (map["id"] as? String)?.trim().orEmpty()
            val title = (map["titreSerie"] as? String)?.trim().orEmpty()
            if (id.isEmpty() || title.isEmpty()) return@mapNotNull null
            val item = LocalSpotlightItem(
                id = id,
                type = normalizeMediaType((map["type"] as? String).orEmpty()),
                titreSerie = title,
                originalTitle = (map["originalTitle"] as? String).orEmpty(),
                posterUrl = normalizeHttpsUrl((map["posterUrl"] as? String).orEmpty()),
                backdropUrl = normalizeHttpsUrl((map["backdropUrl"] as? String).orEmpty()),
                rating = (map["rating"] as? Number)?.toDouble() ?: 0.0,
                releaseYear = (map["releaseYear"] as? Number)?.toInt() ?: 0,
                tmdbId = ((map["tmdbId"] as? Number)?.toInt() ?: 0).takeIf { it > 0 },
                seasonsCount = ((map["seasonsCount"] as? Number)?.toInt() ?: 1).coerceIn(1, 100),
                totalEpisodes = ((map["totalEpisodes"] as? Number)?.toInt() ?: 0).coerceAtLeast(0)
            )
            item.toGroupedWork(catalogById)
        }
    }

    fun loadLocalSpotlightSnapshot(
        context: Context,
        localCatalog: List<GroupedWork>
    ): CachedSpotlightSnapshot? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_LOCAL_SPOTLIGHT_JSON, null) ?: return null
        val decoded = runCatching { localJson.decodeFromString<LocalSpotlightPayload>(raw) }.getOrNull()
            ?: return null
        val byId = localCatalog.associateBy { it.id }
        val pop = decoded.popular.map { it.toGroupedWork(byId) }
        val newest = decoded.newest.map { it.toGroupedWork(byId) }
        if (pop.isEmpty() && newest.isEmpty()) return null
        return CachedSpotlightSnapshot(
            spotlight = DiscoverySpotlight(popular = pop, newest = newest),
            updatedAtMs = decoded.savedAtMs
        )
    }

    fun saveLocalSpotlightSnapshot(
        context: Context,
        spotlight: DiscoverySpotlight,
        savedAtMs: Long = System.currentTimeMillis()
    ) {
        if (spotlight.popular.isEmpty() && spotlight.newest.isEmpty()) return
        val payload = LocalSpotlightPayload(
            popular = spotlight.popular.take(20).map(::toLocalSpotlightItem),
            newest = spotlight.newest.take(20).map(::toLocalSpotlightItem),
            savedAtMs = savedAtMs
        )
        val encoded = runCatching { localJson.encodeToString(payload) }.getOrNull() ?: return
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LOCAL_SPOTLIGHT_JSON, encoded)
            .apply()
    }

    suspend fun fetchHomeSpotlightFromFirebase(
        context: Context,
        localCatalog: List<GroupedWork>
    ): CachedSpotlightSnapshot? = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context) ?: return@withContext null
        runCatching {
            val doc = db.collection(COLLECTION_CATALOG_CACHE)
                .document(DOC_HOME_SPOTLIGHT)
                .get()
                .awaitCacheTask()
            if (!doc.exists()) return@withContext null
            val schemaVersion = (doc.getLong("schemaVersion") ?: 0L).toInt()
            if (schemaVersion < SPOTLIGHT_CACHE_SCHEMA_VERSION) return@withContext null
            val byId = localCatalog.associateBy { it.id }
            val popular = parseSpotlightList(doc.get("popular"), byId)
            val newest = parseSpotlightList(doc.get("newest"), byId)
            if (popular.isEmpty() && newest.isEmpty()) return@withContext null
            val ts = (doc.get("updatedAt") as? Timestamp)?.toDate()?.time ?: 0L
            val snapshot = DiscoverySpotlight(popular = popular, newest = newest)
            saveLocalSpotlightSnapshot(context, snapshot, savedAtMs = if (ts > 0L) ts else System.currentTimeMillis())
            CachedSpotlightSnapshot(spotlight = snapshot, updatedAtMs = ts)
        }.getOrNull()
    }

    fun isSpotlightStale(updatedAtMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (updatedAtMs <= 0L) return true
        return (nowMs - updatedAtMs) >= SPOTLIGHT_FIRESTORE_TTL_MS
    }

    /**
     * Sauvegarde la nouvelle page d'accueil (Populaires + Nouveautés) dans `/catalog_cache/home_spotlight`
     * en écrasant l'ancienne version sur place (aucun reliquat conservé).
     */
    suspend fun saveHomeSpotlightToFirebase(
        context: Context,
        spotlight: DiscoverySpotlight,
        forceOverwrite: Boolean = false
    ) = withContext(Dispatchers.IO) {
        if (spotlight.popular.isEmpty() && spotlight.newest.isEmpty()) return@withContext
        saveLocalSpotlightSnapshot(context, spotlight)

        // Écriture réservée à l'administrateur connecté pour éviter tout spam ou écrasement non autorisé
        if (FirebaseCommunityClient.getAuth(context)?.currentUser == null) return@withContext
        val db = FirebaseCommunityClient.getFirestore(context) ?: return@withContext
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val nowMs = System.currentTimeMillis()
        val lastPushMs = prefs.getLong(KEY_LAST_SPOTLIGHT_PUSH_MS, 0L)
        if (!forceOverwrite && (nowMs - lastPushMs) < SPOTLIGHT_WRITE_COOLDOWN_MS) {
            return@withContext
        }

        val identity = VisitorIdentityManager.getOrCreateIdentity(context)
        val payload = hashMapOf<String, Any>(
            "cacheId" to DOC_HOME_SPOTLIGHT,
            "schemaVersion" to SPOTLIGHT_CACHE_SCHEMA_VERSION,
            "popular" to spotlight.popular.take(20).map(::toFirestoreSpotlightMap),
            "newest" to spotlight.newest.take(20).map(::toFirestoreSpotlightMap),
            "updatedByVisitorId" to identity.visitorId,
            "updatedAt" to FieldValue.serverTimestamp()
        )

        runCatching {
            db.collection(COLLECTION_CATALOG_CACHE)
                .document(DOC_HOME_SPOTLIGHT)
                .set(payload)
                .awaitCacheTask()
            prefs.edit().putLong(KEY_LAST_SPOTLIGHT_PUSH_MS, nowMs).apply()
        }
    }

    /**
     * Récupère la liste des épisodes (métadonnées uniquement, sans URLs de lecteurs)
     * depuis Firebase Firestore `/anime_episodes_cache/{workId}`.
     */
    suspend fun fetchWorkEpisodesFromFirebase(
        context: Context,
        work: GroupedWork
    ): CachedEpisodesSnapshot? = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context) ?: return@withContext null
        val safeWorkId = CommunityRepository.sanitizeId(work.id)
        runCatching {
            val doc = db.collection(COLLECTION_EPISODES_CACHE)
                .document(safeWorkId)
                .get()
                .awaitCacheTask()
            if (!doc.exists()) return@withContext null
            val schemaVersion = (doc.getLong("schemaVersion") ?: 0L).toInt()
            if (schemaVersion < EPISODE_CACHE_SCHEMA_VERSION) return@withContext null

            val canonicalId = doc.getString("canonicalWorkId").orEmpty()
            if (canonicalId.isNotBlank() &&
                canonicalId != work.id &&
                CatalogNormalization.normalizeSeriesGroupingKey(canonicalId) !=
                CatalogNormalization.normalizeSeriesGroupingKey(work.id)
            ) {
                return@withContext null
            }

            val rawEpisodes = doc.get("episodes") as? List<*> ?: return@withContext null
            val episodes = rawEpisodes.mapNotNull { elem ->
                val map = elem as? Map<*, *> ?: return@mapNotNull null
                val key = (map["k"] as? String)?.trim().orEmpty()
                val saison = (map["s"] as? Number)?.toInt() ?: 1
                val episode = (map["e"] as? Number)?.toInt() ?: 1
                val epTitle = (map["t"] as? String)?.trim().orEmpty()
                if (key.isEmpty() || epTitle.isEmpty()) return@mapNotNull null
                val langs = ((map["l"] as? List<*>) ?: emptyList<Any>())
                    .mapNotNull { it as? String }
                    .map { LangueCode.fromRaw(it) }
                    .filter { it != LangueCode.INCONNUE }
                    .distinct()
                val sourceIds = ((map["ids"] as? List<*>) ?: emptyList<Any>())
                    .mapNotNull { it as? String }
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                GroupedEpisode(
                    key = key,
                    titreSerie = work.titreSerie,
                    saison = saison,
                    episode = episode,
                    cleTri = (map["ct"] as? String).orEmpty(),
                    episodeTitle = epTitle,
                    synopsis = "",
                    duration = (map["d"] as? String).orEmpty().ifBlank { "24 min" },
                    availableLanguages = langs,
                    lecteurs = emptyList(),
                    sourceFilmIds = sourceIds,
                    lecteursLoaded = false,
                    codeEpisode = (map["ce"] as? String)?.takeIf { it.isNotBlank() }
                )
            }
            if (episodes.isEmpty()) return@withContext null

            val seasons = ((doc.get("seasons") as? List<*>) ?: emptyList<Any>())
                .mapNotNull { (it as? Number)?.toInt() }
                .filter { it > 0 }
                .distinct()
                .sorted()
                .ifEmpty {
                    episodes.map { it.saison }.filter { it > 0 }.distinct().sorted().ifEmpty { listOf(1) }
                }
            val ts = (doc.get("updatedAt") as? Timestamp)?.toDate()?.time ?: 0L

            CachedEpisodesSnapshot(
                seasons = seasons,
                episodes = episodes,
                updatedAtMs = ts
            )
        }.getOrNull()
    }

    /**
     * Sauvegarde uniquement la liste d'épisodes (sans aucun lien de lecteur) dans Firebase Firestore.
     */
    suspend fun saveWorkEpisodesToFirebase(
        context: Context,
        work: GroupedWork
    ) = withContext(Dispatchers.IO) {
        if (work.episodes.isEmpty() || work.episodes.size > 2500) return@withContext
        // Écriture partagée réservée à l'administrateur connecté
        if (FirebaseCommunityClient.getAuth(context)?.currentUser == null) return@withContext
        val db = FirebaseCommunityClient.getFirestore(context) ?: return@withContext
        val safeWorkId = CommunityRepository.sanitizeId(work.id)
        val identity = VisitorIdentityManager.getOrCreateIdentity(context)

        val compactEpisodes = work.episodes.map { ep ->
            hashMapOf<String, Any>(
                "k" to ep.key.take(200),
                "s" to ep.saison.coerceIn(0, 500),
                "e" to ep.episode.coerceIn(0, 5000),
                "ct" to ep.cleTri.take(80),
                "t" to ep.episodeTitle.trim().take(200).ifBlank { "Épisode ${ep.episode}" },
                "ce" to ep.codeEpisode.orEmpty().take(30),
                "d" to ep.duration.take(30),
                "l" to ep.availableLanguages
                    .filter { it != LangueCode.INCONNUE }
                    .take(10)
                    .map { it.label.take(20) },
                "ids" to ep.sourceFilmIds
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .take(20)
                    .map { it.take(64) }
            )
        }

        val safeSeasons = work.seasons.filter { it > 0 }.distinct().sorted().take(100).ifEmpty { listOf(1) }
        val payload = hashMapOf<String, Any>(
            "workId" to safeWorkId,
            "schemaVersion" to EPISODE_CACHE_SCHEMA_VERSION,
            "canonicalWorkId" to work.id.take(160),
            "workTitle" to work.titreSerie.trim().take(180).ifBlank { "Animé" },
            "mediaType" to normalizeMediaType(work.type),
            "seasons" to safeSeasons,
            "episodeCount" to work.episodes.size.coerceIn(0, 5000),
            "episodes" to compactEpisodes,
            "updatedByVisitorId" to identity.visitorId,
            "updatedAt" to FieldValue.serverTimestamp()
        )

        runCatching {
            db.collection(COLLECTION_EPISODES_CACHE)
                .document(safeWorkId)
                .set(payload)
                .awaitCacheTask()
        }
    }

    /**
     * Détecte si le nombre d'épisodes, la liste des épisodes ou les langues/qualités ont changé.
     */
    fun hasEpisodeCatalogChanged(
        previous: List<GroupedEpisode>,
        updated: List<GroupedEpisode>
    ): Boolean {
        if (previous.size != updated.size) return true
        val prevByKey = previous.associateBy { it.key }
        for (ep in updated) {
            val old = prevByKey[ep.key] ?: return true
            if (old.saison != ep.saison || old.episode != ep.episode) return true
            if (old.sourceFilmIds.toSet() != ep.sourceFilmIds.toSet()) return true
            if (ep.availableLanguages.isNotEmpty() && old.availableLanguages.toSet() != ep.availableLanguages.toSet()) {
                return true
            }
            if (ep.lecteurs.isNotEmpty() &&
                old.lecteurs.map { it.qualite }.toSet() != ep.lecteurs.map { it.qualite }.toSet()
            ) {
                return true
            }
        }
        return false
    }
}
