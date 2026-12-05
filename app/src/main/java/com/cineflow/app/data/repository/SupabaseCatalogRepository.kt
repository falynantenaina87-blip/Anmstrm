package com.cineflow.app.data.repository

import com.cineflow.app.data.SupabaseManager
import com.cineflow.app.data.model.*
import io.github.jan.supabase.postgrest.from
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar

class SupabaseCatalogRepository {

    private val jsonParser = Json { ignoreUnknownKeys = true }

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
            enrichWorksWithTmdb(grouped)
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
        val lecteursByFilmId = lecteurRows.groupBy { it.filmId.trim() }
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
                                id = lec.id,
                                filmId = lec.filmId,
                                nomServeur = (lec.nomServeur ?: "Serveur").trim(),
                                urlIframe = lec.urlIframe.trim(),
                                langue = resolvedLang,
                                statut = StatutLecteur.fromRaw(lec.statut),
                                qualite = (lec.qualite ?: "HD").trim()
                            )
                        )
                    }
                }

                val sortedLecteurs = mergedLecteurs.sortedWith(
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
                    synopsis = epMeta.synopsis ?: primaryMeta.synopsis.orEmpty(),
                    duration = epMeta.duration ?: "24 min",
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
                originalTitle = primaryMeta.originalTitle,
                type = (primaryMeta.type ?: "serie").lowercase(),
                posterUrl = primaryMeta.posterUrl.orEmpty(),
                backdropUrl = primaryMeta.backdropUrl ?: primaryMeta.posterUrl.orEmpty(),
                synopsis = primaryMeta.synopsis.orEmpty(),
                releaseYear = primaryMeta.releaseYear ?: currentYear,
                rating = primaryMeta.rating ?: 0.0,
                genres = primaryMeta.genres.orEmpty(),
                duration = primaryMeta.duration,
                tmdbId = primaryMeta.tmdbId,
                seasons = seasons,
                episodes = groupedEpisodes
            )
        }
    }

    private suspend fun enrichWorksWithTmdb(works: List<GroupedWork>): List<GroupedWork> =
        withContext(Dispatchers.IO) {
            val apiKey = SupabaseManager.tmdbApiKey
            if (apiKey.isBlank()) return@withContext works

            works.map { work ->
                val tmdbId = work.tmdbId ?: return@map work
                if (work.posterUrl.isNotBlank() && work.backdropUrl.isNotBlank() && work.synopsis.isNotBlank()) {
                    return@map work
                }
                runCatching {
                    val mediaType = if (work.type == "film") "movie" else "tv"
                    val endpoint = "https://api.themoviedb.org/3/$mediaType/$tmdbId?api_key=$apiKey&language=fr-FR"
                    val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 5000
                        readTimeout = 5000
                    }
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val obj = jsonParser.parseToJsonElement(body).jsonObject
                    val posterPath = obj["poster_path"]?.jsonPrimitive?.content.orEmpty()
                    val backdropPath = obj["backdrop_path"]?.jsonPrimitive?.content.orEmpty()
                    val overview = obj["overview"]?.jsonPrimitive?.content.orEmpty()

                    work.copy(
                        posterUrl = work.posterUrl.ifBlank {
                            if (posterPath.isNotBlank()) "https://image.tmdb.org/t/p/w500$posterPath" else ""
                        },
                        backdropUrl = work.backdropUrl.ifBlank {
                            if (backdropPath.isNotBlank()) "https://image.tmdb.org/t/p/w1280$backdropPath" else ""
                        },
                        synopsis = work.synopsis.ifBlank { overview }
                    )
                }.getOrDefault(work)
            }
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
