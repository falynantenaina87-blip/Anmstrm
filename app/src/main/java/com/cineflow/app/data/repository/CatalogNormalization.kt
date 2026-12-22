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

    private val PAREN_OR_BRACKET_SEASON_REGEX = Regex(
        "(?:\\s*)[\\(\\[]\\s*(?:Saison|Season|Part|Partie|Cours|Cour|S)\\s*(\\d{1,2})\\s*[\\)\\]]\\s*$",
        RegexOption.IGNORE_CASE
    )

    private val PAREN_SEASON_INLINE_REGEX = Regex(
        "[\\(\\[]\\s*(?:Saison|Season|Part|Partie|Cours|Cour)\\s*\\d{1,2}\\s*[\\)\\]]",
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

    private val ORDINAL_SEASON_SUFFIX_REGEX = Regex(
        "(?:\\s*[—–\\-:|]+\\s*|\\s+)(first|1st|second|2nd|third|3rd|fourth|4th|fifth|5th|sixth|6th|seventh|7th|eighth|8th|ninth|9th|tenth|10th)\\s+season\\s*$",
        RegexOption.IGNORE_CASE
    )

    private val FINAL_SEASON_SUFFIX_REGEX = Regex(
        "(?:\\s*[—–\\-:|]+\\s*|\\s+)(?:the\\s+)?final\\s+season\\s*$",
        RegexOption.IGNORE_CASE
    )

    private val ACT_SEASON_SUFFIX_REGEX = Regex(
        "(?:\\s*[—–\\-:|]+\\s*|\\s+)Act\\s*(II|III|IV|V|[2-9]|1\\d)\\s*$",
        RegexOption.IGNORE_CASE
    )

    private val ROMAN_SEASON_SUFFIX_REGEX = Regex(
        "^(.{3,}?)\\s+(II|III|IV|V)\\s*$"
    )

    private val DOUBLE_EPISODE_X_REGEX = Regex(
        "\\b(\\d{2,3})\\s*[xX]\\s*(\\d{2,3})\\b"
    )

    // Détecte un numéro de saison isolé en fin de titre (ex: "Tokyo Revengers 4", "The Apothecary Diaries 3")
    private val TRAILING_NUMBER_REGEX = Regex("^(.{3,}?)\\s+(\\d{1,2})\\s*$")

    private val PROTECTED_NUMBER_PREFIX_REGEX = Regex(
        "(?:no\\.?|n°|num(?:ero|éro)?|vol\\.?|tome|chap(?:itre)?|type|code|area|zone|#)\\s*$",
        RegexOption.IGNORE_CASE
    )

    private val SEPARATOR_SPLIT_REGEX = Regex("\\s+(?:—|–|−|-|:|\\|)\\s+")

    fun normalizeTypography(raw: String): String {
        return raw
            .replace('\u00A0', ' ')
            .replace('\u2018', '\'')
            .replace('\u2019', '\'')
            .replace('\u02BC', '\'')
            .replace('\u2032', '\'')
            .replace('`', '\'')
            .replace('´', '\'')
            .replace('\u201C', '"')
            .replace('\u201D', '"')
            .replace("—", "-")
            .replace("–", "-")
            .replace("−", "-")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun cleanTitleNoise(raw: String): String {
        var clean = normalizeTypography(raw)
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
        var clean = normalizeTypography(raw)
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
        val normalizedQuotes = normalizeTypography(raw).lowercase()
        val decomposed = Normalizer.normalize(normalizedQuotes, Normalizer.Form.NFD)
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

        val (stripped, foundS) = stripTrailingSeasonNumber(cleanedBase)
        val working = stripped.replace(Regex("[\\-:|]+\\s*$"), "").trim().ifBlank { cleanedBase }
        rawVariants.add(working)

        return SeriesTitleInfo(
            canonicalTitle = working,
            impliedSeason = foundS,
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
        var hasExplicitSeCode = false
        for (source in combinedCodeOrTitle) {
            val seMatch = Regex("\\bS(\\d{1,2})\\s*E(\\d{1,4})\\b", RegexOption.IGNORE_CASE).find(source)
            if (seMatch != null) {
                hasExplicitSeCode = true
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

        // Garde-fou doubles épisodes (ex: "052x053", "068x069" parsés à tort en S52E53 par un scraper)
        if (!isFilm) {
            for (source in combinedCodeOrTitle) {
                val xMatch = DOUBLE_EPISODE_X_REGEX.find(source) ?: continue
                val a = xMatch.groupValues[1].toIntOrNull() ?: continue
                val b = xMatch.groupValues[2].toIntOrNull() ?: continue
                if (a >= 1 && b in (a + 1)..(a + 2)) {
                    val looksLikeScraperMisparse = (s == a && e == b) || (!hasExplicitSeCode && s == 0 && e == 0)
                    if (looksLikeScraperMisparse) {
                        s = impliedSeasonFromSeries?.takeIf { it in 1..25 } ?: 1
                        e = a
                        break
                    }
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
        workType: String,
        alternateSeriesTitles: List<String> = emptyList()
    ): String {
        if (workType == "film") {
            return cleanTitleNoise(rawEpisodeTitle.orEmpty()).ifBlank { seriesTitle }
        }
        val raw = rawEpisodeTitle?.trim().orEmpty()
        if (raw.isBlank()) return "Épisode $episode"

        var cleaned = deduplicateRepeatedTitle(raw)
        val candidates = (listOf(seriesTitle) + alternateSeriesTitles)
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinct()
            .sortedByDescending { it.length }

        for (candidate in candidates) {
            val normCand = normalizeSeriesGroupingKey(candidate)
            val normCleaned = normalizeSeriesGroupingKey(cleaned)
            if (normCand.isNotEmpty() && normCleaned.startsWith(normCand)) {
                var withoutSeries = cleaned.replace(
                    Regex("^${Regex.escape(candidate)}(?:\\s+\\d{1,2})?", RegexOption.IGNORE_CASE),
                    ""
                )
                withoutSeries = withoutSeries
                    .replace(PAREN_SEASON_INLINE_REGEX, " ")
                    .replace(Regex("^\\s*(?:[-—–:|]+\\s*)?"), "")
                    .trim()
                val cleanRemainder = cleanTitleNoise(withoutSeries)
                    .replace(PAREN_SEASON_INLINE_REGEX, " ")
                    .replace(Regex("^\\s*(?:[-—–:|]+\\s*)?"), "")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                if (cleanRemainder.isBlank() ||
                    cleanRemainder.matches(Regex("^\\d{1,4}$")) ||
                    cleanRemainder.matches(Regex("^S\\d{1,2}\\s*E\\d{1,4}$", RegexOption.IGNORE_CASE)) ||
                    cleanRemainder.matches(Regex("^(?:Episode|Épisode|Ep|Ép)\\.?\\s*\\d{1,4}$", RegexOption.IGNORE_CASE)) ||
                    cleanRemainder.matches(Regex("^(?:VF|VOSTFR|MULTI|VFF|VFQ|VO)$", RegexOption.IGNORE_CASE))
                ) {
                    return "Épisode $episode"
                }
                return cleanRemainder
            }
        }

        val strippedGeneric = cleaned
            .replace(PAREN_SEASON_INLINE_REGEX, " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return strippedGeneric.ifBlank { "Épisode $episode" }
    }

    private fun parseOrdinalSeasonWord(raw: String): Int? = when (raw.lowercase()) {
        "first", "1st" -> 1
        "second", "2nd" -> 2
        "third", "3rd" -> 3
        "fourth", "4th" -> 4
        "fifth", "5th" -> 5
        "sixth", "6th" -> 6
        "seventh", "7th" -> 7
        "eighth", "8th" -> 8
        "ninth", "9th" -> 9
        "tenth", "10th" -> 10
        else -> null
    }

    private fun parseRomanOrDigitAct(raw: String): Int? = when (raw.uppercase()) {
        "II" -> 2
        "III" -> 3
        "IV" -> 4
        "V" -> 5
        else -> raw.toIntOrNull()
    }

    fun stripTrailingSeasonNumber(title: String): Pair<String, Int?> {
        val cleaned = normalizeTypography(title)
        if (cleaned.isEmpty()) return "" to null

        val parenMatch = PAREN_OR_BRACKET_SEASON_REGEX.find(cleaned)
        if (parenMatch != null) {
            val foundS = parenMatch.groupValues[1].toIntOrNull()
            if (foundS != null && foundS in 1..25) {
                val stripped = cleaned.removeRange(parenMatch.range)
                    .replace(Regex("[\\-:|]+\\s*$"), "")
                    .trim()
                if (stripped.length >= 2) return stripped to foundS
            }
        }

        val explicitMatch = EXPLICIT_SEASON_SUFFIX_REGEX.find(cleaned)
        if (explicitMatch != null) {
            val foundS = explicitMatch.groupValues[1].toIntOrNull()
            if (foundS != null && foundS in 1..25) {
                val stripped = cleaned.removeRange(explicitMatch.range)
                    .replace(Regex("[\\-:|]+\\s*$"), "")
                    .trim()
                if (stripped.length >= 2) return stripped to foundS
            }
        }

        val ordinalMatch = ORDINAL_SEASON_SUFFIX_REGEX.find(cleaned)
        if (ordinalMatch != null) {
            val foundS = parseOrdinalSeasonWord(ordinalMatch.groupValues[1])
            if (foundS != null && foundS in 1..25) {
                val stripped = cleaned.removeRange(ordinalMatch.range)
                    .replace(Regex("[\\-:|]+\\s*$"), "")
                    .trim()
                if (stripped.length >= 2) return stripped to foundS
            }
        }

        val actMatch = ACT_SEASON_SUFFIX_REGEX.find(cleaned)
        if (actMatch != null) {
            val foundS = parseRomanOrDigitAct(actMatch.groupValues[1])
            if (foundS != null && foundS in 2..20) {
                val stripped = cleaned.removeRange(actMatch.range)
                    .replace(Regex("[\\-:|]+\\s*$"), "")
                    .trim()
                if (stripped.length >= 2) return stripped to foundS
            }
        }

        val finalMatch = FINAL_SEASON_SUFFIX_REGEX.find(cleaned)
        if (finalMatch != null) {
            val stripped = cleaned.removeRange(finalMatch.range)
                .replace(Regex("[\\-:|]+\\s*$"), "")
                .trim()
            if (stripped.length >= 2) return stripped to null
        }

        val numMatch = TRAILING_NUMBER_REGEX.find(cleaned)
        if (numMatch != null) {
            val prefix = numMatch.groupValues[1].replace(Regex("[\\-:|]+\\s*$"), "").trim()
            val num = numMatch.groupValues[2].toIntOrNull()
            if (num != null && num in 2..20 && prefix.length >= 3 && !PROTECTED_NUMBER_PREFIX_REGEX.containsMatchIn(prefix)) {
                return prefix to num
            }
        }

        val romanMatch = ROMAN_SEASON_SUFFIX_RE_VAL.find(cleaned)
        if (romanMatch != null) {
            val prefix = romanMatch.groupValues[1].replace(Regex("[\\-:|]+\\s*$"), "").trim()
            val seasonNum = when (romanMatch.groupValues[2]) {
                "II" -> 2
                "III" -> 3
                "IV" -> 4
                "V" -> 5
                else -> null
            }
            if (prefix.length >= 3 && seasonNum != null) return prefix to seasonNum
        }

        return cleaned to null
    }

    /**
     * Filet de sécurité anti-fausses-saisons résiduelles (ex: Bleach S52E53, S68E69, S73E74
     * issus de doubles épisodes 052x053 déjà enregistrés en base).
     */
    fun collapseResidualDoubleEpisodes(episodes: List<GroupedEpisode>): List<GroupedEpisode> {
        if (episodes.isEmpty()) return episodes
        val bySeason = episodes.groupBy { it.saison }
        val hasSeason1 = bySeason[1]?.isNotEmpty() == true
        val suspectSeasons = bySeason.filter { (s, list) ->
            s >= 15 &&
                list.size in 1..2 &&
                list.all { ep -> ep.episode in (s + 1)..(s + 2) } &&
                (hasSeason1 || s >= 20)
        }.keys
        if (suspectSeasons.isEmpty()) return episodes

        val mergedByKey = LinkedHashMap<String, GroupedEpisode>()
        val targetBySeasonEp = HashMap<String, String>()

        for (ep in episodes) {
            val isSuspect = ep.saison in suspectSeasons
            val targetSeason = if (isSuspect) 1 else ep.saison
            val targetEpisode = if (isSuspect) ep.saison else ep.episode
            val seTag = "S${targetSeason}E${targetEpisode}"
            val existingKey = targetBySeasonEp[seTag]

            val normalizedEp = if (!isSuspect) {
                ep
            } else {
                val baseKeyPrefix = ep.key.substringBeforeLast("::S", ep.key)
                val targetCode = "S${targetSeason.toString().padStart(2, '0')}E${targetEpisode.toString().padStart(2, '0')}"
                ep.copy(
                    key = "${baseKeyPrefix}::$seTag",
                    saison = targetSeason,
                    episode = targetEpisode,
                    codeEpisode = targetCode,
                    cleTri = "${targetSeason.toString().padStart(3, '0')}|${targetEpisode.toString().padStart(4, '0')}",
                    episodeTitle = if (ep.episodeTitle.matches(Regex("^Épisode\\s+\\d+$", RegexOption.IGNORE_CASE))) {
                        "Épisode $targetEpisode-${ep.episode}"
                    } else {
                        ep.episodeTitle
                    }
                )
            }

            if (existingKey == null) {
                mergedByKey[normalizedEp.key] = normalizedEp
                targetBySeasonEp[seTag] = normalizedEp.key
            } else {
                val prev = mergedByKey[existingKey]!!
                val combinedLecteurs = (prev.lecteurs + normalizedEp.lecteurs)
                    .distinctBy { "${it.nomServeur.lowercase()}::${it.urlIframe}" }
                val combinedLangs = (prev.availableLanguages + normalizedEp.availableLanguages)
                    .distinct()
                    .sortedBy { it.priority }
                val combinedSourceIds = (prev.sourceFilmIds + normalizedEp.sourceFilmIds).distinct()
                mergedByKey[existingKey] = prev.copy(
                    lecteurs = combinedLecteurs,
                    availableLanguages = combinedLangs,
                    sourceFilmIds = combinedSourceIds,
                    lecteursLoaded = prev.lecteursLoaded || normalizedEp.lecteursLoaded
                )
            }
        }

        return mergedByKey.values.sortedWith(
            compareBy<GroupedEpisode> { it.saison }
                .thenBy { it.episode }
                .thenBy { it.cleTri }
        )
    }

    private val ROMAN_SEASON_SUFFIX_RE_VAL get() = ROMAN_SEASON_SUFFIX_REGEX

    fun buildSupabaseIlikeWildcardPattern(rawTitle: String): String {
        val cleaned = normalizeTypography(rawTitle)
        if (cleaned.isEmpty()) return ""
        val decomposed = Normalizer.normalize(cleaned, Normalizer.Form.NFD)
        return decomposed
            .replace(Regex("[\\p{InCombiningDiacriticalMarks}]"), "*")
            .replace(Regex("['’‘ʼ`´:;,!?.()\\[\\]*]+"), "*")
            .replace(Regex("\\s+"), "*")
            .replace(Regex("\\*+"), "*")
            .trim('*')
    }

    fun buildTmdbSearchCandidates(
        titreSerie: String,
        originalTitle: String?,
        aliases: List<String> = emptyList()
    ): List<String> {
        val rawCandidates = buildList {
            if (titreSerie.isNotBlank()) add(titreSerie)
            if (!originalTitle.isNullOrBlank()) add(originalTitle)
            aliases.filter { it.isNotBlank() }.take(3).forEach(::add)
        }
        val expanded = mutableListOf<String>()
        for (raw in rawCandidates) {
            val cleaned = cleanTitleNoise(raw)
            if (cleaned.isNotBlank()) expanded.add(cleaned)

            val (strippedBase, seasonNum) = stripTrailingSeasonNumber(cleaned)
            if (seasonNum != null && strippedBase.length >= 3 && strippedBase != cleaned) {
                expanded.add(strippedBase)
            }

            val sourceForColon = if (strippedBase.length >= 3) strippedBase else cleaned
            val beforeColon = sourceForColon.substringBefore(":").substringBefore(" - ").trim()
            if (beforeColon.length >= 3 && beforeColon != cleaned && beforeColon != strippedBase) {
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
     * Fusionne les fiches partageant le même ID canonique, la même clé normalisée ou le même `tmdbId` (> 0).
     */
    fun mergeWorksByIdentity(
        works: List<GroupedWork>,
        episodeMerger: (List<GroupedEpisode>, List<GroupedEpisode>) -> List<GroupedEpisode>
    ): List<GroupedWork> {
        if (works.size <= 1) return works

        val byIdentity = LinkedHashMap<String, GroupedWork>()
        val keyByTmdb = HashMap<String, String>()
        val keyByRawId = HashMap<String, String>()
        val keyByNormTitle = HashMap<String, String>()

        fun register(work: GroupedWork, survivorKey: String, normKey: String) {
            keyByRawId[work.id] = survivorKey
            keyByNormTitle[normKey] = survivorKey
            work.tmdbId?.takeIf { it > 0 }?.let { keyByTmdb["${work.type}::tmdb::$it"] = survivorKey }
        }

        for (w in works) {
            val titleInfo = extractSeriesTitleAndImpliedSeason(w.titreSerie, null, w.type)
            val normKey = buildCanonicalWorkId(w.type, titleInfo.canonicalTitle)
            val tmdbKey = w.tmdbId?.takeIf { it > 0 }?.let { "${w.type}::tmdb::$it" }
            val existingKey = tmdbKey?.let { keyByTmdb[it] }
                ?: keyByRawId[w.id]
                ?: keyByNormTitle[normKey]
                ?: w.id

            val impliedS = titleInfo.impliedSeason
            val remappedEpisodes = if (impliedS != null && impliedS >= 2 && w.type != "film") {
                w.episodes.map { ep ->
                    if (ep.saison > 1) ep
                    else ep.copy(
                        saison = impliedS,
                        key = "${normKey}::S${impliedS}E${ep.episode}",
                        codeEpisode = if (ep.codeEpisode == null || ep.codeEpisode.startsWith("S01", ignoreCase = true)) {
                            "S${impliedS.toString().padStart(2, '0')}E${ep.episode.toString().padStart(2, '0')}"
                        } else {
                            ep.codeEpisode
                        }
                    )
                }
            } else {
                w.episodes
            }

            val prev = byIdentity[existingKey]
            if (prev == null) {
                val stored = if (remappedEpisodes === w.episodes) w else w.copy(
                    episodes = remappedEpisodes,
                    seasons = remappedEpisodes.map { it.saison }.filter { it > 0 }.distinct().sorted().ifEmpty { w.seasons }
                )
                byIdentity[existingKey] = stored
                register(stored, existingKey, normKey)
            } else {
                val mergedEps = episodeMerger(prev.episodes, remappedEpisodes)
                val mergedSeasons = (prev.seasons + w.seasons + mergedEps.map { it.saison })
                    .filter { it > 0 }
                    .distinct()
                    .sorted()
                    .ifEmpty { listOf(1) }
                val prevInfo = extractSeriesTitleAndImpliedSeason(prev.titreSerie, null, prev.type)
                val preferredTitle = if (prevInfo.canonicalTitle.length <= titleInfo.canonicalTitle.length && !prevInfo.canonicalTitle.contains(" - ")) {
                    prevInfo.canonicalTitle
                } else {
                    titleInfo.canonicalTitle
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
                    episodesCached = prev.episodesCached || w.episodesCached,
                    cachedEpisodesCount = maxOf(prev.cachedEpisodesCount, maxOf(w.cachedEpisodesCount, mergedEps.size)),
                    aliases = (prev.aliases + w.aliases + listOf(prev.titreSerie, w.titreSerie))
                        .map { it.trim() }
                        .filter { it.length >= 2 }
                        .distinct()
                )
                byIdentity[existingKey] = mergedWork
                register(w, existingKey, normKey)
                register(mergedWork, existingKey, normKey)
            }
        }
        return byIdentity.values.toList()
    }
}
