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
import android.widget.Toast
import com.cineflow.app.data.FirebaseCommunityClient
import com.cineflow.app.data.local.VisitorIdentityManager
import com.cineflow.app.data.model.DownloadQuality
import com.cineflow.app.data.model.GroupedEpisode
import com.cineflow.app.data.model.GroupedWork
import com.cineflow.app.data.model.LangueCode
import com.cineflow.app.data.repository.AnimeComment
import com.cineflow.app.data.repository.CommunityRepository
import com.cineflow.app.extractor.WebViewStreamExtractor
import com.cineflow.app.ui.components.ReportDialog
import com.cineflow.app.ui.components.workCommentsSectionItems
import com.cineflow.app.worker.DetectedQualityInfo
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

@Composable
fun SeriesDetailScreen(
    work: GroupedWork,
    downloadedEpisodeKeys: Set<String>,
    downloadedLanguageMap: Map<String, LangueCode> = emptyMap(),
    onBack: () -> Unit,
    onSelectEpisode: (GroupedEpisode) -> Unit,
    onSeasonSelected: (Int) -> Unit = {},
    onDownloadSeasonBatch: (season: Int, episodes: List<GroupedEpisode>, preferredLanguage: LangueCode, quality: DownloadQuality) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val visitorIdentity = remember { VisitorIdentityManager.getOrCreateIdentity(context) }

    var selectedSeason by remember(work.id) {
        mutableIntStateOf(work.seasons.firstOrNull() ?: 1)
    }
    LaunchedEffect(work.id, work.seasons) {
        if (work.seasons.isNotEmpty() && selectedSeason !in work.seasons) {
            selectedSeason = work.seasons.first()
        }
    }
    var episodePage by remember(work.id, selectedSeason) { mutableIntStateOf(0) }
    var showBatchSelectionDialog by remember { mutableStateOf(false) }
    var showReportDialog by remember { mutableStateOf(false) }

    var comments by remember(work.id) { mutableStateOf<List<AnimeComment>>(emptyList()) }
    var isLoadingComments by remember(work.id) { mutableStateOf(false) }
    var commentsError by remember(work.id) { mutableStateOf<String?>(null) }
    var commentDraft by remember(work.id) { mutableStateOf("") }
    var isPostingComment by remember(work.id) { mutableStateOf(false) }

    LaunchedEffect(work.id) {
        if (!FirebaseCommunityClient.isConfigured(context)) return@LaunchedEffect
        isLoadingComments = true
        commentsError = null
        runCatching {
            CommunityRepository.fetchCommentsForWork(context, work.id)
        }.onSuccess {
            comments = it
        }.onFailure { err ->
            commentsError = err.localizedMessage ?: "Impossible de charger les commentaires."
        }
        isLoadingComments = false
    }

    val detectedQualitiesMap = remember(work.id) { mutableStateMapOf<String, List<String>>() }
    val detectedQualityDetailsMap = remember(work.id) { mutableStateMapOf<String, List<DetectedQualityInfo>>() }
    val detectingEpisodeKeys = remember(work.id) { mutableStateMapOf<String, Boolean>() }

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

    LaunchedEffect(visibleEpisodes) {
        val extractor = WebViewStreamExtractor(context)
        val semaphore = Semaphore(3)
        visibleEpisodes.forEach { ep ->
            if (!detectedQualitiesMap.containsKey(ep.key) && ep.lecteurs.isNotEmpty()) {
                detectingEpisodeKeys[ep.key] = true
                launch {
                    semaphore.withPermit {
                        val res = runCatching { extractor.detectAvailableQualities(ep, maxRobots = 8) }.getOrNull()
                        detectedQualitiesMap[ep.key] = res?.qualities.orEmpty()
                        detectedQualityDetailsMap[ep.key] = res?.qualityDetails.orEmpty()
                        detectingEpisodeKeys[ep.key] = false
                    }
                }
            }
        }
    }

    if (showBatchSelectionDialog && seasonEpisodes.isNotEmpty()) {
        EpisodeDownloadSelectionDialog(
            title = "${work.titreSerie} • Saison $selectedSeason",
            episodes = seasonEpisodes,
            downloadedKeys = downloadedEpisodeKeys,
            downloadedLanguageMap = downloadedLanguageMap,
            initialQualitiesMap = detectedQualitiesMap.toMap(),
            initialQualityDetailsMap = detectedQualityDetailsMap.toMap(),
            onQualitiesDetected = { epKey, qs ->
                detectedQualitiesMap[epKey] = qs
                detectingEpisodeKeys[epKey] = false
            },
            onQualityDetailsDetected = { epKey, details ->
                detectedQualityDetailsMap[epKey] = details
            },
            onDismiss = { showBatchSelectionDialog = false },
            onConfirm = { chosenEpisodes, lang, quality ->
                showBatchSelectionDialog = false
                onDownloadSeasonBatch(selectedSeason, chosenEpisodes, lang, quality)
            }
        )
    }

    if (showReportDialog) {
        ReportDialog(
            workId = work.id,
            workTitle = work.titreSerie,
            initialEpisodeLabel = if (work.seasons.size > 1) "Saison $selectedSeason" else "",
            onDismiss = { showReportDialog = false }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF08090C))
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
                                .background(Color(0xFF11131B))
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        Color(0xCC08090C),
                                        Color(0xFF08090C)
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
                            .background(Color(0xAA08090C))
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Retour",
                            tint = Color.White
                        )
                    }

                    IconButton(
                        onClick = { showReportDialog = true },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .statusBarsPadding()
                            .padding(16.dp)
                            .clip(CircleShape)
                            .background(Color(0xAA08090C))
                    ) {
                        Icon(
                            imageVector = CineFlowIcons.Flag,
                            contentDescription = "Signaler un problème",
                            tint = Color(0xFFFBBF24)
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
                                    .border(1.dp, Color(0xFF242938), RoundedCornerShape(14.dp))
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .width(100.dp)
                                    .height(150.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(0xFF11131B))
                                    .border(1.dp, Color(0xFF242938), RoundedCornerShape(14.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = work.titreSerie.take(2).uppercase(),
                                    color = Color(0xFF64748B),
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
                                    color = Color(0xFFE11D48),
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = "ANIMÉ",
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
                                    color = Color(0xFF94A3B8),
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
                                    text = work.genres.joinToString(" · "),
                                    color = Color(0xFF94A3B8),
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
                            onClick = { showBatchSelectionDialog = true },
                            shape = RoundedCornerShape(12.dp),
                            border = ButtonDefaults.outlinedButtonBorder(enabled = true)
                        ) {
                            Icon(
                                imageVector = CineFlowIcons.Download,
                                contentDescription = null,
                                tint = Color(0xFFF43F5E),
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
                                        selectedContainerColor = Color(0xFFE11D48),
                                        selectedLabelColor = Color.White,
                                        containerColor = Color(0xFF11131B),
                                        labelColor = Color(0xFF94A3B8)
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
                                        selectedContainerColor = Color(0xFFE11D48),
                                        selectedLabelColor = Color.White,
                                        containerColor = Color(0xFF11131B),
                                        labelColor = Color(0xFF94A3B8)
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
                    isDetectingQualities = detectingEpisodeKeys[episode.key] == true ||
                        (!detectedQualitiesMap.containsKey(episode.key) && (episode.lecteurs.isNotEmpty() || !episode.lecteursLoaded)),
                    detectedQualities = detectedQualitiesMap[episode.key].orEmpty(),
                    detectedQualityDetails = detectedQualityDetailsMap[episode.key].orEmpty(),
                    onClick = { onSelectEpisode(episode) }
                )
            }

            workCommentsSectionItems(
                comments = comments,
                isLoading = isLoadingComments,
                error = commentsError,
                visitorLabel = visitorIdentity.visitorLabel,
                draftText = commentDraft,
                isPosting = isPostingComment,
                onDraftChange = { commentDraft = it },
                onOpenReport = { showReportDialog = true },
                onPostComment = {
                    val trimmed = commentDraft.trim()
                    if (trimmed.isEmpty() || isPostingComment) return@workCommentsSectionItems
                    if (!FirebaseCommunityClient.isConfigured(context)) {
                        commentsError = "Service de commentaires non configuré dans ce build."
                        return@workCommentsSectionItems
                    }
                    scope.launch {
                        isPostingComment = true
                        commentsError = null
                        runCatching {
                            CommunityRepository.createComment(
                                context = context,
                                workId = work.id,
                                workTitle = work.titreSerie,
                                content = trimmed
                            )
                        }.onSuccess { created ->
                            comments = listOf(created) + comments
                            commentDraft = ""
                            Toast.makeText(context, "Commentaire publié.", Toast.LENGTH_SHORT).show()
                        }.onFailure { err ->
                            commentsError = err.localizedMessage ?: "Échec de publication."
                        }
                        isPostingComment = false
                    }
                }
            )
        }
    }
}

@Composable
private fun EpisodeRowCard(
    episode: GroupedEpisode,
    isDownloaded: Boolean,
    isDetectingQualities: Boolean,
    detectedQualities: List<String>,
    detectedQualityDetails: List<DetectedQualityInfo> = emptyList(),
    onClick: () -> Unit
) {
    val qualityBadges = remember(detectedQualities, detectedQualityDetails) {
        if (detectedQualityDetails.isNotEmpty()) {
            detectedQualityDetails.map { d ->
                if (d.sizeLabel.isNotBlank()) "${d.label} (${d.sizeLabel})" else d.label
            }
        } else {
            detectedQualities
        }
    }

    Surface(
        onClick = onClick,
        color = Color(0xFF11131B),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .border(1.dp, Color(0xFF242938), RoundedCornerShape(16.dp))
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
                        color = Color(0xFFF43F5E),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = episode.episodeTitle,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (isDetectingQualities) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 1.6.dp,
                            color = Color(0xFFFBBF24)
                        )
                    }
                }

                if (!isDetectingQualities && qualityBadges.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(5.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(qualityBadges) { q ->
                            Surface(
                                color = Color(0xFF181B26),
                                shape = RoundedCornerShape(5.dp),
                                modifier = Modifier.border(0.5.dp, Color(0xFF2E3448), RoundedCornerShape(5.dp))
                            ) {
                                Text(
                                    text = q,
                                    color = Color(0xFFE4E4E7),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    episode.availableLanguages.forEach { lang ->
                        Surface(
                            color = Color(0xFF171A24),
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
                        text = "· ${episode.duration}",
                        color = Color(0xFF64748B),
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
                    color = Color(0xFFE11D48),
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
