package com.cineflow.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cineflow.app.data.repository.AdminAnalyticsSnapshot
import com.cineflow.app.data.repository.AnalyticsDailyItem
import com.cineflow.app.data.repository.AnalyticsRepository
import com.cineflow.app.data.repository.PublishedRatingConfig
import com.cineflow.app.ui.components.formatCommunityDate
import com.cineflow.app.ui.theme.LocalAnimstreamTheme
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

private fun formatScore(score: Double): String {
    if (score <= 0.0) return "—"
    return String.format(Locale.FRANCE, "%.1f", score)
}

@Composable
fun AdminStatsSection(
    snapshot: AdminAnalyticsSnapshot?,
    isLoading: Boolean,
    openReportsCount: Int,
    resolvedReportsCount: Int,
    totalCommentsCount: Int,
    unrepliedCommentsCount: Int,
    onRefresh: () -> Unit,
    onPublishedUpdated: (PublishedRatingConfig) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = LocalAnimstreamTheme.current
    val borderCol = theme.textOnSurface.copy(alpha = 0.14f)
    val muted = theme.textOnSurface.copy(alpha = 0.72f)
    val subtle = theme.textOnSurface.copy(alpha = 0.56f)

    var selectedDays by remember { mutableIntStateOf(14) }
    var publishMessage by remember(snapshot?.publishedRating?.message) {
        mutableStateOf(
            snapshot?.publishedRating?.message?.ifBlank { "Merci pour vos retours sur Animstream !" }
                ?: "Merci pour vos retours sur Animstream !"
        )
    }
    var isPublishing by remember { mutableStateOf(false) }

    val dailySeries = remember(snapshot, selectedDays) {
        val byDay = (snapshot?.daily ?: emptyList()).associateBy { it.dayKey }
        val now = System.currentTimeMillis()
        val dayMs = 24L * 60L * 60L * 1000L
        ((selectedDays - 1) downTo 0).map { offset ->
            val key = AnalyticsRepository.formatDayKey(now - offset * dayMs)
            byDay[key] ?: AnalyticsDailyItem(
                dayKey = key,
                activeUsers = 0,
                newUsers = 0,
                watchedEpisodes = 0,
                downloadedEpisodes = 0
            )
        }
    }

    val topWatched = remember(snapshot) {
        (snapshot?.works ?: emptyList())
            .filter { it.watchCount > 0 }
            .sortedByDescending { it.watchCount }
            .take(6)
    }
    val topDownloaded = remember(snapshot) {
        (snapshot?.works ?: emptyList())
            .filter { it.downloadCount > 0 }
            .sortedByDescending { it.downloadCount }
            .take(6)
    }

    if (isLoading && snapshot == null) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(color = theme.gold)
        }
        return
    }

    val data = snapshot ?: AdminAnalyticsSnapshot()
    val totalUsers = data.users.size
    val retentionPct = if (totalUsers > 0) ((data.activeUsersCount.toDouble() / totalUsers) * 100.0).roundToInt() else 0
    val androidPct = if (totalUsers > 0) ((data.androidUsersCount.toDouble() / totalUsers) * 100.0).roundToInt() else 0
    val webPct = if (totalUsers > 0) (100 - androidPct).coerceAtLeast(0) else 0
    val published = data.publishedRating

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 28.dp)
    ) {
        // Range selector + Refresh
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(7, 14, 30).forEach { days ->
                        Surface(
                            onClick = { selectedDays = days },
                            color = if (selectedDays == days) theme.accent else theme.surface,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.border(
                                1.dp,
                                if (selectedDays == days) theme.accent else borderCol,
                                RoundedCornerShape(10.dp)
                            )
                        ) {
                            Text(
                                text = "${days}j",
                                color = if (selectedDays == days) theme.textOnAccent else muted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }

                IconButton(onClick = onRefresh, enabled = !isLoading) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Actualiser",
                        tint = theme.gold
                    )
                }
            }
        }

        // KPI cards grid (2x2 + rating banner)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatKpiCard(
                        title = "Téléchargés",
                        value = data.totalDownloaded.toString(),
                        subtitle = "+${dailySeries.sumOf { it.downloadedEpisodes }} sur ${selectedDays}j",
                        accentColor = Color(0xFFFBBF24),
                        modifier = Modifier.weight(1f)
                    )
                    StatKpiCard(
                        title = "Regardés",
                        value = data.totalWatched.toString(),
                        subtitle = "+${dailySeries.sumOf { it.watchedEpisodes }} sur ${selectedDays}j",
                        accentColor = Color(0xFFF43F5E),
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatKpiCard(
                        title = "Actifs (7j)",
                        value = data.activeUsersCount.toString(),
                        subtitle = "$retentionPct% sur $totalUsers users",
                        accentColor = Color(0xFF34D399),
                        modifier = Modifier.weight(1f)
                    )
                    StatKpiCard(
                        title = "Inactifs (>7j)",
                        value = data.inactiveUsersCount.toString(),
                        subtitle = "Android $androidPct% · Web $webPct%",
                        accentColor = Color(0xFF38BDF8),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Smooth Area Curve: Watched vs Downloaded
        item {
            Surface(
                color = theme.surface,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, borderCol, RoundedCornerShape(18.dp))
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "Regardés vs Téléchargés",
                                color = theme.textOnSurface,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Courbe sur $selectedDays derniers jours",
                                color = subtle,
                                fontSize = 11.sp
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            LegendDot("Vues", Color(0xFFF43F5E), muted)
                            LegendDot("Téléch.", Color(0xFFFBBF24), muted)
                        }
                    }

                    DualCurveChart(
                        seriesA = dailySeries.map { it.watchedEpisodes.toFloat() },
                        seriesB = dailySeries.map { it.downloadedEpisodes.toFloat() },
                        colorA = Color(0xFFF43F5E),
                        colorB = Color(0xFFFBBF24),
                        startLabel = AnalyticsRepository.formatShortDayLabel(dailySeries.firstOrNull()?.dayKey.orEmpty()),
                        endLabel = AnalyticsRepository.formatShortDayLabel(dailySeries.lastOrNull()?.dayKey.orEmpty()),
                        labelColor = subtle
                    )
                }
            }
        }

        // Active Users Curve + Community summary
        item {
            Surface(
                color = theme.surface,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, borderCol, RoundedCornerShape(18.dp))
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Utilisateurs actifs / jour",
                            color = theme.textOnSurface,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            LegendDot("Actifs", Color(0xFF34D399), muted)
                            LegendDot("Nouveaux", Color(0xFF38BDF8), muted)
                        }
                    }

                    DualCurveChart(
                        seriesA = dailySeries.map { it.activeUsers.toFloat() },
                        seriesB = dailySeries.map { it.newUsers.toFloat() },
                        colorA = Color(0xFF34D399),
                        colorB = Color(0xFF38BDF8),
                        startLabel = AnalyticsRepository.formatShortDayLabel(dailySeries.firstOrNull()?.dayKey.orEmpty()),
                        endLabel = AnalyticsRepository.formatShortDayLabel(dailySeries.lastOrNull()?.dayKey.orEmpty()),
                        labelColor = subtle
                    )

                    HorizontalDivider(color = borderCol, thickness = 1.dp)
                    Text(
                        text = "Signalements : $openReportsCount ouverts · $resolvedReportsCount réglés  |  Commentaires : $totalCommentsCount ($unrepliedCommentsCount sans rép.)",
                        color = muted,
                        fontSize = 11.sp
                    )
                }
            }
        }

        // Top Watched
        item {
            TopRankingCard(
                title = "Animés les plus regardés",
                items = topWatched.map { it.workTitle to it.watchCount },
                unitLabel = "vues",
                barColor = Color(0xFFF43F5E),
                emptyText = "Aucune lecture enregistrée pour le moment."
            )
        }

        // Top Downloaded
        item {
            TopRankingCard(
                title = "Animés les plus téléchargés",
                items = topDownloaded.map { it.workTitle to it.downloadCount },
                unitLabel = "téléch.",
                barColor = Color(0xFFFBBF24),
                emptyText = "Aucun téléchargement enregistré pour le moment."
            )
        }

        // Rating distribution & publish snapshot panel
        item {
            Surface(
                color = theme.surface,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, theme.gold.copy(alpha = 0.28f), RoundedCornerShape(18.dp))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Notes utilisateurs (J+3)",
                                color = theme.textOnSurface,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Privé tant que non publié. La publication fige le résultat actuel.",
                                color = subtle,
                                fontSize = 11.sp
                            )
                        }
                        Text(
                            text = if (published.enabled) "Publiée" else "Privée",
                            color = if (published.enabled) Color(0xFF34D399) else subtle,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = formatScore(data.averageRating),
                                color = theme.textOnSurface,
                                fontSize = 30.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                                repeat(5) { idx ->
                                    Icon(
                                        imageVector = Icons.Filled.Star,
                                        contentDescription = null,
                                        tint = if (idx < data.averageRating.roundToInt()) theme.gold else theme.textOnSurface.copy(alpha = 0.2f),
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                            }
                            Text(
                                text = "${data.ratings.size} avis",
                                color = subtle,
                                fontSize = 11.sp
                            )
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            (5 downTo 1).forEach { star ->
                                val count = data.starCounts.getOrElse(star - 1) { 0 }
                                val frac = if (data.ratings.isNotEmpty()) count.toFloat() / data.ratings.size else 0f
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "${star}★",
                                        color = muted,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.width(22.dp)
                                    )
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(7.dp)
                                            .clip(RoundedCornerShape(50))
                                            .background(theme.textOnSurface.copy(alpha = 0.1f))
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxHeight()
                                                .fillMaxWidth(frac)
                                                .clip(RoundedCornerShape(50))
                                                .background(theme.gold)
                                        )
                                    }
                                    Text(
                                        text = "$count",
                                        color = subtle,
                                        fontSize = 11.sp,
                                        modifier = Modifier.width(22.dp)
                                    )
                                }
                            }
                        }
                    }

                    if (data.ratings.isNotEmpty()) {
                        Text(
                            text = "Satisfaction (4★ et 5★) : ${data.satisfactionRate}%",
                            color = Color(0xFF34D399),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    OutlinedTextField(
                        value = publishMessage,
                        onValueChange = { if (it.length <= 300) publishMessage = it },
                        label = { Text("Message public affiché avec la note", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    )

                    if (published.enabled) {
                        Text(
                            text = "Score actuellement publié : ${formatScore(published.averageRating)}/5 (${published.totalRatings} avis)",
                            color = muted,
                            fontSize = 11.sp
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                scope.launch {
                                    isPublishing = true
                                    runCatching {
                                        AnalyticsRepository.publishRatingSnapshotAsAdmin(
                                            context = context,
                                            averageRating = data.averageRating,
                                            totalRatings = data.ratings.size,
                                            starCounts = data.starCounts,
                                            message = publishMessage,
                                            enabled = true
                                        )
                                    }.onSuccess { saved ->
                                        onPublishedUpdated(saved)
                                        Toast.makeText(
                                            context,
                                            "Note ${formatScore(saved.averageRating)}/5 publiée ✓",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }.onFailure { err ->
                                        Toast.makeText(
                                            context,
                                            err.localizedMessage ?: "Erreur lors de la publication.",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                    isPublishing = false
                                }
                            },
                            enabled = !isPublishing && data.ratings.isNotEmpty(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = theme.accent,
                                contentColor = theme.textOnAccent
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = if (published.enabled) "Republier le score" else "Publier la note",
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }

                        if (published.enabled) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        isPublishing = true
                                        runCatching {
                                            AnalyticsRepository.publishRatingSnapshotAsAdmin(
                                                context = context,
                                                averageRating = published.averageRating,
                                                totalRatings = published.totalRatings,
                                                starCounts = published.starCounts,
                                                message = published.message,
                                                enabled = false
                                            )
                                        }.onSuccess { saved ->
                                            onPublishedUpdated(saved)
                                            Toast.makeText(context, "Note publique masquée.", Toast.LENGTH_SHORT).show()
                                        }
                                        isPublishing = false
                                    }
                                },
                                enabled = !isPublishing,
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("Masquer", fontSize = 12.sp, color = theme.textOnSurface)
                            }
                        }
                    }

                    if (data.ratings.isNotEmpty()) {
                        HorizontalDivider(color = borderCol, thickness = 1.dp)
                        Text(
                            text = "Derniers avis reçus",
                            color = theme.textOnSurface,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        data.ratings.take(10).forEach { item ->
                            Surface(
                                color = theme.surfaceMuted,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, borderCol, RoundedCornerShape(12.dp))
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "${item.stars}★ · ${item.visitorLabel} (${item.platform})",
                                            color = theme.gold,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = formatCommunityDate(item.createdAt),
                                            color = subtle,
                                            fontSize = 10.sp
                                        )
                                    }
                                    if (item.comment.isNotBlank()) {
                                        Text(
                                            text = item.comment,
                                            color = theme.textOnSurface.copy(alpha = 0.88f),
                                            fontSize = 12.sp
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
}

@Composable
private fun StatKpiCard(
    title: String,
    value: String,
    subtitle: String,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val theme = LocalAnimstreamTheme.current
    Surface(
        color = theme.surface,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.border(1.dp, theme.textOnSurface.copy(alpha = 0.14f), RoundedCornerShape(16.dp))
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(text = title, color = theme.textOnSurface.copy(alpha = 0.65f), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            Text(text = value, color = accentColor, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
            Text(text = subtitle, color = theme.textOnSurface.copy(alpha = 0.56f), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun LegendDot(label: String, dotColor: Color, textColor: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Text(text = label, color = textColor, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun DualCurveChart(
    seriesA: List<Float>,
    seriesB: List<Float>,
    colorA: Color,
    colorB: Color,
    startLabel: String,
    endLabel: String,
    labelColor: Color
) {
    val gridColor = LocalAnimstreamTheme.current.textOnSurface.copy(alpha = 0.08f)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(145.dp)
        ) {
            val count = max(seriesA.size, seriesB.size)
            if (count < 2) return@Canvas
            val maxVal = max(1f, max(seriesA.maxOrNull() ?: 0f, seriesB.maxOrNull() ?: 0f))
            val w = size.width
            val h = size.height - 8f
            val stepX = w / (count - 1).toFloat()

            // Horizontal dashed guide lines
            for (i in 0..3) {
                val y = (h / 3f) * i + 4f
                drawLine(color = gridColor, start = Offset(0f, y), end = Offset(w, y), strokeWidth = 1f)
            }

            fun drawSmoothSeries(values: List<Float>, color: Color, fillAlpha: Float) {
                val pts = values.mapIndexed { idx, v ->
                    Offset(idx * stepX, h - (v / maxVal) * (h - 8f) + 4f)
                }
                val linePath = Path().apply {
                    moveTo(pts.first().x, pts.first().y)
                    for (i in 0 until pts.size - 1) {
                        val p0 = pts[i]
                        val p1 = pts[i + 1]
                        val cx = (p0.x + p1.x) / 2f
                        cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
                    }
                }
                val fillPath = Path().apply {
                    addPath(linePath)
                    lineTo(pts.last().x, h + 4f)
                    lineTo(pts.first().x, h + 4f)
                    close()
                }
                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(color.copy(alpha = fillAlpha), color.copy(alpha = 0f))
                    )
                )
                drawPath(
                    path = linePath,
                    color = color,
                    style = Stroke(width = 4f, cap = StrokeCap.Round)
                )
            }

            drawSmoothSeries(seriesA, colorA, 0.28f)
            drawSmoothSeries(seriesB, colorB, 0.22f)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = startLabel, color = labelColor, fontSize = 10.sp)
            Text(text = endLabel, color = labelColor, fontSize = 10.sp)
        }
    }
}

@Composable
private fun TopRankingCard(
    title: String,
    items: List<Pair<String, Int>>,
    unitLabel: String,
    barColor: Color,
    emptyText: String
) {
    val theme = LocalAnimstreamTheme.current
    val maxVal = items.firstOrNull()?.second?.coerceAtLeast(1) ?: 1
    Surface(
        color = theme.surface,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, theme.textOnSurface.copy(alpha = 0.14f), RoundedCornerShape(18.dp))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                color = theme.textOnSurface,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
            if (items.isEmpty()) {
                Text(
                    text = emptyText,
                    color = theme.textOnSurface.copy(alpha = 0.56f),
                    fontSize = 12.sp
                )
            } else {
                items.forEachIndexed { idx, (workTitle, count) ->
                    val frac = (count.toFloat() / maxVal.toFloat()).coerceIn(0.06f, 1f)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${idx + 1}. $workTitle",
                                color = theme.textOnSurface,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )
                            Text(
                                text = "$count $unitLabel",
                                color = barColor,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(50))
                                .background(theme.textOnSurface.copy(alpha = 0.08f))
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(frac)
                                    .clip(RoundedCornerShape(50))
                                    .background(barColor)
                            )
                        }
                    }
                }
            }
        }
    }
}
