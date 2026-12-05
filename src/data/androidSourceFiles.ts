import { AndroidFile } from '../types';

export const ANDROID_SOURCE_FILES: AndroidFile[] = [
  {
    path: 'app/src/main/java/com/cineflow/app/data/model/SupabaseModels.kt',
    name: 'SupabaseModels.kt',
    category: 'Data',
    language: 'kotlin',
    content: `package com.cineflow.app.data.model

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
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Serializer flexible pour convertir n'importe quel ID (Int, Long, String, etc.) en String.
 * Évite le crash "Expected quotation mark '\\"', but had '1' instead at path: $[0].id".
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
                                .map { it.trim().removeSurrounding("\\"").removeSurrounding("'") }
                                .filter { it.isNotEmpty() }
                        }
                        raw.startsWith("{") && raw.endsWith("}") -> {
                            raw.removeSurrounding("{", "}")
                                .split(",")
                                .map { it.trim().removeSurrounding("\\"").removeSurrounding("'") }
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
 * Représente une ligne brute de la table \`public.films\`.
 * Tolère des IDs numériques (1, 2...) ou textuels ("1", UUID), des saisons/épisodes textuels ou numériques.
 */
@Serializable
data class FilmRowDto(
    @Serializable(with = FlexibleStringSerializer::class) val id: String = "",
    @SerialName("titre_serie") val titreSerie: String? = null,
    @SerialName("titre") val titre: String? = null,
    @SerialName("original_title") val originalTitle: String? = null,
    val type: String? = "serie",
    @Serializable(with = FlexibleIntSerializer::class) val saison: Int? = 1,
    @Serializable(with = FlexibleIntSerializer::class) val episode: Int? = 1,
    @SerialName("cle_tri") @Serializable(with = FlexibleIntSerializer::class) val cleTri: Int? = null,
    val langue: String? = null,
    @SerialName("poster_url") val posterUrl: String? = null,
    @SerialName("backdrop_url") val backdropUrl: String? = null,
    val synopsis: String? = null,
    @SerialName("release_year") @Serializable(with = FlexibleIntSerializer::class) val releaseYear: Int? = null,
    @Serializable(with = FlexibleDoubleSerializer::class) val rating: Double? = null,
    @Serializable(with = FlexibleStringListSerializer::class) val genres: List<String>? = null,
    val duration: String? = null,
    @SerialName("tmdb_id") @Serializable(with = FlexibleIntSerializer::class) val tmdbId: Int? = null
)

/**
 * Représente une ligne brute de la table \`public.lecteurs\`.
 * \`id\` et \`film_id\` peuvent être des entiers (1, 2) ou des chaînes ("1", UUID).
 */
@Serializable
data class LecteurRowDto(
    @Serializable(with = FlexibleStringSerializer::class) val id: String = "",
    @SerialName("film_id") @Serializable(with = FlexibleStringSerializer::class) val filmId: String = "",
    @SerialName("nom_serveur") val nomServeur: String? = "Serveur",
    @SerialName("url_iframe") val urlIframe: String = "",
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
`
  },
  {
    path: 'app/src/main/java/com/cineflow/app/data/repository/SupabaseCatalogRepository.kt',
    name: 'SupabaseCatalogRepository.kt',
    category: 'Data',
    language: 'kotlin',
    content: `package com.cineflow.app.data.repository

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

    private val client = SupabaseManager.client
    private val jsonParser = Json { ignoreUnknownKeys = true }

    /**
     * Interroge \`public.films\` et \`public.lecteurs\` en parallèle,
     * regroupe les fiches par (titre_serie + saison + episode) pour fusionner
     * les lecteurs VF/VOSTFR et applique les règles de tri strictes.
     */
    suspend fun fetchGroupedCatalog(): List<GroupedWork> = withContext(Dispatchers.IO) {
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

            // Regrouper par (titre_serie + saison + episode)
            val episodesByKey = seriesRows.groupBy { row ->
                val s = (row.saison ?: 1).coerceAtLeast(1)
                val e = (row.episode ?: 1).coerceAtLeast(1)
                "\${seriesKey}::S\${s}E\${e}"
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

                // Tri strict des lecteurs : actif > mort, puis priorité langue, puis nom_serveur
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
                    episodeTitle = epMeta.titre?.takeIf { it.isNotBlank() } ?: "Épisode \$epNum",
                    synopsis = epMeta.synopsis ?: primaryMeta.synopsis.orEmpty(),
                    duration = epMeta.duration ?: "24 min",
                    availableLanguages = sortedLanguages,
                    lecteurs = sortedLecteurs
                )
            }.sortedWith(
                // Tri strict des épisodes : saison ASC, episode ASC, cle_tri ASC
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
                    val endpoint = "https://api.themoviedb.org/3/\$mediaType/\$tmdbId?api_key=\$apiKey&language=fr-FR"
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
                            if (posterPath.isNotBlank()) "https://image.tmdb.org/t/p/w500\$posterPath" else ""
                        },
                        backdropUrl = work.backdropUrl.ifBlank {
                            if (backdropPath.isNotBlank()) "https://image.tmdb.org/t/p/w1280\$backdropPath" else ""
                        },
                        synopsis = work.synopsis.ifBlank { overview }
                    )
                }.getOrDefault(work)
            }
        }

    /**
     * Recherche intelligente avec classement par pertinence :
     * correspondance exacte > début de titre > mot du titre > sous-chaîne > genres/synopsis.
     */
    fun smartSearch(works: List<GroupedWork>, rawQuery: String): List<GroupedWork> {
        val query = rawQuery.trim().lowercase()
        if (query.isEmpty()) return works

        fun computeScore(work: GroupedWork): Int {
            val title = work.titreSerie.lowercase()
            val orig = work.originalTitle?.lowercase().orEmpty()

            if (title == query || orig == query) return 100
            if (title.startsWith(query) || orig.startsWith(query)) return 80

            val words = "\$title \$orig".split(Regex("[\\\\s:,\\\\-!?]+"))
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
`
  },
  {
    path: 'app/src/main/java/com/cineflow/app/ui/screens/SeriesDetailScreen.kt',
    name: 'SeriesDetailScreen.kt',
    category: 'UI',
    language: 'kotlin',
    content: `package com.cineflow.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.cineflow.app.data.model.GroupedEpisode
import com.cineflow.app.data.model.GroupedWork

@Composable
fun SeriesDetailScreen(
    work: GroupedWork,
    downloadedEpisodeKeys: Set<String>,
    onBack: () -> Unit,
    onSelectEpisode: (GroupedEpisode) -> Unit,
    onDownloadSeasonBatch: (season: Int, episodes: List<GroupedEpisode>) -> Unit
) {
    var selectedSeason by remember(work.id) {
        mutableIntStateOf(work.seasons.firstOrNull() ?: 1)
    }

    val seasonEpisodes = remember(work, selectedSeason) {
        work.episodes.filter { it.saison == selectedSeason }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF09090B))
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 32.dp)
        ) {
            // 1. Bannière Hero + Poster + Infos TMDB
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(340.dp)
                ) {
                    AsyncImage(
                        model = work.backdropUrl,
                        contentDescription = work.titreSerie,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        Color(0xCC09090B),
                                        Color(0xFF09090B)
                                    )
                                )
                            )
                    )

                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .statusBarsPadding()
                            .padding(16.dp)
                            .clip(CircleShape)
                            .background(Color(0xAA09090B))
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Retour",
                            tint = Color.White
                        )
                    }

                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        AsyncImage(
                            model = work.posterUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .width(100.dp)
                                .height(150.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .border(1.dp, Color(0xFF27272A), RoundedCornerShape(14.dp))
                        )

                        Spacer(modifier = Modifier.width(16.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    color = Color(0xFFDC2626),
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = work.type.uppercase(),
                                        color = Color.White,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }

                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.Star,
                                        contentDescription = null,
                                        tint = Color(0xFFFBBF24),
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "\${work.rating}",
                                        color = Color(0xFFFBBF24),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                Text(
                                    text = "\${work.releaseYear}",
                                    color = Color(0xFFA1A1AA),
                                    fontSize = 12.sp
                                )
                            }

                            Spacer(modifier = Modifier.height(6.dp))

                            Text(
                                text = work.titreSerie,
                                color = Color.White,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Black,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )

                            Spacer(modifier = Modifier.height(6.dp))

                            Text(
                                text = work.genres.joinToString(" • "),
                                color = Color(0xFFA1A1AA),
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            // 2. Synopsis
            item {
                Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                    Text(
                        text = "Synopsis",
                        color = Color(0xFFA1A1AA),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = work.synopsis,
                        color = Color(0xFFE4E4E7),
                        fontSize = 14.sp,
                        lineHeight = 21.sp
                    )
                }
            }

            // 3. Sélecteur de Saisons & Bouton Téléchargement par Lot
            item {
                Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Épisodes (\${seasonEpisodes.size})",
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )

                        OutlinedButton(
                            onClick = { onDownloadSeasonBatch(selectedSeason, seasonEpisodes) },
                            shape = RoundedCornerShape(12.dp),
                            border = ButtonDefaults.outlinedButtonBorder(enabled = true)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = null,
                                tint = Color(0xFFEF4444),
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Télécharger S\$selectedSeason",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    if (work.seasons.size > 1) {
                        Spacer(modifier = Modifier.height(12.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(work.seasons) { season ->
                                val isSelected = season == selectedSeason
                                FilterChip(
                                    selected = isSelected,
                                    onClick = { selectedSeason = season },
                                    label = {
                                        Text(
                                            text = "Saison \$season",
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = Color(0xFFDC2626),
                                        selectedLabelColor = Color.White,
                                        containerColor = Color(0xFF18181B),
                                        labelColor = Color(0xFFA1A1AA)
                                    )
                                )
                            }
                        }
                    }
                }
            }

            // 4. Liste des épisodes triés avec leurs langues fusionnées
            items(seasonEpisodes, key = { it.key }) { episode ->
                EpisodeRowCard(
                    episode = episode,
                    isDownloaded = downloadedEpisodeKeys.contains(episode.key),
                    onClick = { onSelectEpisode(episode) }
                )
            }
        }
    }
}

@Composable
private fun EpisodeRowCard(
    episode: GroupedEpisode,
    isDownloaded: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        color = Color(0xFF18181B),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .border(1.dp, Color(0xFF27272A), RoundedCornerShape(16.dp))
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Ép. \${episode.episode}",
                        color = Color(0xFFEF4444),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = episode.episodeTitle,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                // Langues disponibles fusionnées (VF, VOSTFR, etc.)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    episode.availableLanguages.forEach { lang ->
                        Surface(
                            color = Color(0xFF27272A),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = lang.label,
                                color = Color(0xFFE4E4E7),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }

                    Text(
                        text = "• \${episode.duration}",
                        color = Color(0xFF71717A),
                        fontSize = 11.sp
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            if (isDownloaded) {
                Surface(
                    color = Color(0xFF064E3B),
                    shape = CircleShape
                ) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = "Téléchargé",
                        tint = Color(0xFF34D399),
                        modifier = Modifier
                            .padding(8.dp)
                            .size(18.dp)
                    )
                }
            } else {
                Surface(
                    color = Color(0xFFDC2626),
                    shape = CircleShape
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "Choisir le lecteur",
                        tint = Color.White,
                        modifier = Modifier
                            .padding(8.dp)
                            .size(20.dp)
                    )
                }
            }
        }
    }
}
`
  },
  {
    path: 'app/src/main/java/com/cineflow/app/ui/screens/ServerSelectionScreen.kt',
    name: 'ServerSelectionScreen.kt',
    category: 'UI',
    language: 'kotlin',
    content: `package com.cineflow.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cineflow.app.data.model.GroupedEpisode
import com.cineflow.app.data.model.LangueCode
import com.cineflow.app.data.model.ResolvedLecteur
import com.cineflow.app.data.model.StatutLecteur

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerSelectionScreen(
    episode: GroupedEpisode,
    seasonEpisodes: List<GroupedEpisode>,
    onBack: () -> Unit,
    onPlayStream: (ResolvedLecteur) -> Unit,
    onDownloadEpisode: (ResolvedLecteur) -> Unit,
    onBatchDownloadSeason: (List<GroupedEpisode>, LangueCode?) -> Unit
) {
    var selectedLanguage by remember(episode.key) {
        mutableStateOf<LangueCode?>(null)
    }

    val filteredLecteurs = remember(episode, selectedLanguage) {
        if (selectedLanguage == null) episode.lecteurs
        else episode.lecteurs.filter { it.langue == selectedLanguage }
    }

    var selectedLecteur by remember(filteredLecteurs) {
        mutableStateOf(
            filteredLecteurs.firstOrNull { it.statut == StatutLecteur.ACTIF }
                ?: filteredLecteurs.firstOrNull()
        )
    }

    Scaffold(
        containerColor = Color(0xFF09090B),
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF09090B)),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Retour",
                            tint = Color.White
                        )
                    }
                },
                title = {
                    Column {
                        Text(
                            text = "\${episode.titreSerie} • S\${episode.saison} Ép.\${episode.episode}",
                            color = Color(0xFFEF4444),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = episode.episodeTitle,
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp)
        ) {
            // Filtre par Langue (VF, MULTI, VFF, VFQ, VOSTFR, VO)
            Text(
                text = "Choisir la langue",
                color = Color(0xFFA1A1AA),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(8.dp))

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    FilterChip(
                        selected = selectedLanguage == null,
                        onClick = { selectedLanguage = null },
                        label = { Text("Toutes") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFFDC2626),
                            selectedLabelColor = Color.White
                        )
                    )
                }
                items(episode.availableLanguages) { lang ->
                    FilterChip(
                        selected = selectedLanguage == lang,
                        onClick = { selectedLanguage = lang },
                        label = { Text(lang.label, fontWeight = FontWeight.Bold) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFFDC2626),
                            selectedLabelColor = Color.White
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Liste des lecteurs triés (Actif > Mort, Langue, Nom Serveur)
            Text(
                text = "Source de lecture (\${filteredLecteurs.size})",
                color = Color(0xFFA1A1AA),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(8.dp))

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(filteredLecteurs, key = { it.id }) { lecteur ->
                    val isSelected = selectedLecteur?.id == lecteur.id
                    val isActif = lecteur.statut == StatutLecteur.ACTIF

                    Surface(
                        onClick = { if (isActif) selectedLecteur = lecteur },
                        color = if (isSelected) Color(0xFF27272A) else Color(0xFF18181B),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) Color(0xFFDC2626) else Color(0xFF27272A),
                                shape = RoundedCornerShape(14.dp)
                            )
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = lecteur.nomServeur,
                                        color = if (isActif) Color.White else Color(0xFF71717A),
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp
                                    )
                                    Surface(
                                        color = Color(0xFF3F3F46),
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = lecteur.langue.label,
                                            color = Color.White,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = if (isActif) "Disponible • \${lecteur.qualite}" else "Indisponible actuellement",
                                    color = if (isActif) Color(0xFF34D399) else Color(0xFFF87171),
                                    fontSize = 12.sp
                                )
                            }

                            RadioButton(
                                selected = isSelected,
                                enabled = isActif,
                                onClick = { if (isActif) selectedLecteur = lecteur }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Boutons principaux : Lire en streaming & Télécharger
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = { selectedLecteur?.let(onPlayStream) },
                    enabled = selectedLecteur != null,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Lire", fontWeight = FontWeight.Bold)
                }

                OutlinedButton(
                    onClick = { selectedLecteur?.let(onDownloadEpisode) },
                    enabled = selectedLecteur != null,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, tint = Color.White)
                    Spacer(Modifier.width(6.dp))
                    Text("Télécharger", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }

            // Téléchargement par lot de la saison entière
            if (seasonEpisodes.size > 1) {
                Spacer(modifier = Modifier.height(10.dp))
                TextButton(
                    onClick = { onBatchDownloadSeason(seasonEpisodes, selectedLanguage) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = null,
                        tint = Color(0xFFEF4444),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Télécharger toute la saison (\${seasonEpisodes.size} épisodes)",
                        color = Color(0xFFE4E4E7),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
`
  },
  {
    path: 'supabase/schema.sql',
    name: 'supabase_schema.sql',
    category: 'SQL',
    language: 'sql',
    content: `-- =====================================================================
-- CINEFLOW SUPABASE SCHEMA, INDEXES & RLS POLICIES (Non-destructive)
-- =====================================================================

-- 1. Extension non destructive de public.films
ALTER TABLE IF EXISTS public.films
    ADD COLUMN IF NOT EXISTS titre_serie TEXT,
    ADD COLUMN IF NOT EXISTS titre TEXT,
    ADD COLUMN IF NOT EXISTS original_title TEXT,
    ADD COLUMN IF NOT EXISTS type TEXT DEFAULT 'serie',
    ADD COLUMN IF NOT EXISTS saison INTEGER DEFAULT 1,
    ADD COLUMN IF NOT EXISTS episode INTEGER DEFAULT 1,
    ADD COLUMN IF NOT EXISTS cle_tri INTEGER,
    ADD COLUMN IF NOT EXISTS langue TEXT DEFAULT 'VF',
    ADD COLUMN IF NOT EXISTS poster_url TEXT,
    ADD COLUMN IF NOT EXISTS backdrop_url TEXT,
    ADD COLUMN IF NOT EXISTS synopsis TEXT,
    ADD COLUMN IF NOT EXISTS release_year INTEGER,
    ADD COLUMN IF NOT EXISTS rating DOUBLE PRECISION DEFAULT 0.0,
    ADD COLUMN IF NOT EXISTS genres TEXT[],
    ADD COLUMN IF NOT EXISTS duration TEXT,
    ADD COLUMN IF NOT EXISTS tmdb_id INTEGER;

-- 2. Extension non destructive de public.lecteurs
ALTER TABLE IF EXISTS public.lecteurs
    ADD COLUMN IF NOT EXISTS nom_serveur TEXT,
    ADD COLUMN IF NOT EXISTS url_iframe TEXT,
    ADD COLUMN IF NOT EXISTS langue TEXT,
    ADD COLUMN IF NOT EXISTS statut TEXT DEFAULT 'actif',
    ADD COLUMN IF NOT EXISTS qualite TEXT DEFAULT 'HD';

-- 3. Index de performance pour regroupement, tri et recherche
CREATE INDEX IF NOT EXISTS idx_films_serie_saison_ep
    ON public.films (titre_serie, saison ASC, episode ASC);

CREATE INDEX IF NOT EXISTS idx_films_cle_tri
    ON public.films (cle_tri ASC);

CREATE INDEX IF NOT EXISTS idx_lecteurs_film_statut_langue
    ON public.lecteurs (film_id, statut, langue, nom_serveur);

-- 4. Activation RLS & Politiques lecture seule publique (Anon Key)
ALTER TABLE public.films ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.lecteurs ENABLE ROW LEVEL SECURITY;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_policies WHERE tablename = 'films' AND policyname = 'Allow public read access on films'
    ) THEN
        CREATE POLICY "Allow public read access on films"
            ON public.films FOR SELECT USING (true);
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM pg_policies WHERE tablename = 'lecteurs' AND policyname = 'Allow public read access on lecteurs'
    ) THEN
        CREATE POLICY "Allow public read access on lecteurs"
            ON public.lecteurs FOR SELECT USING (true);
    END IF;
END $$;
`
  },
  {
    path: 'app/src/main/java/com/cineflow/app/data/SupabaseClient.kt',
    name: 'SupabaseClient.kt',
    category: 'Data',
    language: 'kotlin',
    content: `package com.cineflow.app.data

import com.cineflow.app.BuildConfig
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest

object SupabaseManager {
    val tmdbApiKey: String
        get() = BuildConfig.TMDB_API_KEY

    val isConfigured: Boolean
        get() = BuildConfig.SUPABASE_URL.isNotBlank() && BuildConfig.SUPABASE_ANON_KEY.isNotBlank()

    val client: SupabaseClient by lazy {
        require(isConfigured) {
            "SUPABASE_URL et SUPABASE_ANON_KEY doivent être définis dans local.properties ou les variables d'environnement."
        }
        createSupabaseClient(
            supabaseUrl = BuildConfig.SUPABASE_URL,
            supabaseKey = BuildConfig.SUPABASE_ANON_KEY
        ) {
            install(Postgrest)
        }
    }
}
`
  },
  {
    path: 'app/src/main/java/com/cineflow/app/data/local/AppDatabase.kt',
    name: 'AppDatabase.kt',
    category: 'Data',
    language: 'kotlin',
    content: `package com.cineflow.app.data.local

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    ERROR
}

@Entity(tableName = "downloaded_episodes")
data class DownloadedEpisodeEntity(
    @PrimaryKey val id: String,
    val filmId: String,
    val title: String,
    val episodeTitle: String,
    val seasonNumber: Int,
    val episodeNumber: Int,
    val language: String,
    val serverName: String,
    val posterUrl: String,
    val iframeUrl: String,
    val fallbackLecteursJson: String = "[]",
    val streamUrl: String = "",
    val referer: String = "",
    val userAgent: String = "",
    val origin: String = "",
    val localFilePath: String = "",
    val fileSize: String = "",
    val progress: Int = 0,
    val status: String = DownloadStatus.QUEUED.name,
    val downloadDate: Long = System.currentTimeMillis()
)

@Entity(tableName = "playback_progress")
data class PlaybackProgressEntity(
    @PrimaryKey val episodeKey: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long = System.currentTimeMillis()
)

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloaded_episodes ORDER BY seasonNumber ASC, episodeNumber ASC")
    fun getAllDownloads(): Flow<List<DownloadedEpisodeEntity>>

    @Query("SELECT * FROM downloaded_episodes WHERE id = :id LIMIT 1")
    suspend fun getDownloadById(id: String): DownloadedEpisodeEntity?

    @Query("SELECT * FROM downloaded_episodes WHERE status IN ('QUEUED', 'DOWNLOADING') ORDER BY downloadDate ASC")
    suspend fun getPendingDownloads(): List<DownloadedEpisodeEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDownload(episode: DownloadedEpisodeEntity)

    @Query("UPDATE downloaded_episodes SET status = :status, progress = :progress, streamUrl = :streamUrl, localFilePath = :localPath, referer = :referer, userAgent = :userAgent, origin = :origin WHERE id = :id")
    suspend fun updateDownloadState(
        id: String,
        status: String,
        progress: Int,
        streamUrl: String = "",
        localPath: String = "",
        referer: String = "",
        userAgent: String = "",
        origin: String = ""
    )

    @Query("UPDATE downloaded_episodes SET status = :status, progress = :progress WHERE id = :id")
    suspend fun updateProgress(id: String, status: String, progress: Int)

    @Query("UPDATE downloaded_episodes SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: String, status: String)

    @Query("DELETE FROM downloaded_episodes WHERE id = :id")
    suspend fun deleteDownload(id: String)
}

@Dao
interface PlaybackProgressDao {
    @Query("SELECT * FROM playback_progress WHERE episodeKey = :episodeKey LIMIT 1")
    suspend fun getProgress(episodeKey: String): PlaybackProgressEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveProgress(progress: PlaybackProgressEntity)
}

@Database(
    entities = [DownloadedEpisodeEntity::class, PlaybackProgressEntity::class],
    version = 4,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun downloadDao(): DownloadDao
    abstract fun playbackProgressDao(): PlaybackProgressDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "cineflow_local.db"
                ).fallbackToDestructiveMigration().build()
                INSTANCE = instance
                instance
            }
        }
    }
}
`
  },
  {
    path: 'app/src/main/java/com/cineflow/app/extractor/WebViewStreamExtractor.kt',
    name: 'WebViewStreamExtractor.kt',
    category: 'Extractor',
    language: 'kotlin',
    content: `package com.cineflow.app.extractor

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.cineflow.app.data.model.GroupedEpisode
import com.cineflow.app.data.model.ResolvedLecteur
import com.cineflow.app.data.model.StatutLecteur
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream
import kotlin.coroutines.resume

data class StreamResult(
    val streamUrl: String,
    val referer: String,
    val userAgent: String,
    val origin: String,
    val usedLecteur: ResolvedLecteur
)

/**
 * Extracteur WebView headless avec blocage des popups/publicités externes
 * et bascule automatique (failover) vers le lecteur actif suivant.
 */
class WebViewStreamExtractor(private val context: Context) {

    private val adDomains = setOf(
        "doubleclick.net", "googlesyndication.com", "popads.net",
        "popcash.net", "adsterra.com", "exoclick.com", "propellerads.com",
        "juicyads.com", "adnxs.com", "trafficjunky.net"
    )

    /**
     * Tente le lecteur choisi, puis bascule automatiquement sur le lecteur ACTIF suivant
     * (même langue prioritaire d'abord) si le flux échoue ou dépasse le délai imparti.
     */
    suspend fun extractWithFallback(
        episode: GroupedEpisode,
        primaryLecteur: ResolvedLecteur,
        timeoutPerServerMs: Long = 10_000L
    ): StreamResult? {
        val activeOthers = episode.lecteurs
            .filter { it.statut == StatutLecteur.ACTIF && it.id != primaryLecteur.id }

        val sameLanguage = activeOthers.filter { it.langue == primaryLecteur.langue }
        val otherLanguages = activeOthers.filter { it.langue != primaryLecteur.langue }

        val orderedCandidates = buildList {
            if (primaryLecteur.statut == StatutLecteur.ACTIF) add(primaryLecteur)
            addAll(sameLanguage)
            addAll(otherLanguages)
        }

        for (candidate in orderedCandidates) {
            val captured = withTimeoutOrNull(timeoutPerServerMs) {
                extractSingleServer(candidate)
            }
            if (captured != null) {
                return captured
            }
        }
        return null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun extractSingleServer(lecteur: ResolvedLecteur): StreamResult? =
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { continuation ->
                val iframeUri = Uri.parse(lecteur.urlIframe)
                val originHost = iframeUri.host.orEmpty()

                val webView = WebView(context.applicationContext).apply {
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        mediaPlaybackRequiresUserGesture = false
                        setSupportMultipleWindows(false) // Bloque les popups window.open()
                        javaScriptCanOpenWindowsAutomatically = false
                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    }
                }

                // Capturer le User-Agent sur le Main Thread (interdit depuis shouldInterceptRequest)
                val defaultUserAgent = webView.settings.userAgentString
                var resolved = false

                fun destroySafe() {
                    Handler(Looper.getMainLooper()).post {
                        runCatching {
                            webView.stopLoading()
                            webView.loadUrl("about:blank")
                            webView.destroy()
                        }
                    }
                }

                webView.webViewClient = object : WebViewClient() {
                    // Bloque les redirections externes / popups publicitaires
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val host = request?.url?.host.orEmpty()
                        if (adDomains.any { host.contains(it, ignoreCase = true) }) {
                            return true
                        }
                        if (request?.isForMainFrame == true && host.isNotEmpty() && !host.equals(originHost, ignoreCase = true)) {
                            return true
                        }
                        return false
                    }

                    override fun shouldInterceptRequest(
                        view: WebView,
                        request: WebResourceRequest
                    ): WebResourceResponse? {
                        val url = request.url.toString()
                        val host = request.url.host.orEmpty()

                        // Neutralise les requêtes vers les domaines publicitaires
                        if (adDomains.any { host.contains(it, ignoreCase = true) }) {
                            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                        }

                        val isMediaStream = url.contains(".m3u8", ignoreCase = true) ||
                            url.contains(".mpd", ignoreCase = true) ||
                            url.contains(".mp4", ignoreCase = true)

                        if (!resolved && isMediaStream) {
                            resolved = true
                            val headers = request.requestHeaders ?: emptyMap()
                            val baseOrigin = "\${iframeUri.scheme ?: "https"}://\$originHost"
                            val result = StreamResult(
                                streamUrl = url,
                                referer = headers["Referer"] ?: lecteur.urlIframe,
                                userAgent = headers["User-Agent"] ?: defaultUserAgent,
                                origin = headers["Origin"] ?: baseOrigin,
                                usedLecteur = lecteur
                            )
                            destroySafe()
                            if (continuation.isActive) {
                                continuation.resume(result)
                            }
                        }
                        return super.shouldInterceptRequest(view, request)
                    }
                }

                webView.loadUrl(lecteur.urlIframe)

                continuation.invokeOnCancellation {
                    destroySafe()
                }
            }
        }
}
`
  },
  {
    path: 'app/src/main/java/com/cineflow/app/player/ExoPlayerActivity.kt',
    name: 'ExoPlayerActivity.kt',
    category: 'Player',
    language: 'kotlin',
    content: `package com.cineflow.app.player

import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.PlayerView
import com.cineflow.app.data.local.AppDatabase
import com.cineflow.app.data.local.PlaybackProgressDao
import com.cineflow.app.data.local.PlaybackProgressEntity
import com.cineflow.app.worker.CineFlowDownloadService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class ExoPlayerActivity : ComponentActivity() {
    private var exoPlayer: ExoPlayer? = null
    private lateinit var trackSelector: DefaultTrackSelector
    private lateinit var progressDao: PlaybackProgressDao
    private var currentEpisodeKey: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        enableImmersiveFullscreen()

        currentEpisodeKey = intent.getStringExtra("EXTRA_EPISODE_KEY") ?: ""
        val title = intent.getStringExtra("EXTRA_TITLE") ?: ""
        val videoUrl = intent.getStringExtra("EXTRA_VIDEO_URL") ?: ""
        val referer = intent.getStringExtra("EXTRA_REFERER") ?: ""
        val userAgent = intent.getStringExtra("EXTRA_USER_AGENT") ?: "CineFlow-Android/1.0"
        val origin = intent.getStringExtra("EXTRA_ORIGIN") ?: ""
        val hasNextEpisode = intent.getBooleanExtra("EXTRA_HAS_NEXT", false)
        val isOffline = intent.getBooleanExtra("EXTRA_IS_OFFLINE", false)

        progressDao = AppDatabase.getDatabase(applicationContext).playbackProgressDao()
        trackSelector = DefaultTrackSelector(this)

        val player = buildExoPlayer(
            url = videoUrl,
            referer = referer,
            userAgent = userAgent,
            origin = origin,
            isOffline = isOffline
        )
        exoPlayer = player

        // Reprise là où l'utilisateur s'était arrêté + sauvegarde périodique liée au cycle de vie
        lifecycleScope.launch {
            val saved = progressDao.getProgress(currentEpisodeKey)
            if (saved != null && saved.positionMs > 5_000L && saved.positionMs < saved.durationMs - 10_000L) {
                player.seekTo(saved.positionMs)
            }
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    if (player.isPlaying && player.duration > 0) {
                        progressDao.saveProgress(
                            PlaybackProgressEntity(
                                episodeKey = currentEpisodeKey,
                                positionMs = player.currentPosition,
                                durationMs = player.duration
                            )
                        )
                    }
                    delay(5_000L)
                }
            }
        }

        setContent {
            NativePlayerOverlayScreen(
                title = title,
                player = player,
                trackSelector = trackSelector,
                hasNextEpisode = hasNextEpisode,
                onBack = { finish() },
                onNextEpisode = {
                    setResult(RESULT_OK)
                    finish()
                }
            )
        }
    }

    override fun onStop() {
        super.onStop()
        val player = exoPlayer ?: return
        if (currentEpisodeKey.isNotBlank() && player.duration > 0) {
            val pos = player.currentPosition
            val dur = player.duration
            lifecycleScope.launch(Dispatchers.IO) {
                progressDao.saveProgress(
                    PlaybackProgressEntity(
                        episodeKey = currentEpisodeKey,
                        positionMs = pos,
                        durationMs = dur
                    )
                )
            }
        }
    }

    private fun buildExoPlayer(
        url: String,
        referer: String,
        userAgent: String,
        origin: String,
        isOffline: Boolean
    ): ExoPlayer {
        val headers = buildMap {
            if (referer.isNotEmpty()) put("Referer", referer)
            if (origin.isNotEmpty()) put("Origin", origin)
        }

        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(userAgent)
            .setDefaultRequestProperties(headers)
            .setAllowCrossProtocolRedirects(true)

        val upstreamFactory = DefaultDataSource.Factory(this, httpFactory)

        // Support lecture 100 % hors-ligne via le cache Media3 DownloadService
        val dataSourceFactory = if (isOffline) {
            CacheDataSource.Factory()
                .setCache(CineFlowDownloadService.getDownloadCache(this))
                .setUpstreamDataSourceFactory(upstreamFactory)
                .setCacheWriteDataSinkFactory(null)
        } else {
            upstreamFactory
        }

        val mediaItemBuilder = MediaItem.Builder().setUri(Uri.parse(url))
        when {
            url.contains(".m3u8", ignoreCase = true) -> mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
            url.contains(".mpd", ignoreCase = true) -> mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_MPD)
        }
        val mediaItem = mediaItemBuilder.build()

        return ExoPlayer.Builder(this)
            .setTrackSelector(trackSelector)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .build()
            .apply {
                when {
                    url.contains(".m3u8", ignoreCase = true) ->
                        setMediaSource(HlsMediaSource.Factory(dataSourceFactory).createMediaSource(mediaItem))
                    url.contains(".mpd", ignoreCase = true) ->
                        setMediaSource(DashMediaSource.Factory(dataSourceFactory).createMediaSource(mediaItem))
                    else -> setMediaItem(mediaItem)
                }
                prepare()
                playWhenReady = true
            }
    }

    private fun enableImmersiveFullscreen() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            window.insetsController?.let { controller ->
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                )
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        exoPlayer?.release()
        exoPlayer = null
    }
}

@Composable
private fun NativePlayerOverlayScreen(
    title: String,
    player: ExoPlayer,
    trackSelector: DefaultTrackSelector,
    hasNextEpisode: Boolean,
    onBack: () -> Unit,
    onNextEpisode: () -> Unit
) {
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var selectedQuality by remember { mutableStateOf("Auto") }
    var showQualityMenu by remember { mutableStateOf(false) }

    val speeds = listOf(0.5f, 1.0f, 1.25f, 1.5f, 2.0f)
    val qualities = listOf("Auto" to Int.MAX_VALUE, "1080p" to 1080, "720p" to 720, "480p" to 480)

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    this.player = player
                    useController = true
                    setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
                }
            }
        )

        // Barre supérieure personnalisée (Titre, Qualité HLS, Vitesse, Épisode suivant)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(Color(0x88000000))
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour", tint = Color.White)
                }
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Contrôle vitesse
                AssistChip(
                    onClick = {
                        val nextIdx = (speeds.indexOf(playbackSpeed) + 1) % speeds.size
                        playbackSpeed = speeds[nextIdx]
                        player.setPlaybackSpeed(playbackSpeed)
                    },
                    leadingIcon = { Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("\${playbackSpeed}x", fontWeight = FontWeight.Bold) }
                )

                // Choix qualité HLS
                Box {
                    AssistChip(
                        onClick = { showQualityMenu = true },
                        leadingIcon = { Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text(selectedQuality, fontWeight = FontWeight.Bold) }
                    )
                    DropdownMenu(expanded = showQualityMenu, onDismissRequest = { showQualityMenu = false }) {
                        qualities.forEach { (label, maxHeight) ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = {
                                    selectedQuality = label
                                    showQualityMenu = false
                                    val builder = trackSelector.buildUponParameters()
                                    if (label == "Auto") {
                                        builder.clearVideoSizeConstraints()
                                    } else {
                                        builder.setMaxVideoSize(Int.MAX_VALUE, maxHeight)
                                    }
                                    trackSelector.parameters = builder.build()
                                }
                            )
                        }
                    }
                }

                // Épisode suivant
                if (hasNextEpisode) {
                    Button(
                        onClick = onNextEpisode,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Épisode suivant", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Default.SkipNext, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}
`
  },
  {
    path: 'app/src/main/java/com/cineflow/app/worker/CineFlowDownloadService.kt',
    name: 'CineFlowDownloadService.kt',
    category: 'Data',
    language: 'kotlin',
    content: `package com.cineflow.app.worker

import android.app.Notification
import android.content.Context
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.PlatformScheduler
import androidx.media3.exoplayer.scheduler.Scheduler
import com.cineflow.app.R
import com.cineflow.app.data.local.AppDatabase
import com.cineflow.app.data.local.DownloadStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Service Media3 dédié au téléchargement HLS/MP4 persistant en arrière-plan.
 * Injecte les en-têtes Referer/User-Agent/Origin par flux, synchronise
 * l'avancement réel dans Room et limite la concurrence à 2 téléchargements simultanés.
 */
class CineFlowDownloadService : DownloadService(
    FOREGROUND_NOTIFICATION_ID,
    DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL,
    CHANNEL_ID,
    R.string.app_name,
    0
) {
    override fun getDownloadManager(): DownloadManager =
        Companion.getDownloadManager(this)

    override fun getScheduler(): Scheduler =
        PlatformScheduler(this, JOB_ID)

    override fun getForegroundNotification(
        downloads: MutableList<Download>,
        notMetRequirements: Int
    ): Notification {
        return DownloadNotificationHelper(this, CHANNEL_ID).buildProgressNotification(
            this,
            android.R.drawable.stat_sys_download,
            null,
            "Téléchargement hors-ligne en cours",
            downloads,
            notMetRequirements
        )
    }

    companion object {
        private const val FOREGROUND_NOTIFICATION_ID = 1042
        private const val JOB_ID = 1043
        private const val CHANNEL_ID = "cineflow_downloads"

        private val headersByHost = ConcurrentHashMap<String, Map<String, String>>()
        private val ioScope = CoroutineScope(Dispatchers.IO)

        @Volatile
        private var downloadCache: SimpleCache? = null

        @Volatile
        private var downloadManager: DownloadManager? = null

        fun registerHeadersForUrl(url: String, referer: String, userAgent: String, origin: String) {
            val host = android.net.Uri.parse(url).host.orEmpty()
            if (host.isBlank()) return
            headersByHost[host] = buildMap {
                if (referer.isNotBlank()) put("Referer", referer)
                if (userAgent.isNotBlank()) put("User-Agent", userAgent)
                if (origin.isNotBlank()) put("Origin", origin)
            }
        }

        fun getDownloadCache(context: Context): SimpleCache {
            return downloadCache ?: synchronized(this) {
                val cacheDir = File(context.applicationContext.filesDir, "offline_media")
                val dbProvider = StandaloneDatabaseProvider(context.applicationContext)
                SimpleCache(cacheDir, NoOpCacheEvictor(), dbProvider).also {
                    downloadCache = it
                }
            }
        }

        fun getDownloadManager(context: Context): DownloadManager {
            return downloadManager ?: synchronized(this) {
                val appContext = context.applicationContext
                val dbProvider = StandaloneDatabaseProvider(appContext)
                val baseHttpFactory = DefaultHttpDataSource.Factory()
                    .setAllowCrossProtocolRedirects(true)

                val dynamicHeaderFactory = DataSource.Factory {
                    val upstream = baseHttpFactory.createDataSource()
                    object : DataSource by upstream {
                        override fun open(dataSpec: DataSpec): Long {
                            val host = dataSpec.uri.host.orEmpty()
                            headersByHost[host]?.forEach { (k, v) ->
                                upstream.setRequestProperty(k, v)
                            }
                            return upstream.open(dataSpec)
                        }
                        override fun addTransferListener(transferListener: TransferListener) {
                            upstream.addTransferListener(transferListener)
                        }
                    }
                }

                DownloadManager(
                    appContext,
                    dbProvider,
                    getDownloadCache(appContext),
                    dynamicHeaderFactory,
                    Executors.newFixedThreadPool(2)
                ).apply {
                    maxParallelDownloads = 2 // Limite stricte 1 à 2 flux simultanés
                    addListener(object : DownloadManager.Listener {
                        override fun onDownloadChanged(
                            downloadManager: DownloadManager,
                            download: Download,
                            finalException: Exception?
                        ) {
                            val episodeKey = download.request.id
                            val pct = download.percentDownloaded.toInt().coerceIn(0, 100)
                            val dao = AppDatabase.getDatabase(appContext).downloadDao()
                            ioScope.launch {
                                when (download.state) {
                                    Download.STATE_COMPLETED -> {
                                        dao.updateProgress(episodeKey, DownloadStatus.COMPLETED.name, 100)
                                        DownloadQueueManager(appContext).scheduleNextIfSlotFree()
                                    }
                                    Download.STATE_FAILED -> {
                                        dao.updateProgress(episodeKey, DownloadStatus.ERROR.name, pct)
                                        DownloadQueueManager(appContext).scheduleNextIfSlotFree()
                                    }
                                    Download.STATE_DOWNLOADING -> {
                                        dao.updateProgress(episodeKey, DownloadStatus.DOWNLOADING.name, pct)
                                    }
                                    Download.STATE_STOPPED -> {
                                        dao.updateProgress(episodeKey, DownloadStatus.PAUSED.name, pct)
                                    }
                                    else -> Unit
                                }
                            }
                        }
                    })
                }.also {
                    downloadManager = it
                }
            }
        }
    }
}
`
  },
  {
    path: 'app/src/main/java/com/cineflow/app/worker/DownloadWorker.kt',
    name: 'DownloadWorker.kt',
    category: 'Data',
    language: 'kotlin',
    content: `package com.cineflow.app.worker

import android.content.Context
import android.net.Uri
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.cineflow.app.data.local.AppDatabase
import com.cineflow.app.data.local.DownloadStatus
import com.cineflow.app.data.model.GroupedEpisode
import com.cineflow.app.data.model.LangueCode
import com.cineflow.app.data.model.ResolvedLecteur
import com.cineflow.app.data.model.StatutLecteur
import com.cineflow.app.extractor.WebViewStreamExtractor
import kotlinx.serialization.json.Json

/**
 * Worker WorkManager orchestrant l'extraction headless (avec failover multi-serveurs)
 * puis l'envoi vers Media3 DownloadService et la mise à jour dans Room.
 */
class DownloadWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun doWork(): Result {
        val episodeKey = inputData.getString("EPISODE_KEY") ?: return Result.failure()
        val dao = AppDatabase.getDatabase(applicationContext).downloadDao()
        val entity = dao.getDownloadById(episodeKey) ?: return Result.failure()

        if (entity.status == DownloadStatus.PAUSED.name) {
            return Result.success()
        }

        dao.updateStatus(episodeKey, DownloadStatus.DOWNLOADING.name)

        return try {
            val extractor = WebViewStreamExtractor(applicationContext)
            val fallbackList = runCatching {
                json.decodeFromString<List<ResolvedLecteur>>(entity.fallbackLecteursJson)
            }.getOrDefault(emptyList())

            val primaryLecteur = ResolvedLecteur(
                id = entity.id,
                filmId = entity.filmId,
                nomServeur = entity.serverName,
                urlIframe = entity.iframeUrl,
                langue = LangueCode.fromRaw(entity.language),
                statut = StatutLecteur.ACTIF,
                qualite = "HD"
            )

            val allLecteurs = if (fallbackList.isNotEmpty()) fallbackList else listOf(primaryLecteur)
            val pseudoEpisode = GroupedEpisode(
                key = episodeKey,
                titreSerie = entity.title,
                saison = entity.seasonNumber,
                episode = entity.episodeNumber,
                cleTri = entity.seasonNumber * 10000 + entity.episodeNumber,
                episodeTitle = entity.episodeTitle,
                synopsis = "",
                duration = "",
                availableLanguages = allLecteurs.map { it.langue }.distinct(),
                lecteurs = allLecteurs
            )

            val extracted = extractor.extractWithFallback(pseudoEpisode, primaryLecteur)
                ?: return Result.failure().also {
                    dao.updateStatus(episodeKey, DownloadStatus.ERROR.name)
                }

            CineFlowDownloadService.registerHeadersForUrl(
                url = extracted.streamUrl,
                referer = extracted.referer,
                userAgent = extracted.userAgent,
                origin = extracted.origin
            )

            val requestBuilder = DownloadRequest.Builder(episodeKey, Uri.parse(extracted.streamUrl))
                .setData(episodeKey.toByteArray())

            when {
                extracted.streamUrl.contains(".m3u8", ignoreCase = true) ->
                    requestBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
                extracted.streamUrl.contains(".mpd", ignoreCase = true) ->
                    requestBuilder.setMimeType(MimeTypes.APPLICATION_MPD)
            }

            dao.updateDownloadState(
                id = episodeKey,
                status = DownloadStatus.DOWNLOADING.name,
                progress = 5,
                streamUrl = extracted.streamUrl,
                localPath = extracted.streamUrl,
                referer = extracted.referer,
                userAgent = extracted.userAgent,
                origin = extracted.origin
            )

            DownloadService.sendAddDownload(
                applicationContext,
                CineFlowDownloadService::class.java,
                requestBuilder.build(),
                false
            )
            Result.success()
        } catch (e: Exception) {
            dao.updateStatus(episodeKey, DownloadStatus.ERROR.name)
            Result.retry()
        }
    }
}
`
  },
  {
    path: 'app/src/main/java/com/cineflow/app/worker/DownloadQueueManager.kt',
    name: 'DownloadQueueManager.kt',
    category: 'Data',
    language: 'kotlin',
    content: `package com.cineflow.app.worker

import android.content.Context
import androidx.media3.exoplayer.offline.DownloadService
import androidx.work.*
import com.cineflow.app.data.local.AppDatabase
import com.cineflow.app.data.local.DownloadStatus
import com.cineflow.app.data.local.DownloadedEpisodeEntity
import com.cineflow.app.data.model.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Gestionnaire de file d'attente de téléchargements (unitaire + lot saison)
 * avec pause, reprise, suppression et limite à 2 tâches WorkManager actives.
 */
class DownloadQueueManager(private val context: Context) {

    private val workManager = WorkManager.getInstance(context)
    private val dao = AppDatabase.getDatabase(context).downloadDao()
    private val scope = CoroutineScope(Dispatchers.IO)

    fun enqueueEpisode(work: GroupedWork, episode: GroupedEpisode, lecteur: ResolvedLecteur) {
        scope.launch {
            val activeServersJson = Json.encodeToString(
                episode.lecteurs.filter { it.statut == StatutLecteur.ACTIF }
            )
            dao.insertDownload(
                DownloadedEpisodeEntity(
                    id = episode.key,
                    filmId = lecteur.filmId,
                    title = work.titreSerie,
                    episodeTitle = episode.episodeTitle,
                    seasonNumber = episode.saison,
                    episodeNumber = episode.episode,
                    language = lecteur.langue.label,
                    serverName = lecteur.nomServeur,
                    posterUrl = work.posterUrl,
                    iframeUrl = lecteur.urlIframe,
                    fallbackLecteursJson = activeServersJson,
                    status = DownloadStatus.QUEUED.name
                )
            )
            scheduleNextIfSlotFree()
        }
    }

    fun enqueueSeasonBatch(
        work: GroupedWork,
        episodes: List<GroupedEpisode>,
        preferredLanguage: LangueCode? = null
    ) {
        scope.launch {
            for (ep in episodes) {
                val chosen = (preferredLanguage?.let { lang ->
                    ep.lecteurs.firstOrNull { it.statut == StatutLecteur.ACTIF && it.langue == lang }
                }) ?: ep.lecteurs.firstOrNull { it.statut == StatutLecteur.ACTIF } ?: continue

                val activeServersJson = Json.encodeToString(
                    ep.lecteurs.filter { it.statut == StatutLecteur.ACTIF }
                )

                dao.insertDownload(
                    DownloadedEpisodeEntity(
                        id = ep.key,
                        filmId = chosen.filmId,
                        title = work.titreSerie,
                        episodeTitle = ep.episodeTitle,
                        seasonNumber = ep.saison,
                        episodeNumber = ep.episode,
                        language = chosen.langue.label,
                        serverName = chosen.nomServeur,
                        posterUrl = work.posterUrl,
                        iframeUrl = chosen.urlIframe,
                        fallbackLecteursJson = activeServersJson,
                        status = DownloadStatus.QUEUED.name
                    )
                )
            }
            scheduleNextIfSlotFree()
        }
    }

    fun pauseDownload(episodeKey: String) {
        scope.launch {
            workManager.cancelUniqueWork("dl_\$episodeKey")
            dao.updateStatus(episodeKey, DownloadStatus.PAUSED.name)
            DownloadService.sendSetStopReason(
                context, CineFlowDownloadService::class.java, episodeKey, 1, false
            )
        }
    }

    fun resumeDownload(episodeKey: String) {
        scope.launch {
            dao.updateStatus(episodeKey, DownloadStatus.QUEUED.name)
            DownloadService.sendSetStopReason(
                context, CineFlowDownloadService::class.java, episodeKey, 0, false
            )
            scheduleNextIfSlotFree()
        }
    }

    fun deleteDownload(episodeKey: String) {
        scope.launch {
            workManager.cancelUniqueWork("dl_\$episodeKey")
            DownloadService.sendRemoveDownload(
                context, CineFlowDownloadService::class.java, episodeKey, false
            )
            dao.deleteDownload(episodeKey)
            scheduleNextIfSlotFree()
        }
    }

    internal suspend fun scheduleNextIfSlotFree() {
        val pending = dao.getPendingDownloads()
        val activeCount = pending.count { it.status == DownloadStatus.DOWNLOADING.name }
        val slotsAvailable = (2 - activeCount).coerceAtLeast(0)

        pending
            .filter { it.status == DownloadStatus.QUEUED.name }
            .take(slotsAvailable)
            .forEach { entity ->
                val request = OneTimeWorkRequestBuilder<DownloadWorker>()
                    .setInputData(workDataOf("EPISODE_KEY" to entity.id))
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiredNetworkType(NetworkType.CONNECTED)
                            .build()
                    )
                    .build()

                workManager.enqueueUniqueWork(
                    "dl_\${entity.id}",
                    ExistingWorkPolicy.KEEP,
                    request
                )
            }
    }
}
`
  },
  {
    path: 'app/build.gradle.kts',
    name: 'build.gradle.kts',
    category: 'Gradle',
    language: 'kotlin',
    content: `import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use(::load)
    }
}

val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) {
        file.inputStream().use(::load)
    }
}

fun readConfigLiteral(key: String): String {
    val raw = (localProperties.getProperty(key) ?: System.getenv(key) ?: "").trim()
    val escaped = raw.replace("\\\\", "\\\\\\\\").replace("\\"", "\\\\\\"")
    return "\\"\$escaped\\""
}

fun readSigningValue(propKey: String, envKey: String): String? {
    return (keystoreProperties.getProperty(propKey) ?: System.getenv(envKey))?.takeIf { it.isNotBlank() }
}

android {
    namespace = "com.cineflow.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.cineflow.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        buildConfigField("String", "SUPABASE_URL", readConfigLiteral("SUPABASE_URL"))
        buildConfigField("String", "SUPABASE_ANON_KEY", readConfigLiteral("SUPABASE_ANON_KEY"))
        buildConfigField("String", "TMDB_API_KEY", readConfigLiteral("TMDB_API_KEY"))
    }

    val releaseStorePath = readSigningValue("storeFile", "ANDROID_KEYSTORE_PATH")
    val releaseStorePassword = readSigningValue("storePassword", "ANDROID_KEYSTORE_PASSWORD")
    val releaseKeyAlias = readSigningValue("keyAlias", "ANDROID_KEY_ALIAS")
    val releaseKeyPassword = readSigningValue("keyPassword", "ANDROID_KEY_PASSWORD")

    if (releaseStorePath != null && releaseStorePassword != null && releaseKeyAlias != null && releaseKeyPassword != null) {
        signingConfigs {
            create("release") {
                storeFile = rootProject.file(releaseStorePath)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfigs.findByName("release")?.let {
                signingConfig = it
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.supabase.bom))
    implementation(libs.supabase.kt)
    implementation(libs.supabase.postgrest)
    implementation(libs.ktor.client.android)
    implementation(libs.ktor.client.cio)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.exoplayer.dash)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.media3.datasource)
    implementation(libs.androidx.media3.database)
    implementation(libs.coil.compose)
}
`
  },
  {
    path: 'build.gradle.kts',
    name: 'build.gradle.kts (Root)',
    category: 'Gradle',
    language: 'kotlin',
    content: `plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
}
`
  },
  {
    path: 'settings.gradle.kts',
    name: 'settings.gradle.kts',
    category: 'Gradle',
    language: 'kotlin',
    content: `pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "CineFlow"
include(":app")
`
  },
  {
    path: 'gradle/libs.versions.toml',
    name: 'libs.versions.toml',
    category: 'Gradle',
    language: 'toml',
    content: `[versions]
agp = "8.7.2"
kotlin = "2.0.21"
ksp = "2.0.21-1.0.27"
coreKtx = "1.13.1"
lifecycleRuntimeKtx = "2.8.7"
activityCompose = "1.9.3"
composeBom = "2024.11.00"
navigationCompose = "2.8.4"
supabase = "3.0.2"
ktor = "3.0.1"
serializationJson = "1.7.3"
room = "2.6.1"
work = "2.9.1"
media3 = "1.4.1"
coil = "2.7.0"

[libraries]
androidx-core-ktx = { group = "androidx.core", name = "core-ktx", version.ref = "coreKtx" }
androidx-lifecycle-runtime-ktx = { group = "androidx.lifecycle", name = "lifecycle-runtime-ktx", version.ref = "lifecycleRuntimeKtx" }
androidx-activity-compose = { group = "androidx.activity", name = "activity-compose", version.ref = "activityCompose" }
androidx-compose-bom = { group = "androidx.compose", name = "compose-bom", version.ref = "composeBom" }
androidx-ui = { group = "androidx.compose.ui", name = "ui" }
androidx-material3 = { group = "androidx.compose.material3", name = "material3" }
androidx-material-icons-extended = { group = "androidx.compose.material", name = "material-icons-extended" }
androidx-navigation-compose = { group = "androidx.navigation", name = "navigation-compose", version.ref = "navigationCompose" }

supabase-bom = { group = "io.github.jan-tennert.supabase", name = "bom", version.ref = "supabase" }
supabase-kt = { group = "io.github.jan-tennert.supabase", name = "supabase-kt" }
supabase-postgrest = { group = "io.github.jan-tennert.supabase", name = "postgrest-kt" }
ktor-client-android = { group = "io.ktor", name = "ktor-client-android", version.ref = "ktor" }
ktor-client-cio = { group = "io.ktor", name = "ktor-client-cio", version.ref = "ktor" }
kotlinx-serialization-json = { group = "org.jetbrains.kotlinx", name = "kotlinx-serialization-json", version.ref = "serializationJson" }

androidx-room-runtime = { group = "androidx.room", name = "room-runtime", version.ref = "room" }
androidx-room-ktx = { group = "androidx.room", name = "room-ktx", version.ref = "room" }
androidx-room-compiler = { group = "androidx.room", name = "room-compiler", version.ref = "room" }

androidx-work-runtime-ktx = { group = "androidx.work", name = "work-runtime-ktx", version.ref = "work" }
androidx-media3-exoplayer = { group = "androidx.media3", name = "media3-exoplayer", version.ref = "media3" }
androidx-media3-exoplayer-hls = { group = "androidx.media3", name = "media3-exoplayer-hls", version.ref = "media3" }
androidx-media3-exoplayer-dash = { group = "androidx.media3", name = "media3-exoplayer-dash", version.ref = "media3" }
androidx-media3-ui = { group = "androidx.media3", name = "media3-ui", version.ref = "media3" }
androidx-media3-datasource = { group = "androidx.media3", name = "media3-datasource", version.ref = "media3" }
androidx-media3-database = { group = "androidx.media3", name = "media3-database", version.ref = "media3" }
coil-compose = { group = "io.coil-kt", name = "coil-compose", version.ref = "coil" }

[plugins]
android-application = { id = "com.android.application", version.ref = "agp" }
kotlin-android = { id = "org.jetbrains.kotlin.android", version.ref = "kotlin" }
kotlin-compose = { id = "org.jetbrains.kotlin.plugin.compose", version.ref = "kotlin" }
kotlin-serialization = { id = "org.jetbrains.kotlin.plugin.serialization", version.ref = "kotlin" }
ksp = { id = "com.google.devtools.ksp", version.ref = "ksp" }
`
  },
  {
    path: 'app/src/main/AndroidManifest.xml',
    name: 'AndroidManifest.xml',
    category: 'Config',
    language: 'xml',
    content: `<manifest xmlns:android="http://schemas.android.com/apk/res/android">

    <uses-permission android:name="android.permission.INTERNET" />
    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_DATA_SYNC" />
    <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />

    <application
        android:allowBackup="true"
        android:label="@string/app_name"
        android:supportsRtl="true"
        android:theme="@style/Theme.CineFlow"
        android:usesCleartextTraffic="true">

        <activity
            android:name=".MainActivity"
            android:exported="true"
            android:theme="@style/Theme.CineFlow">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>

        <activity
            android:name=".player.ExoPlayerActivity"
            android:configChanges="orientation|screenSize|keyboardHidden"
            android:exported="false"
            android:screenOrientation="sensorLandscape"
            android:theme="@style/Theme.CineFlow" />

        <service
            android:name=".worker.CineFlowDownloadService"
            android:exported="false"
            android:foregroundServiceType="dataSync">
            <intent-filter>
                <action android:name="androidx.media3.exoplayer.downloadService.action.RESTART" />
                <category android:name="android.intent.category.DEFAULT" />
            </intent-filter>
        </service>
    </application>
</manifest>
`
  },
  {
    path: '.github/workflows/build-apk.yml',
    name: 'build-apk.yml',
    category: 'CI/CD',
    language: 'yaml',
    content: `name: Build Android APK

on:
  push:
    branches: [ "main" ]
  pull_request:
    branches: [ "main" ]
  workflow_dispatch:

jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - name: Checkout repository
        uses: actions/checkout@v4

      - name: Set up JDK 17
        uses: actions/setup-java@v4
        with:
          distribution: 'temurin'
          java-version: '17'

      - name: Accept Android SDK Licenses & Ensure Platform 35
        run: |
          SDK_MANAGER="\$(command -v sdkmanager || echo "\$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager")"
          if [ -x "\$SDK_MANAGER" ]; then
            yes | "\$SDK_MANAGER" --licenses > /dev/null || true
            "\$SDK_MANAGER" "platform-tools" "platforms;android-35" "build-tools;35.0.0"
          else
            echo "Using preinstalled Android SDK at \$ANDROID_HOME"
          fi

      - name: Set up Gradle
        uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: '8.10.2'

      - name: Prepare local.properties from GitHub Secrets
        env:
          SUPABASE_URL: \${{ secrets.SUPABASE_URL }}
          SUPABASE_ANON_KEY: \${{ secrets.SUPABASE_ANON_KEY }}
          TMDB_API_KEY: \${{ secrets.TMDB_API_KEY }}
        run: |
          {
            if [ -n "\$ANDROID_HOME" ]; then
              echo "sdk.dir=\${ANDROID_HOME}"
            fi
            echo "SUPABASE_URL=\${SUPABASE_URL}"
            echo "SUPABASE_ANON_KEY=\${SUPABASE_ANON_KEY}"
            echo "TMDB_API_KEY=\${TMDB_API_KEY}"
          } > local.properties

      - name: Build Debug APK
        env:
          SUPABASE_URL: \${{ secrets.SUPABASE_URL }}
          SUPABASE_ANON_KEY: \${{ secrets.SUPABASE_ANON_KEY }}
          TMDB_API_KEY: \${{ secrets.TMDB_API_KEY }}
        run: |
          if [ -f ./gradlew ]; then
            chmod +x gradlew
            ./gradlew assembleDebug --stacktrace
          else
            gradle assembleDebug --stacktrace
          fi

      - name: Build Signed Release APK (if keystore secret is set)
        env:
          ANDROID_KEYSTORE_BASE64: \${{ secrets.ANDROID_KEYSTORE_BASE64 }}
          ANDROID_KEYSTORE_PASSWORD: \${{ secrets.ANDROID_KEYSTORE_PASSWORD }}
          ANDROID_KEY_ALIAS: \${{ secrets.ANDROID_KEY_ALIAS }}
          ANDROID_KEY_PASSWORD: \${{ secrets.ANDROID_KEY_PASSWORD }}
          SUPABASE_URL: \${{ secrets.SUPABASE_URL }}
          SUPABASE_ANON_KEY: \${{ secrets.SUPABASE_ANON_KEY }}
          TMDB_API_KEY: \${{ secrets.TMDB_API_KEY }}
        run: |
          if [ -n "\$ANDROID_KEYSTORE_BASE64" ]; then
            echo "\$ANDROID_KEYSTORE_BASE64" | base64 --decode > app/release.keystore
            export ANDROID_KEYSTORE_PATH="app/release.keystore"
            if [ -f ./gradlew ]; then
              ./gradlew assembleRelease --stacktrace
            else
              gradle assembleRelease --stacktrace
            fi
          else
            echo "No release keystore configured; skipping assembleRelease."
          fi

      - name: Upload Debug APK Artifact
        uses: actions/upload-artifact@v4
        with:
          name: CineFlow-Debug-APK
          path: app/build/outputs/apk/debug/app-debug.apk

      - name: Upload Release APK Artifact
        if: hashFiles('app/build/outputs/apk/release/app-release.apk') != ''
        uses: actions/upload-artifact@v4
        with:
          name: CineFlow-Release-APK
          path: app/build/outputs/apk/release/app-release.apk
`
  },
  {
    path: '.gitignore',
    name: '.gitignore (Android)',
    category: 'Config',
    language: 'gitignore',
    content: `# Environnement & secrets
.env
.env.*
!.env.example
local.properties

# Keystores & signature Android
*.jks
*.keystore
keystore.properties

# Builds Gradle & Android
.gradle/
build/
app/build/
*.apk
*.aab

# IDE, OS & artefacts Web
.idea/
*.iml
.DS_Store
node_modules/
dist/
`
  },
  {
    path: '.env.example',
    name: '.env.example (Android)',
    category: 'Config',
    language: 'dotenv',
    content: `# Configuration locale Android / CI (laisser les valeurs vides dans ce modèle)
SUPABASE_URL=""
SUPABASE_ANON_KEY=""
TMDB_API_KEY=""

# Signature Release (optionnel)
ANDROID_KEYSTORE_PATH=""
ANDROID_KEYSTORE_PASSWORD=""
ANDROID_KEY_ALIAS=""
ANDROID_KEY_PASSWORD=""
`
  },
  {
    path: 'local.properties.example',
    name: 'local.properties.example',
    category: 'Config',
    language: 'properties',
    content: `# Copier ce fichier vers local.properties (ignoré par Git)
sdk.dir=
SUPABASE_URL=
SUPABASE_ANON_KEY=
TMDB_API_KEY=
`
  }
];
