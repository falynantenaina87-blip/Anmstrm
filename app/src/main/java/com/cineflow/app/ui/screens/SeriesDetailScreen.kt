package com.cineflow.app.ui.screens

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
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import com.cineflow.app.ui.icons.CineFlowIcons
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.cineflow.app.data.model.DownloadQuality
import com.cineflow.app.data.model.GroupedEpisode
import com.cineflow.app.data.model.GroupedWork

@Composable
fun SeriesDetailScreen(
    work: GroupedWork,
    downloadedEpisodeKeys: Set<String>,
    onBack: () -> Unit,
    onSelectEpisode: (GroupedEpisode) -> Unit,
    onSeasonSelected: (Int) -> Unit = {},
    onDownloadSeasonBatch: (season: Int, episodes: List<GroupedEpisode>, quality: DownloadQuality) -> Unit
) {
    var selectedSeason by remember(work.id) {
        mutableIntStateOf(work.seasons.firstOrNull() ?: 1)
    }
    LaunchedEffect(work.id, work.seasons) {
        if (work.seasons.isNotEmpty() && selectedSeason !in work.seasons) {
            selectedSeason = work.seasons.first()
        }
    }
    var episodePage by remember(work.id, selectedSeason) { mutableIntStateOf(0) }
    var showBatchQualityDialog by remember { mutableStateOf(false) }

    val seasonEpisodes = remember(work, selectedSeason) {
        work.episodes.filter { it.saison == selectedSeason }.distinctBy { it.key }
    }
    val episodesPerPage = 50
    val totalPages = ((seasonEpisodes.size + episodesPerPage - 1) / episodesPerPage).coerceAtLeast(1)
    val safePage = episodePage.coerceIn(0, totalPages - 1)
    val visibleEpisodes = remember(seasonEpisodes, safePage) {
        val start = safePage * episodesPerPage
        val end = minOf(start + episodesPerPage, seasonEpisodes.size)
        if (start < end) seasonEpisodes.subList(start, end) else emptyList()
    }

    if (showBatchQualityDialog && seasonEpisodes.isNotEmpty()) {
        DownloadQualityDialog(
            title = "Qualité pour la saison $selectedSeason",
            subtitle = "${work.titreSerie} • ${seasonEpisodes.size} épisode(s)",
            onDismiss = { showBatchQualityDialog = false },
            onConfirm = { quality ->
                showBatchQualityDialog = false
                onDownloadSeasonBatch(selectedSeason, seasonEpisodes, quality)
            }
        )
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
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(340.dp)
                ) {
                    if (work.backdropUrl.isNotBlank()) {
                        val ctx = LocalContext.current
                        AsyncImage(
                            model = remember(work.backdropUrl) {
                                ImageRequest.Builder(ctx)
                                    .data(work.backdropUrl)
                                    .size(720, 405)
                                    .setHeader("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/126.0.0.0 Mobile Safari/537.36")
                                    .crossfade(true)
                                    .build()
                            },
                            contentDescription = work.titreSerie,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0xFF18181B))
                        )
                    }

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
                        if (work.posterUrl.isNotBlank()) {
                            val ctx = LocalContext.current
                            AsyncImage(
                                model = remember(work.posterUrl) {
                                    ImageRequest.Builder(ctx)
                                        .data(work.posterUrl)
                                        .size(360, 540)
                                        .setHeader("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/126.0.0.0 Mobile Safari/537.36")
                                        .crossfade(true)
                                        .build()
                                },
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .width(100.dp)
                                    .height(150.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .border(1.dp, Color(0xFF27272A), RoundedCornerShape(14.dp))
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .width(100.dp)
                                    .height(150.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(0xFF18181B))
                                    .border(1.dp, Color(0xFF27272A), RoundedCornerShape(14.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = work.titreSerie.take(2).uppercase(),
                                    color = Color(0xFF71717A),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 22.sp
                                )
                            }
                        }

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
                                        text = "${work.rating}",
                                        color = Color(0xFFFBBF24),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                Text(
                                    text = "${work.releaseYear}",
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

                            if (work.genres.isNotEmpty()) {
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
            }

            if (work.synopsis.isNotBlank()) {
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
            }

            item {
                Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Épisodes (${seasonEpisodes.size})",
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )

                        OutlinedButton(
                            onClick = { showBatchQualityDialog = true },
                            shape = RoundedCornerShape(12.dp),
                            border = ButtonDefaults.outlinedButtonBorder(enabled = true)
                        ) {
                            Icon(
                                imageVector = CineFlowIcons.Download,
                                contentDescription = null,
                                tint = Color(0xFFEF4444),
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Télécharger S$selectedSeason",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    if (work.seasons.size > 1) {
                        Spacer(modifier = Modifier.height(12.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(work.seasons.distinct()) { season ->
                                val isSelected = season == selectedSeason
                                FilterChip(
                                    selected = isSelected,
                                    onClick = {
                                        selectedSeason = season
                                        onSeasonSelected(season)
                                    },
                                    label = {
                                        Text(
                                            text = "Saison $season",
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

                    if (totalPages > 1) {
                        Spacer(modifier = Modifier.height(10.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items((0 until totalPages).toList()) { pageIdx ->
                                val startNum = pageIdx * episodesPerPage + 1
                                val endNum = minOf((pageIdx + 1) * episodesPerPage, seasonEpisodes.size)
                                FilterChip(
                                    selected = safePage == pageIdx,
                                    onClick = { episodePage = pageIdx },
                                    label = {
                                        Text(
                                            text = "Ép. $startNum–$endNum",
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

            items(visibleEpisodes, key = { it.key }) { episode ->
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
                        text = episode.codeEpisode ?: "Ép. ${episode.episode}",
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
                        text = "• ${episode.duration}",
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
                        imageVector = CineFlowIcons.Download,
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
