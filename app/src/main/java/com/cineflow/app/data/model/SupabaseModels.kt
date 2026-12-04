package com.cineflow.app.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Représente une ligne brute de la table `public.films`.
 * Plusieurs lignes peuvent exister pour un même épisode (ex: VF et VOSTFR).
 */
@Serializable
data class FilmRowDto(
    val id: String,
    @SerialName("titre_serie") val titreSerie: String? = null,
    @SerialName("titre") val titre: String? = null,
    @SerialName("original_title") val originalTitle: String? = null,
    val type: String? = "serie",
    val saison: Int? = 1,
    val episode: Int? = 1,
    @SerialName("cle_tri") val cleTri: Int? = null,
    val langue: String? = null,
    @SerialName("poster_url") val posterUrl: String? = null,
    @SerialName("backdrop_url") val backdropUrl: String? = null,
    val synopsis: String? = null,
    @SerialName("release_year") val releaseYear: Int? = null,
    val rating: Double? = null,
    val genres: List<String>? = null,
    val duration: String? = null,
    @SerialName("tmdb_id") val tmdbId: Int? = null
)

/**
 * Représente une ligne brute de la table `public.lecteurs`.
 */
@Serializable
data class LecteurRowDto(
    val id: String,
    @SerialName("film_id") val filmId: String,
    @SerialName("nom_serveur") val nomServeur: String? = "Serveur",
    @SerialName("url_iframe") val urlIframe: String,
    val langue: String? = null,
    val statut: String? = "actif",
    val qualite: String? = "HD"
)

enum class LangueCode(val label: String, val priority: Int) {
    VF("VF", 0),
    MULTI("MULTI", 1),
    VFF("VFF", 2),
    VFQ("VFQ", 3),
    VOSTFR("VOSTFR", 4),
    VO("VO", 5),
    INCONNUE("Inconnue", 6);

    companion object {
        fun fromRaw(raw: String?): LangueCode {
            return when (raw?.trim()?.uppercase()) {
                "VF", "FR", "FRENCH" -> VF
                "MULTI" -> MULTI
                "VFF", "TRUEFRENCH" -> VFF
                "VFQ" -> VFQ
                "VOSTFR", "SUBFRENCH" -> VOSTFR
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
            return if (raw?.trim()?.lowercase() == "actif") ACTIF else MORT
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
    val qualite: String
)

data class GroupedEpisode(
    val key: String,
    val titreSerie: String,
    val saison: Int,
    val episode: Int,
    val cleTri: Int,
    val episodeTitle: String,
    val synopsis: String,
    val duration: String,
    val availableLanguages: List<LangueCode>,
    val lecteurs: List<ResolvedLecteur>
)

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
    val episodes: List<GroupedEpisode>
)
