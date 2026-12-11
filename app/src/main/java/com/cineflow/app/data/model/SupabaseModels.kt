package com.cineflow.app.data.model

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonNames
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Serializer flexible pour convertir n'importe quel ID (Int, Long, String, etc.) en String.
 * Évite le crash "Expected quotation mark '\"', but had '1' instead at path: $[0].id".
 */
object FlexibleStringSerializer : KSerializer<String> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("FlexibleString", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: String) {
        encoder.encodeString(value)
    }

    override fun deserialize(decoder: Decoder): String {
        return if (decoder is JsonDecoder) {
            val element = decoder.decodeJsonElement()
            when {
                element is JsonNull -> ""
                element is JsonPrimitive -> element.content
                else -> element.toString()
            }
        } else {
            runCatching { decoder.decodeString() }.getOrDefault("")
        }
    }
}

object FlexibleIntSerializer : KSerializer<Int?> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("FlexibleInt", PrimitiveKind.INT)

    override fun serialize(encoder: Encoder, value: Int?) {
        if (value != null) encoder.encodeInt(value) else encoder.encodeNull()
    }

    override fun deserialize(decoder: Decoder): Int? {
        return if (decoder is JsonDecoder) {
            val element = decoder.decodeJsonElement()
            when {
                element is JsonNull -> null
                element is JsonPrimitive -> element.intOrNull ?: element.content.toDoubleOrNull()?.toInt() ?: element.content.toIntOrNull()
                else -> null
            }
        } else {
            runCatching { decoder.decodeInt() }.getOrNull()
        }
    }
}

object FlexibleDoubleSerializer : KSerializer<Double?> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("FlexibleDouble", PrimitiveKind.DOUBLE)

    override fun serialize(encoder: Encoder, value: Double?) {
        if (value != null) encoder.encodeDouble(value) else encoder.encodeNull()
    }

    override fun deserialize(decoder: Decoder): Double? {
        return if (decoder is JsonDecoder) {
            val element = decoder.decodeJsonElement()
            when {
                element is JsonNull -> null
                element is JsonPrimitive -> element.doubleOrNull ?: element.content.toDoubleOrNull()
                else -> null
            }
        } else {
            runCatching { decoder.decodeDouble() }.getOrNull()
        }
    }
}

object FlexibleStringListSerializer : KSerializer<List<String>?> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("FlexibleStringList", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: List<String>?) {
        if (value != null) {
            encoder.encodeString(value.joinToString(","))
        } else {
            encoder.encodeNull()
        }
    }

    override fun deserialize(decoder: Decoder): List<String>? {
        if (decoder is JsonDecoder) {
            val element = decoder.decodeJsonElement()
            return when (element) {
                is JsonNull -> null
                is JsonArray -> element.mapNotNull {
                    if (it is JsonPrimitive) it.content.trim().takeIf { s -> s.isNotEmpty() } else null
                }
                is JsonPrimitive -> {
                    val raw = element.content.trim()
                    when {
                        raw.startsWith("[") && raw.endsWith("]") -> {
                            raw.removeSurrounding("[", "]")
                                .split(",")
                                .map { it.trim().removeSurrounding("\"").removeSurrounding("'") }
                                .filter { it.isNotEmpty() }
                        }
                        raw.startsWith("{") && raw.endsWith("}") -> {
                            raw.removeSurrounding("{", "}")
                                .split(",")
                                .map { it.trim().removeSurrounding("\"").removeSurrounding("'") }
                                .filter { it.isNotEmpty() }
                        }
                        raw.isNotEmpty() -> {
                            raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                        }
                        else -> emptyList()
                    }
                }
                else -> null
            }
        }
        return null
    }
}

/**
 * Représente une ligne brute de la table `public.films`.
 * Tolère des IDs numériques (1, 2...) ou textuels ("1", UUID), ainsi que des alias courants de colonnes.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class FilmRowDto(
    @Serializable(with = FlexibleStringSerializer::class) val id: String = "",
    @SerialName("media_type") @JsonNames("type") val mediaType: String? = "serie",
    @SerialName("titre_serie") @JsonNames("series_title", "nom_serie", "anime_title") val titreSerie: String? = null,
    @SerialName("titre") @JsonNames("title", "nom", "episode_title") val titre: String? = null,
    @SerialName("original_title") @JsonNames("titre_original") val originalTitle: String? = null,
    @Serializable(with = FlexibleStringListSerializer::class) val aliases: List<String>? = null,
    @Serializable(with = FlexibleIntSerializer::class) val saison: Int? = null,
    @Serializable(with = FlexibleIntSerializer::class) val episode: Int? = null,
    @SerialName("code_episode") val codeEpisode: String? = null,
    @SerialName("annee") @JsonNames("release_year", "year") @Serializable(with = FlexibleIntSerializer::class) val releaseYear: Int? = null,
    val slug: String? = null,
    @SerialName("cle_tri") @Serializable(with = FlexibleStringSerializer::class) val cleTri: String = "",
    val langue: String? = null,
    @SerialName("poster_url") @JsonNames("poster", "affiche", "image_url", "image", "cover_url", "cover", "poster_path") val posterUrl: String? = null,
    @SerialName("backdrop_url") @JsonNames("backdrop", "banniere", "banner_url", "backdrop_path") val backdropUrl: String? = null,
    @SerialName("synopsis") @JsonNames("description", "overview", "resume") val synopsis: String? = null,
    @Serializable(with = FlexibleDoubleSerializer::class) val rating: Double? = null,
    @Serializable(with = FlexibleStringListSerializer::class) val genres: List<String>? = null,
    val duration: String? = null,
    @SerialName("tmdb_id") @JsonNames("id_tmdb", "tmdb") @Serializable(with = FlexibleIntSerializer::class) val tmdbId: Int? = null,
    @SerialName("url_source") val urlSource: String? = null,
    val lastmod: String? = null,
    @SerialName("date_ajout") val dateAjout: String? = null
)

/**
 * Représente une ligne brute de la table `public.lecteurs`.
 * `id` et `film_id` peuvent être des entiers (1, 2) ou des chaînes ("1", UUID).
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class LecteurRowDto(
    @Serializable(with = FlexibleStringSerializer::class) val id: String = "",
    @SerialName("film_id") @Serializable(with = FlexibleStringSerializer::class) val filmId: String = "",
    @SerialName("nom_serveur") @JsonNames("serveur", "server_name", "name") val nomServeur: String? = "Serveur",
    val fournisseur: String? = null,
    @SerialName("url_iframe") @JsonNames("url", "embed_url", "stream_url", "lien") val urlIframe: String = "",
    val langue: String? = null,
    val statut: String? = "actif",
    val qualite: String? = "HD",
    @SerialName("date_verification") val dateVerification: String? = null
)

enum class LangueCode(val label: String, val priority: Int) {
    VF("VF", 0),
    MULTI("MULTI", 1),
    VFF("VFF", 2),
    VFQ("VFQ", 3),
    VOSTFR("VOSTFR", 4),
    VO("VO", 5),
    INCONNUE("Inconnue", 6);

    fun toDownloadLanguageOrNull(): LangueCode? = when (this) {
        VF, VFF, VFQ -> VF
        VOSTFR -> VOSTFR
        else -> null
    }

    fun matchesDownloadLanguage(target: LangueCode): Boolean {
        val normalizedTarget = target.toDownloadLanguageOrNull() ?: target
        return when (normalizedTarget) {
            VF -> this == VF || this == VFF || this == VFQ
            VOSTFR -> this == VOSTFR
            else -> this == normalizedTarget
        }
    }

    companion object {
        val DOWNLOAD_LANGUAGES: List<LangueCode> = listOf(VF, VOSTFR)

        fun fromRaw(raw: String?): LangueCode {
            return when (raw?.trim()?.uppercase()) {
                "VF", "FR", "FRENCH" -> VF
                "MULTI" -> MULTI
                "VFF", "TRUEFRENCH" -> VFF
                "VFQ" -> VFQ
                "VOSTFR", "SUBFRENCH", "VOST" -> VOSTFR
                "VO", "ENG", "RAW" -> VO
                else -> INCONNUE
            }
        }
    }
}

enum class StatutLecteur(val priority: Int) {
    ACTIF(0),
    MORT(1);

    companion object {
        fun fromRaw(raw: String?): StatutLecteur {
            val clean = raw?.trim()?.lowercase()
            if (clean.isNullOrEmpty()) return ACTIF
            return when (clean) {
                "mort", "dead", "hs", "offline", "inactif", "inactive", "down", "broken", "0", "false" -> MORT
                else -> ACTIF
            }
        }
    }
}

@Serializable
data class ResolvedLecteur(
    val id: String,
    val filmId: String,
    val nomServeur: String,
    val urlIframe: String,
    val langue: LangueCode,
    val statut: StatutLecteur,
    val qualite: String,
    val fournisseur: String? = null
)

data class GroupedEpisode(
    val key: String,
    val titreSerie: String,
    val saison: Int,
    val episode: Int,
    val cleTri: String,
    val episodeTitle: String,
    val synopsis: String,
    val duration: String,
    val availableLanguages: List<LangueCode>,
    val lecteurs: List<ResolvedLecteur>,
    val sourceFilmIds: List<String> = emptyList(),
    val lecteursLoaded: Boolean = false,
    val codeEpisode: String? = null
) {
    fun toCachedEntity(workId: String): com.cineflow.app.data.local.CachedEpisodeEntity {
        return com.cineflow.app.data.local.CachedEpisodeEntity(
            key = key,
            workId = workId,
            titreSerie = titreSerie,
            saison = saison,
            episode = episode,
            cleTri = cleTri,
            episodeTitle = episodeTitle,
            synopsis = synopsis,
            duration = duration,
            availableLanguages = availableLanguages.joinToString(",") { it.label },
            sourceFilmIds = sourceFilmIds.joinToString(","),
            codeEpisode = codeEpisode
        )
    }
}

fun com.cineflow.app.data.local.CachedEpisodeEntity.toGroupedEpisode(): GroupedEpisode {
    val langs = if (availableLanguages.isBlank()) emptyList()
    else availableLanguages.split(",").map { LangueCode.fromRaw(it) }.filter { it != LangueCode.INCONNUE }.distinct()
    val ids = if (sourceFilmIds.isBlank()) emptyList()
    else sourceFilmIds.split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    return GroupedEpisode(
        key = key,
        titreSerie = titreSerie,
        saison = saison,
        episode = episode,
        cleTri = cleTri,
        episodeTitle = episodeTitle,
        synopsis = synopsis,
        duration = duration,
        availableLanguages = langs,
        lecteurs = emptyList(),
        sourceFilmIds = ids,
        lecteursLoaded = false,
        codeEpisode = codeEpisode
    )
}

data class GroupedWork(
    val id: String,
    val titreSerie: String,
    val originalTitle: String?,
    val type: String,
    val posterUrl: String,
    val backdropUrl: String,
    val synopsis: String,
    val releaseYear: Int,
    val rating: Double,
    val genres: List<String>,
    val duration: String?,
    val tmdbId: Int?,
    val seasons: List<Int>,
    val episodes: List<GroupedEpisode>,
    val hasExplicitYear: Boolean = false,
    val episodesCached: Boolean = false,
    val cachedEpisodesCount: Int = 0,
    val aliases: List<String> = emptyList()
) {
    fun toCachedEntity(): com.cineflow.app.data.local.CachedWorkEntity {
        val totalEps = maxOf(episodes.size, cachedEpisodesCount)
        return com.cineflow.app.data.local.CachedWorkEntity(
            id = id,
            mediaType = type,
            titreSerie = titreSerie,
            originalTitle = originalTitle.orEmpty(),
            posterUrl = posterUrl,
            backdropUrl = backdropUrl,
            synopsis = synopsis,
            releaseYear = releaseYear,
            rating = rating,
            genres = genres.joinToString(","),
            duration = duration.orEmpty(),
            tmdbId = tmdbId,
            totalEpisodes = totalEps,
            seasonsCount = seasons.size.coerceAtLeast(1),
            cleTri = episodes.firstOrNull()?.cleTri.orEmpty(),
            hasExplicitYear = hasExplicitYear,
            episodesCached = episodesCached
        )
    }
}

fun com.cineflow.app.data.local.CachedWorkEntity.toGroupedWork(): GroupedWork {
    val genreList = if (genres.isBlank()) emptyList() else genres.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    val seasonList = (1..seasonsCount.coerceAtLeast(1)).toList()
    return GroupedWork(
        id = id,
        titreSerie = titreSerie,
        originalTitle = originalTitle.takeIf { it.isNotBlank() },
        type = mediaType,
        posterUrl = posterUrl,
        backdropUrl = backdropUrl,
        synopsis = synopsis,
        releaseYear = releaseYear,
        rating = rating,
        genres = genreList,
        duration = duration.takeIf { it.isNotBlank() },
        tmdbId = tmdbId,
        seasons = seasonList,
        episodes = emptyList(),
        hasExplicitYear = hasExplicitYear,
        episodesCached = episodesCached,
        cachedEpisodesCount = totalEpisodes
    )
}

enum class ServiceStatus {
    CHECKING,
    CONNECTED,
    NOT_CONFIGURED,
    ERROR
}

data class ServiceCheckResult(
    val status: ServiceStatus,
    val detail: String
)

data class ConnectionHealth(
    val supabase: ServiceCheckResult = ServiceCheckResult(ServiceStatus.CHECKING, "Vérification…"),
    val tmdb: ServiceCheckResult = ServiceCheckResult(ServiceStatus.CHECKING, "Vérification…")
)

enum class DownloadQuality(
    val label: String,
    val maxHeight: Int,
    val hint: String
) {
    AUTO("Auto", Int.MAX_VALUE, "Qualité d'origine / maximale"),
    Q1080("1080p", 1080, "Full HD • Fichier volumineux"),
    Q720("720p", 720, "HD • Bon compromis"),
    Q480("480p", 480, "SD • Équilibré & rapide"),
    Q360("360p", 360, "Léger • Économie de données"),
    Q240("240p", 240, "Très léger • Connexion faible");

    companion object {
        fun fromLabel(raw: String?): DownloadQuality {
            val clean = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.label.lowercase() == clean } ?: AUTO
        }
    }
}

