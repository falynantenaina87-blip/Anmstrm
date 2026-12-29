package com.cineflow.app.data.repository

import android.content.Context
import com.cineflow.app.data.FirebaseCommunityClient
import com.cineflow.app.data.SupabaseManager
import com.cineflow.app.data.local.AppDatabase
import com.cineflow.app.data.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

private data class EnrichedMetadata(
    val posterUrl: String = "",
    val backdropUrl: String = "",
    val synopsis: String = "",
    val tmdbId: Int? = null,
    val rating: Double? = null,
    val releaseYear: Int? = null,
    val source: String = "tmdb",
    val impliedSeason: Int? = null
)

data class CatalogPageResult(
    val works: List<GroupedWork>,
    val hasMore: Boolean,
    val nextOffset: Int,
    val totalEstimate: Long? = null
)

data class DeltaSyncResult(
    val addedOrUpdatedCount: Int,
    val latestTimestamp: String,
    val updatedWorkIds: Set<String> = emptySet(),
    val updatedTitles: Map<String, String> = emptyMap(),
    val latestFilmId: Long = 0L
)

data class BalancedCatalogResult(
    val works: List<GroupedWork>,
    val offsetsByType: Map<String, Int>,
    val hasMoreByType: Map<String, Boolean>,
    val totalEstimate: Long? = null
)

data class DiscoverySpotlight(
    val popular: List<GroupedWork>,
    val newest: List<GroupedWork>
)

private data class AniListDiscoveryEntry(
    val titles: List<String>,
    val posterUrl: String,
    val backdropUrl: String,
    val rating: Double?,
    val year: Int?
)

class SupabaseCatalogRepository {

    companion object {
        fun isVoeLecteur(nomServeur: String?, fournisseur: String?, urlIframe: String?): Boolean {
            val s = nomServeur?.lowercase().orEmpty()
            val f = fournisseur?.lowercase().orEmpty()
            val u = urlIframe?.lowercase().orEmpty()
            return s.contains("voe") || s.contains("voembed") ||
                f.contains("voe") || f.contains("voembed") ||
                u.contains("voe.") || u.contains("voe-") || u.contains("voembed") || u.contains("/embed-")
        }

        private const val FILM_SELECT_FIELDS = "id,media_type,titre,titre_serie,original_title,aliases,saison,episode,code_episode,annee,cle_tri,tmdb_id,slug"
        private const val LECTEUR_SELECT_FIELDS = "id,film_id,nom_serveur,fournisseur,url_iframe,langue,statut,qualite"
        private const val DISCOVERY_PREFS = "animstream_discovery_cache"
        private const val DISCOVERY_TTL_MS = 6L * 60L * 60L * 1000L
        private const val LECTEURS_TTL_MS = 30L * 60L * 1000L
        private const val WORK_SESSION_CACHE_TTL_MS = 10L * 60L * 1000L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val apiHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectionPool(ConnectionPool(10, 3, TimeUnit.MINUTES))
                .connectTimeout(7, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .writeTimeout(10, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
        }
    }

    private val jsonParser = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }
    private val naturalTokenRegex = Regex("(\\d+)|(\\D+)")

    private fun naturalCompare(a: String, b: String): Int {
        val tokensA = naturalTokenRegex.findAll(a.lowercase()).map { it.value }.toList()
        val tokensB = naturalTokenRegex.findAll(b.lowercase()).map { it.value }.toList()
        val len = minOf(tokensA.size, tokensB.size)

        for (i in 0 until len) {
            val ta = tokensA[i]
            val tb = tokensB[i]
            val numA = ta.toLongOrNull()
            val numB = tb.toLongOrNull()
            if (numA != null && numB != null) {
                val cmp = numA.compareTo(numB)
                if (cmp != 0) return cmp
            } else if (ta != tb) {
                return ta.compareTo(tb)
            }
        }
        return tokensA.size.compareTo(tokensB.size)
    }

    fun isVoeLecteur(nomServeur: String?, fournisseur: String?, urlIframe: String?): Boolean =
        Companion.isVoeLecteur(nomServeur, fournisseur, urlIframe)

    private val lecteurComparator = Comparator<ResolvedLecteur> { a, b ->
        val statusCmp = a.statut.priority.compareTo(b.statut.priority)
        if (statusCmp != 0) return@Comparator statusCmp
        val langCmp = a.langue.priority.compareTo(b.langue.priority)
        if (langCmp != 0) return@Comparator langCmp
        naturalCompare(a.nomServeur, b.nomServeur)
    }

    private fun normalizeWorkType(raw: String?): String {
        return when (raw?.trim()?.lowercase()) {
            "film", "movie" -> "film"
            "anime", "animé" -> "anime"
            else -> "serie"
        }
    }

    /**
     * Vérifie activement la connectivité réelle de Supabase (table `films` + estimation du nombre de fiches)
     * et de TMDB (`/3/configuration` avec la clé API v3 ou Bearer v4).
     */
    suspend fun checkConnections(): ConnectionHealth = withContext(Dispatchers.IO) {
        coroutineScope {
            val supaDeferred = async {
                if (!SupabaseManager.isConfigured) {
                    ServiceCheckResult(ServiceStatus.NOT_CONFIGURED, "Non configuré")
                } else {
                    val url = "${SupabaseManager.supabaseUrl}/rest/v1/films?select=id&limit=1"
                    val res = supabaseGet(url, preferCount = true)
                    when {
                        res.statusCode in 200..299 -> {
                            val totalLabel = res.totalEstimate?.let { " ($it fiches)" } ?: ""
                            ServiceCheckResult(ServiceStatus.CONNECTED, "Connecté$totalLabel")
                        }
                        res.statusCode > 0 -> {
                            ServiceCheckResult(ServiceStatus.ERROR, "Erreur HTTP ${res.statusCode}")
                        }
                        else -> {
                            ServiceCheckResult(ServiceStatus.ERROR, "Injoignable")
                        }
                    }
                }
            }

            val tmdbDeferred = async {
                val key = SupabaseManager.tmdbApiKey
                if (key.isBlank()) {
                    ServiceCheckResult(ServiceStatus.NOT_CONFIGURED, "Clé absente (repli AniList)")
                } else {
                    val res = tmdbRawGet("/configuration", key)
                    when {
                        res.statusCode in 200..299 -> ServiceCheckResult(ServiceStatus.CONNECTED, "Connecté")
                        res.statusCode == 401 || res.statusCode == 403 -> ServiceCheckResult(
                            ServiceStatus.ERROR,
                            "Clé invalide (${res.statusCode})"
                        )
                        res.statusCode > 0 -> ServiceCheckResult(
                            ServiceStatus.ERROR,
                            "Erreur HTTP ${res.statusCode}"
                        )
                        else -> ServiceCheckResult(ServiceStatus.ERROR, "Injoignable")
                    }
                }
            }

            ConnectionHealth(
                supabase = supaDeferred.await(),
                tmdb = tmdbDeferred.await()
            )
        }
    }

    private val lecteurMemoryCache = ConcurrentHashMap<String, Pair<Long, List<LecteurRowDto>>>()
    private val hydratedWorkMemoryCache = ConcurrentHashMap<String, Pair<Long, GroupedWork>>()
    private val externalAliasCache = ConcurrentHashMap<String, List<GroupedWork>>()

    fun invalidateWorkMemoryCache(workIds: Collection<String>) {
        workIds.forEach { hydratedWorkMemoryCache.remove(it) }
    }

    /**
     * Écrase uniquement les caches catalogue (mémoire, Room `cached_works` / `cached_episodes`,
     * spotlight local) après mise à jour de l'app ou changement de base.
     * Préserve intégralement les téléchargements (`downloaded_episodes`), favoris, historique et progression.
     */
    suspend fun clearCatalogCachesPreservingUserData(context: Context) = withContext(Dispatchers.IO) {
        hydratedWorkMemoryCache.clear()
        lecteurMemoryCache.clear()
        externalAliasCache.clear()
        FirebaseCatalogCacheRepository.clearLocalSpotlightSnapshot(context)
        context.getSharedPreferences(DISCOVERY_PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        runCatching {
            val db = AppDatabase.getDatabase(context)
            db.cachedEpisodeDao().clearAll()
            db.cachedWorkDao().clearAll()
        }
    }

    /**
     * Charge une tranche par `media_type` triée par `cle_tri ASC` sans télécharger `lecteurs` ni affiches TMDB.
     */
    suspend fun fetchCatalogPageForType(
        mediaType: String,
        offset: Int = 0,
        pageSize: Int = 300
    ): CatalogPageResult = withContext(Dispatchers.IO) {
        require(SupabaseManager.isConfigured) {
            "SUPABASE_URL et SUPABASE_ANON_KEY doivent être configurés."
        }

        val viewUrl = "${SupabaseManager.supabaseUrl}/rest/v1/catalogue_series?select=*&media_type=eq.$mediaType&order=titre_serie.asc.nullslast,titre.asc&offset=$offset&limit=$pageSize"
        val viewRes = supabaseGet(viewUrl, preferCount = true)
        val (filmRows, totalEst) = if (viewRes.statusCode in 200..299 && viewRes.body.isNotBlank() && viewRes.body != "[]") {
            val rows = runCatching { jsonParser.decodeFromString<List<FilmRowDto>>(viewRes.body) }.getOrDefault(emptyList())
            rows to viewRes.totalEstimate
        } else {
            val fallbackUrl = "${SupabaseManager.supabaseUrl}/rest/v1/films?select=$FILM_SELECT_FIELDS&media_type=eq.$mediaType&order=titre_serie.asc.nullslast,titre.asc,cle_tri.asc&offset=$offset&limit=$pageSize"
            val res = supabaseGet(fallbackUrl, preferCount = true)
            if (res.statusCode !in 200..299) {
                val detail = res.body.take(180).ifBlank { "HTTP ${res.statusCode}" }
                throw IllegalStateException("Supabase (${res.statusCode}) : $detail")
            }
            val rows = jsonParser.decodeFromString<List<FilmRowDto>>(res.body)
            rows to res.totalEstimate
        }

        val grouped = groupAndSortWorks(filmRows, emptyList()).map {
            it.copy(posterUrl = "", backdropUrl = "")
        }

        CatalogPageResult(
            works = grouped,
            hasMore = filmRows.size >= pageSize,
            nextOffset = offset + filmRows.size,
            totalEstimate = totalEst
        )
    }

    /**
     * Algorithme de synchronisation complète A → Z au premier lancement :
     * récupère tous les titres depuis Supabase (vue `catalogue_series` en priorité, sinon `films`),
     * les regroupe et les trie de A à Z sans aucune affiche TMDB, puis les enregistre en cache local Room.
     */
    suspend fun syncAllTitlesAtoZ(
        context: Context,
        onProgress: (Int) -> Unit = {}
    ): List<GroupedWork> = withContext(Dispatchers.IO) {
        require(SupabaseManager.isConfigured) {
            "Catalogue momentanément indisponible. Vérifiez votre connexion internet."
        }

        val db = AppDatabase.getDatabase(context)
        val existingMetaById = runCatching {
            db.cachedWorkDao().getAllAtoZ().associateBy { it.id }
        }.getOrDefault(emptyMap())

        val aggregated = LinkedHashMap<String, GroupedWork>()
        val pageSize = 1000
        var useCatalogueSeries = true

        // 1. Tenter d'abord la vue optimisée `catalogue_series` (1 ligne par série/film)
        var offset = 0
        for (page in 0 until 250) {
            val url = "${SupabaseManager.supabaseUrl}/rest/v1/catalogue_series?select=*&order=titre_serie.asc.nullslast,titre.asc&offset=$offset&limit=$pageSize"
            val res = supabaseGet(url, preferCount = false)
            if (res.statusCode !in 200..299 || res.body.isBlank()) {
                if (page == 0) useCatalogueSeries = false
                break
            }
            val batch = runCatching { jsonParser.decodeFromString<List<FilmRowDto>>(res.body) }.getOrNull()
            if (batch == null) {
                if (page == 0) useCatalogueSeries = false
                break
            }
            if (batch.isEmpty()) {
                if (page == 0) useCatalogueSeries = false
                break
            }

            val groupedBatch = groupAndSortWorks(batch, emptyList())
            for (work in groupedBatch) {
                if (!aggregated.containsKey(work.id)) {
                    val prev = existingMetaById[work.id]
                    aggregated[work.id] = work.copy(
                        posterUrl = prev?.posterUrl.orEmpty().ifBlank { work.posterUrl },
                        backdropUrl = prev?.backdropUrl.orEmpty().ifBlank { work.backdropUrl },
                        synopsis = prev?.synopsis.orEmpty().ifBlank { work.synopsis },
                        tmdbId = work.tmdbId ?: prev?.tmdbId,
                        rating = maxOf(work.rating, prev?.rating ?: 0.0),
                        releaseYear = prev?.releaseYear?.takeIf { it > 1900 } ?: work.releaseYear,
                        episodes = emptyList(),
                        episodesCached = prev?.episodesCached ?: false,
                        cachedEpisodesCount = prev?.totalEpisodes ?: 0,
                        seasons = if (prev != null && prev.seasonsCount > 0) (1..prev.seasonsCount).toList() else work.seasons
                    )
                }
            }
            onProgress(aggregated.size)
            offset += batch.size
            if (batch.size < pageSize) break
        }

        // 2. Repli sur la table `films` si `catalogue_series` est absente ou vide
        if (!useCatalogueSeries || aggregated.isEmpty()) {
            offset = 0
            for (page in 0 until 250) {
                val url = "${SupabaseManager.supabaseUrl}/rest/v1/films?select=$FILM_SELECT_FIELDS&order=titre_serie.asc.nullslast,titre.asc,cle_tri.asc&offset=$offset&limit=$pageSize"
                val res = supabaseGet(url, preferCount = false)
                if (res.statusCode !in 200..299) {
                    if (page == 0 && aggregated.isEmpty()) {
                        throw IllegalStateException("Impossible de charger le catalogue pour le moment. Réessayez dans un instant.")
                    }
                    break
                }
                if (res.body.isBlank()) break
                val batch = runCatching { jsonParser.decodeFromString<List<FilmRowDto>>(res.body) }.getOrDefault(emptyList())
                if (batch.isEmpty()) break

                val groupedBatch = groupAndSortWorks(batch, emptyList())
                for (work in groupedBatch) {
                    val prev = aggregated[work.id]
                    if (prev == null) {
                        val existing = existingMetaById[work.id]
                        aggregated[work.id] = work.copy(
                            posterUrl = existing?.posterUrl.orEmpty().ifBlank { work.posterUrl },
                            backdropUrl = existing?.backdropUrl.orEmpty().ifBlank { work.backdropUrl },
                            synopsis = existing?.synopsis.orEmpty().ifBlank { work.synopsis },
                            tmdbId = work.tmdbId ?: existing?.tmdbId,
                            rating = maxOf(work.rating, existing?.rating ?: 0.0),
                            releaseYear = existing?.releaseYear?.takeIf { it > 1900 } ?: work.releaseYear,
                            episodes = emptyList(),
                            seasons = if (existing != null && existing.seasonsCount > 0) {
                                (1..existing.seasonsCount).toList()
                            } else {
                                work.seasons
                            },
                            episodesCached = existing?.episodesCached ?: false,
                            cachedEpisodesCount = existing?.totalEpisodes ?: 0
                        )
                    } else {
                        val mergedSeasons = (prev.seasons + work.seasons).distinct().sorted()
                        aggregated[work.id] = prev.copy(seasons = mergedSeasons)
                    }
                }
                onProgress(aggregated.size)
                offset += batch.size
                if (batch.size < pageSize) break
            }
        }

        val mergedAtoZ = CatalogNormalization.mergeWorksByIdentity(aggregated.values.toList()) { prevEps, nextEps ->
            mergeEpisodesList(prevEps, nextEps)
        }.sortedWith(
            compareBy<GroupedWork> { it.titreSerie.trim().lowercase() }
                .thenBy { it.type }
        )

        if (mergedAtoZ.isNotEmpty()) {
            val entities = mergedAtoZ.map { it.toCachedEntity() }
            entities.chunked(500).forEach { chunk ->
                db.cachedWorkDao().insertAll(chunk)
            }
            persistWorkAliases(context, mergedAtoZ)
        }

        mergedAtoZ
    }

    /**
     * Récupère les curseurs serveur `(maxId, maxDateAjout)` (~150 octets) afin d'éviter tout décalage d'horloge mobile lors des synchros incrémentales.
     */
    suspend fun fetchLatestServerWatermark(): Pair<Long, String?> = withContext(Dispatchers.IO) {
        if (!SupabaseManager.isConfigured) return@withContext (0L to null)

        var maxId = 0L
        var maxDate: String? = null

        val idUrl = "${SupabaseManager.supabaseUrl}/rest/v1/films?select=id,date_ajout&order=id.desc&limit=1"
        val idRes = supabaseGet(idUrl, preferCount = false)
        if (idRes.statusCode in 200..299 && idRes.body.isNotBlank()) {
            runCatching {
                val obj = jsonParser.parseToJsonElement(idRes.body).jsonArray.firstOrNull()?.jsonObject
                maxId = obj?.get("id")?.jsonPrimitive?.contentOrNull?.trim()?.toLongOrNull() ?: 0L
                maxDate = obj?.get("date_ajout")?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            }
        } else {
            val fallbackIdUrl = "${SupabaseManager.supabaseUrl}/rest/v1/films?select=id&order=id.desc&limit=1"
            val fallbackRes = supabaseGet(fallbackIdUrl, preferCount = false)
            if (fallbackRes.statusCode in 200..299 && fallbackRes.body.isNotBlank()) {
                runCatching {
                    val obj = jsonParser.parseToJsonElement(fallbackRes.body).jsonArray.firstOrNull()?.jsonObject
                    maxId = obj?.get("id")?.jsonPrimitive?.contentOrNull?.trim()?.toLongOrNull() ?: 0L
                }
            }
        }

        val dateUrl = "${SupabaseManager.supabaseUrl}/rest/v1/films?select=date_ajout&order=date_ajout.desc.nullslast&limit=1"
        val dateRes = supabaseGet(dateUrl, preferCount = false)
        if (dateRes.statusCode in 200..299 && dateRes.body.isNotBlank()) {
            runCatching {
                val d = jsonParser.parseToJsonElement(dateRes.body).jsonArray.firstOrNull()
                    ?.jsonObject?.get("date_ajout")?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                if (d != null && (maxDate == null || d > maxDate!!)) {
                    maxDate = d
                }
            }
        }

        maxId to maxDate
    }

    /**
     * Récupère le dernier timestamp serveur `date_ajout` (~100 octets) afin d'éviter tout décalage d'horloge mobile lors des synchros delta.
     */
    suspend fun fetchLatestServerDateAjout(): String? = withContext(Dispatchers.IO) {
        fetchLatestServerWatermark().second
    }

    /**
     * Migration locale unique (0 octet réseau) : nettoie les anciens titres dupliqués/pollués en cache Room
     * (ex. "Tokyo Revengers 4 - Tokyo Revengers 4"), fusionne les doublons / mêmes tmdbId et réinitialise le cache d'épisodes obsolète.
     */
    suspend fun migrateCachedCatalogIfNeeded(context: Context) = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences("animstream_prefs", Context.MODE_PRIVATE)
        if (prefs.getBoolean("catalog_norm_migration_v2", false)) return@withContext

        val db = AppDatabase.getDatabase(context)
        val existing = runCatching { db.cachedWorkDao().getAllAtoZ() }.getOrDefault(emptyList())
        if (existing.isEmpty()) {
            prefs.edit().putBoolean("catalog_norm_migration_v2", true).apply()
            return@withContext
        }

        val renormalized = mutableListOf<GroupedWork>()
        val changedOrMergedIds = HashSet<String>()

        for (entity in existing) {
            val info = CatalogNormalization.extractSeriesTitleAndImpliedSeason(
                titreSerieRaw = entity.titreSerie,
                titreRaw = null,
                mediaType = entity.mediaType
            )
            val newId = CatalogNormalization.buildCanonicalWorkId(entity.mediaType, info.canonicalTitle)
            val gw = entity.toGroupedWork()
            val cleanedWork = gw.copy(
                id = newId,
                titreSerie = info.canonicalTitle,
                aliases = info.rawVariants.filter { !it.equals(info.canonicalTitle, ignoreCase = true) }
            )
            if (newId != entity.id || info.canonicalTitle != entity.titreSerie) {
                changedOrMergedIds.add(entity.id)
                changedOrMergedIds.add(newId)
            }
            renormalized.add(cleanedWork)
        }

        val idCounts = renormalized.groupingBy { it.id }.eachCount()
        idCounts.filterValues { it > 1 }.keys.forEach { changedOrMergedIds.add(it) }

        val merged = CatalogNormalization.mergeWorksByIdentity(renormalized) { a, b ->
            mergeEpisodesList(a, b)
        }.map { work ->
            if (changedOrMergedIds.contains(work.id)) {
                work.copy(episodesCached = false, cachedEpisodesCount = 0)
            } else {
                work
            }
        }

        if (changedOrMergedIds.isNotEmpty() || merged.size != existing.size) {
            runCatching {
                db.cachedWorkDao().clearAll()
                merged.map { it.toCachedEntity() }.chunked(500).forEach { chunk ->
                    db.cachedWorkDao().insertAll(chunk)
                }
                changedOrMergedIds.forEach { staleId ->
                    db.cachedEpisodeDao().deleteForWork(staleId)
                }
                persistWorkAliases(context, merged)
            }
        }

        prefs.edit().putBoolean("catalog_norm_migration_v2", true).apply()
    }

    private fun persistWorkAliases(context: Context, works: List<GroupedWork>) {
        works.forEach { work ->
            val combined = buildList {
                work.originalTitle?.trim()?.takeIf { it.length >= 2 }?.let(::add)
                addAll(work.aliases)
            }
            if (combined.isNotEmpty()) {
                SearchAliasResolver.recordLearnedAliases(context, work.id, combined)
            }
        }
    }

    /**
     * Synchronisation différentielle directe sur `public.films` (triée par `date_ajout` / `id` croissant)
     * afin de capturer tous les nouveaux épisodes ajoutés (ex: épisode 11) + leurs `lecteurs` par `film_id`.
     */
    suspend fun syncIncrementalCatalogDelta(
        context: Context,
        sinceIso: String,
        lastSyncedFilmId: Long = 0L
    ): DeltaSyncResult? = withContext(Dispatchers.IO) {
        val cleanSince = sinceIso.trim()
        val hasSince = cleanSince.isNotEmpty()
        val hasId = lastSyncedFilmId > 0L
        if ((!hasSince && !hasId) || !SupabaseManager.isConfigured) return@withContext null

        val fetchedRows = mutableListOf<FilmRowDto>()
        val seenRowIds = HashSet<String>()
        val pageSize = 1000
        var includeDateColumn = hasSince

        for (page in 0 until 250) {
            val offset = page * pageSize
            val filterAndOrder = when {
                includeDateColumn && hasId -> {
                    val orFilter = URLEncoder.encode("(date_ajout.gt.$cleanSince,id.gt.$lastSyncedFilmId)", "UTF-8")
                    "or=$orFilter&order=date_ajout.asc.nullslast,id.asc"
                }
                includeDateColumn -> {
                    val encodedSince = URLEncoder.encode(cleanSince, "UTF-8")
                    "date_ajout=gt.$encodedSince&order=date_ajout.asc,id.asc"
                }
                else -> "id=gt.$lastSyncedFilmId&order=id.asc"
            }
            val selectFields = if (includeDateColumn) "$FILM_SELECT_FIELDS,date_ajout" else FILM_SELECT_FIELDS
            val url = "${SupabaseManager.supabaseUrl}/rest/v1/films?select=$selectFields&$filterAndOrder&offset=$offset&limit=$pageSize"
            val res = supabaseGet(url, preferCount = false)

            if (res.statusCode !in 200..299) {
                if (page == 0 && includeDateColumn && hasId) {
                    includeDateColumn = false
                    val retryUrl = "${SupabaseManager.supabaseUrl}/rest/v1/films?select=$FILM_SELECT_FIELDS&id=gt.$lastSyncedFilmId&order=id.asc&offset=0&limit=$pageSize"
                    val retryRes = supabaseGet(retryUrl, preferCount = false)
                    if (retryRes.statusCode !in 200..299) return@withContext null
                    val retryBatch = runCatching { jsonParser.decodeFromString<List<FilmRowDto>>(retryRes.body) }.getOrNull()
                        ?: return@withContext null
                    retryBatch.forEach { row -> if (seenRowIds.add(row.id.trim())) fetchedRows.add(row) }
                    if (retryBatch.size < pageSize) break
                    continue
                }
                return@withContext null
            }

            val batch = runCatching { jsonParser.decodeFromString<List<FilmRowDto>>(res.body) }.getOrNull()
                ?: return@withContext null
            batch.forEach { row -> if (seenRowIds.add(row.id.trim())) fetchedRows.add(row) }
            if (batch.size < pageSize) break
        }

        val maxRowId = fetchedRows.mapNotNull { it.id.trim().toLongOrNull() }.maxOrNull() ?: 0L
        val nextLatestFilmId = maxOf(lastSyncedFilmId, maxRowId)

        val maxRowDate = fetchedRows
            .mapNotNull { it.dateAjout?.trim()?.takeIf(String::isNotEmpty) }
            .maxOrNull()
        val maxDateAjout = when {
            maxRowDate != null && (cleanSince.isEmpty() || maxRowDate > cleanSince) -> maxRowDate
            cleanSince.isNotEmpty() -> cleanSince
            else -> fetchLatestServerDateAjout().orEmpty()
        }

        if (fetchedRows.isEmpty()) {
            return@withContext DeltaSyncResult(
                addedOrUpdatedCount = 0,
                latestTimestamp = maxDateAjout,
                latestFilmId = nextLatestFilmId
            )
        }

        // Récupérer les lecteurs associés aux nouveaux épisodes par `film_id`
        val newFilmIds = fetchedRows.map { it.id.trim() }.filter { it.isNotEmpty() }.distinct()
        val deltaLecteurs = if (newFilmIds.isNotEmpty()) {
            runCatching { fetchLecteursForFilmIds(newFilmIds, forceRefresh = true) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        val db = AppDatabase.getDatabase(context)
        val existingList = runCatching { db.cachedWorkDao().getAllAtoZ() }.getOrDefault(emptyList())
        val existingMetaById = existingList.associateBy { it.id }
        val existingMetaByTmdb = existingList
            .filter { (it.tmdbId ?: 0) > 0 }
            .associateBy { "${it.mediaType}::tmdb::${it.tmdbId}" }
        val existingMetaByNormKey = existingList.associateBy { entity ->
            val info = CatalogNormalization.extractSeriesTitleAndImpliedSeason(entity.titreSerie, null, entity.mediaType)
            CatalogNormalization.buildCanonicalWorkId(entity.mediaType, info.canonicalTitle)
        }

        val groupedRawDelta = groupAndSortWorks(fetchedRows, deltaLecteurs)
        val mergedWorksToSave = mutableListOf<GroupedWork>()
        val staleIdsToDelete = HashSet<String>()

        for (work in groupedRawDelta) {
            val tmdbMatch = work.tmdbId?.takeIf { it > 0 }?.let { existingMetaByTmdb["${work.type}::tmdb::$it"] }
            val normInfo = CatalogNormalization.extractSeriesTitleAndImpliedSeason(work.titreSerie, null, work.type)
            val normId = CatalogNormalization.buildCanonicalWorkId(work.type, normInfo.canonicalTitle)
            val prev = tmdbMatch ?: existingMetaById[work.id] ?: existingMetaByNormKey[normId]
            val targetId = prev?.id ?: work.id
            if (targetId != work.id) {
                staleIdsToDelete.add(work.id)
            }

            val prevTitle = prev?.titreSerie?.trim().orEmpty()
            val mergedTitle = if (prevTitle.isNotEmpty() && !prevTitle.contains(" - ") && prevTitle.length <= work.titreSerie.length) {
                prevTitle
            } else {
                work.titreSerie
            }
            val mergedAliases = (work.aliases + listOfNotNull(prev?.titreSerie, work.titreSerie))
                .map { it.trim() }
                .filter { it.length >= 2 }
                .distinct()

            val rekeyedIncomingEpisodes = work.episodes.map { ep ->
                ep.copy(
                    key = "${targetId}::S${ep.saison}E${ep.episode}",
                    titreSerie = mergedTitle
                )
            }

            val existingEpisodes = if (prev?.episodesCached == true) {
                runCatching {
                    db.cachedEpisodeDao().getEpisodesForWork(targetId).map { it.toGroupedEpisode() }
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }

            val combinedEpisodes = if (existingEpisodes.isNotEmpty()) {
                mergeEpisodesList(existingEpisodes, rekeyedIncomingEpisodes)
            } else {
                rekeyedIncomingEpisodes
            }

            val combinedSeasons = buildList {
                if (prev != null && prev.seasonsCount > 0) addAll(1..prev.seasonsCount)
                addAll(work.seasons)
                addAll(combinedEpisodes.map { it.saison })
            }.filter { it > 0 }.distinct().sorted().ifEmpty { listOf(1) }

            val keepEpisodesCached = prev?.episodesCached == true && combinedEpisodes.isNotEmpty()
            mergedWorksToSave.add(
                work.copy(
                    id = targetId,
                    titreSerie = mergedTitle,
                    posterUrl = prev?.posterUrl.orEmpty().ifBlank { work.posterUrl },
                    backdropUrl = prev?.backdropUrl.orEmpty().ifBlank { work.backdropUrl },
                    synopsis = prev?.synopsis.orEmpty().ifBlank { work.synopsis },
                    tmdbId = work.tmdbId ?: prev?.tmdbId,
                    rating = maxOf(work.rating, prev?.rating ?: 0.0),
                    releaseYear = prev?.releaseYear?.takeIf { it > 1900 } ?: work.releaseYear,
                    episodes = combinedEpisodes,
                    episodesCached = keepEpisodesCached,
                    cachedEpisodesCount = maxOf(prev?.totalEpisodes ?: 0, combinedEpisodes.size),
                    seasons = combinedSeasons,
                    aliases = mergedAliases
                )
            )
        }

        val groupedDelta = CatalogNormalization.mergeWorksByIdentity(mergedWorksToSave) { a, b ->
            mergeEpisodesList(a, b)
        }

        if (groupedDelta.isNotEmpty()) {
            val entities = groupedDelta.map { it.toCachedEntity() }
            entities.chunked(500).forEach { chunk ->
                db.cachedWorkDao().insertAll(chunk)
            }
            for (updatedWork in groupedDelta) {
                if (updatedWork.episodesCached && updatedWork.episodes.isNotEmpty()) {
                    runCatching {
                        db.cachedEpisodeDao().deleteForWork(updatedWork.id)
                        updatedWork.episodes.map { it.toCachedEntity(updatedWork.id) }
                            .chunked(200)
                            .forEach { chunk -> db.cachedEpisodeDao().insertEpisodes(chunk) }
                    }
                    hydratedWorkMemoryCache[updatedWork.id] = System.currentTimeMillis() to updatedWork
                } else {
                    runCatching { db.cachedEpisodeDao().deleteForWork(updatedWork.id) }
                    hydratedWorkMemoryCache.remove(updatedWork.id)
                }
            }
            staleIdsToDelete.filter { staleId -> groupedDelta.none { it.id == staleId } }.forEach { obsoleteId ->
                runCatching { db.cachedEpisodeDao().deleteForWork(obsoleteId) }
                runCatching { db.cachedWorkDao().deleteById(obsoleteId) }
                hydratedWorkMemoryCache.remove(obsoleteId)
            }
            persistWorkAliases(context, groupedDelta)
        }

        DeltaSyncResult(
            addedOrUpdatedCount = groupedDelta.size,
            latestTimestamp = maxDateAjout,
            updatedWorkIds = groupedDelta.map { it.id }.toSet(),
            updatedTitles = groupedDelta.associate { it.id to it.titreSerie },
            latestFilmId = nextLatestFilmId
        )
    }

    suspend fun fetchInitialBalancedCatalog(perTypeLimit: Int = 300): BalancedCatalogResult =
        withContext(Dispatchers.IO) {
            require(SupabaseManager.isConfigured) {
                "SUPABASE_URL et SUPABASE_ANON_KEY doivent être configurés."
            }

            coroutineScope {
                val types = listOf("film", "serie", "anime")
                val pages = types.map { t ->
                    t to async { fetchCatalogPageForType(t, offset = 0, pageSize = perTypeLimit) }
                }.map { (t, def) -> t to def.await() }

                val interleaved = mutableListOf<GroupedWork>()
                val maxLen = pages.maxOfOrNull { it.second.works.size } ?: 0
                for (i in 0 until maxLen) {
                    for ((_, p) in pages) {
                        if (i < p.works.size) interleaved.add(p.works[i])
                    }
                }

                BalancedCatalogResult(
                    works = interleaved,
                    offsetsByType = pages.associate { (t, p) -> t to p.nextOffset },
                    hasMoreByType = pages.associate { (t, p) -> t to p.hasMore },
                    totalEstimate = pages.mapNotNull { it.second.totalEstimate }.sum().takeIf { it > 0L }
                )
            }
        }

    suspend fun fetchCatalogPage(offset: Int = 0, pageSize: Int = 500): CatalogPageResult =
        withContext(Dispatchers.IO) {
            require(SupabaseManager.isConfigured) {
                "SUPABASE_URL et SUPABASE_ANON_KEY doivent être configurés."
            }

            val url = "${SupabaseManager.supabaseUrl}/rest/v1/films?select=$FILM_SELECT_FIELDS&order=titre_serie.asc.nullslast,titre.asc,cle_tri.asc&offset=$offset&limit=$pageSize"
            val res = supabaseGet(url, preferCount = true)
            if (res.statusCode !in 200..299) {
                val detail = res.body.take(180).ifBlank { "HTTP ${res.statusCode}" }
                throw IllegalStateException("Supabase (${res.statusCode}) : $detail")
            }

            val filmRows = jsonParser.decodeFromString<List<FilmRowDto>>(res.body)
            val grouped = groupAndSortWorks(filmRows, emptyList()).map {
                it.copy(posterUrl = "", backdropUrl = "")
            }

            CatalogPageResult(
                works = grouped,
                hasMore = filmRows.size >= pageSize,
                nextOffset = offset + filmRows.size,
                totalEstimate = res.totalEstimate
            )
        }

    /**
     * Recherche distante optimisée sur toute la table `public.films` sans affiches TMDB.
     */
    suspend fun searchCatalogRemote(rawQuery: String): List<GroupedWork> = withContext(Dispatchers.IO) {
        val clean = rawQuery.trim()
        if (clean.isBlank() || !SupabaseManager.isConfigured) return@withContext emptyList()
        val wildcard = CatalogNormalization.buildSupabaseIlikeWildcardPattern(clean)
            .ifBlank { clean.replace("(", " ").replace(")", " ").replace(",", " ").replace("*", " ").trim() }
        if (wildcard.length < 2) return@withContext emptyList()

        val pattern = "*$wildcard*"
        val orExpr = URLEncoder.encode("(titre_serie.ilike.$pattern,titre.ilike.$pattern)", "UTF-8")
        val url = "${SupabaseManager.supabaseUrl}/rest/v1/films?select=$FILM_SELECT_FIELDS&or=$orExpr&order=titre_serie.asc.nullslast,titre.asc,cle_tri.asc&limit=400"

        val res = supabaseGet(url, preferCount = false)
        if (res.statusCode !in 200..299 || res.body.isBlank()) return@withContext emptyList()

        val filmRows = runCatching { jsonParser.decodeFromString<List<FilmRowDto>>(res.body) }
            .getOrDefault(emptyList())
        groupAndSortWorks(filmRows, emptyList())
            .map { it.copy(posterUrl = "", backdropUrl = "") }
            .sortedBy { it.titreSerie.trim().lowercase() }
    }

    private suspend fun persistEpisodesToRoom(context: Context, finalWork: GroupedWork) {
        if (finalWork.episodes.isEmpty()) return
        runCatching {
            val db = AppDatabase.getDatabase(context)
            db.cachedWorkDao().insertAll(listOf(finalWork.toCachedEntity()))
            db.cachedEpisodeDao().deleteForWork(finalWork.id)
            finalWork.episodes.map { it.toCachedEntity(finalWork.id) }
                .chunked(200)
                .forEach { chunk -> db.cachedEpisodeDao().insertEpisodes(chunk) }
            db.cachedWorkDao().updateEpisodesCachedMeta(
                id = finalWork.id,
                totalEpisodes = finalWork.episodes.size,
                seasonsCount = finalWork.seasons.size.coerceAtLeast(1),
                episodesCached = true
            )
        }
    }

    suspend fun persistHydratedWorkLocally(context: Context, updatedWork: GroupedWork) = withContext(Dispatchers.IO) {
        if (updatedWork.episodes.isEmpty()) return@withContext
        hydratedWorkMemoryCache[updatedWork.id] = System.currentTimeMillis() to updatedWork
        runCatching {
            val db = AppDatabase.getDatabase(context)
            updatedWork.episodes.map { it.toCachedEntity(updatedWork.id) }
                .chunked(200)
                .forEach { chunk -> db.cachedEpisodeDao().insertEpisodes(chunk) }
        }
    }

    suspend fun saveSyncedEpisodesToCaches(context: Context, finalWork: GroupedWork) {
        if (finalWork.episodes.isEmpty()) return
        hydratedWorkMemoryCache[finalWork.id] = System.currentTimeMillis() to finalWork
        persistEpisodesToRoom(context, finalWork)
        FirebaseCatalogCacheRepository.saveWorkEpisodesToFirebase(context, finalWork)
    }

    /**
     * Chemin le plus rapide (0 octet Supabase) : lit d'abord le cache mémoire session,
     * puis Room local, puis Firebase `/anime_episodes_cache/{workId}` (sans liens de lecteurs).
     */
    suspend fun loadWorkEpisodesFromFastCache(
        work: GroupedWork,
        context: Context
    ): Pair<GroupedWork, String>? = withContext(Dispatchers.IO) {
        val memEntry = hydratedWorkMemoryCache[work.id]
        if (memEntry != null &&
            (System.currentTimeMillis() - memEntry.first) < WORK_SESSION_CACHE_TTL_MS &&
            memEntry.second.episodes.isNotEmpty()
        ) {
            return@withContext memEntry.second to "memory"
        }

        val db = AppDatabase.getDatabase(context)
        val cachedMeta = runCatching { db.cachedWorkDao().getById(work.id) }.getOrNull()
        val cachedEps = runCatching { db.cachedEpisodeDao().getEpisodesForWork(work.id) }.getOrDefault(emptyList())

        val basePoster = cachedMeta?.posterUrl?.ifBlank { work.posterUrl } ?: work.posterUrl
        val baseBackdrop = cachedMeta?.backdropUrl?.ifBlank { work.backdropUrl } ?: work.backdropUrl
        val baseSynopsis = cachedMeta?.synopsis?.ifBlank { work.synopsis } ?: work.synopsis
        val baseTmdb = work.tmdbId ?: cachedMeta?.tmdbId
        val baseRating = maxOf(work.rating, cachedMeta?.rating ?: 0.0)
        val baseYear = cachedMeta?.releaseYear?.takeIf { it > 1900 } ?: work.releaseYear

        if (cachedMeta?.episodesCached == true && cachedEps.isNotEmpty()) {
            val mappedEpisodes = cachedEps.map { it.toGroupedEpisode() }
            val cachedSeasons = mappedEpisodes.map { it.saison }.filter { it > 0 }.distinct().sorted().ifEmpty { listOf(1) }
            val fromRoom = work.copy(
                posterUrl = basePoster,
                backdropUrl = baseBackdrop,
                synopsis = baseSynopsis,
                tmdbId = baseTmdb,
                rating = baseRating,
                releaseYear = baseYear,
                seasons = cachedSeasons,
                episodes = mappedEpisodes,
                episodesCached = true,
                cachedEpisodesCount = mappedEpisodes.size
            )
            val firstSeason = cachedSeasons.firstOrNull() ?: 1
            val hydrated = runCatching {
                hydrateSeasonLecteurs(fromRoom, firstSeason, maxEpisodes = 50)
            }.getOrDefault(fromRoom)
            if (hydrated.episodes != fromRoom.episodes) {
                persistHydratedWorkLocally(context, hydrated)
            } else {
                hydratedWorkMemoryCache[work.id] = System.currentTimeMillis() to hydrated
            }
            return@withContext hydrated to "room"
        }

        val firebaseSnap = FirebaseCatalogCacheRepository.fetchWorkEpisodesFromFirebase(context, work)
        if (firebaseSnap != null && firebaseSnap.episodes.isNotEmpty()) {
            val fromFirebase = work.copy(
                posterUrl = basePoster,
                backdropUrl = baseBackdrop,
                synopsis = baseSynopsis,
                tmdbId = baseTmdb,
                rating = baseRating,
                releaseYear = baseYear,
                seasons = firebaseSnap.seasons,
                episodes = firebaseSnap.episodes,
                episodesCached = true,
                cachedEpisodesCount = firebaseSnap.episodes.size
            )
            persistEpisodesToRoom(context, fromFirebase)
            val firstSeason = firebaseSnap.seasons.firstOrNull() ?: 1
            val hydrated = runCatching {
                hydrateSeasonLecteurs(fromFirebase, firstSeason, maxEpisodes = 50)
            }.getOrDefault(fromFirebase)
            if (hydrated.episodes != fromFirebase.episodes) {
                persistHydratedWorkLocally(context, hydrated)
            } else {
                hydratedWorkMemoryCache[work.id] = System.currentTimeMillis() to hydrated
            }
            return@withContext hydrated to "firebase"
        }

        null
    }

    /**
     * Interroge Supabase pour récupérer la liste à jour des épisodes, puis sauvegarde localement (Room)
     * et dans Firebase `/anime_episodes_cache/{workId}` (sans liens de lecteurs).
     */
    suspend fun fetchWorkEpisodesFromSupabaseAndSync(
        work: GroupedWork,
        context: Context? = null,
        hydrateLecteurs: Boolean = true,
        persistCaches: Boolean = true
    ): GroupedWork = withContext(Dispatchers.IO) {
        val cachedMeta = if (context != null) {
            runCatching { AppDatabase.getDatabase(context).cachedWorkDao().getById(work.id) }.getOrNull()
        } else null

        val basePoster = cachedMeta?.posterUrl?.ifBlank { work.posterUrl } ?: work.posterUrl
        val baseBackdrop = cachedMeta?.backdropUrl?.ifBlank { work.backdropUrl } ?: work.backdropUrl

        if (!SupabaseManager.isConfigured) {
            return@withContext work.copy(posterUrl = basePoster, backdropUrl = baseBackdrop)
        }

        val rows = mutableListOf<FilmRowDto>()
        val baseTitleInfo = CatalogNormalization.extractSeriesTitleAndImpliedSeason(
            titreSerieRaw = work.titreSerie,
            titreRaw = null,
            mediaType = work.type
        )
        val baseTitle = baseTitleInfo.canonicalTitle
        val targetTmdbId = work.tmdbId?.takeIf { it > 0 } ?: cachedMeta?.tmdbId?.takeIf { it > 0 }
        val searchTitles = buildList {
            add(baseTitle)
            work.originalTitle?.trim()?.takeIf { it.length >= 3 }?.let { orig ->
                val origBase = CatalogNormalization.extractSeriesTitleAndImpliedSeason(orig, null, work.type).canonicalTitle
                if (!origBase.equals(baseTitle, ignoreCase = true)) add(origBase)
            }
            work.aliases.forEach { alias ->
                val aliasBase = CatalogNormalization.extractSeriesTitleAndImpliedSeason(alias, null, work.type).canonicalTitle
                if (aliasBase.length >= 3 && !aliasBase.equals(baseTitle, ignoreCase = true)) add(aliasBase)
            }
            SearchAliasResolver.getBuiltinEquivalents(baseTitle).forEach { eq ->
                if (eq.length >= 3) add(eq)
            }
        }.distinct().take(6)

        val seenRowIds = HashSet<String>()
        val orClauses = LinkedHashSet<String>()
        if (targetTmdbId != null && targetTmdbId > 0) {
            orClauses.add("tmdb_id.eq.$targetTmdbId")
        }
        for (queryTitle in searchTitles) {
            val wildcard = CatalogNormalization.buildSupabaseIlikeWildcardPattern(queryTitle)
            if (wildcard.length >= 3) {
                orClauses.add("titre_serie.ilike.*$wildcard*")
                orClauses.add("titre.ilike.*$wildcard*")
            } else {
                val cleanExact = queryTitle.replace("(", " ").replace(")", " ").replace(",", " ").replace("*", " ").trim()
                if (cleanExact.isNotEmpty()) {
                    orClauses.add("titre_serie.eq.$cleanExact")
                }
            }
        }

        if (orClauses.isNotEmpty()) {
            val orExpr = URLEncoder.encode("(${orClauses.joinToString(",")})", "UTF-8")
            for (page in 0 until 50) {
                val offset = page * 1000
                val url = "${SupabaseManager.supabaseUrl}/rest/v1/films?select=$FILM_SELECT_FIELDS&or=$orExpr&order=cle_tri.asc,id.asc&offset=$offset&limit=1000"
                val res = supabaseGet(url, preferCount = false)
                if (res.statusCode !in 200..299 || res.body.isBlank()) break
                val batch = runCatching { jsonParser.decodeFromString<List<FilmRowDto>>(res.body) }.getOrNull() ?: break
                batch.forEach { r -> if (seenRowIds.add(r.id.trim())) rows.add(r) }
                if (batch.size < 1000) break
            }
        }

        val baseNormKey = CatalogNormalization.normalizeSeriesGroupingKey(baseTitle)
        var baseWork = work.copy(
            titreSerie = baseTitle,
            posterUrl = basePoster,
            backdropUrl = baseBackdrop,
            synopsis = cachedMeta?.synopsis?.ifBlank { work.synopsis } ?: work.synopsis,
            tmdbId = targetTmdbId,
            episodes = emptyList()
        )
        if (rows.isNotEmpty()) {
            val workAliasKeys = (work.aliases + listOfNotNull(work.originalTitle, baseTitle))
                .map { CatalogNormalization.extractSeriesTitleAndImpliedSeason(it, null, work.type).canonicalTitle }
                .map { CatalogNormalization.normalizeSeriesGroupingKey(it) }
                .filter { it.isNotEmpty() }
                .toSet()
            val groupedCandidates = groupAndSortWorks(rows, emptyList()).filter { cand ->
                val candInfo = CatalogNormalization.extractSeriesTitleAndImpliedSeason(cand.titreSerie, null, cand.type)
                val candNormKey = CatalogNormalization.normalizeSeriesGroupingKey(candInfo.canonicalTitle)
                val candAliasKeys = (cand.aliases + listOfNotNull(cand.originalTitle, cand.titreSerie))
                    .map { CatalogNormalization.extractSeriesTitleAndImpliedSeason(it, null, cand.type).canonicalTitle }
                    .map { CatalogNormalization.normalizeSeriesGroupingKey(it) }
                    .filter { it.isNotEmpty() }
                cand.id == work.id ||
                    (baseNormKey.isNotEmpty() && candNormKey == baseNormKey) ||
                    CatalogNormalization.buildCanonicalWorkId(cand.type, candInfo.canonicalTitle) ==
                    CatalogNormalization.buildCanonicalWorkId(work.type, baseTitle) ||
                    (targetTmdbId != null && targetTmdbId > 0 && cand.tmdbId == targetTmdbId) ||
                    SearchAliasResolver.areBuiltinEquivalent(cand.titreSerie, baseTitle) ||
                    candAliasKeys.any { it in workAliasKeys } ||
                    cand.titreSerie.equals(work.titreSerie, ignoreCase = true)
            }
            if (groupedCandidates.isNotEmpty()) {
                val unified = groupedCandidates.fold(baseWork) { acc, matched ->
                    mergeWorks(listOf(acc), listOf(matched.copy(id = acc.id, titreSerie = acc.titreSerie))).firstOrNull() ?: acc
                }
                baseWork = unified
            }
        }

        val firstSeason = baseWork.seasons.firstOrNull() ?: 1
        val hydratedWithLecteurs = if (hydrateLecteurs && baseWork.episodes.isNotEmpty()) {
            hydrateSeasonLecteurs(baseWork, firstSeason, maxEpisodes = 50)
        } else {
            baseWork
        }
        val hasEpisodes = hydratedWithLecteurs.episodes.isNotEmpty()
        val finalWork = hydratedWithLecteurs.copy(
            posterUrl = hydratedWithLecteurs.posterUrl.ifBlank { basePoster },
            backdropUrl = hydratedWithLecteurs.backdropUrl.ifBlank { baseBackdrop },
            episodesCached = hasEpisodes,
            cachedEpisodesCount = hydratedWithLecteurs.episodes.size
        )

        if (context != null && hasEpisodes && persistCaches) {
            saveSyncedEpisodesToCaches(context, finalWork)
        }

        finalWork
    }

    /**
     * Charge la liste et le nombre d'épisodes d'une œuvre :
     * - Lit d'abord Room ou Firebase Firestore `/anime_episodes_cache/{workId}` (0 octet Supabase).
     * - Sinon interroge Supabase, puis persiste dans Room + Firebase (sans liens de lecteurs).
     */
    suspend fun hydrateWorkEpisodes(work: GroupedWork, context: Context? = null): GroupedWork = withContext(Dispatchers.IO) {
        if (context != null) {
            val cached = loadWorkEpisodesFromFastCache(work, context)
            if (cached != null) return@withContext cached.first
        }
        fetchWorkEpisodesFromSupabaseAndSync(work, context, hydrateLecteurs = true)
    }

    /**
     * Charge à la demande les `lecteurs` des épisodes d'une saison (plafonné par lot pour éviter les freezes sur les séries à 1000+ épisodes).
     */
    suspend fun hydrateSeasonLecteurs(
        work: GroupedWork,
        season: Int,
        maxEpisodes: Int = 50,
        targetEpisodeKeys: Set<String>? = null
    ): GroupedWork =
        withContext(Dispatchers.IO) {
            if (!SupabaseManager.isConfigured) return@withContext work
            val targetEpisodes = work.episodes
                .filter { ep ->
                    ep.saison == season &&
                        !ep.lecteursLoaded &&
                        (targetEpisodeKeys == null || targetEpisodeKeys.contains(ep.key))
                }
                .take(maxEpisodes)
            if (targetEpisodes.isEmpty()) return@withContext work

            val targetKeys = targetEpisodes.map { it.key }.toSet()
            val filmIds = targetEpisodes.flatMap { it.sourceFilmIds }.distinct()
            if (filmIds.isEmpty()) return@withContext work

            val lecteurRows = fetchLecteursForFilmIds(filmIds)
            val byFilmId = lecteurRows.groupBy { it.filmId.trim() }

            val updatedEpisodes = work.episodes.map { ep ->
                if (!targetKeys.contains(ep.key)) ep
                else {
                    val matchingRows = ep.sourceFilmIds.flatMap { id -> byFilmId[id.trim()].orEmpty() }
                    mergeLecteursIntoEpisode(ep, matchingRows)
                }
            }
            work.copy(episodes = updatedEpisodes)
        }

    /**
     * Charge à la demande les `lecteurs` exacts d'un épisode à partir de ses `sourceFilmIds`.
     * Effectue 1 réessai court si la liste est vide (ex. lecteur en cours d'insertion juste après `films`).
     */
    suspend fun fetchLecteursForFilmIds(
        filmIds: List<String>,
        forceRefresh: Boolean = false,
        retryOnEmpty: Boolean = false
    ): List<LecteurRowDto> =
        withContext(Dispatchers.IO) {
            val cleanIds = filmIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            if (cleanIds.isEmpty() || !SupabaseManager.isConfigured) return@withContext emptyList()

            val cacheKey = cleanIds.sorted().joinToString(",")
            if (!forceRefresh) {
                val cached = lecteurMemoryCache[cacheKey]
                if (cached != null && System.currentTimeMillis() - cached.first < LECTEURS_TTL_MS) {
                    return@withContext cached.second
                }
            }

            suspend fun queryOnce(): List<LecteurRowDto> {
                val results = mutableListOf<LecteurRowDto>()
                // Traiter par paquets de 60 IDs avec colonnes minimales + pagination pour ne jamais tronquer
                cleanIds.chunked(60).forEach { chunk ->
                    val inExpr = chunk.joinToString(",") { id ->
                        if (id.all(Char::isDigit)) id else "\"${id.replace("\"", "")}\""
                    }
                    val encodedIn = URLEncoder.encode("($inExpr)", "UTF-8")
                    var offset = 0
                    while (true) {
                        val url = "${SupabaseManager.supabaseUrl}/rest/v1/lecteurs?select=$LECTEUR_SELECT_FIELDS&film_id=in.$encodedIn&order=id.asc&offset=$offset&limit=1000"
                        val res = supabaseGet(url, preferCount = false)
                        if (res.statusCode !in 200..299 || res.body.isBlank()) break
                        val batch = runCatching { jsonParser.decodeFromString<List<LecteurRowDto>>(res.body) }
                            .getOrNull() ?: break
                        results.addAll(batch)
                        if (batch.size < 1000) break
                        offset += 1000
                    }
                }
                return results
            }

            var results = queryOnce()
            if (results.isEmpty() && retryOnEmpty) {
                delay(1200)
                results = queryOnce()
            }

            if (results.isNotEmpty()) {
                lecteurMemoryCache[cacheKey] = System.currentTimeMillis() to results
            }
            results
        }

    suspend fun fetchLecteursForEpisode(
        episode: GroupedEpisode,
        forceRefresh: Boolean = false
    ): GroupedEpisode =
        withContext(Dispatchers.IO) {
            if (episode.sourceFilmIds.isEmpty()) {
                return@withContext episode.copy(lecteursLoaded = true)
            }
            val rows = fetchLecteursForFilmIds(
                episode.sourceFilmIds,
                forceRefresh = forceRefresh,
                retryOnEmpty = true
            )
            mergeLecteursIntoEpisode(episode, rows)
        }

    fun mergeLecteursIntoEpisode(
        episode: GroupedEpisode,
        lecteurRows: List<LecteurRowDto>
    ): GroupedEpisode {
        val langs = episode.availableLanguages.toMutableSet()
        val byKey = LinkedHashMap<String, ResolvedLecteur>()

        for (existing in episode.lecteurs) {
            byKey["${existing.nomServeur.lowercase()}::${existing.urlIframe}"] = existing
        }

        for (lec in lecteurRows) {
            val url = normalizeStreamUrl(lec.urlIframe)
            if (url.isBlank()) continue

            val resolvedLang = LangueCode.fromRaw(lec.langue)
            if (resolvedLang != LangueCode.INCONNUE) {
                langs.add(resolvedLang)
            }

            val serverName = (lec.nomServeur ?: lec.fournisseur ?: "Serveur").trim()
            val dedupKey = "${serverName.lowercase()}::${url}"
            byKey[dedupKey] = ResolvedLecteur(
                id = lec.id.trim(),
                filmId = lec.filmId.trim(),
                nomServeur = serverName,
                urlIframe = url,
                langue = resolvedLang,
                statut = StatutLecteur.fromRaw(lec.statut),
                qualite = (lec.qualite ?: "HD").trim(),
                fournisseur = lec.fournisseur?.trim()?.takeIf { it.isNotEmpty() }
            )
        }

        val sortedLecteurs = byKey.values.sortedWith(lecteurComparator)

        return episode.copy(
            availableLanguages = langs.sortedBy { it.priority },
            lecteurs = sortedLecteurs,
            lecteursLoaded = true
        )
    }

    private fun mergeEpisodesList(
        prevEpisodes: List<GroupedEpisode>,
        nextEpisodes: List<GroupedEpisode>
    ): List<GroupedEpisode> {
        val epMap = LinkedHashMap<String, GroupedEpisode>()
        prevEpisodes.forEach { epMap[it.key] = it }
        for (ep in nextEpisodes) {
            val prevEp = epMap[ep.key]
            if (prevEp == null) {
                epMap[ep.key] = ep
            } else {
                val mergedIds = (prevEp.sourceFilmIds + ep.sourceFilmIds).distinct()
                val mergedLangs = (prevEp.availableLanguages + ep.availableLanguages)
                    .distinct()
                    .sortedBy { it.priority }
                val mergedLecteurs = (prevEp.lecteurs + ep.lecteurs)
                    .distinctBy { "${it.nomServeur.lowercase()}::${it.urlIframe}" }
                    .sortedWith(lecteurComparator)
                epMap[ep.key] = prevEp.copy(
                    codeEpisode = prevEp.codeEpisode ?: ep.codeEpisode,
                    synopsis = prevEp.synopsis.ifBlank { ep.synopsis },
                    sourceFilmIds = mergedIds,
                    availableLanguages = mergedLangs,
                    lecteurs = mergedLecteurs,
                    lecteursLoaded = prevEp.lecteursLoaded || ep.lecteursLoaded
                )
            }
        }
        return epMap.values.sortedWith(
            compareBy<GroupedEpisode> { it.saison }
                .thenBy { it.episode }
                .thenBy { it.cleTri }
        )
    }

    fun mergeWorks(existing: List<GroupedWork>, incoming: List<GroupedWork>): List<GroupedWork> {
        val byId = LinkedHashMap<String, GroupedWork>()
        existing.forEach { byId[it.id] = it }

        for (next in incoming) {
            val prev = byId[next.id]
            if (prev == null) {
                byId[next.id] = next
                continue
            }

            val mergedEpisodes = mergeEpisodesList(prev.episodes, next.episodes)
            byId[next.id] = prev.copy(
                originalTitle = prev.originalTitle ?: next.originalTitle,
                posterUrl = prev.posterUrl.ifBlank { next.posterUrl },
                backdropUrl = prev.backdropUrl.ifBlank { next.backdropUrl },
                synopsis = prev.synopsis.ifBlank { next.synopsis },
                releaseYear = if (prev.hasExplicitYear || !next.hasExplicitYear) prev.releaseYear else next.releaseYear,
                hasExplicitYear = prev.hasExplicitYear || next.hasExplicitYear,
                rating = maxOf(prev.rating, next.rating),
                tmdbId = prev.tmdbId ?: next.tmdbId,
                genres = prev.genres.ifEmpty { next.genres },
                seasons = mergedEpisodes.map { it.saison }.filter { it > 0 }.distinct().sorted().ifEmpty { listOf(1) },
                episodes = mergedEpisodes,
                episodesCached = prev.episodesCached || next.episodesCached,
                cachedEpisodesCount = maxOf(prev.cachedEpisodesCount, maxOf(next.cachedEpisodesCount, mergedEpisodes.size)),
                aliases = (prev.aliases + next.aliases).distinct()
            )
        }
        return CatalogNormalization.mergeWorksByIdentity(byId.values.toList()) { a, b ->
            mergeEpisodesList(a, b)
        }
    }

    /**
     * Regroupement canonique des fiches MediaIndex :
     * - Nettoie et déduplique `titre_serie` ("Tokyo Revengers 4 - Tokyo Revengers 4" -> "Tokyo Revengers")
     * - Fusionne les variantes vers une seule fiche parente (ou par `tmdbId` si présent)
     * - Filtre les fiches parentes (saison=0, episode=0) pour ne pas créer d'épisode 0 cassé
     */
    fun groupAndSortWorks(
        filmRows: List<FilmRowDto>,
        lecteurRows: List<LecteurRowDto>
    ): List<GroupedWork> {
        val lecteursByFilmId = lecteurRows
            .filter { it.urlIframe.isNotBlank() && it.filmId.isNotBlank() }
            .groupBy { it.filmId.trim() }
        val currentYear = Calendar.getInstance().get(Calendar.YEAR)

        data class AnnotatedRow(
            val row: FilmRowDto,
            val workType: String,
            val titleInfo: SeriesTitleInfo,
            val canonicalId: String,
            val groupKey: String
        )

        val keyByTmdb = HashMap<String, String>()
        val keyByCanon = HashMap<String, String>()

        val annotatedRows = filmRows.map { row ->
            val workType = normalizeWorkType(row.mediaType)
            val titleInfo = CatalogNormalization.extractSeriesTitleAndImpliedSeason(
                titreSerieRaw = row.titreSerie,
                titreRaw = row.titre,
                mediaType = workType
            )
            val canonicalId = CatalogNormalization.buildCanonicalWorkId(workType, titleInfo.canonicalTitle)
            val validTmdb = row.tmdbId?.takeIf { it > 0 }
            val tmdbLookup = validTmdb?.let { "$workType::tmdb::$it" }
            val resolvedKey = tmdbLookup?.let { keyByTmdb[it] }
                ?: keyByCanon[canonicalId]
                ?: canonicalId
            keyByCanon[canonicalId] = resolvedKey
            if (tmdbLookup != null) {
                keyByTmdb[tmdbLookup] = resolvedKey
            }
            AnnotatedRow(row, workType, titleInfo, canonicalId, resolvedKey)
        }

        val filmsBySeries = annotatedRows.groupBy { it.groupKey }

        val rawGrouped = filmsBySeries.map { (seriesKey, annotatedList) ->
            val seriesRows = annotatedList.map { it.row }
            val primaryMeta = seriesRows.maxByOrNull { it.rating ?: 0.0 } ?: seriesRows.first()
            val workType = annotatedList.first().workType
            val isFilm = workType == "film"

            // Privilégier le titre canonique le plus court et propre
            val resolvedTitle = annotatedList
                .map { it.titleInfo.canonicalTitle }
                .minByOrNull { it.length }
                ?: "Œuvre sans titre"

            val bestPosterRaw = seriesRows.firstNotNullOfOrNull { it.posterUrl?.trim()?.takeIf(String::isNotEmpty) }.orEmpty()
            val bestBackdropRaw = seriesRows.firstNotNullOfOrNull { it.backdropUrl?.trim()?.takeIf(String::isNotEmpty) }.orEmpty()
            val bestPoster = normalizeImageUrl(bestPosterRaw, isBackdrop = false)
            val bestBackdrop = normalizeImageUrl(bestBackdropRaw.ifBlank { bestPosterRaw }, isBackdrop = true)
            val bestSynopsis = seriesRows.firstNotNullOfOrNull { it.synopsis?.trim()?.takeIf(String::isNotEmpty) }.orEmpty()
            val bestOriginalTitle = seriesRows.firstNotNullOfOrNull { it.originalTitle?.trim()?.takeIf(String::isNotEmpty) }
            val variantAliases = annotatedList.flatMap { it.titleInfo.rawVariants }
                .filter { !it.equals(resolvedTitle, ignoreCase = true) }
            val bestAliases = (seriesRows.flatMap { it.aliases.orEmpty() } + variantAliases)
                .map { it.trim() }
                .filter { it.length >= 2 }
                .distinct()
            val bestTmdbId = seriesRows.firstNotNullOfOrNull { it.tmdbId?.takeIf { id -> id > 0 } }
            val explicitYear = seriesRows.firstNotNullOfOrNull { it.releaseYear?.takeIf { y -> y > 1900 } }
            val bestYear = explicitYear ?: currentYear
            val bestRating = seriesRows.mapNotNull { it.rating }.maxOrNull() ?: 0.0
            val bestGenres = seriesRows.flatMap { it.genres.orEmpty() }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val bestDuration = seriesRows.firstNotNullOfOrNull { it.duration?.trim()?.takeIf(String::isNotEmpty) }

            val rowsWithEpInfo = annotatedList.map { item ->
                val epInfo = CatalogNormalization.extractSeasonEpisodeInfo(
                    titreRaw = item.row.titre,
                    codeEpisodeRaw = item.row.codeEpisode,
                    explicitSeason = item.row.saison,
                    explicitEpisode = item.row.episode,
                    impliedSeasonFromSeries = item.titleInfo.impliedSeason,
                    isFilm = isFilm
                )
                item to epInfo
            }

            val realEpisodeItems = rowsWithEpInfo.filter { !it.second.isParentEntry }
            val parentItems = rowsWithEpInfo.filter { it.second.isParentEntry }

            // Ne jamais afficher un épisode 0 cassé : si de vrais épisodes existent, on exclut les fiches parentes (S0E0).
            // Si seuls des parents S0E0 existent, on les mappe en S01E01 afin de permettre le chargement différé d'un éventuel lecteur global.
            val itemsToGroup = when {
                realEpisodeItems.isNotEmpty() -> realEpisodeItems
                parentItems.isNotEmpty() -> {
                    parentItems.map { (ann, _) -> ann to SeasonEpisodeInfo(saison = 1, episode = 1, isParentEntry = false) }
                }
                else -> emptyList()
            }

            val episodesByKey = itemsToGroup.groupBy { (_, epInfo) ->
                "${seriesKey}::S${epInfo.saison}E${epInfo.episode}"
            }

            val groupedEpisodes = CatalogNormalization.collapseResidualDoubleEpisodes(
                episodesByKey.map { (epKey, epEntries) ->
                val (firstAnn, epInfo) = epEntries.first()
                val epMeta = firstAnn.row
                val saisonNum = epInfo.saison
                val epNum = epInfo.episode
                val mergedLecteurs = mutableListOf<ResolvedLecteur>()
                val languagesSet = mutableSetOf<LangueCode>()
                val sourceIds = mutableListOf<String>()

                for ((ann, _) in epEntries) {
                    val row = ann.row
                    val cleanRowId = row.id.trim()
                    if (cleanRowId.isNotEmpty()) sourceIds.add(cleanRowId)

                    val rowLang = LangueCode.fromRaw(row.langue)
                    if (rowLang != LangueCode.INCONNUE) {
                        languagesSet.add(rowLang)
                    }

                    val rowLecteurs = lecteursByFilmId[cleanRowId].orEmpty()
                    for (lec in rowLecteurs) {
                        val resolvedLang = LangueCode.fromRaw(lec.langue ?: row.langue)
                        if (resolvedLang != LangueCode.INCONNUE) {
                            languagesSet.add(resolvedLang)
                        }
                        mergedLecteurs.add(
                            ResolvedLecteur(
                                id = lec.id.trim(),
                                filmId = lec.filmId.trim(),
                                nomServeur = (lec.nomServeur ?: lec.fournisseur ?: "Serveur").trim(),
                                urlIframe = normalizeStreamUrl(lec.urlIframe),
                                langue = resolvedLang,
                                statut = StatutLecteur.fromRaw(lec.statut),
                                qualite = (lec.qualite ?: "HD").trim(),
                                fournisseur = lec.fournisseur?.trim()?.takeIf { it.isNotEmpty() }
                            )
                        )
                    }
                }

                val sortedLecteurs = mergedLecteurs
                    .distinctBy { "${it.nomServeur.lowercase()}::${it.urlIframe}" }
                    .sortedWith(lecteurComparator)

                val defaultCleTri = "${saisonNum.toString().padStart(3, '0')}|${epNum.toString().padStart(4, '0')}"
                val resolvedCleTri = epMeta.cleTri.trim().ifEmpty { defaultCleTri }

                val defaultCodeEpisode = "S${saisonNum.toString().padStart(2, '0')}E${epNum.toString().padStart(2, '0')}"
                val resolvedCodeEpisode = if (saisonNum > 1 && (epMeta.codeEpisode == null || epMeta.codeEpisode.startsWith("S01", ignoreCase = true))) {
                    defaultCodeEpisode
                } else {
                    epMeta.codeEpisode?.trim()?.takeIf { it.isNotEmpty() } ?: defaultCodeEpisode
                }

                val cleanEpTitle = CatalogNormalization.cleanEpisodeDisplayTitle(
                    rawEpisodeTitle = epMeta.titre,
                    seriesTitle = resolvedTitle,
                    saison = saisonNum,
                    episode = epNum,
                    workType = workType,
                    alternateSeriesTitles = listOfNotNull(bestOriginalTitle) + bestAliases
                )

                GroupedEpisode(
                    key = epKey,
                    titreSerie = resolvedTitle,
                    saison = saisonNum,
                    episode = epNum,
                    cleTri = resolvedCleTri,
                    episodeTitle = cleanEpTitle,
                    synopsis = epMeta.synopsis?.takeIf { it.isNotBlank() } ?: bestSynopsis,
                    duration = epMeta.duration?.takeIf { it.isNotBlank() }
                        ?: (bestDuration ?: if (workType == "film") "Film" else "24 min"),
                    availableLanguages = languagesSet.sortedBy { it.priority },
                    lecteurs = sortedLecteurs,
                    sourceFilmIds = sourceIds.distinct(),
                    lecteursLoaded = lecteurRows.isNotEmpty(),
                    codeEpisode = resolvedCodeEpisode
                )
            }.sortedWith(
                    compareBy<GroupedEpisode> { it.saison }
                        .thenBy { it.episode }
                        .thenBy { it.cleTri }
                )
            )

            val resolvedSeasons = groupedEpisodes
                .map { it.saison }
                .filter { it > 0 }
                .distinct()
                .sorted()
                .ifEmpty {
                    annotatedList.mapNotNull { it.titleInfo.impliedSeason }.distinct().sorted().ifEmpty { listOf(1) }
                }

            GroupedWork(
                id = seriesKey,
                titreSerie = resolvedTitle,
                originalTitle = bestOriginalTitle,
                type = workType,
                posterUrl = bestPoster,
                backdropUrl = bestBackdrop,
                synopsis = bestSynopsis,
                releaseYear = bestYear,
                rating = bestRating,
                genres = bestGenres,
                duration = bestDuration,
                tmdbId = bestTmdbId,
                seasons = resolvedSeasons,
                episodes = groupedEpisodes,
                hasExplicitYear = explicitYear != null,
                aliases = bestAliases
            )
        }

        return CatalogNormalization.mergeWorksByIdentity(rawGrouped) { a, b ->
            mergeEpisodesList(a, b)
        }
    }

    private fun fetchExternalMetadata(work: GroupedWork): EnrichedMetadata? {
        val apiKey = SupabaseManager.tmdbApiKey
        var resolved: EnrichedMetadata? = null

        if (apiKey.isNotBlank()) {
            resolved = fetchFromTmdb(work, apiKey)?.copy(source = "tmdb")
        }

        if (resolved == null || resolved.posterUrl.isBlank()) {
            val aniList = fetchFromAniList(work)
            if (aniList != null) {
                val chosenSource = if (resolved?.posterUrl?.isNotBlank() == true) "tmdb" else "anilist"
                resolved = EnrichedMetadata(
                    posterUrl = resolved?.posterUrl?.ifBlank { aniList.posterUrl } ?: aniList.posterUrl,
                    backdropUrl = resolved?.backdropUrl?.ifBlank { aniList.backdropUrl } ?: aniList.backdropUrl,
                    synopsis = resolved?.synopsis?.ifBlank { aniList.synopsis } ?: aniList.synopsis,
                    tmdbId = resolved?.tmdbId,
                    rating = resolved?.rating ?: aniList.rating,
                    releaseYear = resolved?.releaseYear ?: aniList.releaseYear,
                    source = chosenSource,
                    impliedSeason = resolved?.impliedSeason
                )
            }
        }

        return resolved?.takeIf { it.posterUrl.isNotBlank() || it.backdropUrl.isNotBlank() }
    }

    /**
     * Résout l'affiche d'une œuvre pour l'import batch Admin (TMDB en priorité, puis repli AniList).
     */
    suspend fun fetchExternalPosterEntryForAdminImport(work: GroupedWork): AnimePosterEntry? =
        withContext(Dispatchers.IO) {
            val meta = fetchExternalMetadata(work) ?: return@withContext null
            val poster = normalizeImageUrl(meta.posterUrl, isBackdrop = false)
            val backdrop = normalizeImageUrl(meta.backdropUrl.ifBlank { poster }, isBackdrop = true)
            if (poster.isBlank() && backdrop.isBlank()) return@withContext null

            AnimePosterEntry(
                workId = CommunityRepository.sanitizeId(work.id),
                workTitle = work.titreSerie.trim().take(180).ifBlank { "Animé" },
                posterUrl = poster,
                backdropUrl = backdrop,
                synopsis = meta.synopsis.trim().take(2000),
                tmdbId = meta.tmdbId?.coerceIn(0, 100_000_000) ?: 0,
                rating = (meta.rating ?: work.rating).coerceIn(0.0, 10.0),
                releaseYear = (meta.releaseYear ?: work.releaseYear).coerceIn(0, 2100),
                source = meta.source
            )
        }

    /**
     * Résout les métadonnées et l'affiche d'une œuvre dans cet ordre strict :
     * 1) Cache local Room (0 appel réseau)
     * 2) Cache partagé Cloud Firestore `/anime_posters/{workId}` (0 appel TMDB)
     * 3) TMDB / AniList en dernier recours, puis mise en cache Room (et Firestore si Admin connecté).
     */
    suspend fun fetchSingleWorkTmdbDetail(
        work: GroupedWork,
        context: Context? = null
    ): GroupedWork = withContext(Dispatchers.IO) {
        if (work.posterUrl.isNotBlank()) {
            return@withContext work
        }

        val db = context?.let { AppDatabase.getDatabase(it) }
        if (db != null) {
            val cachedRoom = runCatching { db.cachedWorkDao().getById(work.id) }.getOrNull()
            if (cachedRoom != null && cachedRoom.posterUrl.isNotBlank()) {
                return@withContext applyEnrichedMetadata(
                    work,
                    EnrichedMetadata(
                        posterUrl = cachedRoom.posterUrl,
                        backdropUrl = cachedRoom.backdropUrl.ifBlank { cachedRoom.posterUrl },
                        synopsis = cachedRoom.synopsis,
                        tmdbId = cachedRoom.tmdbId,
                        rating = cachedRoom.rating.takeIf { it > 0.0 },
                        releaseYear = cachedRoom.releaseYear.takeIf { it > 1900 }
                    )
                )
            }
        }

        if (context != null && FirebaseCommunityClient.isConfigured(context)) {
            val firestoreEntry = runCatching {
                CommunityRepository.fetchAnimePoster(context, work.id)
            }.getOrNull()

            if (firestoreEntry != null && firestoreEntry.posterUrl.isNotBlank()) {
                val meta = EnrichedMetadata(
                    posterUrl = firestoreEntry.posterUrl,
                    backdropUrl = firestoreEntry.backdropUrl.ifBlank { firestoreEntry.posterUrl },
                    synopsis = firestoreEntry.synopsis,
                    tmdbId = firestoreEntry.tmdbId.takeIf { it > 0 },
                    rating = firestoreEntry.rating.takeIf { it > 0.0 },
                    releaseYear = firestoreEntry.releaseYear.takeIf { it > 1900 },
                    source = firestoreEntry.source
                )
                if (db != null) {
                    runCatching {
                        db.cachedWorkDao().updateEnrichedMetadata(
                            id = work.id,
                            posterUrl = meta.posterUrl,
                            backdropUrl = meta.backdropUrl,
                            synopsis = meta.synopsis,
                            tmdbId = meta.tmdbId,
                            rating = meta.rating ?: 0.0,
                            releaseYear = meta.releaseYear ?: 0
                        )
                    }
                }
                return@withContext applyEnrichedMetadata(work, meta)
            }
        }

        val resolved = fetchExternalMetadata(work) ?: return@withContext work
        if (db != null && resolved.posterUrl.isNotBlank()) {
            runCatching {
                db.cachedWorkDao().updateEnrichedMetadata(
                    id = work.id,
                    posterUrl = resolved.posterUrl,
                    backdropUrl = resolved.backdropUrl.ifBlank { resolved.posterUrl },
                    synopsis = resolved.synopsis,
                    tmdbId = resolved.tmdbId,
                    rating = resolved.rating ?: 0.0,
                    releaseYear = resolved.releaseYear ?: 0
                )
            }
        }
        if (context != null && resolved.posterUrl.isNotBlank() && CommunityRepository.isCurrentUserAdmin(context)) {
            runCatching {
                CommunityRepository.upsertAnimePosterAsAdmin(
                    context,
                    AnimePosterEntry(
                        workId = CommunityRepository.sanitizeId(work.id),
                        workTitle = work.titreSerie.trim().take(180).ifBlank { "Animé" },
                        posterUrl = resolved.posterUrl,
                        backdropUrl = resolved.backdropUrl.ifBlank { resolved.posterUrl },
                        synopsis = resolved.synopsis,
                        tmdbId = resolved.tmdbId ?: 0,
                        rating = resolved.rating ?: work.rating,
                        releaseYear = resolved.releaseYear ?: work.releaseYear,
                        source = resolved.source
                    )
                )
            }
        }

        applyEnrichedMetadata(work, resolved)
    }

    /**
     * Hydrate les affiches manquantes des résultats de recherche depuis le cache local Room
     * puis Cloud Firestore `/anime_posters/{workId}` uniquement (0 appel TMDB).
     */
    suspend fun hydrateWorksPostersFromCache(
        context: Context,
        works: List<GroupedWork>,
        maxItems: Int = 24
    ): Map<String, GroupedWork> = withContext(Dispatchers.IO) {
        val candidates = works
            .asSequence()
            .filter { it.posterUrl.isBlank() }
            .distinctBy { it.id }
            .take(maxItems.coerceIn(1, 40))
            .toList()
        if (candidates.isEmpty()) return@withContext emptyMap()

        val db = runCatching { AppDatabase.getDatabase(context) }.getOrNull()
        val hasFirestore = FirebaseCommunityClient.isConfigured(context)
        val updated = ConcurrentHashMap<String, GroupedWork>()
        val missPrefs = context.applicationContext.getSharedPreferences("poster_miss_cache", Context.MODE_PRIVATE)
        val nowMs = System.currentTimeMillis()
        val missTtlMs = 24L * 60L * 60L * 1000L
        val knownMisses = ConcurrentHashMap<String, Long>()
        runCatching {
            val raw = missPrefs.getString("entries", "").orEmpty()
            if (raw.isNotBlank()) {
                raw.split(";").forEach { token ->
                    val sep = token.lastIndexOf(':')
                    if (sep > 0) {
                        val id = token.substring(0, sep)
                        val ts = token.substring(sep + 1).toLongOrNull() ?: 0L
                        if ((nowMs - ts) in 0L until missTtlMs) {
                            knownMisses[id] = ts
                        }
                    }
                }
            }
        }
        val missCacheDirty = java.util.concurrent.atomic.AtomicBoolean(false)

        coroutineScope {
            candidates.map { work ->
                async {
                    if (db != null) {
                        val cachedRoom = runCatching { db.cachedWorkDao().getById(work.id) }.getOrNull()
                        if (cachedRoom != null && cachedRoom.posterUrl.isNotBlank()) {
                            updated[work.id] = applyEnrichedMetadata(
                                work,
                                EnrichedMetadata(
                                    posterUrl = cachedRoom.posterUrl,
                                    backdropUrl = cachedRoom.backdropUrl.ifBlank { cachedRoom.posterUrl },
                                    synopsis = cachedRoom.synopsis,
                                    tmdbId = cachedRoom.tmdbId,
                                    rating = cachedRoom.rating.takeIf { it > 0.0 },
                                    releaseYear = cachedRoom.releaseYear.takeIf { it > 1900 }
                                )
                            )
                            return@async
                        }
                    }

                    if (!hasFirestore) return@async
                    val missTs = knownMisses[work.id]
                    if (missTs != null && (nowMs - missTs) in 0L until missTtlMs) {
                        return@async
                    }
                    val fsEntry = runCatching {
                        CommunityRepository.fetchAnimePoster(context, work.id)
                    }.getOrNull()
                    if (fsEntry == null || fsEntry.posterUrl.isBlank()) {
                        knownMisses[work.id] = nowMs
                        missCacheDirty.set(true)
                        return@async
                    }

                    val meta = EnrichedMetadata(
                        posterUrl = fsEntry.posterUrl,
                        backdropUrl = fsEntry.backdropUrl.ifBlank { fsEntry.posterUrl },
                        synopsis = fsEntry.synopsis,
                        tmdbId = fsEntry.tmdbId.takeIf { it > 0 },
                        rating = fsEntry.rating.takeIf { it > 0.0 },
                        releaseYear = fsEntry.releaseYear.takeIf { it > 1900 },
                        source = fsEntry.source
                    )
                    if (db != null) {
                        runCatching {
                            db.cachedWorkDao().updateEnrichedMetadata(
                                id = work.id,
                                posterUrl = meta.posterUrl,
                                backdropUrl = meta.backdropUrl,
                                synopsis = meta.synopsis,
                                tmdbId = meta.tmdbId,
                                rating = meta.rating ?: 0.0,
                                releaseYear = meta.releaseYear ?: 0
                            )
                        }
                    }
                    updated[work.id] = applyEnrichedMetadata(work, meta)
                }
            }.forEach { it.await() }
        }
        if (missCacheDirty.get()) {
            runCatching {
                val serialized = knownMisses.entries
                    .sortedByDescending { it.value }
                    .take(400)
                    .joinToString(";") { "${it.key}:${it.value}" }
                missPrefs.edit().putString("entries", serialized).apply()
            }
        }
        updated.toMap()
    }

    private fun normalizeImageUrl(raw: String, isBackdrop: Boolean): String {
        val clean = raw.trim()
        if (clean.isBlank() || clean.equals("null", ignoreCase = true)) return ""
        return when {
            clean.startsWith("//") -> "https:$clean"
            clean.startsWith("/") -> {
                val size = if (isBackdrop) "w1280" else "w500"
                "https://image.tmdb.org/t/p/$size$clean"
            }
            else -> clean
        }
    }

    private fun normalizeStreamUrl(raw: String): String {
        val clean = raw.trim()
        return if (clean.startsWith("//")) "https:$clean" else clean
    }

    private fun cleanTitleForSearch(title: String): String {
        var cleaned = title.trim()
        if (!cleaned.contains(" ") && (cleaned.contains("-") || cleaned.contains("_"))) {
            cleaned = cleaned.replace("-", " ").replace("_", " ")
        }
        return CatalogNormalization.cleanTitleNoise(cleaned)
    }

    private fun buildSearchCandidates(work: GroupedWork): List<String> {
        return CatalogNormalization.buildTmdbSearchCandidates(work.titreSerie, work.originalTitle, work.aliases)
    }

    private fun applyEnrichedMetadata(work: GroupedWork, meta: EnrichedMetadata): GroupedWork {
        val finalPoster = work.posterUrl.ifBlank { meta.posterUrl }
        val finalBackdrop = work.backdropUrl.ifBlank { meta.backdropUrl.ifBlank { finalPoster } }

        val impliedS = meta.impliedSeason
        val (resolvedTitle, updatedEpisodes, updatedSeasons) =
            if (impliedS != null && impliedS >= 2 && work.type != "film") {
                val info = CatalogNormalization.extractSeriesTitleAndImpliedSeason(work.titreSerie, null, work.type)
                val hasTrailingSeasonOnTitle = info.impliedSeason == impliedS
                val remapped = if (hasTrailingSeasonOnTitle) {
                    work.episodes.map { ep ->
                        if (ep.saison > 1) ep
                        else ep.copy(
                            saison = impliedS,
                            codeEpisode = if (ep.codeEpisode == null || ep.codeEpisode.startsWith("S01", ignoreCase = true)) {
                                "S${impliedS.toString().padStart(2, '0')}E${ep.episode.toString().padStart(2, '0')}"
                            } else {
                                ep.codeEpisode
                            }
                        )
                    }
                } else {
                    work.episodes
                }
                val newSeasons = (work.seasons + remapped.map { it.saison } + listOfNotNull(if (hasTrailingSeasonOnTitle) impliedS else null))
                    .filter { it > 0 }
                    .distinct()
                    .sorted()
                    .ifEmpty { work.seasons }
                Triple(
                    if (hasTrailingSeasonOnTitle && info.canonicalTitle.isNotBlank()) info.canonicalTitle else work.titreSerie,
                    remapped,
                    newSeasons
                )
            } else {
                Triple(work.titreSerie, work.episodes, work.seasons)
            }

        return work.copy(
            titreSerie = resolvedTitle,
            posterUrl = finalPoster,
            backdropUrl = finalBackdrop,
            synopsis = work.synopsis.ifBlank { meta.synopsis },
            tmdbId = work.tmdbId ?: meta.tmdbId,
            rating = if (work.rating > 0.0) work.rating else (meta.rating ?: 0.0),
            releaseYear = meta.releaseYear ?: work.releaseYear,
            episodes = updatedEpisodes,
            seasons = updatedSeasons
        )
    }

    private data class HttpResponsePayload(
        val statusCode: Int,
        val body: String,
        val totalEstimate: Long? = null
    )

    private fun supabaseGet(fullUrl: String, preferCount: Boolean): HttpResponsePayload {
        fun executeOnce(): HttpResponsePayload {
            return runCatching {
                val reqBuilder = Request.Builder()
                    .url(fullUrl)
                    .get()
                    .header("apikey", SupabaseManager.supabaseAnonKey)
                    .header("Authorization", "Bearer ${SupabaseManager.supabaseAnonKey}")
                    .header("Accept", "application/json")
                if (preferCount) {
                    reqBuilder.header("Prefer", "count=estimated")
                }
                apiHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    val code = resp.code
                    val rangeHeader = resp.header("Content-Range")
                    val total = rangeHeader?.substringAfter('/', "")?.trim()?.toLongOrNull()
                    val body = resp.body?.string().orEmpty()
                    HttpResponsePayload(code, body, total)
                }
            }.getOrElse {
                HttpResponsePayload(0, it.localizedMessage ?: "Erreur réseau")
            }
        }

        val first = executeOnce()
        if (first.statusCode == 0 || first.statusCode in setOf(502, 503, 504)) {
            runCatching { Thread.sleep(220L) }
            return executeOnce()
        }
        return first
    }

    private fun tmdbRawGet(pathWithParams: String, apiKey: String): HttpResponsePayload {
        val isBearer = apiKey.length > 40 || apiKey.startsWith("eyJ")
        val fullUrl = if (isBearer) {
            "https://api.themoviedb.org/3$pathWithParams"
        } else {
            val sep = if (pathWithParams.contains("?")) "&" else "?"
            "https://api.themoviedb.org/3$pathWithParams${sep}api_key=${URLEncoder.encode(apiKey, "UTF-8")}"
        }

        fun executeOnce(): HttpResponsePayload {
            return runCatching {
                val reqBuilder = Request.Builder()
                    .url(fullUrl)
                    .get()
                    .header("Accept", "application/json")
                if (isBearer) {
                    reqBuilder.header("Authorization", "Bearer $apiKey")
                }
                apiHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    HttpResponsePayload(resp.code, resp.body?.string().orEmpty())
                }
            }.getOrElse {
                HttpResponsePayload(0, "")
            }
        }

        val first = executeOnce()
        if (first.statusCode == 0 || first.statusCode in setOf(502, 503, 504)) {
            runCatching { Thread.sleep(180L) }
            return executeOnce()
        }
        return first
    }

    private fun aniListGraphQlPost(payload: String): String? {
        val body = payload.toRequestBody(JSON_MEDIA_TYPE)
        val req = Request.Builder()
            .url("https://graphql.anilist.co")
            .post(body)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .build()
        return runCatching {
            apiHttpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            }
        }.getOrNull()
    }

    private fun tmdbGet(pathWithParams: String, apiKey: String): JsonObject? {
        val res = tmdbRawGet(pathWithParams, apiKey)
        if (res.statusCode !in 200..299 || res.body.isBlank()) return null
        return runCatching { jsonParser.parseToJsonElement(res.body).jsonObject }.getOrNull()
    }

    private fun extractTmdbMeta(obj: JsonObject, impliedSeason: Int? = null): EnrichedMetadata {
        val posterPath = obj["poster_path"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val backdropPath = obj["backdrop_path"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val overview = obj["overview"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val id = obj["id"]?.jsonPrimitive?.intOrNull
        val voteAvg = obj["vote_average"]?.jsonPrimitive?.doubleOrNull
        val dateStr = obj["first_air_date"]?.jsonPrimitive?.contentOrNull
            ?: obj["release_date"]?.jsonPrimitive?.contentOrNull
        val year = dateStr?.take(4)?.toIntOrNull()

        return EnrichedMetadata(
            posterUrl = if (posterPath.isNotBlank()) "https://image.tmdb.org/t/p/w500$posterPath" else "",
            backdropUrl = if (backdropPath.isNotBlank()) "https://image.tmdb.org/t/p/w1280$backdropPath" else "",
            synopsis = overview,
            tmdbId = id,
            rating = voteAvg?.takeIf { it > 0.0 }?.let { kotlin.math.round(it * 10.0) / 10.0 },
            releaseYear = year,
            impliedSeason = impliedSeason
        )
    }

    private fun isTmdbAnimationCandidate(item: JsonObject): Boolean {
        val genreIds = item["genre_ids"]?.jsonArray
        if (genreIds != null) {
            return genreIds.any { it.jsonPrimitive.intOrNull == 16 }
        }
        val genres = item["genres"]?.jsonArray
        if (genres != null) {
            return genres.any { elem ->
                runCatching { elem.jsonObject["id"]?.jsonPrimitive?.intOrNull }.getOrNull() == 16
            }
        }
        return false
    }

    private fun selectBestTmdbAnimeCandidate(
        results: List<JsonObject>,
        preferredType: String,
        targetTitle: String,
        hasExplicitYear: Boolean,
        releaseYear: Int
    ): JsonObject? {
        val targetKey = CatalogNormalization.normalizeSeriesGroupingKey(targetTitle)
        return results
            .asSequence()
            .filter { item ->
                val rawType = item["media_type"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (rawType == "person") return@filter false
                if (rawType.isNotBlank() && rawType != preferredType) return@filter false
                isTmdbAnimationCandidate(item)
            }
            .maxByOrNull { item ->
                var score = 0.0
                val originCountries = item["origin_country"]?.jsonArray
                    ?.mapNotNull { it.jsonPrimitive.contentOrNull?.uppercase() }
                    .orEmpty()
                val origLang = item["original_language"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
                if ("JP" in originCountries || origLang == "ja") score += 50.0
                if (!item["poster_path"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()) score += 20.0
                if (targetKey.isNotBlank()) {
                    val names = listOf("name", "original_name", "title", "original_title")
                        .mapNotNull { item[it]?.jsonPrimitive?.contentOrNull }
                        .map { CatalogNormalization.normalizeSeriesGroupingKey(it) }
                    when {
                        names.any { it == targetKey } -> score += 15.0
                        names.any { it.contains(targetKey) || targetKey.contains(it) } -> score += 6.0
                    }
                }
                if (hasExplicitYear && releaseYear > 1900) {
                    val dateStr = item["first_air_date"]?.jsonPrimitive?.contentOrNull
                        ?: item["release_date"]?.jsonPrimitive?.contentOrNull
                        ?: ""
                    if (dateStr.take(4).toIntOrNull() == releaseYear) score += 10.0
                }
                val pop = item["popularity"]?.jsonPrimitive?.doubleOrNull ?: 0.0
                score += (pop / 100.0).coerceAtMost(5.0)
                score
            }
    }

    private fun fetchFromTmdb(work: GroupedWork, apiKey: String): EnrichedMetadata? {
        val preferredType = if (work.type == "film" || work.type == "movie") "movie" else "tv"
        val fallbackType = if (preferredType == "movie") "tv" else "movie"
        val allowMovieFallback =
            preferredType == "tv" && maxOf(work.episodes.size, work.cachedEpisodesCount) <= 1

        val tmdbId = work.tmdbId
        if (tmdbId != null && tmdbId > 0) {
            val byPreferred = tmdbGet("/$preferredType/$tmdbId?language=fr-FR", apiKey)
            if (byPreferred != null && (byPreferred["genres"] == null || isTmdbAnimationCandidate(byPreferred))) {
                return extractTmdbMeta(byPreferred)
            }
            if (preferredType == "movie" || allowMovieFallback) {
                val byFallback = tmdbGet("/$fallbackType/$tmdbId?language=fr-FR", apiKey)
                if (byFallback != null && (byFallback["genres"] == null || isTmdbAnimationCandidate(byFallback))) {
                    return extractTmdbMeta(byFallback)
                }
            }
        }

        val cleanedPrimary = cleanTitleForSearch(work.titreSerie)
        val (trailingBase, impliedSeason) = if (work.type == "film" || work.type == "movie") {
            cleanedPrimary to null
        } else {
            CatalogNormalization.stripTrailingSeasonNumber(cleanedPrimary)
        }

        fun searchOneTitle(
            queryTitle: String,
            allowYearFilter: Boolean,
            searchType: String = preferredType
        ): JsonObject? {
            val encoded = URLEncoder.encode(queryTitle, "UTF-8")
            val yearParam = if (allowYearFilter && work.hasExplicitYear && work.releaseYear > 1900) {
                if (searchType == "movie") "&year=${work.releaseYear}" else "&first_air_date_year=${work.releaseYear}"
            } else {
                ""
            }
            val searchEndpoints = buildList {
                if (yearParam.isNotEmpty()) {
                    add("/search/$searchType?query=$encoded$yearParam&language=fr-FR&include_adult=false")
                }
                add("/search/$searchType?query=$encoded&language=fr-FR&include_adult=false")
                add("/search/$searchType?query=$encoded&include_adult=false")
            }
            for (endpoint in searchEndpoints) {
                val res = tmdbGet(endpoint, apiKey) ?: continue
                val results = res["results"]?.jsonArray
                    ?.mapNotNull { runCatching { it.jsonObject }.getOrNull() }
                    ?: continue
                val bestItem = selectBestTmdbAnimeCandidate(
                    results = results,
                    preferredType = searchType,
                    targetTitle = queryTitle,
                    hasExplicitYear = allowYearFilter && work.hasExplicitYear,
                    releaseYear = work.releaseYear
                )
                if (bestItem != null) return bestItem
            }
            return null
        }

        val candidates = buildSearchCandidates(work)
        var fallbackResult: Pair<JsonObject, Int?>? = null

        for (queryTitle in candidates) {
            val (_, candSeason) = if (work.type == "film" || work.type == "movie") {
                queryTitle to null
            } else {
                CatalogNormalization.stripTrailingSeasonNumber(queryTitle)
            }
            val isStrippedBase = impliedSeason != null &&
                CatalogNormalization.normalizeSeriesGroupingKey(queryTitle) ==
                CatalogNormalization.normalizeSeriesGroupingKey(trailingBase)

            val bestItem = searchOneTitle(
                queryTitle = queryTitle,
                allowYearFilter = candSeason == null && !isStrippedBase,
                searchType = preferredType
            ) ?: continue

            val resultName = CatalogNormalization.normalizeSeriesGroupingKey(
                bestItem["name"]?.jsonPrimitive?.contentOrNull
                    ?: bestItem["original_name"]?.jsonPrimitive?.contentOrNull
                    ?: bestItem["title"]?.jsonPrimitive?.contentOrNull
                    ?: bestItem["original_title"]?.jsonPrimitive?.contentOrNull
                    ?: ""
            )
            val resultMediaType = bestItem["media_type"]?.jsonPrimitive?.contentOrNull ?: preferredType
            val posterBlank = bestItem["poster_path"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()

            val looksLikeSeparateSequelOrWrongType = candSeason != null &&
                (resultMediaType == "movie" || resultName.endsWith(" $candSeason") || posterBlank)

            if (looksLikeSeparateSequelOrWrongType && trailingBase.length >= 3) {
                if (fallbackResult == null) {
                    fallbackResult = bestItem to (candSeason ?: impliedSeason)
                }
                continue
            }

            return extractTmdbMeta(bestItem, impliedSeason ?: candSeason)
        }

        if (impliedSeason != null && trailingBase.length >= 3) {
            val retried = searchOneTitle(trailingBase, allowYearFilter = false, searchType = preferredType)
            if (retried != null) {
                return extractTmdbMeta(retried, impliedSeason)
            }
        }

        if (fallbackResult != null) {
            return extractTmdbMeta(fallbackResult.first, fallbackResult.second)
        }

        // Cas des films d'animation classés en "ANIMÉ" avec 1 seul épisode (ex: Kimi no Na wa., Kimi no Suizou wo Tabetai) :
        // repli vers /search/movie sans filtre d'année, en exigeant STRICTEMENT le genre 16 (Animation).
        if (allowMovieFallback) {
            for (queryTitle in candidates) {
                val movieMatch = searchOneTitle(queryTitle, allowYearFilter = false, searchType = "movie")
                if (movieMatch != null) {
                    return extractTmdbMeta(movieMatch)
                }
            }
        }

        return null
    }

    private fun fetchFromAniList(work: GroupedWork): EnrichedMetadata? {
        val queryTitle = cleanTitleForSearch(work.originalTitle?.takeIf { it.isNotBlank() } ?: work.titreSerie)
        if (queryTitle.isBlank()) return null

        val gql = """
            query (${'$'}search: String) {
              Media(search: ${'$'}search, type: ANIME, sort: POPULARITY_DESC) {
                coverImage { extraLarge large }
                bannerImage
                description(asHtml: false)
                averageScore
                seasonYear
              }
            }
        """.trimIndent()

        val payload = buildJsonObject {
            put("query", gql)
            put("variables", buildJsonObject {
                put("search", queryTitle)
            })
        }.toString()

        return runCatching {
            val body = aniListGraphQlPost(payload) ?: return null

            val media = jsonParser.parseToJsonElement(body)
                .jsonObject["data"]?.jsonObject
                ?.get("Media")?.jsonObject ?: return null

            val coverObj = media["coverImage"]?.jsonObject
            val poster = coverObj?.get("extraLarge")?.jsonPrimitive?.contentOrNull
                ?: coverObj?.get("large")?.jsonPrimitive?.contentOrNull.orEmpty()
            val banner = media["bannerImage"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val desc = media["description"]?.jsonPrimitive?.contentOrNull
                ?.replace(Regex("<[^>]*>"), "")
                ?.trim()
                .orEmpty()
            val score = media["averageScore"]?.jsonPrimitive?.intOrNull
                ?.let { kotlin.math.round((it / 10.0) * 10.0) / 10.0 }
            val year = media["seasonYear"]?.jsonPrimitive?.intOrNull

            if (poster.isBlank()) return null

            EnrichedMetadata(
                posterUrl = poster,
                backdropUrl = banner.ifBlank { poster },
                synopsis = desc,
                rating = score,
                releaseYear = year
            )
        }.getOrNull()
    }

    private fun normalizeMatchKey(raw: String): String {
        val cleaned = cleanTitleForSearch(raw).lowercase()
        val decomposed = java.text.Normalizer.normalize(cleaned, java.text.Normalizer.Form.NFD)
        return decomposed
            .replace(Regex("[\\p{InCombiningDiacriticalMarks}]"), "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
    }

    private fun parseAniListDiscoveryPage(pageObj: JsonObject?): List<AniListDiscoveryEntry> {
        val mediaArr = pageObj?.get("media")?.jsonArray ?: return emptyList()
        return mediaArr.mapNotNull { elem ->
            val obj = runCatching { elem.jsonObject }.getOrNull() ?: return@mapNotNull null
            val titleObj = obj["title"]?.jsonObject
            val titleList = buildList {
                titleObj?.get("english")?.jsonPrimitive?.contentOrNull?.let(::add)
                titleObj?.get("romaji")?.jsonPrimitive?.contentOrNull?.let(::add)
                obj["synonyms"]?.jsonArray?.forEach { syn ->
                    syn.jsonPrimitive.contentOrNull?.let(::add)
                }
            }.filter { it.isNotBlank() }
            val coverObj = obj["coverImage"]?.jsonObject
            val poster = coverObj?.get("extraLarge")?.jsonPrimitive?.contentOrNull
                ?: coverObj?.get("large")?.jsonPrimitive?.contentOrNull.orEmpty()
            val banner = obj["bannerImage"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val score = obj["averageScore"]?.jsonPrimitive?.intOrNull
                ?.let { kotlin.math.round((it / 10.0) * 10.0) / 10.0 }
            val year = obj["seasonYear"]?.jsonPrimitive?.intOrNull
            if (titleList.isEmpty()) null
            else AniListDiscoveryEntry(titleList, poster, banner.ifBlank { poster }, score, year)
        }
    }

    private fun matchSpotlight(
        feed: List<AniListDiscoveryEntry>,
        works: List<GroupedWork>,
        limit: Int
    ): List<GroupedWork> {
        if (feed.isEmpty() || works.isEmpty()) return emptyList()
        val exactMap = LinkedHashMap<String, GroupedWork>()
        val indexed = works.map { w ->
            val keys = (listOfNotNull(w.titreSerie, w.originalTitle) + w.aliases)
                .flatMap { raw ->
                    listOf(
                        normalizeMatchKey(raw),
                        CatalogNormalization.normalizeSeriesGroupingKey(raw)
                    )
                }
                .filter { it.isNotEmpty() }
                .distinct()
            keys.forEach { k -> if (!exactMap.containsKey(k)) exactMap[k] = w }
            w to keys
        }

        val usedIds = HashSet<String>()
        val matched = ArrayList<GroupedWork>(limit)

        for (entry in feed) {
            if (matched.size >= limit) break
            val candidates = entry.titles.map(::normalizeMatchKey).filter { it.length >= 3 }
            var found: GroupedWork? = null

            for (cand in candidates) {
                val exact = exactMap[cand]
                if (exact != null && !usedIds.contains(exact.id)) {
                    found = exact
                    break
                }
            }

            if (found == null) {
                for (cand in candidates) {
                    if (cand.length < 5) continue
                    val partial = indexed.firstOrNull { (w, keys) ->
                        !usedIds.contains(w.id) &&
                            keys.any { k -> k.length >= 5 && (k.contains(cand) || cand.contains(k)) }
                    }?.first
                    if (partial != null) {
                        found = partial
                        break
                    }
                }
            }

            if (found != null) {
                usedIds.add(found.id)
                matched.add(
                    found.copy(
                        posterUrl = entry.posterUrl,
                        backdropUrl = entry.backdropUrl,
                        rating = entry.rating ?: found.rating,
                        releaseYear = entry.year ?: found.releaseYear
                    )
                )
            }
        }
        return matched
    }

    /**
     * Charge les sections « Populaires » et « Nouveautés » en 1 seule requête AniList (0 octet Supabase),
     * mise en cache 6h localement et croisée avec le catalogue local A–Z.
     */
    /**
     * Récupère les animes les plus récemment ajoutés directement depuis notre base de données
     * (`catalogue_series` puis repli `films` triés par `date_ajout DESC`), garantissant que le dernier animé ajouté est en tête.
     */
    suspend fun fetchNewestFromDatabase(
        works: List<GroupedWork>,
        limit: Int = 16
    ): List<GroupedWork> = withContext(Dispatchers.IO) {
        if (works.isEmpty()) return@withContext emptyList()
        val worksByKey = HashMap<String, GroupedWork>()
        works.forEach { w ->
            val canonId = CatalogNormalization.buildCanonicalWorkId(w.type, w.titreSerie)
            if (!worksByKey.containsKey(canonId)) worksByKey[canonId] = w
            val normKey = CatalogNormalization.normalizeSeriesGroupingKey(w.titreSerie)
            if (normKey.isNotEmpty() && !worksByKey.containsKey(normKey)) worksByKey[normKey] = w
            w.originalTitle?.let { orig ->
                val origNorm = CatalogNormalization.normalizeSeriesGroupingKey(orig)
                if (origNorm.isNotEmpty() && !worksByKey.containsKey(origNorm)) worksByKey[origNorm] = w
            }
        }
        val worksById = works.associateBy { it.id }

        fun matchRowToWork(row: FilmRowDto): GroupedWork? {
            val wType = normalizeWorkType(row.mediaType)
            val info = CatalogNormalization.extractSeriesTitleAndImpliedSeason(row.titreSerie, row.titre, wType)
            val canonId = CatalogNormalization.buildCanonicalWorkId(wType, info.canonicalTitle)
            val normKey = CatalogNormalization.normalizeSeriesGroupingKey(info.canonicalTitle)
            return worksById[canonId]
                ?: worksByKey[canonId]
                ?: worksByKey[normKey]
                ?: row.tmdbId?.takeIf { it > 0 }?.let { tid -> works.firstOrNull { it.tmdbId == tid } }
        }

        val dbNewest = if (SupabaseManager.isConfigured) {
            runCatching {
                val orderedWorks = mutableListOf<GroupedWork>()
                val usedIds = mutableSetOf<String>()

                val viewUrl = "${SupabaseManager.supabaseUrl}/rest/v1/catalogue_series?select=*&order=date_ajout.desc.nullslast&limit=40"
                val viewRes = supabaseGet(viewUrl, preferCount = false)
                if (viewRes.statusCode in 200..299 && viewRes.body.isNotBlank()) {
                    val viewRows = runCatching { jsonParser.decodeFromString<List<FilmRowDto>>(viewRes.body) }.getOrDefault(emptyList())
                    for (row in viewRows) {
                        val matched = matchRowToWork(row)
                        if (matched != null && usedIds.add(matched.id)) {
                            orderedWorks.add(matched)
                            if (orderedWorks.size >= limit) break
                        }
                    }
                }

                if (orderedWorks.size < limit) {
                    val filmsUrl = "${SupabaseManager.supabaseUrl}/rest/v1/films?select=$FILM_SELECT_FIELDS,date_ajout&order=date_ajout.desc.nullslast&limit=100"
                    val filmsRes = supabaseGet(filmsUrl, preferCount = false)
                    if (filmsRes.statusCode in 200..299 && filmsRes.body.isNotBlank()) {
                        val rows = runCatching { jsonParser.decodeFromString<List<FilmRowDto>>(filmsRes.body) }.getOrDefault(emptyList())
                        for (row in rows) {
                            val matched = matchRowToWork(row)
                            if (matched != null && usedIds.add(matched.id)) {
                                orderedWorks.add(matched)
                                if (orderedWorks.size >= limit) break
                            }
                        }
                    }
                }
                orderedWorks
            }.getOrDefault(emptyList())
        } else emptyList()

        if (dbNewest.size >= limit) return@withContext dbNewest

        // Compléter avec les œuvres locales triées par année
        val used = dbNewest.map { it.id }.toSet()
        val complement = works
            .filterNot { used.contains(it.id) }
            .sortedByDescending { it.releaseYear }
            .take(limit - dbNewest.size)

        dbNewest + complement
    }

    private fun fetchTmdbPopularEntries(): List<AniListDiscoveryEntry> {
        val apiKey = SupabaseManager.tmdbApiKey
        if (apiKey.isBlank()) return emptyList()
        val res = tmdbGet("/discover/tv?with_genres=16&sort_by=popularity.desc&language=fr-FR&page=1", apiKey)
            ?: tmdbGet("/trending/tv/week?language=fr-FR", apiKey)
            ?: return emptyList()
        val results = res["results"]?.jsonArray ?: return emptyList()
        return results.mapNotNull { elem ->
            val obj = runCatching { elem.jsonObject }.getOrNull() ?: return@mapNotNull null
            val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim()
            val origName = obj["original_name"]?.jsonPrimitive?.contentOrNull?.trim()
            val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim()
            val origTitle = obj["original_title"]?.jsonPrimitive?.contentOrNull?.trim()
            val titleList = listOfNotNull(name, origName, title, origTitle).filter { it.isNotBlank() }.distinct()
            if (titleList.isEmpty()) return@mapNotNull null
            val posterPath = obj["poster_path"]?.jsonPrimitive?.contentOrNull
            val poster = if (!posterPath.isNullOrBlank()) "https://image.tmdb.org/t/p/w500$posterPath" else ""
            val backdropPath = obj["backdrop_path"]?.jsonPrimitive?.contentOrNull
            val backdrop = if (!backdropPath.isNullOrBlank()) "https://image.tmdb.org/t/p/w780$backdropPath" else poster
            val rating = obj["vote_average"]?.jsonPrimitive?.doubleOrNull
                ?.let { kotlin.math.round(it * 10.0) / 10.0 }
            val dateStr = obj["first_air_date"]?.jsonPrimitive?.contentOrNull
                ?: obj["release_date"]?.jsonPrimitive?.contentOrNull
            val year = dateStr?.take(4)?.toIntOrNull()
            AniListDiscoveryEntry(titleList, poster, backdrop, rating, year)
        }
    }

    /**
     * Charge les sections « Populaires » (TMDB / AniList avec stricte concordance locale)
     * et « Nouveautés » (directement issu de notre base de données par date_ajout décroissante).
     */
    suspend fun fetchDiscoverySpotlight(
        context: Context,
        works: List<GroupedWork>
    ): DiscoverySpotlight = withContext(Dispatchers.IO) {
        if (works.isEmpty()) return@withContext DiscoverySpotlight(emptyList(), emptyList())

        // 1. Populaires : récupérer depuis TMDB en premier
        val tmdbPopularEntries = fetchTmdbPopularEntries()
        var popular = if (tmdbPopularEntries.isNotEmpty()) {
            matchSpotlight(tmdbPopularEntries, works, 16)
        } else {
            emptyList()
        }

        // Si TMDB n'a pas suffi ou est indisponible, repli vers le cache / AniList
        if (popular.size < 8) {
            val prefs = context.getSharedPreferences(DISCOVERY_PREFS, Context.MODE_PRIVATE)
            val cachedAt = prefs.getLong("saved_at", 0L)
            val cachedJson = prefs.getString("payload", null)

            var rawBody: String? = if (
                !cachedJson.isNullOrBlank() &&
                System.currentTimeMillis() - cachedAt < DISCOVERY_TTL_MS
            ) cachedJson else null

            if (rawBody == null) {
                val gql = """
                    query {
                      popular: Page(page: 1, perPage: 30) {
                        media(type: ANIME, sort: TRENDING_DESC) {
                          title { romaji english native }
                          synonyms
                          coverImage { extraLarge large }
                          bannerImage
                          averageScore
                          seasonYear
                        }
                      }
                    }
                """.trimIndent()
                val payload = buildJsonObject { put("query", gql) }.toString()
                rawBody = aniListGraphQlPost(payload)?.also { body ->
                    if (body.isNotBlank()) {
                        prefs.edit()
                            .putLong("saved_at", System.currentTimeMillis())
                            .putString("payload", body)
                            .apply()
                    }
                }
            }

            val dataObj = rawBody?.let {
                runCatching { jsonParser.parseToJsonElement(it).jsonObject["data"]?.jsonObject }.getOrNull()
            }
            val anilistPopularEntries = parseAniListDiscoveryPage(dataObj?.get("popular")?.jsonObject)
            val anilistMatched = matchSpotlight(anilistPopularEntries, works, 16)

            val usedIds = popular.map { it.id }.toMutableSet()
            val combinedPopular = popular.toMutableList()
            for (w in anilistMatched) {
                if (usedIds.add(w.id)) {
                    combinedPopular.add(w)
                    if (combinedPopular.size >= 16) break
                }
            }
            popular = combinedPopular
        }

        // Repli ultime si toujours < 8 : œuvres locales les mieux notées
        if (popular.size < 8) {
            val used = popular.map { it.id }.toSet()
            val fallback = works
                .filterNot { used.contains(it.id) }
                .sortedWith(compareByDescending<GroupedWork> { it.seasons.size }.thenByDescending { it.rating })
                .take(16 - popular.size)
            popular = popular + fallback
        }

        // 2. Nouveautés : Récupération DIRECTE depuis notre propre base de données (date_ajout DESC)
        val newest = fetchNewestFromDatabase(works, 16)

        DiscoverySpotlight(popular = popular, newest = newest)
    }

    fun smartSearch(works: List<GroupedWork>, rawQuery: String): List<GroupedWork> {
        val query = rawQuery.trim().lowercase()
        if (query.isEmpty()) return works
        val normQuery = SearchAliasResolver.normalizeKey(rawQuery)

        fun computeScore(work: GroupedWork): Int {
            val title = work.titreSerie.lowercase()
            val orig = work.originalTitle?.lowercase().orEmpty()
            val normTitle = SearchAliasResolver.normalizeKey(work.titreSerie)
            val normOrig = SearchAliasResolver.normalizeKey(work.originalTitle.orEmpty())

            if (title == query || orig == query || (normQuery.isNotEmpty() && (normTitle == normQuery || normOrig == normQuery))) return 100
            if (title.startsWith(query) || orig.startsWith(query) || (normQuery.isNotEmpty() && (normTitle.startsWith(normQuery) || normOrig.startsWith(normQuery)))) return 80

            val words = "$title $orig $normTitle $normOrig".split(Regex("[\\s:,\\-!?]+"))
            if (words.any { it.startsWith(query) || (normQuery.isNotEmpty() && it.startsWith(normQuery)) }) return 60

            if (title.contains(query) || orig.contains(query) || (normQuery.isNotEmpty() && (normTitle.contains(normQuery) || normOrig.contains(normQuery)))) return 40
            if (work.genres.any { it.lowercase().contains(query) }) return 20
            if (work.synopsis.lowercase().contains(query)) return 10
            return 0
        }

        return works
            .map { it to computeScore(it) }
            .filter { it.second > 0 }
            .sortedWith(
                compareByDescending<Pair<GroupedWork, Int>> { it.second }
                    .thenBy { it.first.titreSerie.length }
                    .thenByDescending { it.first.rating }
            )
            .map { it.first }
    }

    /**
     * Recherche locale enrichie (0 octet réseau) utilisant le dictionnaire embarqué EN↔FR↔Romaji,
     * les `originalTitle` en base et les alias appris localement.
     */
    fun searchLocalWithAliases(
        context: Context,
        works: List<GroupedWork>,
        rawQuery: String
    ): List<GroupedWork> {
        return SearchAliasResolver.searchLocalWorksWithAliases(context, works, rawQuery)
    }

    private fun fetchExternalAliasesFromTmdb(query: String): Pair<Set<Int>, Set<String>> {
        val apiKey = SupabaseManager.tmdbApiKey
        if (apiKey.isBlank()) return emptySet<Int>() to emptySet()
        val encoded = URLEncoder.encode(query, "UTF-8")
        val ids = LinkedHashSet<Int>()
        val titles = LinkedHashSet<String>()
        listOf(
            "/search/tv?query=$encoded&language=fr-FR&include_adult=false",
            "/search/movie?query=$encoded&language=fr-FR&include_adult=false"
        ).forEach { endpoint ->
            val res = tmdbGet(endpoint, apiKey) ?: return@forEach
            val results = res["results"]?.jsonArray ?: return@forEach
            results.take(8).forEach { elem ->
                val obj = runCatching { elem.jsonObject }.getOrNull() ?: return@forEach
                if (!isTmdbAnimationCandidate(obj)) return@forEach
                obj["id"]?.jsonPrimitive?.intOrNull?.takeIf { it > 0 }?.let(ids::add)
                listOf("title", "original_title", "name", "original_name").forEach { field ->
                    obj[field]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.length >= 2 }?.let(titles::add)
                }
            }
        }
        return ids to titles
    }

    private fun fetchExternalAliasesFromAniList(query: String): Set<String> {
        val gql = """
            query (${'$'}search: String) {
              Page(page: 1, perPage: 6) {
                media(search: ${'$'}search, type: ANIME, sort: POPULARITY_DESC) {
                  title { romaji english native }
                  synonyms
                }
              }
            }
        """.trimIndent()
        val payload = buildJsonObject {
            put("query", gql)
            put("variables", buildJsonObject {
                put("search", query)
            })
        }.toString()

        return runCatching {
            val body = aniListGraphQlPost(payload) ?: return emptySet()

            val mediaArr = jsonParser.parseToJsonElement(body)
                .jsonObject["data"]?.jsonObject
                ?.get("Page")?.jsonObject
                ?.get("media")?.jsonArray ?: return emptySet()

            val titles = LinkedHashSet<String>()
            mediaArr.forEach { elem ->
                val obj = runCatching { elem.jsonObject }.getOrNull() ?: return@forEach
                val titleObj = obj["title"]?.jsonObject
                listOf("romaji", "english", "native").forEach { key ->
                    titleObj?.get(key)?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.length >= 2 }?.let(titles::add)
                }
                obj["synonyms"]?.jsonArray?.forEach { syn ->
                    syn.jsonPrimitive.contentOrNull?.trim()?.takeIf { it.length >= 2 }?.let(titles::add)
                }
            }
            titles
        }.getOrDefault(emptySet())
    }

    /**
     * Fallback léger à la demande (TMDB + AniList) exécuté uniquement quand la recherche locale
     * n'a rien trouvé (≥ 3 caractères), puis mémorisé localement (0 octet aux recherches suivantes).
     */
    suspend fun searchWithExternalAliasFallback(
        context: Context,
        rawQuery: String,
        localWorks: List<GroupedWork>
    ): List<GroupedWork> = withContext(Dispatchers.IO) {
        val clean = rawQuery.trim()
        val normQuery = SearchAliasResolver.normalizeKey(clean)
        if (normQuery.length < 3) return@withContext emptyList()

        externalAliasCache[normQuery]?.let { return@withContext it }

        val worksPool = if (localWorks.isNotEmpty()) localWorks else loadAllFromRoomAtoZ(context, "tout")
        if (worksPool.isEmpty()) return@withContext emptyList()

        val (tmdbResult, aniTitles) = coroutineScope {
            val tmdbDef = async { runCatching { fetchExternalAliasesFromTmdb(clean) }.getOrDefault(emptySet<Int>() to emptySet()) }
            val aniDef = async { runCatching { fetchExternalAliasesFromAniList(clean) }.getOrDefault(emptySet()) }
            tmdbDef.await() to aniDef.await()
        }

        val matchedTmdbIds = tmdbResult.first
        val candidateNorms = (tmdbResult.second + aniTitles)
            .map { SearchAliasResolver.normalizeKey(it) }
            .filter { it.length >= 2 }
            .toSet()

        if (matchedTmdbIds.isEmpty() && candidateNorms.isEmpty()) {
            return@withContext emptyList()
        }

        val scored = worksPool.mapNotNull { work ->
            var score = 0
            if (work.tmdbId != null && matchedTmdbIds.contains(work.tmdbId)) {
                score = 100
            } else {
                val workKeys = listOfNotNull(work.titreSerie, work.originalTitle)
                    .map { SearchAliasResolver.normalizeKey(it) }
                    .filter { it.length >= 2 }
                for (wk in workKeys) {
                    if (candidateNorms.contains(wk)) {
                        score = maxOf(score, 95)
                        break
                    }
                    if (wk.length >= 5 && candidateNorms.any { cand -> cand.length >= 5 && (wk.contains(cand) || cand.contains(wk)) }) {
                        score = maxOf(score, 72)
                    }
                }
            }
            if (score > 0) work to score else null
        }
            .sortedWith(
                compareByDescending<Pair<GroupedWork, Int>> { it.second }
                    .thenBy { it.first.titreSerie.length }
                    .thenByDescending { it.first.rating }
            )
            .map { it.first }
            .distinctBy { it.id }
            .take(40)

        if (scored.isNotEmpty()) {
            val db = AppDatabase.getDatabase(context)
            scored.take(8).forEach { matchedWork ->
                SearchAliasResolver.recordLearnedAlias(context, matchedWork.id, clean)
                if (matchedWork.originalTitle.isNullOrBlank()) {
                    runCatching {
                        db.cachedWorkDao().updateOriginalTitleIfBlank(matchedWork.id, clean)
                    }
                }
            }
        }

        externalAliasCache[normQuery] = scored
        scored
    }

    suspend fun syncBatchToRoom(context: Context, works: List<GroupedWork>) = withContext(Dispatchers.IO) {
        if (works.isEmpty()) return@withContext
        val db = AppDatabase.getDatabase(context)
        val existingById = runCatching {
            db.cachedWorkDao().getAllAtoZ().associateBy { it.id }
        }.getOrDefault(emptyMap())
        val entities = works.map { work ->
            val prev = existingById[work.id]
            work.copy(
                posterUrl = work.posterUrl.ifBlank { prev?.posterUrl.orEmpty() },
                backdropUrl = work.backdropUrl.ifBlank { prev?.backdropUrl.orEmpty() },
                synopsis = work.synopsis.ifBlank { prev?.synopsis.orEmpty() },
                tmdbId = work.tmdbId ?: prev?.tmdbId
            ).toCachedEntity()
        }
        entities.chunked(500).forEach { chunk ->
            db.cachedWorkDao().insertAll(chunk)
        }
    }

    suspend fun mergeMatchingTmdbWorksInRoom(
        context: Context,
        resolvedWork: GroupedWork,
        currentCatalog: List<GroupedWork>
    ): Pair<GroupedWork, List<GroupedWork>> = withContext(Dispatchers.IO) {
        val resolvedTmdbId = resolvedWork.tmdbId?.takeIf { it > 0 }
            ?: return@withContext resolvedWork to currentCatalog

        val matchingDuplicates = currentCatalog.filter {
            it.id != resolvedWork.id &&
                it.type == resolvedWork.type &&
                it.tmdbId == resolvedTmdbId
        }
        if (matchingDuplicates.isEmpty()) {
            return@withContext resolvedWork to currentCatalog
        }

        val db = AppDatabase.getDatabase(context)
        val enrichedCatalog = currentCatalog.map { item ->
            when {
                item.id == resolvedWork.id -> resolvedWork
                item.type == resolvedWork.type && item.tmdbId == resolvedTmdbId -> {
                    val cachedEps = runCatching {
                        db.cachedEpisodeDao().getEpisodesForWork(item.id).map { it.toGroupedEpisode() }
                    }.getOrDefault(emptyList())
                    if (cachedEps.isNotEmpty()) {
                        item.copy(episodes = mergeEpisodesList(item.episodes, cachedEps))
                    } else {
                        item
                    }
                }
                else -> item
            }
        }

        val anyDupUncached = matchingDuplicates.any { !it.episodesCached }
        val mergedCatalog = CatalogNormalization.mergeWorksByIdentity(enrichedCatalog) { a, b ->
            mergeEpisodesList(a, b)
        }
        val survivorRaw = mergedCatalog.firstOrNull {
            it.type == resolvedWork.type && it.tmdbId == resolvedTmdbId
        } ?: resolvedWork

        val survivor = if (anyDupUncached) {
            survivorRaw.copy(episodesCached = false)
        } else {
            survivorRaw
        }

        val finalCatalog = mergedCatalog.map { item ->
            if (item.id == survivor.id) {
                survivor.copy(
                    episodes = emptyList(),
                    episodesCached = survivor.episodesCached,
                    cachedEpisodesCount = maxOf(survivor.cachedEpisodesCount, survivor.episodes.size)
                )
            } else {
                item
            }
        }

        val removedIds = currentCatalog.map { it.id }.toSet() - finalCatalog.map { it.id }.toSet()
        runCatching {
            db.cachedWorkDao().insertAll(listOf(survivor.toCachedEntity()))
            if (anyDupUncached) {
                db.cachedEpisodeDao().deleteForWork(survivor.id)
                db.cachedWorkDao().updateEpisodesCachedMeta(
                    id = survivor.id,
                    totalEpisodes = maxOf(survivor.cachedEpisodesCount, survivor.episodes.size),
                    seasonsCount = survivor.seasons.size.coerceAtLeast(1),
                    episodesCached = false
                )
            } else if (survivor.episodes.isNotEmpty()) {
                db.cachedEpisodeDao().deleteForWork(survivor.id)
                survivor.episodes.map { it.toCachedEntity(survivor.id) }
                    .chunked(200)
                    .forEach { db.cachedEpisodeDao().insertEpisodes(it) }
                db.cachedWorkDao().updateEpisodesCachedMeta(
                    id = survivor.id,
                    totalEpisodes = survivor.episodes.size,
                    seasonsCount = survivor.seasons.size.coerceAtLeast(1),
                    episodesCached = true
                )
            }
            removedIds.forEach { oldId ->
                db.cachedEpisodeDao().deleteForWork(oldId)
                db.cachedWorkDao().deleteById(oldId)
            }
            persistWorkAliases(context, listOf(survivor))
        }

        survivor to finalCatalog
    }

    suspend fun loadAllFromRoomAtoZ(
        context: Context,
        mediaType: String = "tout"
    ): List<GroupedWork> = withContext(Dispatchers.IO) {
        val db = AppDatabase.getDatabase(context)
        val entities = if (mediaType == "tout") {
            db.cachedWorkDao().getAllAtoZ()
        } else {
            db.cachedWorkDao().getByTypeAtoZ(mediaType)
        }
        entities.map { it.toGroupedWork() }
    }

    suspend fun loadFromRoom(
        context: Context,
        mediaType: String,
        limit: Int = 50,
        offset: Int = 0
    ): List<GroupedWork> = withContext(Dispatchers.IO) {
        val db = AppDatabase.getDatabase(context)
        val entities = if (mediaType == "tout") {
            db.cachedWorkDao().getAllPaged(limit = limit, offset = offset)
        } else {
            db.cachedWorkDao().getByTypePaged(mediaType = mediaType, limit = limit, offset = offset)
        }
        entities.map { it.toGroupedWork() }
    }

    suspend fun searchRoom(
        context: Context,
        query: String,
        mediaType: String,
        limit: Int = 80,
        offset: Int = 0
    ): List<GroupedWork> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isBlank()) return@withContext emptyList()
        val db = AppDatabase.getDatabase(context)
        val entities = if (mediaType == "tout") {
            db.cachedWorkDao().searchAll(query = clean, limit = limit, offset = offset)
        } else {
            db.cachedWorkDao().searchByType(query = clean, mediaType = mediaType, limit = limit, offset = offset)
        }
        entities.map { it.toGroupedWork() }
    }

    suspend fun countRoom(context: Context, mediaType: String): Int = withContext(Dispatchers.IO) {
        val db = AppDatabase.getDatabase(context)
        if (mediaType == "tout") {
            db.cachedWorkDao().countAll()
        } else {
            db.cachedWorkDao().countByType(mediaType)
        }
    }
}
