package com.cineflow.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cineflow.app.data.local.DownloadStatus
import com.cineflow.app.data.local.DownloadedEpisodeEntity
import com.cineflow.app.ui.icons.CineFlowIcons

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

@Composable
fun DownloadsScreen(
    downloads: List<DownloadedEpisodeEntity>,
    onPlayOffline: (DownloadedEpisodeEntity) -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onDelete: (String) -> Unit,
    onResumeAll: (Set<String>?) -> Unit = {}
) {
    val playlists = remember(downloads) { buildAnimePlaylists(downloads) }
    var selectedPlaylistKey by remember { mutableStateOf<String?>(null) }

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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF08090C))
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        if (activePlaylist == null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Playlists Hors-ligne",
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Black
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "${playlists.size} playlist(s) • $totalCompletedCount épisode(s) disponible(s) sans connexion",
                        color = Color(0xFFA1A1AA),
                        fontSize = 13.sp
                    )
                }

                if (recoverableCount > 0) {
                    OutlinedButton(
                        onClick = { onResumeAll(null) },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = Color(0xFFF43F5E),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Tout reprendre", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            if (playlists.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = CineFlowIcons.DownloadDone,
                            contentDescription = null,
                            tint = Color(0xFF52525B),
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Aucune playlist hors-ligne pour le moment",
                            color = Color(0xFFA1A1AA),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Chaque animé téléchargé crée automatiquement sa propre playlist.",
                            color = Color(0xFF71717A),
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
                            onOpen = { selectedPlaylistKey = playlist.key },
                            onPlayPlaylist = {
                                playlist.items.firstOrNull { it.status == DownloadStatus.COMPLETED.name }
                                    ?.let(onPlayOffline)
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
            val firstCompleted = activePlaylist.items.firstOrNull {
                it.status == DownloadStatus.COMPLETED.name
            }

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
                        .background(Color(0xFF11131B))
                        .border(1.dp, Color(0xFF242938), RoundedCornerShape(10.dp))
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Toutes les playlists",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Playlist Hors-ligne",
                        color = Color(0xFFF43F5E),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = activePlaylist.title,
                        color = Color.White,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${activePlaylist.completedCount}/${activePlaylist.items.size} épisode(s) prêt(s)",
                        color = Color(0xFFA1A1AA),
                        fontSize = 12.sp
                    )
                }
            }

            if (firstCompleted != null || playlistRecoverable > 0) {
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (firstCompleted != null) {
                        Button(
                            onClick = { onPlayOffline(firstCompleted) },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE11D48)),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(
                                Icons.Default.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Lire la playlist", fontSize = 12.sp, fontWeight = FontWeight.Bold)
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
                                tint = Color(0xFFF43F5E),
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                "Tout reprendre ($playlistRecoverable)",
                                color = Color.White,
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
                        onPlayOffline = { onPlayOffline(item) },
                        onPause = { onPause(item.id) },
                        onResume = { onResume(item.id) },
                        onDelete = { onDelete(item.id) }
                    )
                }
            }
        }
    }
}

@Composable
private fun AnimePlaylistCard(
    playlist: AndroidAnimePlaylistGroup,
    onOpen: () -> Unit,
    onPlayPlaylist: () -> Unit,
    onResumePlaylist: () -> Unit
) {
    val recoverable = playlist.errorCount + playlist.pausedCount
    val ratio = if (playlist.items.isNotEmpty()) {
        playlist.completedCount.toFloat() / playlist.items.size.toFloat()
    } else 0f

    Surface(
        onClick = onOpen,
        color = Color(0xFF11131B),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, Color(0xFF242938), RoundedCornerShape(16.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .width(56.dp)
                        .height(74.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF171A24))
                        .border(1.dp, Color(0xFF242938), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = playlist.title.take(2).uppercase(),
                            color = Color(0xFFF43F5E),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Black
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "${playlist.items.size} ép.",
                            color = Color(0xFFA1A1AA),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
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
                            tint = Color(0xFFF43F5E),
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Playlist",
                            color = Color(0xFFF43F5E),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Spacer(modifier = Modifier.height(2.dp))

                    Text(
                        text = playlist.title,
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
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

                    Spacer(modifier = Modifier.height(8.dp))

                    LinearProgressIndicator(
                        progress = { ratio.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = Color(0xFFE11D48),
                        trackColor = Color(0xFF242938)
                    )
                }
            }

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
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                }

                if (playlist.completedCount > 0) {
                    Button(
                        onClick = onPlayPlaylist,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE11D48)),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Lire", fontSize = 12.sp, fontWeight = FontWeight.Bold)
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
                        color = Color(0xFFE4E4E7),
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
    onPlayOffline: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onDelete: () -> Unit
) {
    val isCompleted = item.status == DownloadStatus.COMPLETED.name
    val isDetecting = item.status == DownloadStatus.DETECTING.name
    val isDownloading = item.status == DownloadStatus.DOWNLOADING.name
    val isQueued = item.status == DownloadStatus.QUEUED.name
    val isPreDetecting = isQueued && item.preDetectStatus == "DETECTING"
    val isPreReady = isQueued && item.preDetectStatus == "READY"
    val isPaused = item.status == DownloadStatus.PAUSED.name
    val isError = item.status == DownloadStatus.ERROR.name
    val isWaitingBytes = isDetecting || isPreDetecting || (isDownloading && item.progress <= 0)
    val detectedList = item.detectedQualities.split(",").map { it.trim() }.filter { it.isNotBlank() }

    Surface(
        color = Color(0xFF11131B),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, Color(0xFF242938), RoundedCornerShape(16.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .width(56.dp)
                        .height(80.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF171A24))
                        .border(1.dp, Color(0xFF242938), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = item.title.take(2).uppercase(),
                        color = Color(0xFFF43F5E),
                        fontWeight = FontWeight.Black
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "S${item.seasonNumber} • Épisode ${item.episodeNumber}",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = item.episodeTitle.ifBlank { item.title },
                        color = Color(0xFFA1A1AA),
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
                        isPaused || isDetecting || isPreDetecting -> Color(0xFFFBBF24)
                        else -> Color(0xFFE4E4E7)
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
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    if (detectedList.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            detectedList.forEach { q ->
                                Surface(
                                    color = Color(0xFF181B26),
                                    shape = RoundedCornerShape(4.dp)
                                ) {
                                    Text(
                                        text = q,
                                        color = Color(0xFFE4E4E7),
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
                if (isWaitingBytes) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = Color(0xFFE11D48),
                        trackColor = Color(0xFF242938)
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { (item.progress.coerceIn(0, 100)) / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = if (isError) Color(0xFFF43F5E) else Color(0xFFE11D48),
                        trackColor = Color(0xFF242938)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isCompleted) {
                    Button(
                        onClick = onPlayOffline,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE11D48)),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Lire hors-ligne", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                } else if (isDownloading || isDetecting) {
                    OutlinedButton(
                        onClick = onPause,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(CineFlowIcons.Pause, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Pause", color = Color.White, fontSize = 12.sp)
                    }
                } else {
                    OutlinedButton(
                        onClick = onResume,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Reprendre", color = Color.White, fontSize = 12.sp)
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Supprimer",
                        tint = Color(0xFF71717A)
                    )
                }
            }
        }
    }
}
