package com.cineflow.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import com.cineflow.app.ui.icons.CineFlowIcons
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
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
import com.cineflow.app.data.repository.MonetizationConfig
import com.cineflow.app.extractor.WebViewStreamExtractor
import com.cineflow.app.ui.components.AnimeAuraColors
import com.cineflow.app.ui.components.MonetizationBannerSlot
import com.cineflow.app.ui.components.NeonTagBadge
import com.cineflow.app.ui.components.ReportDialog
import com.cineflow.app.ui.components.resolveAnimeAura
import com.cineflow.app.ui.components.tactilePressScale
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
    monetizationConfig: MonetizationConfig = MonetizationConfig(),
    onBack: () -> Unit,
    onSelectEpisode: (GroupedEpisode) -> Unit,
    onSeasonSelected: (Int) -> Unit = {},
    onDownloadSeasonBatch: (season: Int, episodes: List<GroupedEpisode>, preferredLanguage: LangueCode, quality: DownloadQuality) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val visitorIdentity = remember { VisitorIdentityManager.getOrCreateIdentity(context) }
    val aura = remember(work.id, work.genres) { resolveAnimeAura(work.id, work.genres) }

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
                        .height(360.dp)
                ) {
                    if (work.backdropUrl.isNotBlank()) {
                        val ctx = LocalContext.current
                        AsyncImage(
                            model = remember(work.backdropUrl) {
                                ImageRequest.Builder(ctx)
                                    .data(work.backdropUrl)
                                    .size(720, 420)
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
                                .background(
                                    Brush.linearGradient(
                                        colors = listOf(aura.surfaceTint, Color(0xFF0A0C12))
                                    )
                                )
                        )
                    }

                    // Halo néon d'ambiance cinéma dérivé de l'animé
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(aura.glow.copy(alpha = 0.48f), Color.Transparent),
                                center = Offset(72.dp.toPx(), size.height * 0.72f),
                                radius = 190.dp.toPx()
                            ),
                            center = Offset(72.dp.toPx(), size.height * 0.72f),
                            radius = 190.dp.toPx()
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color(0x5508090C),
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
                            .background(Color(0xBA0B0D14))
                            .border(1.dp, Color(0x33FFFFFF), CircleShape)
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
                            .background(Color(0xBA0B0D14))
                            .border(1.dp, Color(0x44FBBF24), CircleShape)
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
                        val posterShape = RoundedCornerShape(16.dp)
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
                                    .width(104.dp)
                                    .height(154.dp)
                                    .clip(posterShape)
                                    .border(
                                        1.6.dp,
                                        Brush.linearGradient(
                                            colors = listOf(aura.primary, aura.secondary)
                                        ),
                                        posterShape
                                    )
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .width(104.dp)
                                    .height(154.dp)
                                    .clip(posterShape)
                                    .background(aura.surfaceTint)
                                    .border(
                                        1.6.dp,
                                        Brush.linearGradient(
                                            colors = listOf(aura.primary, aura.secondary)
                                        ),
                                        posterShape
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = work.titreSerie.take(2).uppercase(),
                                    color = aura.primary,
                                    fontWeight = FontWeight.Black,
                                    fontSize = 24.sp
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(16.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                NeonTagBadge(
                                    text = "ANIMÉ",
                                    accentColor = aura.primary,
                                    containerColor = Color(0xCC160C14)
                                )

                                if (work.rating > 0.0) {
                                    Surface(
                                        color = Color(0xBB11131B),
                                        shape = RoundedCornerShape(7.dp),
                                        modifier = Modifier.border(0.8.dp, Color(0x55FBBF24), RoundedCornerShape(7.dp))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Star,
                                                contentDescription = null,
                                                tint = Color(0xFFFBBF24),
                                                modifier = Modifier.size(12.dp)
                                            )
                                            Spacer(modifier = Modifier.width(3.dp))
                                            Text(
                                                text = "${work.rating}",
                                                color = Color(0xFFFBBF24),
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Black
                                            )
                                        }
                                    }
                                }

                                Text(
                                    text = "${work.releaseYear}",
                                    color = Color(0xFFCBD5E1),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            Text(
                                text = work.titreSerie,
                                color = Color.White,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Black,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )

                            if (work.genres.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    items(work.genres.take(4)) { g ->
                                        Surface(
                                            color = Color(0xAA161A26),
                                            shape = RoundedCornerShape(6.dp),
                                            modifier = Modifier.border(0.6.dp, Color(0xFF2D3347), RoundedCornerShape(6.dp))
                                        ) {
                                            Text(
                                                text = g,
                                                color = Color(0xFFE4E4E7),
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (work.synopsis.isNotBlank()) {
                item {
                    Surface(
                        color = Color(0xFF0E1119),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 6.dp)
                            .border(1.dp, Color(0xFF1F2434), RoundedCornerShape(16.dp))
                    ) {
                        Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                            Box(
                                modifier = Modifier
                                    .width(4.dp)
                                    .fillMaxHeight()
                                    .background(
                                        Brush.verticalGradient(
                                            colors = listOf(aura.primary, aura.secondary)
                                        )
                                    )
                            )
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text(
                                    text = "SYNOPSIS",
                                    color = aura.primary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Black,
                                    letterSpacing = 1.1.sp
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = work.synopsis,
                                    color = Color(0xFFE4E4E7),
                                    fontSize = 13.5.sp,
                                    lineHeight = 20.sp
                                )
                            }
                        }
                    }
                }
            }

            item(key = "monetization_banner") {
                MonetizationBannerSlot(
                    config = monetizationConfig,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                )
            }

            item {
                Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(4.dp)
                                    .height(18.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(aura.primary)
                            )
                            Text(
                                text = "Épisodes (${seasonEpisodes.size})",
                                color = Color.White,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }

                        OutlinedButton(
                            onClick = { showBatchSelectionDialog = true },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = Color(0x22E11D48)
                            ),
                            border = BorderStroke(1.dp, Color(0x77F43F5E))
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
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    if (work.seasons.size > 1) {
                        Spacer(modifier = Modifier.height(12.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(work.seasons.distinct()) { season ->
                                val isSelected = season == selectedSeason
                                Surface(
                                    onClick = {
                                        selectedSeason = season
                                        onSeasonSelected(season)
                                    },
                                    color = if (isSelected) Color.Transparent else Color(0xFF11131B),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .then(
                                            if (isSelected) {
                                                Modifier.background(
                                                    Brush.horizontalGradient(
                                                        colors = listOf(Color(0xFFE11D48), aura.primary)
                                                    )
                                                )
                                            } else {
                                                Modifier.border(1.dp, Color(0xFF242938), RoundedCornerShape(12.dp))
                                            }
                                        )
                                ) {
                                    Text(
                                        text = "Saison $season",
                                        color = if (isSelected) Color.White else Color(0xFF94A3B8),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                    )
                                }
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
                    aura = aura,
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
    aura: AnimeAuraColors,
    isDownloaded: Boolean,
    isDetectingQualities: Boolean,
    detectedQualities: List<String>,
    detectedQualityDetails: List<DetectedQualityInfo> = emptyList(),
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val qualityBadges = remember(detectedQualities, detectedQualityDetails) {
        if (detectedQualityDetails.isNotEmpty()) {
            detectedQualityDetails.map { d ->
                if (d.sizeLabel.isNotBlank()) "${d.label} (${d.sizeLabel})" else d.label
            }
        } else {
            detectedQualities
        }
    }

    val borderBrush = if (isDownloaded) {
        Brush.horizontalGradient(colors = listOf(Color(0x8810B981), Color(0xFF242938)))
    } else {
        Brush.horizontalGradient(colors = listOf(aura.primary.copy(alpha = 0.42f), Color(0xFF242938)))
    }

    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        color = Color(0xFF11131B),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .tactilePressScale(interactionSource, pressedScale = 0.98f)
            .border(1.dp, borderBrush, RoundedCornerShape(16.dp))
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (isDownloaded) Color(0x2210B981) else aura.surfaceTint
                    )
                    .border(
                        1.dp,
                        if (isDownloaded) Color(0x7710B981) else aura.primary.copy(alpha = 0.55f),
                        RoundedCornerShape(12.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "${episode.episode}",
                    color = if (isDownloaded) Color(0xFF34D399) else aura.primary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Black
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = episode.codeEpisode ?: "Ép. ${episode.episode}",
                        color = aura.primary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold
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

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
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
                    shape = CircleShape,
                    modifier = Modifier.border(1.dp, Color(0xFF10B981), CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "Téléchargé",
                        tint = Color(0xFF34D399),
                        modifier = Modifier
                            .padding(8.dp)
                            .size(18.dp)
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                colors = listOf(Color(0xFFE11D48), aura.primary)
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "Choisir le lecteur",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

