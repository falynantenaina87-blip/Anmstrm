package com.cineflow.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import com.cineflow.app.ui.icons.CineFlowIcons
import androidx.compose.runtime.Composable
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

@Composable
fun DownloadsScreen(
    downloads: List<DownloadedEpisodeEntity>,
    onPlayOffline: (DownloadedEpisodeEntity) -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onDelete: (String) -> Unit,
    onResumeAll: () -> Unit = {}
) {
    val recoverableCount = downloads.count {
        it.status == DownloadStatus.ERROR.name || it.status == DownloadStatus.PAUSED.name
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF08090C))
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Téléchargements & Hors-ligne",
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Black
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "${downloads.count { it.status == DownloadStatus.COMPLETED.name }} épisode(s) disponible(s) sans connexion",
                    color = Color(0xFFA1A1AA),
                    fontSize = 13.sp
                )
            }

            if (recoverableCount > 0) {
                OutlinedButton(
                    onClick = onResumeAll,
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

        if (downloads.isEmpty()) {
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
                        text = "Aucun téléchargement pour le moment",
                        color = Color(0xFFA1A1AA),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Téléchargez un épisode ou une saison pour les regarder hors-ligne.",
                        color = Color(0xFF71717A),
                        fontSize = 12.sp
                    )
                }
            }
        } else {
            val uniqueDownloads = androidx.compose.runtime.remember(downloads) { downloads.distinctBy { it.id } }
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                items(uniqueDownloads, key = { it.id }) { item ->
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
                        text = item.title,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "S${item.seasonNumber} Ép.${item.episodeNumber} • ${item.episodeTitle}",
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
                        isPaused -> "En pause (${item.progress}%) • $qualityTag$sizeSuffix"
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
