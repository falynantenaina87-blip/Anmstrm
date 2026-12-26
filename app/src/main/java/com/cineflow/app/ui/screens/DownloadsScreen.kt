package com.cineflow.app.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cineflow.app.data.local.DownloadPreferences
import com.cineflow.app.data.local.DownloadStatus
import com.cineflow.app.data.local.DownloadedEpisodeEntity
import com.cineflow.app.data.local.PlaybackProgressEntity
import com.cineflow.app.ui.components.CircularVaultProgressRing
import com.cineflow.app.ui.components.NeonTagBadge
import com.cineflow.app.ui.components.ShimmerProgressBar
import com.cineflow.app.ui.components.rememberHapticTrigger
import com.cineflow.app.ui.components.resolveAnimeAura
import com.cineflow.app.ui.components.tactilePressScale
import com.cineflow.app.ui.icons.CineFlowIcons
import com.cineflow.app.ui.theme.LocalAnimstreamTheme
import com.cineflow.app.worker.OfflineVideoThumbnails

private enum class WatchState {
    UNWATCHED,
    IN_PROGRESS,
    COMPLETED
}

private fun formatPlaybackTime(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0L) / 1000L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format("%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format("%02d:%02d", minutes, seconds)
    }
}

private fun resolveWatchState(progress: PlaybackProgressEntity?): WatchState {
    if (progress == null || progress.positionMs < 5_000L) return WatchState.UNWATCHED
    val dur = progress.durationMs
    if (dur > 0L) {
        val ratio = progress.positionMs.toFloat() / dur.toFloat()
        if (progress.positionMs >= dur - 15_000L || ratio >= 0.93f) {
            return WatchState.COMPLETED
        }
    }
    return WatchState.IN_PROGRESS
}

private data class AndroidAnimePlaylistGroup(
    val key: String,
    val title: String,
    val items: List<DownloadedEpisodeEntity>,
    val completedCount: Int,
    val activeCount: Int,
    val queuedCount: Int,
    val errorCount: Int,
    val pausedCount: Int
)

private fun normalizeAndroidPlaylistKey(title: String): String {
    return title.trim().replace(Regex("\\s+"), " ").lowercase().ifBlank { "anime" }
}

private fun buildAnimePlaylists(downloads: List<DownloadedEpisodeEntity>): List<AndroidAnimePlaylistGroup> {
    val grouped = downloads
        .distinctBy { it.id }
        .groupBy { normalizeAndroidPlaylistKey(it.title) }

    return grouped.entries.map { (key, list) ->
        val sorted = list.sortedWith(
            compareBy<DownloadedEpisodeEntity>({ it.seasonNumber }, { it.episodeNumber }, { it.episodeTitle })
        )
        val displayTitle = sorted.firstOrNull()?.title?.trim()?.ifBlank { "Animé" } ?: "Animé"
        AndroidAnimePlaylistGroup(
            key = key,
            title = displayTitle,
            items = sorted,
            completedCount = sorted.count { it.status == DownloadStatus.COMPLETED.name },
            activeCount = sorted.count {
                it.status == DownloadStatus.DOWNLOADING.name || it.status == DownloadStatus.DETECTING.name
            },
            queuedCount = sorted.count { it.status == DownloadStatus.QUEUED.name },
            errorCount = sorted.count { it.status == DownloadStatus.ERROR.name },
            pausedCount = sorted.count { it.status == DownloadStatus.PAUSED.name }
        )
    }.sortedBy { it.title.lowercase() }
}

private fun resolvePlaylistResumeTarget(
    playlist: AndroidAnimePlaylistGroup,
    playbackProgressMap: Map<String, PlaybackProgressEntity>
): Pair<DownloadedEpisodeEntity?, DownloadedEpisodeEntity?> {
    val completedItems = playlist.items.filter { it.status == DownloadStatus.COMPLETED.name }
    if (completedItems.isEmpty()) return null to null

    val lastWatched = completedItems
        .mapNotNull { ep -> playbackProgressMap[ep.id]?.let { ep to it } }
        .maxByOrNull { it.second.updatedAt }
        ?.first

    if (lastWatched == null) {
        return completedItems.first() to null
    }

    val lastState = resolveWatchState(playbackProgressMap[lastWatched.id])
    val target = if (lastState == WatchState.COMPLETED) {
        val idx = completedItems.indexOfFirst { it.id == lastWatched.id }
        completedItems.getOrNull(idx + 1) ?: lastWatched
    } else {
        lastWatched
    }
    return target to lastWatched
}

@Composable
fun DownloadsScreen(
    downloads: List<DownloadedEpisodeEntity>,
    playbackProgressMap: Map<String, PlaybackProgressEntity> = emptyMap(),
    onPlayOffline: (DownloadedEpisodeEntity) -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onDelete: (String) -> Unit,
    onResumeAll: (Set<String>?) -> Unit = {},
    onWifiOnlyChanged: (Boolean) -> Unit = {},
    onSuperSpeedChanged: (Boolean) -> Unit = {},
    transferEnabled: Boolean = true,
    superSpeedAllowed: Boolean = true
) {
    val context = LocalContext.current
    val playlists = remember(downloads) { buildAnimePlaylists(downloads) }
    var selectedPlaylistKey by remember { mutableStateOf<String?>(null) }
    var showTransferDialog by remember { mutableStateOf(false) }

    var wifiOnlyEnabled by remember { mutableStateOf(DownloadPreferences.isWifiOnly(context)) }
    var superSpeedEnabled by remember { mutableStateOf(DownloadPreferences.isSuperSpeed(context)) }
    var isWifiConnected by remember { mutableStateOf(DownloadPreferences.isWifiConnected(context)) }

    DisposableEffect(context) {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                isWifiConnected = DownloadPreferences.isWifiConnected(context)
            }

            override fun onLost(network: Network) {
                isWifiConnected = DownloadPreferences.isWifiConnected(context)
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                isWifiConnected = DownloadPreferences.isWifiConnected(context)
            }
        }
        runCatching { cm?.registerDefaultNetworkCallback(callback) }
        onDispose {
            runCatching { cm?.unregisterNetworkCallback(callback) }
        }
    }

    val activePlaylist = remember(playlists, selectedPlaylistKey) {
        playlists.firstOrNull { it.key == selectedPlaylistKey }
    }

    LaunchedEffect(playlists, selectedPlaylistKey) {
        if (selectedPlaylistKey != null && activePlaylist == null) {
            selectedPlaylistKey = null
        }
    }

    BackHandler(enabled = activePlaylist != null) {
        selectedPlaylistKey = null
    }

    val totalCompletedCount = downloads.count { it.status == DownloadStatus.COMPLETED.name }
    val recoverableCount = downloads.count {
        it.status == DownloadStatus.ERROR.name || it.status == DownloadStatus.PAUSED.name
    }

    val theme = LocalAnimstreamTheme.current
    val borderCol = theme.textOnSurface.copy(alpha = 0.16f)
    val mutedOnBg = theme.textOnBg.copy(alpha = 0.80f)
    val subtleOnBg = theme.textOnBg.copy(alpha = 0.65f)
    val triggerHaptic = rememberHapticTrigger()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(theme.bg)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(theme.accent.copy(alpha = 0.16f), Color.Transparent),
                    center = Offset(size.width * 0.85f, 36.dp.toPx()),
                    radius = size.width * 0.65f
                ),
                center = Offset(size.width * 0.85f, 36.dp.toPx()),
                radius = size.width * 0.65f
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(theme.gold.copy(alpha = 0.10f), Color.Transparent),
                    center = Offset(size.width * 0.14f, 110.dp.toPx()),
                    radius = size.width * 0.55f
                ),
                center = Offset(size.width * 0.14f, 110.dp.toPx()),
                radius = size.width * 0.55f
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            if (activePlaylist == null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        NeonTagBadge(
                            text = "COFFRE HORS-LIGNE",
                            accentColor = theme.gold,
                            containerColor = theme.surface
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Playlists Hors-ligne",
                            color = theme.textOnBg,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Black
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = "${playlists.size} playlist(s) • $totalCompletedCount épisode(s) prêt(s)",
                            color = mutedOnBg,
                            fontSize = 13.sp
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (transferEnabled) {
                            Button(
                                onClick = {
                                    triggerHaptic()
                                    showTransferDialog = true
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = theme.accent,
                                    contentColor = theme.textOnAccent
                                ),
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    Icons.Default.Share,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text("Transférer", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        if (recoverableCount > 0) {
                            OutlinedButton(
                                onClick = {
                                    triggerHaptic()
                                    onResumeAll(null)
                                },
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    tint = theme.gold,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(3.dp))
                                Text("Reprendre", color = theme.textOnBg, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

            Spacer(modifier = Modifier.height(14.dp))

            DownloadModesCard(
                wifiOnlyEnabled = wifiOnlyEnabled,
                isWifiConnected = isWifiConnected,
                superSpeedEnabled = superSpeedAllowed && superSpeedEnabled,
                superSpeedAllowed = superSpeedAllowed,
                onToggleWifiOnly = { enabled ->
                    wifiOnlyEnabled = enabled
                    DownloadPreferences.setWifiOnly(context, enabled)
                    onWifiOnlyChanged(enabled)
                },
                onToggleSuperSpeed = { enabled ->
                    if (!superSpeedAllowed) return@DownloadModesCard
                    superSpeedEnabled = enabled
                    DownloadPreferences.setSuperSpeed(context, enabled)
                    onSuperSpeedChanged(enabled)
                }
            )

            Spacer(modifier = Modifier.height(14.dp))

            if (playlists.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = CineFlowIcons.DownloadDone,
                            contentDescription = null,
                            tint = subtleOnBg,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Aucune playlist hors-ligne pour le moment",
                            color = mutedOnBg,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Chaque animé téléchargé crée automatiquement sa propre playlist.",
                            color = subtleOnBg,
                            fontSize = 12.sp
                        )
                    }
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    items(playlists, key = { it.key }) { playlist ->
                        AnimePlaylistCard(
                            playlist = playlist,
                            playbackProgressMap = playbackProgressMap,
                            onOpen = { selectedPlaylistKey = playlist.key },
                            onPlayPlaylist = {
                                val (target, _) = resolvePlaylistResumeTarget(playlist, playbackProgressMap)
                                target?.let(onPlayOffline)
                            },
                            onResumePlaylist = {
                                onResumeAll(playlist.items.map { it.id }.toSet())
                            }
                        )
                    }
                }
            }
        } else {
            val playlistRecoverable = activePlaylist.errorCount + activePlaylist.pausedCount
            val (smartTarget, lastWatchedEp) = remember(activePlaylist, playbackProgressMap) {
                resolvePlaylistResumeTarget(activePlaylist, playbackProgressMap)
            }
            val smartTargetState = smartTarget?.let { resolveWatchState(playbackProgressMap[it.id]) }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                IconButton(
                    onClick = { selectedPlaylistKey = null },
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(theme.surface)
                        .border(1.dp, borderCol, RoundedCornerShape(10.dp))
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Toutes les playlists",
                        tint = theme.textOnSurface,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Playlist Hors-ligne",
                        color = theme.gold,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = activePlaylist.title,
                        color = theme.textOnBg,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val lastProg = lastWatchedEp?.let { playbackProgressMap[it.id] }
                    val subtitleText = if (lastWatchedEp != null && lastProg != null && lastProg.positionMs >= 5_000L) {
                        val st = resolveWatchState(lastProg)
                        val detail = if (st == WatchState.COMPLETED) "Vu ✓" else formatPlaybackTime(lastProg.positionMs)
                        "${activePlaylist.completedCount}/${activePlaylist.items.size} prêt(s) • Dernière lecture : S${lastWatchedEp.seasonNumber} Ép.${lastWatchedEp.episodeNumber} ($detail)"
                    } else {
                        "${activePlaylist.completedCount}/${activePlaylist.items.size} épisode(s) prêt(s)"
                    }
                    Text(
                        text = subtitleText,
                        color = mutedOnBg,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (smartTarget != null || playlistRecoverable > 0) {
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (smartTarget != null) {
                        val playLabel = if (smartTargetState == WatchState.IN_PROGRESS) {
                            "Reprendre S${smartTarget.seasonNumber} Ép.${smartTarget.episodeNumber}"
                        } else if (lastWatchedEp != null && smartTarget.id != lastWatchedEp.id) {
                            "Lire S${smartTarget.seasonNumber} Ép.${smartTarget.episodeNumber}"
                        } else {
                            "Lire la playlist"
                        }
                        Button(
                            onClick = { onPlayOffline(smartTarget) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = theme.accent,
                                contentColor = theme.textOnAccent
                            ),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(
                                Icons.Default.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(playLabel, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    if (playlistRecoverable > 0) {
                        OutlinedButton(
                            onClick = { onResumeAll(activePlaylist.items.map { it.id }.toSet()) },
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(
                                Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = theme.gold,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                "Tout reprendre ($playlistRecoverable)",
                                color = theme.textOnBg,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                items(activePlaylist.items, key = { it.id }) { item ->
                    DownloadItemCard(
                        item = item,
                        playbackProgress = playbackProgressMap[item.id],
                        wifiOnlyEnabled = wifiOnlyEnabled,
                        isWifiConnected = isWifiConnected,
                        onPlayOffline = { onPlayOffline(item) },
                        onPause = { onPause(item.id) },
                        onResume = { onResume(item.id) },
                        onDelete = { onDelete(item.id) }
                    )
                }
            }
        }
        }
        if (transferEnabled && showTransferDialog) {
            TransferDialog(
                downloads = downloads,
                onDismiss = { showTransferDialog = false }
            )
        }
    }
}

@Composable
private fun DownloadModesCard(
    wifiOnlyEnabled: Boolean,
    isWifiConnected: Boolean,
    superSpeedEnabled: Boolean,
    superSpeedAllowed: Boolean = true,
    onToggleWifiOnly: (Boolean) -> Unit,
    onToggleSuperSpeed: (Boolean) -> Unit
) {
    val theme = LocalAnimstreamTheme.current
    val borderCol = theme.textOnSurface.copy(alpha = 0.16f)
    val mutedOnSurface = theme.textOnSurface.copy(alpha = 0.78f)
    val triggerHaptic = rememberHapticTrigger()
    val infiniteTransition = rememberInfiniteTransition(label = "superSpeedRadar")
    val radarPulse by infiniteTransition.animateFloat(
        initialValue = 0.40f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1050),
            repeatMode = RepeatMode.Reverse
        ),
        label = "radarPulse"
    )

    val borderBrush = when {
        superSpeedEnabled -> Brush.horizontalGradient(
            colors = listOf(
                theme.accent.copy(alpha = radarPulse),
                Color(0xFFFBBF24).copy(alpha = radarPulse),
                Color(0xFFA855F7).copy(alpha = radarPulse)
            )
        )
        wifiOnlyEnabled -> Brush.horizontalGradient(
            colors = listOf(Color(0x7738BDF8), borderCol)
        )
        else -> Brush.horizontalGradient(
            colors = listOf(borderCol, borderCol)
        )
    }

    Surface(
        color = theme.surface,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(if (superSpeedEnabled) 1.3.dp else 1.dp, borderBrush, RoundedCornerShape(18.dp))
    ) {
        Column(
            modifier = Modifier
                .then(
                    if (superSpeedEnabled) {
                        Modifier.background(
                            Brush.horizontalGradient(
                                colors = listOf(
                                    theme.accent.copy(alpha = 0.14f),
                                    Color(0x10FBBF24),
                                    Color.Transparent
                                )
                            )
                        )
                    } else {
                        Modifier
                    }
                )
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable {
                        triggerHaptic()
                        onToggleWifiOnly(!wifiOnlyEnabled)
                    }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(
                            if (wifiOnlyEnabled) Color(0x2838BDF8) else theme.surfaceMuted
                        )
                        .border(
                            0.8.dp,
                            if (wifiOnlyEnabled) Color(0x6638BDF8) else borderCol,
                            RoundedCornerShape(11.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = CineFlowIcons.Wifi,
                        contentDescription = null,
                        tint = if (wifiOnlyEnabled) Color(0xFF38BDF8) else mutedOnSurface,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Mode Wi-Fi uniquement",
                        color = theme.textOnSurface,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    val wifiSubtitle = when {
                        wifiOnlyEnabled && !isWifiConnected ->
                            "En attente du Wi-Fi (données mobiles)"
                        wifiOnlyEnabled ->
                            "Actif · Télécharge uniquement en Wi-Fi"
                        else ->
                            "Désactivé · Wi-Fi et données mobiles"
                    }
                    Text(
                        text = wifiSubtitle,
                        color = if (wifiOnlyEnabled && !isWifiConnected) Color(0xFFFBBF24) else mutedOnSurface,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = wifiOnlyEnabled,
                    onCheckedChange = {
                        triggerHaptic()
                        onToggleWifiOnly(it)
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = theme.textOnAccent,
                        checkedTrackColor = Color(0xFF0284C7),
                        uncheckedThumbColor = mutedOnSurface,
                        uncheckedTrackColor = theme.textOnSurface.copy(alpha = 0.15f)
                    )
                )
            }

            if (superSpeedAllowed) {
            HorizontalDivider(
                color = borderCol,
                modifier = Modifier.padding(vertical = 6.dp)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable {
                        triggerHaptic()
                        onToggleSuperSpeed(!superSpeedEnabled)
                    }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(
                            if (superSpeedEnabled) {
                                Brush.linearGradient(
                                    colors = listOf(theme.accent.copy(alpha = 0.27f), Color(0x33FBBF24))
                                )
                            } else {
                                Brush.linearGradient(
                                    colors = listOf(theme.surfaceMuted, theme.surfaceMuted)
                                )
                            }
                        )
                        .border(
                            0.9.dp,
                            if (superSpeedEnabled) Color(0xFFFBBF24).copy(alpha = radarPulse) else borderCol,
                            RoundedCornerShape(11.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = CineFlowIcons.Bolt,
                        contentDescription = null,
                        tint = if (superSpeedEnabled) Color(0xFFFBBF24) else mutedOnSurface,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Mode Super Vitesse",
                            color = theme.textOnSurface,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                        if (superSpeedEnabled) {
                            NeonTagBadge(
                                text = "TURBO",
                                accentColor = Color(0xFFFBBF24),
                                containerColor = theme.pillHover
                            )
                        }
                    }
                    Text(
                        text = if (superSpeedEnabled) {
                            "Activé · Vitesse maximale (100% du débit)"
                        } else {
                            "Mode normal · Vitesse réduite 1,8×"
                        },
                        color = if (superSpeedEnabled) Color(0xFFFDA4AF) else mutedOnSurface,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = superSpeedEnabled,
                    onCheckedChange = {
                        triggerHaptic()
                        onToggleSuperSpeed(it)
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = theme.textOnAccent,
                        checkedTrackColor = theme.accent,
                        uncheckedThumbColor = mutedOnSurface,
                        uncheckedTrackColor = theme.textOnSurface.copy(alpha = 0.15f)
                    )
                )
            }
            }
        }
    }
}

@Composable
private fun AnimePlaylistCard(
    playlist: AndroidAnimePlaylistGroup,
    playbackProgressMap: Map<String, PlaybackProgressEntity>,
    onOpen: () -> Unit,
    onPlayPlaylist: () -> Unit,
    onResumePlaylist: () -> Unit
) {
    val theme = LocalAnimstreamTheme.current
    val borderCol = theme.textOnSurface.copy(alpha = 0.16f)
    val mutedOnSurface = theme.textOnSurface.copy(alpha = 0.78f)
    val context = LocalContext.current
    val aura = remember(playlist.key) { resolveAnimeAura(playlist.key) }
    val interactionSource = remember { MutableInteractionSource() }
    val recoverable = playlist.errorCount + playlist.pausedCount
    val ratio = if (playlist.items.isNotEmpty()) {
        playlist.completedCount.toFloat() / playlist.items.size.toFloat()
    } else 0f

    val (resumeTarget, lastWatched) = remember(playlist, playbackProgressMap) {
        resolvePlaylistResumeTarget(playlist, playbackProgressMap)
    }
    val thumbSource = lastWatched ?: playlist.items.firstOrNull { it.status == DownloadStatus.COMPLETED.name }
    val playlistThumb by produceState<Bitmap?>(
        initialValue = null,
        thumbSource?.id,
        thumbSource?.localFilePath,
        thumbSource?.status
    ) {
        value = if (thumbSource != null && thumbSource.status == DownloadStatus.COMPLETED.name) {
            OfflineVideoThumbnails.getOrExtractThumbnail(context, thumbSource.id, thumbSource.localFilePath)
        } else {
            null
        }
    }

    val lastProgress = lastWatched?.let { playbackProgressMap[it.id] }
    val lastWatchState = resolveWatchState(lastProgress)
    val resumeTargetState = resumeTarget?.let { resolveWatchState(playbackProgressMap[it.id]) }

    Surface(
        onClick = onOpen,
        interactionSource = interactionSource,
        color = theme.surface,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .tactilePressScale(interactionSource, pressedScale = 0.98f)
            .border(
                1.dp,
                Brush.horizontalGradient(
                    colors = listOf(aura.primary.copy(alpha = 0.50f), borderCol)
                ),
                RoundedCornerShape(18.dp)
            )
    ) {
        Column(
            modifier = Modifier
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(aura.surfaceTint.copy(alpha = 0.35f), Color.Transparent)
                    )
                )
                .padding(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Boîtier collector empilé (effet de profondeur derrière la vignette)
                Box(
                    modifier = Modifier
                        .width(104.dp)
                        .height(68.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 0.dp, y = 0.dp)
                            .width(92.dp)
                            .height(56.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(theme.surfaceMuted)
                            .border(0.8.dp, aura.primary.copy(alpha = 0.28f), RoundedCornerShape(10.dp))
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .offset(x = (-2).dp, y = 1.dp)
                            .width(94.dp)
                            .height(58.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(theme.surfaceMuted)
                            .border(0.8.dp, aura.primary.copy(alpha = 0.42f), RoundedCornerShape(10.dp))
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .width(96.dp)
                            .height(60.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(aura.surfaceTint)
                            .border(1.1.dp, aura.primary.copy(alpha = 0.65f), RoundedCornerShape(11.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        val bmp = playlistThumb
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = playlist.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            colors = listOf(Color.Transparent, Color(0xBB000000))
                                        )
                                    )
                            )
                            Text(
                                text = "${playlist.items.size} ép.",
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Black,
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                            )
                        } else {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = playlist.title.take(2).uppercase(),
                                    color = aura.primary,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Black
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "${playlist.items.size} ép.",
                                    color = mutedOnSurface,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = CineFlowIcons.PlaylistPlay,
                            contentDescription = null,
                            tint = aura.primary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "BOÎTIER COLLECTOR",
                            color = aura.primary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.7.sp
                        )
                    }

                    Spacer(modifier = Modifier.height(2.dp))

                    Text(
                        text = playlist.title,
                        color = theme.textOnSurface,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    val statusSummary = buildList {
                        add("${playlist.completedCount}/${playlist.items.size} prêt(s)")
                        if (playlist.activeCount > 0) add("${playlist.activeCount} en cours")
                        if (playlist.queuedCount > 0) add("${playlist.queuedCount} en attente")
                        if (playlist.errorCount > 0) add("${playlist.errorCount} erreur(s)")
                    }.joinToString(" • ")

                    Text(
                        text = statusSummary,
                        color = if (playlist.errorCount > 0) Color(0xFFF87171)
                        else if (playlist.activeCount > 0) Color(0xFFFBBF24)
                        else Color(0xFF34D399),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (lastWatched != null && lastProgress != null && lastProgress.positionMs >= 5_000L) {
                        Spacer(modifier = Modifier.height(2.dp))
                        val watchSummary = when (lastWatchState) {
                            WatchState.COMPLETED ->
                                "Dernière lecture : S${lastWatched.seasonNumber} Ép.${lastWatched.episodeNumber} • Vu ✓"
                            WatchState.IN_PROGRESS ->
                                "Dernière lecture : S${lastWatched.seasonNumber} Ép.${lastWatched.episodeNumber} • ${formatPlaybackTime(lastProgress.positionMs)}"
                            WatchState.UNWATCHED -> ""
                        }
                        if (watchSummary.isNotEmpty()) {
                            Text(
                                text = watchSummary,
                                color = if (lastWatchState == WatchState.COMPLETED) Color(0xFF34D399) else Color(0xFF38BDF8),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                CircularVaultProgressRing(
                    completed = playlist.completedCount,
                    total = playlist.items.size,
                    accentColor = aura.primary,
                    size = 44.dp
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            ShimmerProgressBar(
                progress = ratio.coerceIn(0f, 1f),
                accentColor = aura.primary,
                secondaryColor = if (playlist.completedCount >= playlist.items.size && playlist.items.isNotEmpty()) {
                    Color(0xFF34D399)
                } else {
                    Color(0xFFFBBF24)
                },
                height = 5.dp
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (recoverable > 0) {
                    OutlinedButton(
                        onClick = onResumePlaylist,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "Reprendre ($recoverable)",
                            color = theme.textOnSurface,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                }

                if (playlist.completedCount > 0) {
                    Button(
                        onClick = onPlayPlaylist,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = theme.accent,
                            contentColor = theme.textOnAccent
                        ),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (resumeTargetState == WatchState.IN_PROGRESS) "Reprendre" else "Lire",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                }

                OutlinedButton(
                    onClick = onOpen,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "Ouvrir (${playlist.items.size})",
                        color = mutedOnSurface,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadItemCard(
    item: DownloadedEpisodeEntity,
    playbackProgress: PlaybackProgressEntity? = null,
    wifiOnlyEnabled: Boolean = false,
    isWifiConnected: Boolean = true,
    onPlayOffline: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onDelete: () -> Unit
) {
    val theme = LocalAnimstreamTheme.current
    val borderCol = theme.textOnSurface.copy(alpha = 0.16f)
    val mutedOnSurface = theme.textOnSurface.copy(alpha = 0.78f)
    val subtleOnSurface = theme.textOnSurface.copy(alpha = 0.65f)
    val context = LocalContext.current
    val isCompleted = item.status == DownloadStatus.COMPLETED.name
    val isDetecting = item.status == DownloadStatus.DETECTING.name
    val isDownloading = item.status == DownloadStatus.DOWNLOADING.name
    val isQueued = item.status == DownloadStatus.QUEUED.name
    val isWaitingWifi = isQueued && (item.errorMessage.contains("Wi-Fi", ignoreCase = true) || (wifiOnlyEnabled && !isWifiConnected))
    val isPreDetecting = isQueued && !isWaitingWifi && item.preDetectStatus == "DETECTING"
    val isPreReady = isQueued && !isWaitingWifi && item.preDetectStatus == "READY"
    val isPaused = item.status == DownloadStatus.PAUSED.name
    val isError = item.status == DownloadStatus.ERROR.name
    val isWaitingBytes = isDetecting || isPreDetecting || (isDownloading && item.progress <= 0)
    val detectedList = item.detectedQualities.split(",").map { it.trim() }.filter { it.isNotBlank() }

    val thumbnail by produceState<Bitmap?>(
        initialValue = null,
        item.id,
        item.localFilePath,
        item.status
    ) {
        value = if (isCompleted) {
            OfflineVideoThumbnails.getOrExtractThumbnail(context, item.id, item.localFilePath)
        } else {
            null
        }
    }

    val watchState = remember(playbackProgress) { resolveWatchState(playbackProgress) }
    val watchFraction = remember(playbackProgress, watchState) {
        val dur = playbackProgress?.durationMs ?: 0L
        val pos = playbackProgress?.positionMs ?: 0L
        when {
            watchState == WatchState.COMPLETED -> 1f
            watchState == WatchState.IN_PROGRESS && dur > 0L -> (pos.toFloat() / dur.toFloat()).coerceIn(0.04f, 0.99f)
            else -> 0f
        }
    }

    val itemBorderBrush = when {
        isCompleted -> Brush.horizontalGradient(listOf(Color(0x7710B981), borderCol))
        isDownloading || isDetecting -> Brush.horizontalGradient(listOf(theme.gold.copy(alpha = 0.60f), Color(0x66FBBF24)))
        isWaitingWifi -> Brush.horizontalGradient(listOf(Color(0x77FBBF24), borderCol))
        isError -> Brush.horizontalGradient(listOf(Color(0x77F87171), borderCol))
        else -> Brush.horizontalGradient(listOf(borderCol, borderCol))
    }

    Surface(
        color = theme.surface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, itemBorderBrush, RoundedCornerShape(16.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .width(106.dp)
                        .height(64.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(theme.surfaceMuted)
                        .border(1.dp, borderCol, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = thumbnail
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = item.episodeTitle,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(Color.Transparent, Color(0x88000000))
                                    )
                                )
                        )
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(Color(0x99000000)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    } else {
                        Text(
                            text = "S${item.seasonNumber}·E${item.episodeNumber}",
                            color = theme.gold,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Black
                        )
                    }

                    if (isCompleted && watchFraction > 0f) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .height(3.dp)
                                .background(Color(0x66000000))
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(watchFraction)
                                    .fillMaxHeight()
                                    .background(
                                        if (watchState == WatchState.COMPLETED) Color(0xFF10B981)
                                        else theme.accent
                                    )
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "S${item.seasonNumber} • Épisode ${item.episodeNumber}",
                        color = theme.textOnSurface,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = item.episodeTitle.ifBlank { item.title },
                        color = mutedOnSurface,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    val qualityTag = item.targetQuality.takeIf { it.isNotBlank() } ?: "Auto"
                    val sizeSuffix = item.fileSize.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
                    val statusLabel = when {
                        isCompleted -> "Prêt hors-ligne • ${item.language} • $qualityTag$sizeSuffix"
                        isDetecting -> "Détection multi-robots… (0%) • ${item.language} • $qualityTag"
                        isDownloading && item.progress <= 0 -> "Connexion au flux (0%) • ${item.language} • $qualityTag$sizeSuffix"
                        isDownloading -> "Téléchargement ${item.progress}% • ${item.language} • $qualityTag$sizeSuffix"
                        isWaitingWifi -> "En attente du Wi-Fi (${item.progress}%) • ${item.language} • $qualityTag"
                        isPreDetecting -> "Pré-détection du flux… (0%) • ${item.language} • $qualityTag"
                        isPreReady -> "En attente · Flux prêt • ${item.language} • $qualityTag"
                        isPaused -> "En pause (${item.progress}%) • ${item.language} • $qualityTag$sizeSuffix"
                        isError -> item.errorMessage.ifBlank { "Échec • Appuyez sur Reprendre" }
                        else -> "En file d'attente (0%) • ${item.language} • $qualityTag"
                    }
                    val statusColor = when {
                        isCompleted -> Color(0xFF34D399)
                        isError -> Color(0xFFF87171)
                        isPreReady -> Color(0xFF38BDF8)
                        isWaitingWifi || isPaused || isDetecting || isPreDetecting -> Color(0xFFFBBF24)
                        else -> theme.textOnSurface.copy(alpha = 0.90f)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (isWaitingBytes) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(13.dp),
                                strokeWidth = 2.dp,
                                color = statusColor
                            )
                        }
                        Text(
                            text = statusLabel,
                            color = statusColor,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (isCompleted) {
                        Spacer(modifier = Modifier.height(3.dp))
                        val prog = playbackProgress
                        val (watchLabel, watchColor) = when (watchState) {
                            WatchState.COMPLETED -> {
                                val durText = if (prog != null && prog.durationMs > 0L) {
                                    " (${formatPlaybackTime(prog.durationMs)})"
                                } else ""
                                "Dernière lecture : Vu ✓$durText" to Color(0xFF34D399)
                            }
                            WatchState.IN_PROGRESS -> {
                                val posStr = formatPlaybackTime(prog?.positionMs ?: 0L)
                                val dur = prog?.durationMs ?: 0L
                                val suffix = if (dur > 0L) {
                                    val pct = ((prog!!.positionMs.toFloat() / dur.toFloat()) * 100f).toInt().coerceIn(1, 99)
                                    " / ${formatPlaybackTime(dur)} ($pct%)"
                                } else ""
                                "Dernière lecture : $posStr$suffix" to Color(0xFF38BDF8)
                            }
                            WatchState.UNWATCHED -> {
                                "Dernière lecture : Non lu" to subtleOnSurface
                            }
                        }
                        Text(
                            text = watchLabel,
                            color = watchColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (detectedList.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            detectedList.forEach { q ->
                                Surface(
                                    color = theme.surfaceMuted,
                                    shape = RoundedCornerShape(4.dp)
                                ) {
                                    Text(
                                        text = q,
                                        color = mutedOnSurface,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (!isCompleted) {
                Spacer(modifier = Modifier.height(10.dp))
                ShimmerProgressBar(
                    progress = if (isWaitingBytes) null else (item.progress.coerceIn(0, 100)) / 100f,
                    accentColor = when {
                        isError -> Color(0xFFF87171)
                        isWaitingWifi || isPaused -> Color(0xFFFBBF24)
                        else -> theme.accent
                    },
                    secondaryColor = when {
                        isError -> theme.gold
                        isWaitingWifi || isPaused -> Color(0xFFFDE047)
                        else -> Color(0xFFFBBF24)
                    },
                    height = 6.dp
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isCompleted) {
                    val playBtnText = when (watchState) {
                        WatchState.IN_PROGRESS -> "Reprendre à ${formatPlaybackTime(playbackProgress?.positionMs ?: 0L)}"
                        WatchState.COMPLETED -> "Revoir"
                        WatchState.UNWATCHED -> "Lire hors-ligne"
                    }
                    Button(
                        onClick = onPlayOffline,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = theme.accent,
                            contentColor = theme.textOnAccent
                        ),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(playBtnText, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                } else if (isDownloading || isDetecting) {
                    OutlinedButton(
                        onClick = onPause,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(CineFlowIcons.Pause, contentDescription = null, tint = theme.textOnSurface, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Pause", color = theme.textOnSurface, fontSize = 12.sp)
                    }
                } else {
                    OutlinedButton(
                        onClick = onResume,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, tint = theme.textOnSurface, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Reprendre", color = theme.textOnSurface, fontSize = 12.sp)
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Supprimer",
                        tint = subtleOnSurface
                    )
                }
            }
        }
    }
}

