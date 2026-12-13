package com.cineflow.app.data.repository

import com.cineflow.app.data.model.GroupedEpisode
import com.cineflow.app.data.model.GroupedWork
import java.text.Normalizer

data class SeriesTitleInfo(
    val canonicalTitle: String,
    val impliedSeason: Int?,
    val rawVariants: List<String>
)

data class SeasonEpisodeInfo(
    val saison: Int,
    val episode: Int,
    val isParentEntry: Boolean
)

/**
 * Moteur pur de normalisation, déduplication et regroupement des fiches MediaIndex / Supabase :
 * - Supprime les répétitions scraper ("Tokyo Revengers 4 - Tokyo Revengers 4" -> "Tokyo Revengers 4" -> "Tokyo Revengers")
 * - Supprime les préfixes/suffixes parasites ("Regarder gratuitement...", "(VOSTFR)", etc.)
 * - Détecte le numéro de saison implicite en fin de titre ("Tokyo Revengers 4" -> S04) sans casser "Mob Psycho 100" ni "Kaiju No. 8"
 * - Gère les fiches parentes (saison = 0, episode = 0) sans créer d'épisode 0 cassé
 * - Fusionne les œuvres partageant la même clé normalisée ou le même tmdbId
 */
object CatalogNormalization {

    private val SCRAPER_PREFIX_REGEX = Regex(
        "^(?:regarder\\s+gratuitement(?:\\s+en\\s+streaming)?|regarder(?:\\s+en\\s+streaming)?|voir(?:\\s+en\\s+streaming)?|streaming(?:\\s+vf|\\s+vostfr)?|telecharger|télécharger)\\s*[:\\-–—]?\\s*",
        RegexOption.IGNORE_CASE
    )

    private val BRACKET_TAG_REGEX = Regex(
        "\\[(?:VF|VOSTFR|VO|MULTI|VFF|VFQ|SUB|DUB|HD|FHD|4K|1080P|720P|480P|STREAMING|ANIME|ANIMÉ|\\d{4})\\]",
        RegexOption.IGNORE_CASE
    )

    private val PAREN_TAG_REGEX = Regex(
        "\\((?:VF|VOSTFR|VO|MULTI|VFF|VFQ|SUB|DUB|HD|FHD|4K|1080P|720P|480P|STREAMING|ANIME|ANIMÉ|\\d{4})\\)",
        RegexOption.IGNORE_CASE
    )

    private val TRAILING_LANG_REGEX = Regex(
        "(?:^|\\s)(?:VF|VOSTFR|MULTI|VFF|VFQ|VO)\\s*$",
        RegexOption.IGNORE_CASE
    )

    private val TRAILING_EPISODE_BLOCK_REGEX = Regex(
        "(?:\\s*[—–\\-:|]+\\s*|\\s+)S\\d{1,2}\\s*E\\d{1,4}.*$",
        RegexOption.IGNORE_CASE
    )

    private val EXPLICIT_SEASON_SUFFIX_REGEX = Regex(
        "(?:\\s*[—–\\-:|]+\\s*|\\s+)(?:Saison|Season|Part|Partie|Cours|Cour|S)\\s*(\\d{1,2})\\s*$",
        RegexOption.IGNORE_CASE
    )

    private val ROMAN_SEASON_SUFFIX_REGEX = Regex(
        "^(.{3,}?)\\s+(II|III|IV|V)\\s*$"
    )

    // Détecte un numéro de saison isolé en fin de titre (ex: "Tokyo Revengers 4", "The Apothecary Diaries 3")
    private val TRAILING_NUMBER_REGEX = Regex("^(.{3,}?)\\s+(\\d{1,2})\\s*$")

    private val PROTECTED_NUMBER_PREFIX_REGEX = Regex(
        "(?:no\\.?|n°|num(?:ero|éro)?|vol\\.?|tome|chap(?:itre)?|type|code|area|zone|#)\\s*$",
        RegexOption.IGNORE_CASE
    )

    private val SEPARATOR_SPLIT_REGEX = Regex("\\s+(?:—|–|−|-|:|\\|)\\s+")

    fun cleanTitleNoise(raw: String): String {
        var clean = raw
            .replace('\u00A0', ' ')
            .replace("—", "-")
            .replace("–", "-")
            .replace("−", "-")
            .trim()
        if (clean.isEmpty()) return ""

        clean = clean.replace(SCRAPER_PREFIX_REGEX, "").trim()
        clean = clean.replace(BRACKET_TAG_REGEX, " ")
            .replace(PAREN_TAG_REGEX, " ")
            .replace(TRAILING_EPISODE_BLOCK_REGEX, "")
            .replace(TRAILING_LANG_REGEX, "")
            .replace(Regex("\\s+"), " ")
            .trim()

        clean = deduplicateRepeatedTitle(clean)
        clean = clean.replace(TRAILING_LANG_REGEX, "")
            .replace(Regex("[\\-:|]+\\s*$"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

        return clean
    }

    /**
     * Élimine les répétitions de type "Tokyo Revengers 4 - Tokyo Revengers 4"
     * ou "The Apothecary Diaries 3 - The Apothecary Diaries 3".
     */
    fun deduplicateRepeatedTitle(raw: String): String {
        var clean = raw.trim()
        if (clean.isEmpty()) return ""

        val parts = clean.split(SEPARATOR_SPLIT_REGEX)
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (parts.size >= 2) {
            val firstNorm = normalizeSeriesGroupingKey(parts[0])
            val secondNorm = normalizeSeriesGroupingKey(parts[1])
            if (firstNorm.isNotEmpty() && secondNorm.isNotEmpty()) {
                if (firstNorm == secondNorm ||
                    secondNorm.startsWith(firstNorm) ||
                    firstNorm.startsWith(secondNorm)
                ) {
                    val best = if (parts[0].length >= parts[1].length) parts[0] else parts[1]
                    val rest = parts.drop(2)
                    clean = if (rest.isEmpty()) best else "$best - ${rest.joinToString(" - ")}"
                }
            }
        }
        return clean.trim()
    }

    fun normalizeSeriesGroupingKey(raw: String): String {
        val decomposed = Normalizer.normalize(raw.trim().lowercase(), Normalizer.Form.NFD)
        return decomposed
            .replace(Regex("[\\p{InCombiningDiacriticalMarks}]"), "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Extrait le titre canonique de la série parente et l'éventuelle saison implicite.
     * Ex: "Tokyo Revengers 4 - Tokyo Revengers 4" -> canonicalTitle = "Tokyo Revengers", impliedSeason = 4.
     * Ex: "The Apothecary Diaries 3 - The Apothecary Diaries 3" -> canonicalTitle = "The Apothecary Diaries", impliedSeason = 3.
     */
    fun extractSeriesTitleAndImpliedSeason(
        titreSerieRaw: String?,
        titreRaw: String?,
        mediaType: String
    ): SeriesTitleInfo {
        val rawVariants = LinkedHashSet<String>()
        titreSerieRaw?.trim()?.takeIf { it.isNotEmpty() }?.let(rawVariants::add)

        val cleanedBase = cleanTitleNoise(titreSerieRaw.orEmpty())
            .ifBlank { cleanTitleNoise(titreRaw.orEmpty()) }
            .ifBlank { "Œuvre sans titre" }

        rawVariants.add(cleanedBase)

        val isFilm = mediaType.trim().lowercase() in setOf("film", "movie")
        if (isFilm) {
            return SeriesTitleInfo(
                canonicalTitle = cleanedBase,
                impliedSeason = null,
                rawVariants = rawVariants.toList()
            )
        }

        var working = cleanedBase
        var impliedSeason: Int? = null

        val explicitMatch = EXPLICIT_SEASON_SUFFIX_REGEX.find(working)
        if (explicitMatch != null) {
            val foundS = explicitMatch.groupValues[1].toIntOrNull()
            if (foundS != null && foundS in 1..25) {
                impliedSeason = foundS
                val stripped = working.removeRange(explicitMatch.range).trim()
                if (stripped.length >= 2) {
                    working = stripped
                }
            }
        }

        if (impliedSeason == null) {
            val numMatch = TRAILING_NUMBER_REGEX.find(working)
            if (numMatch != null) {
                val prefix = numMatch.groupValues[1].trim()
                val num = numMatch.groupValues[2].toIntOrNull()
                if (num != null && num in 2..20 && !PROTECTED_NUMBER_PREFIX_REGEX.containsMatchIn(prefix)) {
                    impliedSeason = num
                    working = prefix
                }
            }
        }

        working = working.replace(Regex("[\\-:|]+\\s*$"), "").trim().ifBlank { cleanedBase }
        rawVariants.add(working)

        return SeriesTitleInfo(
            canonicalTitle = working,
            impliedSeason = impliedSeason,
            rawVariants = rawVariants.toList()
        )
    }

    fun buildCanonicalWorkId(mediaType: String, canonicalTitle: String): String {
        val normType = when (mediaType.trim().lowercase()) {
            "film", "movie" -> "film"
            "anime", "animé" -> "anime"
            else -> "serie"
        }
        val key = normalizeSeriesGroupingKey(canonicalTitle).ifBlank { canonicalTitle.trim().lowercase() }
        return "$normType::$key"
    }

    fun extractSeasonEpisodeInfo(
        titreRaw: String?,
        codeEpisodeRaw: String?,
        explicitSeason: Int?,
        explicitEpisode: Int?,
        impliedSeasonFromSeries: Int?,
        isFilm: Boolean
    ): SeasonEpisodeInfo {
        var s = explicitSeason?.takeIf { it > 0 } ?: 0
        var e = explicitEpisode?.takeIf { it > 0 } ?: 0

        val combinedCodeOrTitle = listOfNotNull(codeEpisodeRaw, titreRaw)
        for (source in combinedCodeOrTitle) {
            val seMatch = Regex("\\bS(\\d{1,2})\\s*E(\\d{1,4})\\b", RegexOption.IGNORE_CASE).find(source)
            if (seMatch != null) {
                val titleS = seMatch.groupValues[1].toIntOrNull() ?: 0
                val titleE = seMatch.groupValues[2].toIntOrNull() ?: 0
                if (titleS > 0 && (s == 0 || (s == 1 && titleS > 1))) {
                    s = titleS
                }
                if (titleE > 0 && (e == 0 || (e == 1 && titleE > 1))) {
                    e = titleE
                }
            }
        }

        if (e == 0 && !titreRaw.isNullOrBlank()) {
            val epMatch = Regex(
                "(?:\\b(?:Episode|Épisode|Ep|Ép)\\.?\\s*|-\\s*)(\\d{1,4})(?=\\s*(?:$|VF|VOSTFR|MULTI|VFF|VFQ|VO|\\[|\\(|-))",
                RegexOption.IGNORE_CASE
            ).find(titreRaw)
            val parsedEp = epMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
            if (parsedEp in 1..2500) {
                e = parsedEp
            }
        }

        if (!isFilm && impliedSeasonFromSeries != null && impliedSeasonFromSeries in 2..25 && s <= 1) {
            s = impliedSeasonFromSeries
        }

        val isParentEntry = !isFilm &&
            explicitSeason == 0 &&
            explicitEpisode == 0 &&
            e == 0

        if (isParentEntry) {
            return SeasonEpisodeInfo(saison = 0, episode = 0, isParentEntry = true)
        }

        return SeasonEpisodeInfo(
            saison = if (s > 0) s else 1,
            episode = if (e > 0) e else 1,
            isParentEntry = false
        )
    }

    fun cleanEpisodeDisplayTitle(
        rawEpisodeTitle: String?,
        seriesTitle: String,
        saison: Int,
        episode: Int,
        workType: String
    ): String {
        if (workType == "film") {
            return cleanTitleNoise(rawEpisodeTitle.orEmpty()).ifBlank { seriesTitle }
        }
        val raw = rawEpisodeTitle?.trim().orEmpty()
        if (raw.isBlank()) return "Épisode $episode"

        var cleaned = deduplicateRepeatedTitle(raw)
        val normSeries = normalizeSeriesGroupingKey(seriesTitle)
        val normCleaned = normalizeSeriesGroupingKey(cleaned)

        // Si le titre de l'épisode est juste "<Nom Série> <Saison?> - <Ep> <Langue>" -> "Épisode X"
        if (normSeries.isNotEmpty() && normCleaned.startsWith(normSeries)) {
            val withoutSeries = cleaned.replace(
                Regex("^${Regex.escape(seriesTitle)}(?:\\s+\\d{1,2})?(?:\\s*[-—–:|]+\\s*)?", RegexOption.IGNORE_CASE),
                ""
            ).trim()
            val cleanRemainder = cleanTitleNoise(withoutSeries)
            if (cleanRemainder.isBlank() ||
                cleanRemainder.matches(Regex("^\\d{1,4}$")) ||
                cleanRemainder.matches(Regex("^S\\d{1,2}\\s*E\\d{1,4}$", RegexOption.IGNORE_CASE)) ||
                cleanRemainder.matches(Regex("^(?:Episode|Épisode|Ep|Ép)\\.?\\s*\\d{1,4}$", RegexOption.IGNORE_CASE))
            ) {
                return "Épisode $episode"
            }
            return cleanRemainder
        }

        return cleaned.ifBlank { "Épisode $episode" }
    }

    fun buildTmdbSearchCandidates(titreSerie: String, originalTitle: String?): List<String> {
        val rawCandidates = listOfNotNull(
            titreSerie.takeIf { it.isNotBlank() },
            originalTitle?.takeIf { it.isNotBlank() }
        )
        val expanded = mutableListOf<String>()
        for (raw in rawCandidates) {
            val cleaned = cleanTitleNoise(raw)
            if (cleaned.isNotBlank()) expanded.add(cleaned)

            val explicitStripped = cleaned.replace(EXPLICIT_SEASON_SUFFIX_REGEX, "").trim()
            if (explicitStripped.length >= 3 && explicitStripped != cleaned) {
                expanded.add(explicitStripped)
            }

            val numMatch = TRAILING_NUMBER_REGEX.find(explicitStripped.ifBlank { cleaned })
            if (numMatch != null) {
                val prefix = numMatch.groupValues[1].trim()
                val num = numMatch.groupValues[2].toIntOrNull()
                if (num != null && num in 2..20 && !PROTECTED_NUMBER_PREFIX_REGEX.containsMatchIn(prefix)) {
                    expanded.add(prefix)
                }
            }

            val romanMatch = ROMAN_SEASON_SUFFIX_REGEX.find(explicitStripped.ifBlank { cleaned })
            if (romanMatch != null) {
                expanded.add(romanMatch.groupValues[1].trim())
            }

            val beforeColon = cleaned.substringBefore(":").substringBefore(" - ").trim()
            if (beforeColon.length >= 3 && beforeColon != cleaned) {
                expanded.add(beforeColon)
            }
        }
        return expanded.distinct()
    }

    fun qualityPriority(qualite: String?): Int {
        val q = qualite?.trim()?.lowercase().orEmpty()
        return when {
            q.contains("4k") || q.contains("2160") -> 0
            q.contains("1080") -> 1
            q.contains("720") -> 2
            q == "hd" -> 3
            q.contains("480") -> 4
            q == "sd" -> 5
            q.contains("360") -> 6
            q.contains("240") -> 7
            else -> 8
        }
    }

    /**
     * Fusionne les fiches partageant le même ID canonique ou le même `tmdbId` (> 0).
     */
    fun mergeWorksByIdentity(
        works: List<GroupedWork>,
        episodeMerger: (List<GroupedEpisode>, List<GroupedEpisode>) -> List<GroupedEpisode>
    ): List<GroupedWork> {
        if (works.size <= 1) return works

        val byIdentity = LinkedHashMap<String, GroupedWork>()
        val keyByTmdb = HashMap<String, String>()

        for (w in works) {
            val tmdbKey = w.tmdbId?.takeIf { it > 0 }?.let { "${w.type}::tmdb::$it" }
            val existingKey = tmdbKey?.let { keyByTmdb[it] } ?: w.id
            val prev = byIdentity[existingKey]
            if (prev == null) {
                byIdentity[existingKey] = w
                if (tmdbKey != null) keyByTmdb[tmdbKey] = existingKey
            } else {
                val mergedEps = episodeMerger(prev.episodes, w.episodes)
                val mergedSeasons = (prev.seasons + w.seasons + mergedEps.map { it.saison })
                    .filter { it > 0 }
                    .distinct()
                    .sorted()
                    .ifEmpty { listOf(1) }
                val preferredTitle = if (prev.titreSerie.length <= w.titreSerie.length && !prev.titreSerie.contains(" - ")) {
                    prev.titreSerie
                } else {
                    w.titreSerie
                }
                val mergedWork = prev.copy(
                    titreSerie = preferredTitle,
                    originalTitle = prev.originalTitle ?: w.originalTitle ?: w.titreSerie.takeIf { it != preferredTitle },
                    posterUrl = prev.posterUrl.ifBlank { w.posterUrl },
                    backdropUrl = prev.backdropUrl.ifBlank { w.backdropUrl },
                    synopsis = prev.synopsis.ifBlank { w.synopsis },
                    releaseYear = if (prev.hasExplicitYear || !w.hasExplicitYear) prev.releaseYear else w.releaseYear,
                    hasExplicitYear = prev.hasExplicitYear || w.hasExplicitYear,
                    rating = maxOf(prev.rating, w.rating),
                    tmdbId = prev.tmdbId ?: w.tmdbId,
                    genres = prev.genres.ifEmpty { w.genres },
                    seasons = mergedSeasons,
                    episodes = mergedEps,
                    episodesCached = prev.episodesCached && w.episodesCached,
                    cachedEpisodesCount = maxOf(prev.cachedEpisodesCount, maxOf(w.cachedEpisodesCount, mergedEps.size)),
                    aliases = (prev.aliases + w.aliases + listOf(prev.titreSerie, w.titreSerie))
                        .map { it.trim() }
                        .filter { it.length >= 2 }
                        .distinct()
                )
                byIdentity[existingKey] = mergedWork
                if (tmdbKey != null) keyByTmdb[tmdbKey] = existingKey
            }
        }
        return byIdentity.values.toList()
    }
}
