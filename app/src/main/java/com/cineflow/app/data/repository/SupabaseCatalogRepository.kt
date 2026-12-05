package com.cineflow.app.data.repository

import com.cineflow.app.data.SupabaseManager
import com.cineflow.app.data.model.*
import io.github.jan.supabase.postgrest.from
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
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
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap

private data class EnrichedMetadata(
    val posterUrl: String = "",
    val backdropUrl: String = "",
    val synopsis: String = "",
    val tmdbId: Int? = null,
    val rating: Double? = null,
    val releaseYear: Int? = null
)

class SupabaseCatalogRepository {

    private val jsonParser = Json { ignoreUnknownKeys = true }
    private val metadataCache = ConcurrentHashMap<String, EnrichedMetadata>()

    /**
     * Interroge `public.films` et `public.lecteurs` en parallèle,
     * regroupe les fiches par (titre_serie + saison + episode) pour fusionner
     * les lecteurs VF/VOSTFR et applique les règles de tri strictes.
     */
    suspend fun fetchGroupedCatalog(): List<GroupedWork> = withContext(Dispatchers.IO) {
        val client = SupabaseManager.client
        coroutineScope {
            val filmsDeferred = async {
                client.from("films").select().decodeList<FilmRowDto>()
            }
            val lecteursDeferred = async {
                client.from("lecteurs").select().decodeList<LecteurRowDto>()
            }

            val filmRows = filmsDeferred.await()
            val lecteurRows = lecteursDeferred.await()

            val grouped = groupAndSortWorks(filmRows, lecteurRows)
            enrichWorksWithMetadata(grouped)
        }
    }

    /**
     * Regroupement des épisodes & fusion des lecteurs + règles de tri strictes :
     * - Épisodes : saison ASC -> episode ASC -> cle_tri ASC
     * - Lecteurs : statut (actif avant mort) -> langue (VF > MULTI > VFF > VFQ > VOSTFR > VO > Inconnue) -> nom_serveur ASC
     */
    fun groupAndSortWorks(
        filmRows: List<FilmRowDto>,
        lecteurRows: List<LecteurRowDto>
    ): List<GroupedWork> {
        val lecteursByFilmId = lecteurRows
            .filter { it.urlIframe.isNotBlank() && it.filmId.isNotBlank() }
            .groupBy { it.filmId.trim() }
        val currentYear = Calendar.getInstance().get(Calendar.YEAR)

        val filmsBySeries = filmRows.groupBy { row ->
            (row.titreSerie?.takeIf { it.isNotBlank() }
                ?: row.titre?.takeIf { it.isNotBlank() }
                ?: "Œuvre sans titre").trim().lowercase()
        }

        return filmsBySeries.map { (seriesKey, seriesRows) ->
            val primaryMeta = seriesRows.maxByOrNull { it.rating ?: 0.0 } ?: seriesRows.first()
            val resolvedTitle = (primaryMeta.titreSerie?.takeIf { it.isNotBlank() }
                ?: primaryMeta.titre?.takeIf { it.isNotBlank() }
                ?: "Œuvre sans titre").trim()

            // Agréger les métadonnées depuis toutes les lignes de la série (au cas où une seule fiche porte l'affiche ou tmdb_id)
            val bestPosterRaw = seriesRows.firstNotNullOfOrNull { it.posterUrl?.trim()?.takeIf(String::isNotEmpty) }.orEmpty()
            val bestBackdropRaw = seriesRows.firstNotNullOfOrNull { it.backdropUrl?.trim()?.takeIf(String::isNotEmpty) }.orEmpty()
            val bestPoster = normalizeImageUrl(bestPosterRaw, isBackdrop = false)
            val bestBackdrop = normalizeImageUrl(bestBackdropRaw.ifBlank { bestPosterRaw }, isBackdrop = true)
            val bestSynopsis = seriesRows.firstNotNullOfOrNull { it.synopsis?.trim()?.takeIf(String::isNotEmpty) }.orEmpty()
            val bestOriginalTitle = seriesRows.firstNotNullOfOrNull { it.originalTitle?.trim()?.takeIf(String::isNotEmpty) }
            val bestTmdbId = seriesRows.firstNotNullOfOrNull { it.tmdbId?.takeIf { id -> id > 0 } }
            val bestYear = seriesRows.firstNotNullOfOrNull { it.releaseYear?.takeIf { y -> y > 1900 } } ?: currentYear
            val bestRating = seriesRows.mapNotNull { it.rating }.maxOrNull() ?: 0.0
            val bestGenres = seriesRows.flatMap { it.genres.orEmpty() }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val bestDuration = seriesRows.firstNotNullOfOrNull { it.duration?.trim()?.takeIf(String::isNotEmpty) }

            val episodesByKey = seriesRows.groupBy { row ->
                val s = (row.saison ?: 1).coerceAtLeast(1)
                val e = (row.episode ?: 1).coerceAtLeast(1)
                "${seriesKey}::S${s}E${e}"
            }

            val groupedEpisodes = episodesByKey.map { (epKey, rowsForEpisode) ->
                val epMeta = rowsForEpisode.first()
                val saisonNum = (epMeta.saison ?: 1).coerceAtLeast(1)
                val epNum = (epMeta.episode ?: 1).coerceAtLeast(1)
                val mergedLecteurs = mutableListOf<ResolvedLecteur>()
                val languagesSet = mutableSetOf<LangueCode>()

                for (row in rowsForEpisode) {
                    val rowLang = LangueCode.fromRaw(row.langue)
                    if (rowLang != LangueCode.INCONNUE) {
                        languagesSet.add(rowLang)
                    }

                    val rowLecteurs = lecteursByFilmId[row.id.trim()].orEmpty()
                    for (lec in rowLecteurs) {
                        val resolvedLang = LangueCode.fromRaw(lec.langue ?: row.langue)
                        if (resolvedLang != LangueCode.INCONNUE) {
                            languagesSet.add(resolvedLang)
                        }
                        mergedLecteurs.add(
                            ResolvedLecteur(
                                id = lec.id.trim(),
                                filmId = lec.filmId.trim(),
                                nomServeur = (lec.nomServeur ?: "Serveur").trim(),
                                urlIframe = normalizeStreamUrl(lec.urlIframe),
                                langue = resolvedLang,
                                statut = StatutLecteur.fromRaw(lec.statut),
                                qualite = (lec.qualite ?: "HD").trim()
                            )
                        )
                    }
                }

                val sortedLecteurs = mergedLecteurs
                    .distinctBy { "${it.nomServeur.lowercase()}::${it.urlIframe}" }
                    .sortedWith(
                        compareBy<ResolvedLecteur> { it.statut.priority }
                            .thenBy { it.langue.priority }
                            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.nomServeur }
                    )

                val sortedLanguages = languagesSet.sortedBy { it.priority }

                GroupedEpisode(
                    key = epKey,
                    titreSerie = resolvedTitle,
                    saison = saisonNum,
                    episode = epNum,
                    cleTri = epMeta.cleTri ?: (saisonNum * 10000 + epNum),
                    episodeTitle = epMeta.titre?.takeIf { it.isNotBlank() } ?: "Épisode $epNum",
                    synopsis = epMeta.synopsis?.takeIf { it.isNotBlank() } ?: bestSynopsis,
                    duration = epMeta.duration?.takeIf { it.isNotBlank() } ?: (bestDuration ?: "24 min"),
                    availableLanguages = sortedLanguages,
                    lecteurs = sortedLecteurs
                )
            }.sortedWith(
                compareBy<GroupedEpisode> { it.saison }
                    .thenBy { it.episode }
                    .thenBy { it.cleTri }
            )

            val seasons = groupedEpisodes.map { it.saison }.distinct().sorted()

            GroupedWork(
                id = seriesKey,
                titreSerie = resolvedTitle,
                originalTitle = bestOriginalTitle,
                type = (primaryMeta.type ?: "serie").trim().lowercase(),
                posterUrl = bestPoster,
                backdropUrl = bestBackdrop,
                synopsis = bestSynopsis,
                releaseYear = bestYear,
                rating = bestRating,
                genres = bestGenres,
                duration = bestDuration,
                tmdbId = bestTmdbId,
                seasons = seasons,
                episodes = groupedEpisodes
            )
        }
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
        return title
            .replace(Regex("\\((VF|VOSTFR|VO|MULTI|VFF|VFQ|SUB|DUB)\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\b(Saison|Season|Part|Partie|Cours|Cour)\\s*\\d+\\b", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Enrichit les œuvres en parallèle via TMDB (par `tmdb_id` OU recherche par titre,
     * support v3 API Key & v4 Bearer Token), puis via AniList GraphQL (sans clé API)
     * si l'affiche reste manquante.
     */
    private suspend fun enrichWorksWithMetadata(works: List<GroupedWork>): List<GroupedWork> =
        withContext(Dispatchers.IO) {
            val apiKey = SupabaseManager.tmdbApiKey.trim()
            val semaphore = Semaphore(6)

            coroutineScope {
                works.map { work ->
                    async {
                        val hasAllVisuals = work.posterUrl.isNotBlank() &&
                            work.backdropUrl.isNotBlank() &&
                            work.synopsis.isNotBlank()
                        if (hasAllVisuals) return@async work

                        val cached = metadataCache[work.id]
                        if (cached != null) {
                            return@async applyEnrichedMetadata(work, cached)
                        }

                        semaphore.withPermit {
                            var resolved: EnrichedMetadata? = null

                            if (apiKey.isNotBlank()) {
                                resolved = fetchFromTmdb(work, apiKey)
                            }

                            if (resolved == null || (work.posterUrl.isBlank() && resolved.posterUrl.isBlank())) {
                                val aniList = fetchFromAniList(work)
                                if (aniList != null) {
                                    resolved = EnrichedMetadata(
                                        posterUrl = resolved?.posterUrl?.ifBlank { aniList.posterUrl } ?: aniList.posterUrl,
                                        backdropUrl = resolved?.backdropUrl?.ifBlank { aniList.backdropUrl } ?: aniList.backdropUrl,
                                        synopsis = resolved?.synopsis?.ifBlank { aniList.synopsis } ?: aniList.synopsis,
                                        tmdbId = resolved?.tmdbId,
                                        rating = resolved?.rating ?: aniList.rating,
                                        releaseYear = resolved?.releaseYear ?: aniList.releaseYear
                                    )
                                }
                            }

                            if (resolved != null) {
                                metadataCache[work.id] = resolved
                                applyEnrichedMetadata(work, resolved)
                            } else {
                                work
                            }
                        }
                    }
                }.awaitAll()
            }
        }

    private fun applyEnrichedMetadata(work: GroupedWork, meta: EnrichedMetadata): GroupedWork {
        val finalPoster = work.posterUrl.ifBlank { meta.posterUrl }
        val finalBackdrop = work.backdropUrl.ifBlank { meta.backdropUrl.ifBlank { finalPoster } }
        return work.copy(
            posterUrl = finalPoster,
            backdropUrl = finalBackdrop,
            synopsis = work.synopsis.ifBlank { meta.synopsis },
            tmdbId = work.tmdbId ?: meta.tmdbId,
            rating = if (work.rating > 0.0) work.rating else (meta.rating ?: 0.0),
            releaseYear = meta.releaseYear ?: work.releaseYear
        )
    }

    private fun tmdbGet(pathWithParams: String, apiKey: String): JsonObject? {
        val isBearer = apiKey.length > 40 || apiKey.startsWith("eyJ")
        val fullUrl = if (isBearer) {
            "https://api.themoviedb.org/3$pathWithParams"
        } else {
            val sep = if (pathWithParams.contains("?")) "&" else "?"
            "https://api.themoviedb.org/3$pathWithParams${sep}api_key=${URLEncoder.encode(apiKey, "UTF-8")}"
        }

        return runCatching {
            val conn = (URL(fullUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                setRequestProperty("Accept", "application/json")
                if (isBearer) {
                    setRequestProperty("Authorization", "Bearer $apiKey")
                }
            }
            if (conn.responseCode !in 200..299) {
                conn.disconnect()
                return null
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            jsonParser.parseToJsonElement(body).jsonObject
        }.getOrNull()
    }

    private fun extractTmdbMeta(obj: JsonObject): EnrichedMetadata {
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
            releaseYear = year
        )
    }

    private fun fetchFromTmdb(work: GroupedWork, apiKey: String): EnrichedMetadata? {
        val preferredType = if (work.type == "film" || work.type == "movie") "movie" else "tv"
        val fallbackType = if (preferredType == "movie") "tv" else "movie"

        // 1. Si tmdb_id est renseigné dans Supabase
        val tmdbId = work.tmdbId
        if (tmdbId != null && tmdbId > 0) {
            val byId = tmdbGet("/$preferredType/$tmdbId?language=fr-FR", apiKey)
                ?: tmdbGet("/$fallbackType/$tmdbId?language=fr-FR", apiKey)
            if (byId != null) {
                return extractTmdbMeta(byId)
            }
        }

        // 2. Sinon recherche automatique par titre sur TMDB
        val candidates = listOfNotNull(
            cleanTitleForSearch(work.titreSerie).takeIf { it.isNotBlank() },
            work.originalTitle?.let(::cleanTitleForSearch)?.takeIf { it.isNotBlank() }
        ).distinct()

        for (queryTitle in candidates) {
            val encoded = URLEncoder.encode(queryTitle, "UTF-8")
            val searchEndpoints = listOf(
                "/search/$preferredType?query=$encoded&language=fr-FR&include_adult=false",
                "/search/multi?query=$encoded&language=fr-FR&include_adult=false"
            )
            for (endpoint in searchEndpoints) {
                val res = tmdbGet(endpoint, apiKey) ?: continue
                val results = res["results"]?.jsonArray ?: continue
                val firstWithPoster = results
                    .mapNotNull { runCatching { it.jsonObject }.getOrNull() }
                    .firstOrNull { item ->
                        !item["poster_path"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()
                    } ?: results.firstOrNull()?.let { runCatching { it.jsonObject }.getOrNull() }

                if (firstWithPoster != null) {
                    return extractTmdbMeta(firstWithPoster)
                }
            }
        }

        return null
    }

    /**
     * Fallback sans clé API via AniList GraphQL pour garantir des affiches HD sur les animés
     * même si `tmdb_id` ou `TMDB_API_KEY` ne sont pas configurés.
     */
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
            val conn = (URL("https://graphql.anilist.co").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 5000
                readTimeout = 5000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
            }
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) {
                conn.disconnect()
                return null
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()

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

    fun smartSearch(works: List<GroupedWork>, rawQuery: String): List<GroupedWork> {
        val query = rawQuery.trim().lowercase()
        if (query.isEmpty()) return works

        fun computeScore(work: GroupedWork): Int {
            val title = work.titreSerie.lowercase()
            val orig = work.originalTitle?.lowercase().orEmpty()

            if (title == query || orig == query) return 100
            if (title.startsWith(query) || orig.startsWith(query)) return 80

            val words = "$title $orig".split(Regex("[\\s:,\\-!?]+"))
            if (words.any { it.startsWith(query) }) return 60

            if (title.contains(query) || orig.contains(query)) return 40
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
}
