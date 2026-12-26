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
import androidx.compose.foundation.lazy.rememberLazyListState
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
import com.cineflow.app.data.local.PlaybackProgressEntity
import com.cineflow.app.data.local.VisitorIdentityManager
import com.cineflow.app.data.model.DownloadQuality
import com.cineflow.app.data.model.GroupedEpisode
import com.cineflow.app.data.model.GroupedWork
import com.cineflow.app.data.model.LangueCode
import com.cineflow.app.data.model.ResolvedLecteur
import com.cineflow.app.data.repository.AnimeComment
import com.cineflow.app.data.repository.CommunityRepository
import com.cineflow.app.extractor.WebViewStreamExtractor
import com.cineflow.app.ui.components.AnimeAuraColors
import com.cineflow.app.ui.components.InlineHeroPlaybackState
import com.cineflow.app.ui.components.InlineHeroVideoPlayer
import com.cineflow.app.ui.components.NeonTagBadge
import com.cineflow.app.ui.components.ReportDialog
import com.cineflow.app.ui.components.resolveAnimeAura
import com.cineflow.app.ui.components.tactilePressScale
import com.cineflow.app.ui.components.workCommentsSectionItems
import com.cineflow.app.ui.theme.LocalAnimstreamTheme
import com.cineflow.app.worker.DetectedQualityInfo
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

@Composable
fun SeriesDetailScreen(
    work: GroupedWork,
    downloadedEpisodeKeys: Set<String>,
    downloadedLanguageMap: Map<String, LangueCode> = emptyMap(),
    playbackProgressMap: Map<String, PlaybackProgressEntity> = emptyMap(),
    lastWatchedEpisodeKey: String? = null,
    isFavorite: Boolean = false,
    isLoadingEpisodes: Boolean = false,
    isLoadingSeasonQualities: Boolean = false,
    inlinePlaybackState: InlineHeroPlaybackState? = null,
    onBack: () -> Unit,
    onToggleFavorite: () -> Unit = {},
    onSelectEpisode: (GroupedEpisode) -> Unit,
    onQuickPlayInline: (GroupedEpisode) -> Unit = onSelectEpisode,
    onCloseInlinePlayer: () -> Unit = {},
    onExpandInlineFullscreen: (useWebMode: Boolean) -> Unit = {},
    onSelectInlineLecteur: (ResolvedLecteur) -> Unit = {},
    onTryNextInlineLecteur: () -> Unit = {},
    onSeasonSelected: (Int) -> Unit = {},
    onHydrateVisibleEpisodes: (season: Int, episodeKeys: Set<String>) -> Unit = { _, _ -> },
    commentsEnabled: Boolean = true,
    onDownloadSeasonBatch: (season: Int, episodes: List<GroupedEpisode>, preferredLanguage: LangueCode, quality: DownloadQuality) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val activeInlinePlayback = inlinePlaybackState?.takeIf { it.workId == work.id }
    LaunchedEffect(activeInlinePlayback?.episode?.key) {
        if (activeInlinePlayback != null) {
            listState.animateScrollToItem(0)
        }
    }
    val visitorIdentity = remember { VisitorIdentityManager.getOrCreateIdentity(context) }
    val aura = remember(work.id, work.genres) { resolveAnimeAura(work.id, work.genres) }
    val theme = LocalAnimstreamTheme.current
    val borderCol = theme.textOnSurface.copy(alpha = 0.16f)
    val mutedOnSurface = theme.textOnSurface.copy(alpha = 0.78f)
    val mutedOnBg = theme.textOnBg.copy(alpha = 0.80f)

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

    val resumeTargetEpisode = remember(work.episodes, playbackProgressMap, lastWatchedEpisodeKey) {
        if (work.episodes.isEmpty()) return@remember null
        val matchedIdx = lastWatchedEpisodeKey?.let { key ->
            work.episodes.indexOfFirst { it.key == key }
        }?.takeIf { it >= 0 }
        if (matchedIdx != null) {
            val ep = work.episodes[matchedIdx]
            val prog = playbackProgressMap[ep.key]
            val isFinished = prog != null && prog.durationMs > 0L && prog.positionMs >= (prog.durationMs * 0.85).toLong()
            if (isFinished) work.episodes.getOrNull(matchedIdx + 1) ?: ep else ep
        } else {
            val mostRecentKey = playbackProgressMap.entries
                .filter { entry -> work.episodes.any { it.key == entry.key } }
                .maxByOrNull { it.value.updatedAt }
                ?.key
            if (mostRecentKey != null) {
                val idx = work.episodes.indexOfFirst { it.key == mostRecentKey }
                val ep = work.episodes.getOrNull(idx)
                val prog = playbackProgressMap[mostRecentKey]
                val isFinished = prog != null && prog.durationMs > 0L && prog.positionMs >= (prog.durationMs * 0.85).toLong()
                if (ep != null && isFinished) work.episodes.getOrNull(idx + 1) ?: ep else ep ?: work.episodes.first()
            } else {
                work.episodes.first()
            }
        }
    }

    LaunchedEffect(work.id, selectedSeason, safePage, visibleEpisodes.size) {
        val unloadedKeys = visibleEpisodes
            .filter { ep -> !ep.lecteursLoaded && ep.sourceFilmIds.isNotEmpty() }
            .map { it.key }
            .toSet()
        if (unloadedKeys.isNotEmpty()) {
            onHydrateVisibleEpisodes(selectedSeason, unloadedKeys)
        }
    }

    LaunchedEffect(visibleEpisodes) {
        val toProbe = visibleEpisodes
            .filter { ep -> !detectedQualitiesMap.containsKey(ep.key) && ep.lecteurs.isNotEmpty() }
            .take(4)
        if (toProbe.isEmpty()) return@LaunchedEffect
        val extractor = WebViewStreamExtractor(context)
        val semaphore = Semaphore(2)
        toProbe.forEach { ep ->
            detectingEpisodeKeys[ep.key] = true
            launch {
                semaphore.withPermit {
                    val res = runCatching { extractor.detectAvailableQualities(ep, maxRobots = 4) }.getOrNull()
                    detectedQualitiesMap[ep.key] = res?.qualities.orEmpty()
                    detectedQualityDetailsMap[ep.key] = res?.qualityDetails.orEmpty()
                    detectingEpisodeKeys[ep.key] = false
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
            .background(theme.bg)
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 32.dp)
        ) {
            item {
                if (activeInlinePlayback != null) {
                    InlineHeroVideoPlayer(
                        state = activeInlinePlayback,
                        seriesTitle = work.titreSerie,
                        onClose = onCloseInlinePlayer,
                        onExpandFullscreen = onExpandInlineFullscreen,
                        onSelectLecteur = onSelectInlineLecteur,
                        onTryNextLecteur = onTryNextInlineLecteur
                    )
                } else {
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
                                        colors = listOf(aura.surfaceTint, theme.surfaceMuted)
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
                                        theme.bg.copy(alpha = 0.33f),
                                        theme.bg.copy(alpha = 0.80f),
                                        theme.bg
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
                            .background(theme.surface.copy(alpha = 0.80f))
                            .border(1.dp, borderCol, CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Retour",
                            tint = theme.textOnSurface
                        )
                    }

                    Row(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .statusBarsPadding()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onToggleFavorite,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (isFavorite) theme.accent.copy(alpha = 0.33f) else theme.surface.copy(alpha = 0.80f))
                                .border(
                                    1.dp,
                                    if (isFavorite) Color(0xFFDC2626) else borderCol,
                                    CircleShape
                                )
                        ) {
                            Icon(
                                imageVector = if (isFavorite) CineFlowIcons.Favorite else CineFlowIcons.FavoriteBorder,
                                contentDescription = if (isFavorite) "Retirer des favoris" else "Ajouter aux favoris",
                                tint = if (isFavorite) theme.gold else theme.textOnSurface
                            )
                        }
                        IconButton(
                            onClick = { showReportDialog = true },
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(theme.surface.copy(alpha = 0.80f))
                                .border(1.dp, Color(0x44FBBF24), CircleShape)
                        ) {
                            Icon(
                                imageVector = CineFlowIcons.Flag,
                                contentDescription = "Signaler un problème",
                                tint = Color(0xFFFBBF24)
                            )
                        }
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
                                    containerColor = theme.surface.copy(alpha = 0.87f)
                                )

                                if (work.rating > 0.0) {
                                    Surface(
                                        color = theme.surface.copy(alpha = 0.87f),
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
                                    color = mutedOnBg,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            Text(
                                text = work.titreSerie,
                                color = theme.textOnBg,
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
                                            color = theme.surfaceMuted.copy(alpha = 0.80f),
                                            shape = RoundedCornerShape(6.dp),
                                            modifier = Modifier.border(0.6.dp, borderCol, RoundedCornerShape(6.dp))
                                        ) {
                                            Text(
                                                text = g,
                                                color = mutedOnSurface,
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
            }

            if (!isLoadingEpisodes && !isLoadingSeasonQualities && resumeTargetEpisode != null) {
                item {
                    val prog = playbackProgressMap[resumeTargetEpisode.key]
                    val hasPartialProgress = prog != null && prog.durationMs > 0L && prog.positionMs > 5_000L && prog.positionMs < (prog.durationMs * 0.85).toLong()
                    val code = resumeTargetEpisode.codeEpisode ?: "S${resumeTargetEpisode.saison} Ép.${resumeTargetEpisode.episode}"
                    val ctaLabel = if (hasPartialProgress) {
                        "Reprendre $code"
                    } else if (lastWatchedEpisodeKey != null || playbackProgressMap.keys.any { k -> work.episodes.any { it.key == k } }) {
                        "Épisode suivant · $code"
                    } else {
                        "Regarder · $code"
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { onQuickPlayInline(resumeTargetEpisode) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = theme.accent,
                                contentColor = theme.textOnAccent
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f).height(46.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = theme.textOnAccent,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = ctaLabel,
                                color = theme.textOnAccent,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = onToggleFavorite,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(
                                1.dp,
                                if (isFavorite) theme.gold.copy(alpha = 0.60f) else borderCol
                            ),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (isFavorite) theme.accent.copy(alpha = 0.27f) else theme.surface
                            ),
                            modifier = Modifier.height(46.dp)
                        ) {
                            Icon(
                                imageVector = if (isFavorite) CineFlowIcons.Favorite else CineFlowIcons.FavoriteBorder,
                                contentDescription = null,
                                tint = if (isFavorite) theme.gold else mutedOnSurface,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isFavorite) "En liste" else "À voir",
                                color = theme.textOnSurface,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            if (work.synopsis.isNotBlank()) {
                item {
                    Surface(
                        color = theme.surfaceMuted,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 6.dp)
                            .border(1.dp, borderCol, RoundedCornerShape(16.dp))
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
                                    color = mutedOnSurface,
                                    fontSize = 13.5.sp,
                                    lineHeight = 20.sp
                                )
                            }
                        }
                    }
                }
            }

            item {
                val isAnyQualityDetecting = detectingEpisodeKeys.values.any { it }
                val showEpisodesWait = isLoadingEpisodes || isLoadingSeasonQualities
                val showQualityWait = !showEpisodesWait && isAnyQualityDetecting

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
                                text = when {
                                    showEpisodesWait -> "Attendez…"
                                    seasonEpisodes.isEmpty() -> "Épisodes"
                                    else -> "Épisodes (${seasonEpisodes.size})"
                                },
                                color = theme.textOnBg,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            if (showEpisodesWait || showQualityWait) {
                                Surface(
                                    color = Color(0x22FBBF24),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.border(0.8.dp, Color(0x55FBBF24), RoundedCornerShape(8.dp))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(11.dp),
                                            strokeWidth = 1.6.dp,
                                            color = Color(0xFFFBBF24)
                                        )
                                        if (showQualityWait) {
                                            Text(
                                                text = "Attendez…",
                                                color = Color(0xFFFBBF24),
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (!showEpisodesWait && seasonEpisodes.isNotEmpty()) {
                            OutlinedButton(
                                onClick = { showBatchSelectionDialog = true },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = theme.accent.copy(alpha = 0.27f)
                                ),
                                border = BorderStroke(1.dp, theme.gold.copy(alpha = 0.55f))
                            ) {
                                Icon(
                                    imageVector = CineFlowIcons.Download,
                                    contentDescription = null,
                                    tint = theme.gold,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Télécharger S$selectedSeason",
                                    color = theme.textOnBg,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    if (!showEpisodesWait && work.seasons.size > 1) {
                        Spacer(modifier = Modifier.height(12.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(work.seasons.distinct()) { season ->
                                val isSelected = season == selectedSeason
                                Surface(
                                    onClick = {
                                        selectedSeason = season
                                        onSeasonSelected(season)
                                    },
                                    color = if (isSelected) Color.Transparent else theme.surface,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .then(
                                            if (isSelected) {
                                                Modifier.background(
                                                    Brush.horizontalGradient(
                                                        colors = listOf(theme.accent, aura.primary)
                                                    )
                                                )
                                            } else {
                                                Modifier.border(1.dp, borderCol, RoundedCornerShape(12.dp))
                                            }
                                        )
                                ) {
                                    Text(
                                        text = "Saison $season",
                                        color = if (isSelected) theme.textOnAccent else mutedOnSurface,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }
                    }

                    if (!showEpisodesWait && totalPages > 1) {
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
                                        selectedContainerColor = theme.accent,
                                        selectedLabelColor = theme.textOnAccent,
                                        containerColor = theme.surface,
                                        labelColor = mutedOnSurface
                                    )
                                )
                            }
                        }
                    }
                }
            }

            if (isLoadingEpisodes || isLoadingSeasonQualities) {
                item {
                    Surface(
                        color = theme.surface,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp)
                            .border(1.dp, borderCol, RoundedCornerShape(16.dp))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            CircularProgressIndicator(
                                color = aura.primary,
                                strokeWidth = 2.4.dp,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = if (isLoadingSeasonQualities) {
                                    "Attendez… chargement des qualités et épisodes"
                                } else {
                                    "Attendez… chargement de la liste des épisodes"
                                },
                                color = mutedOnSurface,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            } else if (seasonEpisodes.isEmpty()) {
                item {
                    Surface(
                        color = theme.surface,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp)
                            .border(1.dp, borderCol, RoundedCornerShape(16.dp))
                    ) {
                        Text(
                            text = "Aucun épisode disponible pour le moment.",
                            color = mutedOnSurface,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(18.dp)
                        )
                    }
                }
            } else {
                items(visibleEpisodes, key = { it.key }) { episode ->
                    val instantLecteurQualities = remember(episode.key, episode.lecteurs) {
                        episode.lecteurs
                            .map { it.qualite.trim() }
                            .filter { it.isNotBlank() && !it.equals("Inconnue", ignoreCase = true) }
                            .distinct()
                            .take(3)
                    }
                    val probedQualities = detectedQualitiesMap[episode.key].orEmpty()
                    EpisodeRowCard(
                        episode = episode,
                        aura = aura,
                        isDownloaded = downloadedEpisodeKeys.contains(episode.key),
                        isPlayingInline = activeInlinePlayback?.episode?.key == episode.key,
                        watchProgress = playbackProgressMap[episode.key],
                        isDetectingQualities = detectingEpisodeKeys[episode.key] == true,
                        detectedQualities = probedQualities.ifEmpty { instantLecteurQualities },
                        detectedQualityDetails = detectedQualityDetailsMap[episode.key].orEmpty(),
                        onClick = { onSelectEpisode(episode) },
                        onQuickPlay = { onQuickPlayInline(episode) }
                    )
                }
            }

            if (commentsEnabled) {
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
            } else {
                item(key = "comments_disabled_notice") {
                    Text(
                        text = "Les commentaires sont temporairement désactivés par l’administrateur.",
                        color = mutedOnBg,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun EpisodeRowCard(
    episode: GroupedEpisode,
    aura: AnimeAuraColors,
    isDownloaded: Boolean,
    isPlayingInline: Boolean = false,
    watchProgress: PlaybackProgressEntity? = null,
    isDetectingQualities: Boolean,
    detectedQualities: List<String>,
    detectedQualityDetails: List<DetectedQualityInfo> = emptyList(),
    onClick: () -> Unit,
    onQuickPlay: () -> Unit = onClick
) {
    val theme = LocalAnimstreamTheme.current
    val borderCol = theme.textOnSurface.copy(alpha = 0.16f)
    val mutedOnSurface = theme.textOnSurface.copy(alpha = 0.78f)
    val subtleOnSurface = theme.textOnSurface.copy(alpha = 0.65f)
    val interactionSource = remember { MutableInteractionSource() }
    val progressFraction = remember(watchProgress) {
        if (watchProgress != null && watchProgress.durationMs > 0L) {
            (watchProgress.positionMs.toFloat() / watchProgress.durationMs.toFloat()).coerceIn(0f, 1f)
        } else 0f
    }
    val isWatched = progressFraction >= 0.85f
    val qualityBadges = remember(detectedQualities, detectedQualityDetails) {
        if (detectedQualityDetails.isNotEmpty()) {
            detectedQualityDetails.take(3).map { d ->
                if (d.sizeLabel.isNotBlank()) "${d.label} (${d.sizeLabel})" else d.label
            }
        } else {
            detectedQualities.take(3)
        }
    }

    val borderBrush = if (isPlayingInline) {
        Brush.horizontalGradient(colors = listOf(theme.gold, theme.accent))
    } else if (isDownloaded) {
        Brush.horizontalGradient(colors = listOf(Color(0x8810B981), borderCol))
    } else if (isWatched) {
        Brush.horizontalGradient(colors = listOf(Color(0x5534D399), borderCol))
    } else {
        Brush.horizontalGradient(colors = listOf(aura.primary.copy(alpha = 0.42f), borderCol))
    }

    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        color = theme.surface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .tactilePressScale(interactionSource, pressedScale = 0.98f)
            .border(1.dp, borderBrush, RoundedCornerShape(16.dp))
    ) {
        Column {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (isDownloaded || isWatched) Color(0x2210B981) else aura.surfaceTint
                        )
                        .border(
                            1.dp,
                            if (isDownloaded || isWatched) Color(0x7710B981) else aura.primary.copy(alpha = 0.55f),
                            RoundedCornerShape(12.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "${episode.episode}",
                        color = if (isDownloaded || isWatched) Color(0xFF34D399) else aura.primary,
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
                            color = theme.textOnSurface,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (isWatched) {
                            Surface(
                                color = Color(0x2210B981),
                                shape = RoundedCornerShape(5.dp),
                                modifier = Modifier.border(0.6.dp, Color(0x6610B981), RoundedCornerShape(5.dp))
                            ) {
                                Text(
                                    text = "Vu",
                                    color = Color(0xFF34D399),
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                        if (isDetectingQualities) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(12.dp),
                                strokeWidth = 1.6.dp,
                                color = Color(0xFFFBBF24)
                            )
                        }
                    }

                    if (isDetectingQualities && qualityBadges.isEmpty()) {
                        Spacer(modifier = Modifier.height(5.dp))
                        Surface(
                            color = Color(0x1EFBBF24),
                            shape = RoundedCornerShape(5.dp),
                            modifier = Modifier.border(0.5.dp, Color(0x44FBBF24), RoundedCornerShape(5.dp))
                        ) {
                            Text(
                                text = "Attendez…",
                                color = Color(0xFFFBBF24),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    } else if (qualityBadges.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(5.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            qualityBadges.forEach { q ->
                                Surface(
                                    color = theme.surfaceMuted,
                                    shape = RoundedCornerShape(5.dp),
                                    modifier = Modifier.border(0.5.dp, borderCol, RoundedCornerShape(5.dp))
                                ) {
                                    Text(
                                        text = q,
                                        color = mutedOnSurface,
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
                                color = theme.surfaceMuted,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = lang.label,
                                    color = mutedOnSurface,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }

                        Text(
                            text = "· ${episode.duration}",
                            color = subtleOnSurface,
                            fontSize = 11.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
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
                                    .padding(6.dp)
                                    .size(16.dp)
                            )
                        }
                    }

                    Surface(
                        onClick = onQuickPlay,
                        shape = CircleShape,
                        color = Color.Transparent,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.linearGradient(
                                    colors = if (isPlayingInline) {
                                        listOf(theme.gold, theme.accent)
                                    } else {
                                        listOf(theme.accent, aura.primary)
                                    }
                                )
                            )
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = "Lire cet épisode",
                                tint = theme.textOnAccent,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }

            if (progressFraction in 0.02f..0.849f) {
                LinearProgressIndicator(
                    progress = { progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = theme.accent,
                    trackColor = theme.surfaceMuted
                )
            }
        }
    }
}

