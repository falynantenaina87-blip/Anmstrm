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
import com.cineflow.app.data.repository.AnalyticsUserItem
import com.cineflow.app.data.repository.MonthlyAwardConfig
import com.cineflow.app.data.repository.PublishedRatingConfig
import com.cineflow.app.ui.components.formatCommunityDate
import com.cineflow.app.ui.theme.LocalAnimstreamTheme
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

private enum class LeaderboardPeriod(val label: String, val windowMs: Long?) {
    SEVEN_DAYS("7 jours", 7L * 24L * 60L * 60L * 1000L),
    THIRTY_DAYS("1 mois", 30L * 24L * 60L * 60L * 1000L),
    ALL_TIME("Depuis le début", null)
}

private enum class StatsPlatformFilter(val label: String) {
    ALL("Tous"),
    ANDROID("Android"),
    WEB("Web")
}

private data class UserLeaderboardEntry(
    val rank: Int,
    val user: AnalyticsUserItem,
    val score: Int
)

private fun computeUserActivityScore(user: AnalyticsUserItem): Int {
    val watched = user.watchedCount.coerceAtLeast(0)
    val downloaded = user.downloadedCount.coerceAtLeast(0)
    val activeDays = user.activeDaysCount.coerceAtLeast(0)
    return watched * 1 + downloaded * 2 + activeDays * 3
}

private fun buildUserLeaderboard(
    users: List<AnalyticsUserItem>,
    period: LeaderboardPeriod,
    nowMs: Long = System.currentTimeMillis(),
    limit: Int = 10
): List<UserLeaderboardEntry> {
    val maxAgeMs = period.windowMs
    return users
        .asSequence()
        .filter { it.visitorId.isNotBlank() }
        .filter { user ->
            maxAgeMs == null || (user.lastActiveAt > 0L && nowMs - user.lastActiveAt <= maxAgeMs)
        }
        .map { user -> user to computeUserActivityScore(user) }
        .sortedWith(
            compareByDescending<Pair<AnalyticsUserItem, Int>> { it.second }
                .thenByDescending { it.first.watchedCount }
                .thenByDescending { it.first.downloadedCount }
                .thenByDescending { it.first.activeDaysCount }
                .thenByDescending { it.first.lastActiveAt }
                .thenBy { it.first.visitorLabel.lowercase(Locale.FRANCE) }
        )
        .take(limit.coerceIn(1, 50))
        .mapIndexed { idx, (user, score) ->
            UserLeaderboardEntry(rank = idx + 1, user = user, score = score)
        }
        .toList()
}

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
    onPublishedUpdated: (PublishedRatingConfig) -> Unit,
    onMonthlyAwardUpdated: (MonthlyAwardConfig) -> Unit = {},
    onUserDeleted: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = LocalAnimstreamTheme.current
    val borderCol = theme.textOnSurface.copy(alpha = 0.14f)
    val muted = theme.textOnSurface.copy(alpha = 0.72f)
    val subtle = theme.textOnSurface.copy(alpha = 0.56f)

    var selectedDays by remember { mutableIntStateOf(14) }
    var leaderboardPeriod by remember { mutableStateOf(LeaderboardPeriod.THIRTY_DAYS) }
    var platformFilter by remember { mutableStateOf(StatsPlatformFilter.ALL) }
    var confirmDeleteId by remember { mutableStateOf<String?>(null) }
    var deletingUserId by remember { mutableStateOf<String?>(null) }
    var isSendingAward by remember { mutableStateOf(false) }
    var awardMessageDraft by remember { mutableStateOf("") }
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
    val identifiedUsers = remember(data.users) { data.users.filter { it.visitorId.isNotBlank() } }
    val filteredUsers = remember(identifiedUsers, platformFilter) {
        when (platformFilter) {
            StatsPlatformFilter.ALL -> identifiedUsers
            StatsPlatformFilter.ANDROID -> identifiedUsers.filter { it.platform == "android" }
            StatsPlatformFilter.WEB -> identifiedUsers.filter { it.platform != "android" }
        }
    }
    val leaderboard = remember(filteredUsers, leaderboardPeriod) {
        buildUserLeaderboard(filteredUsers, leaderboardPeriod, System.currentTimeMillis(), 20)
    }
    val totalUsers = identifiedUsers.size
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

        // KPI cards grid (total identified users + 2x2)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StatKpiCard(
                    title = "Utilisateurs (avec identifiant)",
                    value = totalUsers.toString(),
                    subtitle = "${data.activeUsersCount} actifs · ${data.inactiveUsersCount} inactifs · Android ${data.androidUsersCount} · Web ${data.webUsersCount}",
                    accentColor = Color(0xFF38BDF8),
                    modifier = Modifier.fillMaxWidth()
                )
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
                        subtitle = "$retentionPct% sur $totalUsers avec ID",
                        accentColor = Color(0xFF34D399),
                        modifier = Modifier.weight(1f)
                    )
                    StatKpiCard(
                        title = "Inactifs (>7j)",
                        value = data.inactiveUsersCount.toString(),
                        subtitle = "Android $androidPct% · Web $webPct%",
                        accentColor = Color(0xFFFBBF24),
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

        // Active Users Leaderboard
        item {
            val currentMonthKey = remember { AnalyticsRepository.formatMonthKey() }
            val monthlyLeader = remember(filteredUsers) {
                buildUserLeaderboard(filteredUsers, LeaderboardPeriod.THIRTY_DAYS, System.currentTimeMillis(), 1).firstOrNull()
            }
            val effectiveAwardMsg = if (awardMessageDraft.isNotBlank()) {
                awardMessageDraft
            } else if (monthlyLeader != null) {
                AnalyticsRepository.buildDefaultMonthlyAwardMessage(
                    winnerLabel = monthlyLeader.user.visitorLabel,
                    monthKey = currentMonthKey,
                    score = monthlyLeader.score
                )
            } else {
                ""
            }
            UserActivityLeaderboardCard(
                entries = leaderboard,
                selectedPeriod = leaderboardPeriod,
                onSelectPeriod = { leaderboardPeriod = it },
                selectedPlatform = platformFilter,
                totalCount = totalUsers,
                androidCount = data.androidUsersCount,
                webCount = data.webUsersCount,
                onSelectPlatform = { platformFilter = it },
                confirmDeleteId = confirmDeleteId,
                deletingUserId = deletingUserId,
                onRequestDelete = { confirmDeleteId = it },
                onCancelDelete = { confirmDeleteId = null },
                onConfirmDelete = { user ->
                    if (deletingUserId == null) {
                        scope.launch {
                            deletingUserId = user.visitorId
                            runCatching {
                                AnalyticsRepository.deleteAnalyticsUserAsAdmin(context, user.visitorId)
                            }.onSuccess {
                                onUserDeleted(user.visitorId)
                                confirmDeleteId = null
                                Toast.makeText(
                                    context,
                                    "Utilisateur ${user.visitorLabel.ifBlank { "#${user.visitorId.takeLast(4)}" }} supprimé.",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }.onFailure { err ->
                                Toast.makeText(
                                    context,
                                    err.message ?: "Échec de la suppression.",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                            deletingUserId = null
                        }
                    }
                },
                currentMonthKey = currentMonthKey,
                monthlyAward = data.monthlyAward,
                monthlyLeader = monthlyLeader,
                awardMessage = effectiveAwardMsg,
                isSendingAward = isSendingAward,
                onAwardMessageChange = { awardMessageDraft = it },
                onSendMonthlyAward = {
                    if (monthlyLeader != null && !isSendingAward) {
                        scope.launch {
                            isSendingAward = true
                            runCatching {
                                AnalyticsRepository.sendMonthlyAwardNotificationAsAdmin(
                                    context = context,
                                    winner = monthlyLeader.user,
                                    winnerScore = monthlyLeader.score,
                                    monthKey = currentMonthKey,
                                    message = effectiveAwardMsg
                                )
                            }.onSuccess { saved ->
                                onMonthlyAwardUpdated(saved)
                                awardMessageDraft = ""
                                Toast.makeText(
                                    context,
                                    "Notification envoyée à ${saved.winnerLabel} (#${saved.winnerShortId}).",
                                    Toast.LENGTH_LONG
                                ).show()
                            }.onFailure { err ->
                                Toast.makeText(
                                    context,
                                    err.message ?: "Impossible d’envoyer la notification.",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                            isSendingAward = false
                        }
                    }
                }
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

@Composable
private fun UserActivityLeaderboardCard(
    entries: List<UserLeaderboardEntry>,
    selectedPeriod: LeaderboardPeriod,
    onSelectPeriod: (LeaderboardPeriod) -> Unit,
    selectedPlatform: StatsPlatformFilter,
    totalCount: Int,
    androidCount: Int,
    webCount: Int,
    onSelectPlatform: (StatsPlatformFilter) -> Unit,
    confirmDeleteId: String?,
    deletingUserId: String?,
    onRequestDelete: (String) -> Unit,
    onCancelDelete: () -> Unit,
    onConfirmDelete: (AnalyticsUserItem) -> Unit,
    currentMonthKey: String,
    monthlyAward: MonthlyAwardConfig?,
    monthlyLeader: UserLeaderboardEntry?,
    awardMessage: String,
    isSendingAward: Boolean,
    onAwardMessageChange: (String) -> Unit,
    onSendMonthlyAward: () -> Unit
) {
    val theme = LocalAnimstreamTheme.current
    val borderCol = theme.textOnSurface.copy(alpha = 0.14f)
    val muted = theme.textOnSurface.copy(alpha = 0.72f)
    val subtle = theme.textOnSurface.copy(alpha = 0.56f)
    val leader = entries.firstOrNull()
    val maxScore = leader?.score?.coerceAtLeast(1) ?: 1
    val currentMonthLabel = remember(currentMonthKey) { AnalyticsRepository.formatMonthLabelFr(currentMonthKey) }
    val alreadyAwarded = monthlyAward?.monthKey == currentMonthKey

    Surface(
        color = theme.surface,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, borderCol, RoundedCornerShape(18.dp))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Star,
                        contentDescription = null,
                        tint = theme.gold,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Classement des utilisateurs les plus actifs",
                        color = theme.textOnSurface,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = if (selectedPeriod == LeaderboardPeriod.ALL_TIME) {
                        "Tous les utilisateurs identifiés depuis le début · 1 vue = 1 pt · 1 téléch. = 2 pts · 1 jour actif = 3 pts."
                    } else {
                        "Utilisateurs actifs sur les ${if (selectedPeriod == LeaderboardPeriod.SEVEN_DAYS) 7 else 30} derniers jours, classés par score cumulé (1 vue = 1 pt · 1 téléch. = 2 pts · 1 jour actif = 3 pts)."
                    },
                    color = subtle,
                    fontSize = 11.sp,
                    lineHeight = 14.sp
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    StatsPlatformFilter.ALL to "Tous ($totalCount)",
                    StatsPlatformFilter.ANDROID to "Android ($androidCount)",
                    StatsPlatformFilter.WEB to "Web ($webCount)"
                ).forEach { (filter, label) ->
                    val isSelected = selectedPlatform == filter
                    Surface(
                        onClick = { onSelectPlatform(filter) },
                        color = if (isSelected) theme.gold else theme.surfaceMuted,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .border(
                                1.dp,
                                if (isSelected) theme.gold else borderCol,
                                RoundedCornerShape(10.dp)
                            )
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 7.dp)
                        ) {
                            Text(
                                text = label,
                                color = if (isSelected) theme.textOnGold else muted,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                LeaderboardPeriod.values().forEach { period ->
                    val isSelected = selectedPeriod == period
                    Surface(
                        onClick = { onSelectPeriod(period) },
                        color = if (isSelected) theme.accent else theme.surfaceMuted,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .border(
                                1.dp,
                                if (isSelected) theme.accent else borderCol,
                                RoundedCornerShape(10.dp)
                            )
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = period.label,
                                color = if (isSelected) theme.textOnAccent else muted,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            if (leader == null) {
                Text(
                    text = "Aucun utilisateur actif trouvé pour cette période.",
                    color = subtle,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            } else {
                // #1 highlight banner
                Surface(
                    color = Color(0xFFFBBF24).copy(alpha = 0.10f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, Color(0xFFFBBF24).copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "#1 PLUS ACTIF · ${if (leader.user.platform == "android") "ANDROID" else "WEB"}",
                                color = Color(0xFFFCD34D),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = "${leader.user.visitorLabel.ifBlank { "Utilisateur" }} (${leader.user.visitorId.takeLast(4)})",
                                color = theme.textOnSurface,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${leader.user.activeDaysCount} j actifs · ${leader.user.watchedCount} vus · ${leader.user.downloadedCount} téléch.",
                                color = muted,
                                fontSize = 10.sp
                            )
                            Text(
                                text = "Dernière activité : ${formatCommunityDate(leader.user.lastActiveAt)}",
                                color = subtle,
                                fontSize = 10.sp
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = leader.score.toString(),
                                color = Color(0xFFFCD34D),
                                fontSize = 22.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = "pts",
                                color = Color(0xFFFCD34D).copy(alpha = 0.8f),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    if (selectedPeriod == LeaderboardPeriod.THIRTY_DAYS && monthlyLeader != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            HorizontalDivider(color = Color(0xFFFBBF24).copy(alpha = 0.25f), thickness = 1.dp)
                            Text(
                                text = "Notification in-app · Utilisateur du mois ($currentMonthLabel)",
                                color = Color(0xFFFDE68A),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            if (alreadyAwarded && monthlyAward != null) {
                                Text(
                                    text = "Déjà envoyé à ${monthlyAward.winnerLabel} (#${monthlyAward.winnerShortId}) · ${monthlyAward.winnerScore} pts",
                                    color = Color(0xFF34D399),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            } else {
                                OutlinedTextField(
                                    value = awardMessage,
                                    onValueChange = { if (it.length <= 500) onAwardMessageChange(it) },
                                    singleLine = true,
                                    label = { Text("Message de félicitations", fontSize = 11.sp) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Button(
                                    onClick = onSendMonthlyAward,
                                    enabled = !isSendingAward && awardMessage.isNotBlank(),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color(0xFFFBBF24),
                                        contentColor = Color(0xFF0F172A)
                                    ),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = if (isSendingAward) "Envoi en cours…" else "Féliciter le #1",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }
                            }
                        }
                    }
                    }
                }

                // Top 10 rows
                entries.forEach { entry ->
                    val frac = (entry.score.toFloat() / maxScore.toFloat()).coerceIn(0.06f, 1f)
                    val rankColor = when (entry.rank) {
                        1 -> Color(0xFFFBBF24)
                        2 -> Color(0xFFCBD5E1)
                        3 -> Color(0xFFF59E0B)
                        else -> Color(0xFF38BDF8)
                    }
                    Surface(
                        color = theme.surfaceMuted,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, theme.textOnSurface.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(rankColor.copy(alpha = 0.16f))
                                            .border(1.dp, rankColor.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                                    ) {
                                        Text(
                                            text = entry.rank.toString(),
                                            color = rankColor,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.ExtraBold
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${entry.user.visitorLabel.ifBlank { "Utilisateur" }} #${entry.user.visitorId.takeLast(4)} · ${if (entry.user.platform == "android") "Android" else "Web"}",
                                            color = theme.textOnSurface,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${entry.user.activeDaysCount} j · ${entry.user.watchedCount} vus · ${entry.user.downloadedCount} téléch. · ${formatCommunityDate(entry.user.lastActiveAt)}",
                                            color = subtle,
                                            fontSize = 10.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                Text(
                                    text = "${entry.score} pts",
                                    color = theme.textOnSurface,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(theme.textOnSurface.copy(alpha = 0.08f))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(frac)
                                        .clip(RoundedCornerShape(50))
                                        .background(rankColor)
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (confirmDeleteId == entry.user.visitorId) {
                                    val isDeleting = deletingUserId == entry.user.visitorId
                                    TextButton(
                                        onClick = onCancelDelete,
                                        enabled = !isDeleting,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        modifier = Modifier.height(28.dp)
                                    ) {
                                        Text("Annuler", color = muted, fontSize = 10.sp)
                                    }
                                    Spacer(Modifier.width(4.dp))
                                    Button(
                                        onClick = { onConfirmDelete(entry.user) },
                                        enabled = !isDeleting,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Color(0xFFEF4444),
                                            contentColor = Color.White
                                        ),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.height(28.dp)
                                    ) {
                                        Text(
                                            if (isDeleting) "…" else "Confirmer",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                } else {
                                    TextButton(
                                        onClick = { onRequestDelete(entry.user.visitorId) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        modifier = Modifier.height(28.dp)
                                    ) {
                                        Text(
                                            "Supprimer",
                                            color = Color(0xFFF87171),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold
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

