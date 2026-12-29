package com.cineflow.app

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.cineflow.app.data.SupabaseManager
import com.cineflow.app.data.local.AppDatabase
import com.cineflow.app.data.local.DownloadPreferences
import com.cineflow.app.data.local.DownloadStatus
import com.cineflow.app.data.local.DownloadedEpisodeEntity
import com.cineflow.app.data.local.FavoriteWorkEntity
import com.cineflow.app.data.local.PlaybackProgressEntity
import com.cineflow.app.data.local.VisitorIdentityManager
import com.cineflow.app.data.local.WatchHistoryEntity
import com.cineflow.app.data.model.GroupedEpisode
import com.cineflow.app.data.model.GroupedWork
import com.cineflow.app.data.model.LangueCode
import com.cineflow.app.data.model.ResolvedLecteur
import com.cineflow.app.data.model.StatutLecteur
import com.cineflow.app.data.FirebaseCommunityClient
import com.cineflow.app.data.repository.AnimeRequest
import com.cineflow.app.data.repository.CommunityRepository
import com.cineflow.app.data.repository.DiscoverySpotlight
import com.cineflow.app.data.repository.FirebaseCatalogCacheRepository
import com.cineflow.app.data.repository.MonetizationConfig
import com.cineflow.app.data.repository.MonetizationRepository
import com.cineflow.app.data.repository.SocialPost
import com.cineflow.app.data.repository.SocialRepository
import com.cineflow.app.data.repository.SupabaseCatalogRepository
import com.cineflow.app.data.repository.VisitorNotification
import com.cineflow.app.extractor.WebViewStreamExtractor
import com.cineflow.app.player.ExoPlayerActivity
import androidx.compose.foundation.BorderStroke
import com.cineflow.app.BuildConfig
import com.cineflow.app.data.repository.AboutContactConfig
import com.cineflow.app.data.repository.AboutContactRepository
import com.cineflow.app.data.repository.AnalyticsRepository
import com.cineflow.app.data.repository.PublishedRatingConfig
import com.cineflow.app.ui.components.AppRatingDialog
import com.cineflow.app.data.repository.AppUpdateConfig
import com.cineflow.app.data.repository.AppUpdateRepository
import com.cineflow.app.ui.components.AboutContactDialog
import com.cineflow.app.ui.components.AdminAccessDialog
import com.cineflow.app.ui.components.AppUpdateDialog
import com.cineflow.app.ui.components.DownloadBurstStyle
import com.cineflow.app.ui.components.DownloadReactionBurstOverlay
import com.cineflow.app.ui.components.InlineHeroPlaybackState
import com.cineflow.app.ui.components.NeonTagBadge
import com.cineflow.app.ui.components.NotificationsDialog
import com.cineflow.app.ui.components.SupportCreatorDialog
import com.cineflow.app.ui.components.ThemeCustomizerDialog
import com.cineflow.app.ui.components.rememberDownloadBurstState
import com.cineflow.app.ui.components.rememberHapticTrigger
import com.cineflow.app.ui.components.resolveAnimeAura
import com.cineflow.app.ui.components.tactilePressScale
import com.cineflow.app.ui.icons.CineFlowIcons
import com.cineflow.app.ui.screens.AdminScreen
import com.cineflow.app.ui.screens.DownloadsScreen
import com.cineflow.app.ui.screens.SeriesDetailScreen
import com.cineflow.app.ui.screens.ServerSelectionScreen
import com.cineflow.app.ui.screens.SocialScreen
import com.cineflow.app.ui.theme.AppThemeManager
import com.cineflow.app.ui.theme.LocalAnimstreamTheme
import com.cineflow.app.worker.CineFlowDownloadService
import com.cineflow.app.worker.DownloadQueueManager
import com.cineflow.app.worker.StreamFreshnessStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val HeartRed = Color(0xFFDC2626)
private const val REPORT_CHANNEL_ID = "animstream_reports"

private fun ensureReportNotificationChannel(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(REPORT_CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                REPORT_CHANNEL_ID,
                context.getString(R.string.report_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = context.getString(R.string.report_channel_description)
            }
            manager.createNotificationChannel(channel)
        }
    }
}

private fun showLocalReportResolvedNotification(context: Context, notif: VisitorNotification) {
    ensureReportNotificationChannel(context)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) return
    }
    val builder = NotificationCompat.Builder(context, REPORT_CHANNEL_ID)
        .setSmallIcon(android.R.drawable.ic_dialog_info)
        .setContentTitle("Signalement réglé · ${notif.workTitle}")
        .setContentText(notif.message)
        .setStyle(NotificationCompat.BigTextStyle().bigText(notif.message))
        .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        .setAutoCancel(true)

    runCatching {
        NotificationManagerCompat.from(context).notify(notif.id.hashCode(), builder.build())
    }
}

private fun showLocalFavoriteUpdateNotification(
    context: Context,
    updatedCount: Int,
    sampleTitles: List<String>
) {
    if (updatedCount <= 0) return
    ensureReportNotificationChannel(context)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) return
    }
    val summary = when {
        sampleTitles.isEmpty() -> "$updatedCount animé(s) suivi(s) mis à jour"
        sampleTitles.size == 1 -> "Nouvel épisode disponible pour ${sampleTitles.first()}"
        else -> "${sampleTitles.take(2).joinToString(", ")}${if (updatedCount > 2) "…" else ""} mis à jour"
    }
    val builder = NotificationCompat.Builder(context, REPORT_CHANNEL_ID)
        .setSmallIcon(android.R.drawable.ic_dialog_info)
        .setContentTitle("Animstream · Nouveaux épisodes")
        .setContentText(summary)
        .setStyle(NotificationCompat.BigTextStyle().bigText(summary))
        .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        .setAutoCancel(true)

    runCatching {
        NotificationManagerCompat.from(context).notify(90421, builder.build())
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { FirebaseCommunityClient.getApp(this) }
        CineFlowDownloadService.ensureNotificationChannel(this)
        enableEdgeToEdge()
        setContent {
            AnimstreamApp()
        }
    }
}

private tailrec fun Context.findActivityLifecycleOwner(): LifecycleOwner? = when (this) {
    is LifecycleOwner -> this
    is ContextWrapper -> baseContext.findActivityLifecycleOwner()
    else -> null
}

@Composable
private fun AnimstreamApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repository = remember { SupabaseCatalogRepository() }
    val extractor = remember { WebViewStreamExtractor(context) }
    val downloadQueueManager = remember { DownloadQueueManager(context) }
    val downloadBurstState = rememberDownloadBurstState()
    val downloadDao = remember { AppDatabase.getDatabase(context).downloadDao() }
    val progressDao = remember { AppDatabase.getDatabase(context).playbackProgressDao() }
    val watchHistoryDao = remember { AppDatabase.getDatabase(context).watchHistoryDao() }
    val favoriteWorkDao = remember { AppDatabase.getDatabase(context).favoriteWorkDao() }

    val downloads by downloadDao.getAllDownloads().collectAsState(initial = emptyList())
    val playbackProgressList by progressDao.getAllProgress().collectAsState(initial = emptyList())
    val playbackProgressMap: Map<String, PlaybackProgressEntity> = remember(playbackProgressList) {
        playbackProgressList.associateBy { it.episodeKey }
    }
    val watchHistoryList by watchHistoryDao.observeRecentHistory().collectAsState(initial = emptyList())
    val watchHistoryMap: Map<String, WatchHistoryEntity> = remember(watchHistoryList) {
        watchHistoryList.associateBy { it.workId }
    }
    val favoriteWorksList by favoriteWorkDao.observeAll().collectAsState(initial = emptyList())
    val favoriteWorkIds: Set<String> = remember(favoriteWorksList) {
        favoriteWorksList.map { it.workId }.toSet()
    }
    val downloadedKeys = remember(downloads) {
        downloads.filter { it.status == DownloadStatus.COMPLETED.name }.map { it.id }.toSet()
    }
    val downloadedLanguageMap: Map<String, LangueCode> = remember(downloads) {
        downloads
            .filter { it.status == DownloadStatus.COMPLETED.name }
            .associate { item: DownloadedEpisodeEntity ->
                val rawLang = LangueCode.fromRaw(item.language)
                val normalizedLang: LangueCode = rawLang.toDownloadLanguageOrNull() ?: rawLang
                item.id to normalizedLang
            }
    }
    var previousCompletedKeys by remember { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(downloadedKeys) {
        val prev = previousCompletedKeys
        if (prev != null && (downloadedKeys - prev).isNotEmpty()) {
            downloadBurstState.trigger(DownloadBurstStyle.COMPLETED)
        }
        previousCompletedKeys = downloadedKeys
    }

    val prefs = remember { context.getSharedPreferences("cineflow_prefs", Context.MODE_PRIVATE) }
    var isListView by remember { mutableStateOf(prefs.getBoolean("list_view", true)) }

    LaunchedEffect(isListView) {
        prefs.edit().putBoolean("list_view", isListView).apply()
    }

    var showIntro by remember { mutableStateOf(true) }
    var activeTab by remember { mutableStateOf("catalog") }
    var sectionTab by remember { mutableStateOf("discover") }
    var selectedLetter by remember { mutableStateOf("Tous") }
    var selectedSort by remember { mutableStateOf("az") }
    var selectedPeriod by remember { mutableStateOf("all") }
    var selectedLangFilter by remember { mutableStateOf("all") }
    var selectedGenre by remember { mutableStateOf("Tous") }

    var catalog by remember { mutableStateOf<List<GroupedWork>>(emptyList()) }
    var spotlight by remember { mutableStateOf(DiscoverySpotlight(emptyList(), emptyList())) }
    var isLoadingSpotlight by remember { mutableStateOf(false) }

    var isLoading by remember { mutableStateOf(false) }
    var syncStatusMessage by remember { mutableStateOf<String?>(null) }
    var catalogError by remember { mutableStateOf<String?>(null) }

    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<GroupedWork>?>(null) }
    var isSearchingRemote by remember { mutableStateOf(false) }

    var selectedWork by remember { mutableStateOf<GroupedWork?>(null) }
    var selectedEpisode by remember { mutableStateOf<GroupedEpisode?>(null) }
    var isLoadingEpisodes by remember { mutableStateOf(false) }
    var isLoadingSeasonQualities by remember { mutableStateOf(false) }
    var isLoadingLecteurs by remember { mutableStateOf(false) }
    var detailOpenJob by remember { mutableStateOf<Job?>(null) }
    var spotlightJob by remember { mutableStateOf<Job?>(null) }
    val lastWorkBgCheckMs = remember { mutableMapOf<String, Long>() }
    val triggerHaptic = rememberHapticTrigger()

    fun toggleFavorite(work: GroupedWork) {
        val currentlyFav = work.id in favoriteWorkIds
        triggerHaptic()
        scope.launch(Dispatchers.IO) {
            runCatching {
                if (currentlyFav) {
                    favoriteWorkDao.deleteByWorkId(work.id)
                } else {
                    favoriteWorkDao.upsert(
                        FavoriteWorkEntity(
                            workId = work.id,
                            titreSerie = work.titreSerie,
                            mediaType = work.type,
                            posterUrl = work.posterUrl,
                            releaseYear = work.releaseYear,
                            seasonsCount = work.seasons.size.coerceAtLeast(1),
                            addedAt = System.currentTimeMillis()
                        )
                    )
                }
            }
        }
        Toast.makeText(
            context,
            if (currentlyFav) "Retiré de vos favoris" else "Ajouté aux favoris",
            Toast.LENGTH_SHORT
        ).show()
    }

    var isExtracting by remember { mutableStateOf(false) }
    var extractionJob by remember { mutableStateOf<Job?>(null) }
    var pendingWebContext by remember { mutableStateOf<Triple<GroupedWork, GroupedEpisode, ResolvedLecteur>?>(null) }
    var inlinePlaybackState by remember { mutableStateOf<InlineHeroPlaybackState?>(null) }
    var inlinePlaybackJob by remember { mutableStateOf<Job?>(null) }
    val inlineSessionCounter = remember { java.util.concurrent.atomic.AtomicInteger(0) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    var visitorIdentity by remember { mutableStateOf(VisitorIdentityManager.getOrCreateIdentity(context)) }
    var showNicknameOnboarding by remember {
        mutableStateOf(!VisitorIdentityManager.hasCompletedNicknamePrompt(context))
    }
    var visitorNotifications by remember { mutableStateOf<List<VisitorNotification>>(emptyList()) }
    var showNotificationsDialog by remember { mutableStateOf(false) }
    val liveRemoteConfig by com.cineflow.app.data.repository.RemoteControlRepository.remoteConfig.collectAsState()
    LaunchedEffect(liveRemoteConfig.socialEnabled) {
        if (!liveRemoteConfig.socialEnabled && activeTab == "social") {
            activeTab = "catalog"
        }
    }
    DisposableEffect(Unit) {
        val reg = com.cineflow.app.data.repository.RemoteControlRepository.observeRemoteConfig(context)
        onDispose { reg?.remove() }
    }

    var socialPosts by remember { mutableStateOf<List<SocialPost>>(emptyList()) }
    var animeRequests by remember { mutableStateOf<List<AnimeRequest>>(emptyList()) }
    var isLoadingSocial by remember { mutableStateOf(false) }
    var socialError by remember { mutableStateOf<String?>(null) }
    var lastSeenSocialAt by remember {
        mutableLongStateOf(VisitorIdentityManager.getLastSeenSocialAt(context))
    }

    var showAdminAccessDialog by remember { mutableStateOf(false) }
    var showAdminScreen by remember { mutableStateOf(false) }
    var adminArmedUntilMs by remember { mutableLongStateOf(0L) }
    var monetizationConfig by remember { mutableStateOf(MonetizationConfig()) }
    var showSupportDialog by remember { mutableStateOf(false) }
    var appUpdateConfig by remember { mutableStateOf(AppUpdateConfig()) }
    var showAppUpdateDialog by remember { mutableStateOf(false) }
    var aboutContactConfig by remember { mutableStateOf(AboutContactConfig()) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var publishedRatingConfig by remember { mutableStateOf(PublishedRatingConfig()) }
    var showRatingDialog by remember { mutableStateOf(false) }
    var activeTheme by remember { mutableStateOf(AppThemeManager.loadPalette(context)) }
    var showThemeCustomizer by remember { mutableStateOf(false) }

    var currentPlayingWork by remember { mutableStateOf<GroupedWork?>(null) }
    var currentPlayingEpisode by remember { mutableStateOf<GroupedEpisode?>(null) }
    var currentOfflineItem by remember { mutableStateOf<DownloadedEpisodeEntity?>(null) }

    lateinit var launchEpisodePlayback: (GroupedWork, GroupedEpisode, ResolvedLecteur) -> Unit
    lateinit var launchOfflineItem: (DownloadedEpisodeEntity) -> Unit

    val playerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val offlineItem = currentOfflineItem
            if (offlineItem != null) {
                val normalizedTitle = offlineItem.title.trim().replace(Regex("\\s+"), " ").lowercase()
                val playlistReady = downloads
                    .distinctBy { it.id }
                    .filter {
                        it.status == DownloadStatus.COMPLETED.name &&
                            it.title.trim().replace(Regex("\\s+"), " ").lowercase() == normalizedTitle
                    }
                    .sortedWith(compareBy({ it.seasonNumber }, { it.episodeNumber }, { it.episodeTitle }))
                val idx = playlistReady.indexOfFirst { it.id == offlineItem.id }
                val nextOffline = playlistReady.getOrNull(idx + 1)
                if (nextOffline != null) {
                    launchOfflineItem(nextOffline)
                }
                return@rememberLauncherForActivityResult
            }

            val work = currentPlayingWork ?: return@rememberLauncherForActivityResult
            val currentEp = currentPlayingEpisode ?: return@rememberLauncherForActivityResult
            val idx = work.episodes.indexOfFirst { it.key == currentEp.key }
            val nextEp = work.episodes.getOrNull(idx + 1) ?: return@rememberLauncherForActivityResult
            scope.launch {
                val hydratedEp = if (nextEp.lecteursLoaded) nextEp else repository.fetchLecteursForEpisode(nextEp)
                val nextLecteur = hydratedEp.lecteurs.firstOrNull { it.statut == StatutLecteur.ACTIF }
                    ?: hydratedEp.lecteurs.firstOrNull()
                if (nextLecteur != null) {
                    selectedEpisode = hydratedEp
                    launchEpisodePlayback(work, hydratedEp, nextLecteur)
                }
            }
        }
    }

    launchOfflineItem = { item ->
        val normalizedTitle = item.title.trim().replace(Regex("\\s+"), " ").lowercase()
        val playlistReady = downloads
            .distinctBy { it.id }
            .filter {
                it.status == DownloadStatus.COMPLETED.name &&
                    it.title.trim().replace(Regex("\\s+"), " ").lowercase() == normalizedTitle
            }
            .sortedWith(compareBy({ it.seasonNumber }, { it.episodeNumber }, { it.episodeTitle }))

        val currentIdx = playlistReady.indexOfFirst { it.id == item.id }
        val hasNextOffline = currentIdx >= 0 && currentIdx + 1 < playlistReady.size

        currentOfflineItem = item
        currentPlayingWork = null
        currentPlayingEpisode = null

        val intent = Intent(context, ExoPlayerActivity::class.java).apply {
            putExtra("EXTRA_EPISODE_KEY", item.id)
            putExtra("EXTRA_TITLE", "${item.title} • S${item.seasonNumber} Ép.${item.episodeNumber}")
            putExtra("EXTRA_VIDEO_URL", item.localFilePath.ifBlank { item.streamUrl })
            putExtra("EXTRA_IFRAME_URL", item.iframeUrl)
            putExtra("EXTRA_REFERER", item.referer)
            putExtra("EXTRA_USER_AGENT", item.userAgent.ifBlank { "Animstream-Android/1.0" })
            putExtra("EXTRA_ORIGIN", item.origin)
            putExtra("EXTRA_COOKIE", item.cookie)
            putExtra("EXTRA_HAS_NEXT", hasNextOffline)
            putExtra("EXTRA_IS_OFFLINE", true)
        }
        runCatching {
            playerLauncher.launch(intent)
        }.onFailure { err ->
            runCatching {
                context.startActivity(intent)
            }.onFailure { fallbackErr ->
                Toast.makeText(
                    context,
                    fallbackErr.localizedMessage ?: err.localizedMessage ?: "Impossible d'ouvrir le lecteur hors-ligne.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    fun openPlayerIntent(
        work: GroupedWork,
        episode: GroupedEpisode,
        streamUrl: String,
        iframeUrl: String,
        referer: String,
        userAgent: String,
        origin: String,
        cookie: String,
        useWebPlayer: Boolean,
        activeServerId: String = ""
    ) {
        currentOfflineItem = null
        currentPlayingWork = work
        currentPlayingEpisode = episode
        val existingProgress = playbackProgressMap[episode.key]
        scope.launch(Dispatchers.IO) {
            runCatching {
                watchHistoryDao.upsert(
                    WatchHistoryEntity(
                        workId = work.id,
                        episodeKey = episode.key,
                        titreSerie = work.titreSerie,
                        posterUrl = work.posterUrl,
                        episodeTitle = episode.episodeTitle,
                        seasonNumber = episode.saison,
                        episodeNumber = episode.episode,
                        positionMs = existingProgress?.positionMs ?: 0L,
                        durationMs = existingProgress?.durationMs ?: 0L,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
        }
        val hasNext = work.episodes.indexOfFirst { it.key == episode.key }
            .let { idx -> idx >= 0 && idx + 1 < work.episodes.size }

        val activeServers = episode.lecteurs
            .filter { it.statut == StatutLecteur.ACTIF && it.urlIframe.isNotBlank() }
            .take(20)
        val serversJson = runCatching { Json.encodeToString(activeServers) }.getOrDefault("")

        val intent = Intent(context, ExoPlayerActivity::class.java).apply {
            putExtra("EXTRA_EPISODE_KEY", episode.key)
            putExtra("EXTRA_TITLE", "${work.titreSerie} • S${episode.saison} Ép.${episode.episode}")
            putExtra("EXTRA_VIDEO_URL", streamUrl)
            putExtra("EXTRA_IFRAME_URL", iframeUrl)
            putExtra("EXTRA_REFERER", referer)
            putExtra("EXTRA_USER_AGENT", userAgent)
            putExtra("EXTRA_ORIGIN", origin)
            putExtra("EXTRA_COOKIE", cookie)
            putExtra("EXTRA_HAS_NEXT", hasNext)
            putExtra("EXTRA_IS_OFFLINE", false)
            putExtra("EXTRA_USE_WEB_PLAYER", useWebPlayer)
            putExtra("EXTRA_ACTIVE_SERVER_ID", activeServerId)
            putExtra("EXTRA_SERVERS_JSON", serversJson)
        }
        runCatching {
            playerLauncher.launch(intent)
        }.onFailure { err ->
            runCatching {
                context.startActivity(intent)
            }.onFailure { fallbackErr ->
                val msg = fallbackErr.localizedMessage ?: err.localizedMessage ?: "Erreur d'ouverture du lecteur."
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    launchEpisodePlayback = { work, episode, lecteur ->
        scope.launch {
            AnalyticsRepository.trackEpisodeWatched(context, work.id, work.titreSerie, episode.key, work.posterUrl)
        }
        extractionJob?.cancel()
        isExtracting = false
        pendingWebContext = null
        val cleanUrl = extractor.normalizeUrl(lecteur.urlIframe)
        val chromeUa = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
        if (cleanUrl.isBlank()) {
            Toast.makeText(
                context,
                "Aucune source vidéo disponible pour cet épisode.",
                Toast.LENGTH_SHORT
            ).show()
        } else if (extractor.isDirectMediaUrl(cleanUrl)) {
            openPlayerIntent(
                work = work,
                episode = episode,
                streamUrl = cleanUrl,
                iframeUrl = cleanUrl,
                referer = cleanUrl,
                userAgent = chromeUa,
                origin = "",
                cookie = "",
                useWebPlayer = false,
                activeServerId = lecteur.id
            )
        } else {
            val langLabel = lecteur.langue.toDownloadLanguageOrNull()?.label ?: lecteur.langue.label
            val cached = StreamFreshnessStore.getFreshCachedStream(context, episode.key, langLabel)
                ?.takeIf { it.lecteurId == lecteur.id && it.streamUrl.isNotBlank() }
            if (cached != null) {
                openPlayerIntent(
                    work = work,
                    episode = episode,
                    streamUrl = cached.streamUrl,
                    iframeUrl = cleanUrl,
                    referer = cached.referer.ifBlank { cleanUrl },
                    userAgent = cached.userAgent.ifBlank { chromeUa },
                    origin = cached.origin,
                    cookie = cached.cookie,
                    useWebPlayer = false,
                    activeServerId = lecteur.id
                )
            } else {
                isExtracting = true
                pendingWebContext = Triple(work, episode, lecteur)
                extractionJob = scope.launch {
                    val extracted = runCatching {
                        extractor.extractWithFallback(
                            episode = episode,
                            primaryLecteur = lecteur,
                            timeoutPerServerMs = 8_000L,
                            maxCandidates = 4,
                            strictLanguage = lecteur.langue
                        )
                    }.getOrNull()
                    isExtracting = false
                    pendingWebContext = null
                    if (extracted != null && extracted.streamUrl.isNotBlank()) {
                        openPlayerIntent(
                            work = work,
                            episode = episode,
                            streamUrl = extracted.streamUrl,
                            iframeUrl = extractor.normalizeUrl(extracted.usedLecteur.urlIframe).ifBlank { cleanUrl },
                            referer = extracted.referer.ifBlank { cleanUrl },
                            userAgent = extracted.userAgent.ifBlank { chromeUa },
                            origin = extracted.origin,
                            cookie = extracted.cookie,
                            useWebPlayer = false,
                            activeServerId = extracted.usedLecteur.id
                        )
                    } else {
                        openPlayerIntent(
                            work = work,
                            episode = episode,
                            streamUrl = "",
                            iframeUrl = cleanUrl,
                            referer = cleanUrl,
                            userAgent = chromeUa,
                            origin = "",
                            cookie = "",
                            useWebPlayer = true,
                            activeServerId = lecteur.id
                        )
                    }
                }
            }
        }
    }

    fun closeInlinePlayer() {
        inlinePlaybackJob?.cancel()
        inlinePlaybackJob = null
        inlinePlaybackState = null
    }

    fun startInlinePlayback(
        work: GroupedWork,
        episode: GroupedEpisode,
        explicitLecteur: ResolvedLecteur? = null
    ) {
        inlinePlaybackJob?.cancel()
        val session = inlineSessionCounter.incrementAndGet()
        val chromeUa = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

        val offlineDl = if (explicitLecteur == null) {
            downloads.firstOrNull { it.id == episode.key && it.status == DownloadStatus.COMPLETED.name }
        } else {
            null
        }
        if (offlineDl != null) {
            val existingProgress = playbackProgressMap[episode.key]
            scope.launch(Dispatchers.IO) {
                runCatching {
                    watchHistoryDao.upsert(
                        WatchHistoryEntity(
                            workId = work.id,
                            episodeKey = episode.key,
                            titreSerie = work.titreSerie,
                            posterUrl = work.posterUrl,
                            episodeTitle = episode.episodeTitle,
                            seasonNumber = episode.saison,
                            episodeNumber = episode.episode,
                            positionMs = existingProgress?.positionMs ?: 0L,
                            durationMs = existingProgress?.durationMs ?: 0L,
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                }
            }
            inlinePlaybackState = InlineHeroPlaybackState(
                workId = work.id,
                episode = episode,
                activeLecteur = null,
                streamUrl = offlineDl.localFilePath.ifBlank { offlineDl.streamUrl },
                iframeUrl = offlineDl.iframeUrl,
                referer = offlineDl.referer,
                userAgent = offlineDl.userAgent.ifBlank { "Animstream-Android/1.0" },
                origin = offlineDl.origin,
                cookie = offlineDl.cookie,
                useWebPlayer = false,
                isOffline = true,
                isLoading = false,
                errorMessage = null,
                sessionNonce = session
            )
            if (!episode.lecteursLoaded) {
                scope.launch {
                    val hydrated = runCatching { repository.fetchLecteursForEpisode(episode) }.getOrNull()
                    if (hydrated != null) {
                        selectedWork = selectedWork?.let { w ->
                            if (w.id != work.id) w
                            else w.copy(episodes = w.episodes.map { if (it.key == hydrated.key) hydrated else it })
                        }
                        inlinePlaybackState = inlinePlaybackState?.let { cur ->
                            if (cur.sessionNonce == session) cur.copy(episode = hydrated) else cur
                        }
                    }
                }
            }
            return
        }

        inlinePlaybackState = InlineHeroPlaybackState(
            workId = work.id,
            episode = episode,
            activeLecteur = explicitLecteur,
            isLoading = true,
            sessionNonce = session
        )

        inlinePlaybackJob = scope.launch {
            val hydratedEp = if (episode.lecteursLoaded) {
                episode
            } else {
                runCatching { repository.fetchLecteursForEpisode(episode) }.getOrDefault(episode)
            }
            selectedWork = selectedWork?.let { w ->
                if (w.id != work.id) w
                else w.copy(episodes = w.episodes.map { if (it.key == hydratedEp.key) hydratedEp else it })
            }

            val targetLecteur = explicitLecteur ?: (
                hydratedEp.lecteurs.firstOrNull { it.statut == StatutLecteur.ACTIF && it.urlIframe.isNotBlank() }
                    ?: hydratedEp.lecteurs.firstOrNull { it.statut == StatutLecteur.ACTIF }
                    ?: hydratedEp.lecteurs.firstOrNull()
            )

            if (targetLecteur == null) {
                inlinePlaybackState = InlineHeroPlaybackState(
                    workId = work.id,
                    episode = hydratedEp,
                    activeLecteur = null,
                    isLoading = false,
                    errorMessage = "Aucune source vidéo disponible pour cet épisode.",
                    sessionNonce = session
                )
                return@launch
            }

            val existingProgress = playbackProgressMap[hydratedEp.key]
            launch(Dispatchers.IO) {
                runCatching {
                    watchHistoryDao.upsert(
                        WatchHistoryEntity(
                            workId = work.id,
                            episodeKey = hydratedEp.key,
                            titreSerie = work.titreSerie,
                            posterUrl = work.posterUrl,
                            episodeTitle = hydratedEp.episodeTitle,
                            seasonNumber = hydratedEp.saison,
                            episodeNumber = hydratedEp.episode,
                            positionMs = existingProgress?.positionMs ?: 0L,
                            durationMs = existingProgress?.durationMs ?: 0L,
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                }
            }

            val cleanUrl = extractor.normalizeUrl(targetLecteur.urlIframe)
            if (cleanUrl.isBlank()) {
                inlinePlaybackState = InlineHeroPlaybackState(
                    workId = work.id,
                    episode = hydratedEp,
                    activeLecteur = targetLecteur,
                    isLoading = false,
                    errorMessage = "Lien vidéo indisponible pour ${targetLecteur.nomServeur}.",
                    sessionNonce = session
                )
                return@launch
            }

            if (extractor.isDirectMediaUrl(cleanUrl)) {
                inlinePlaybackState = InlineHeroPlaybackState(
                    workId = work.id,
                    episode = hydratedEp,
                    activeLecteur = targetLecteur,
                    streamUrl = cleanUrl,
                    iframeUrl = cleanUrl,
                    referer = cleanUrl,
                    userAgent = chromeUa,
                    useWebPlayer = false,
                    isOffline = false,
                    isLoading = false,
                    sessionNonce = session
                )
                return@launch
            }

            val langLabel = targetLecteur.langue.toDownloadLanguageOrNull()?.label ?: targetLecteur.langue.label
            val cached = StreamFreshnessStore.getFreshCachedStream(context, hydratedEp.key, langLabel)
                ?.takeIf { it.lecteurId == targetLecteur.id && it.streamUrl.isNotBlank() }
            if (cached != null) {
                inlinePlaybackState = InlineHeroPlaybackState(
                    workId = work.id,
                    episode = hydratedEp,
                    activeLecteur = targetLecteur,
                    streamUrl = cached.streamUrl,
                    iframeUrl = cleanUrl,
                    referer = cached.referer.ifBlank { cleanUrl },
                    userAgent = cached.userAgent.ifBlank { chromeUa },
                    origin = cached.origin,
                    cookie = cached.cookie,
                    useWebPlayer = false,
                    isOffline = false,
                    isLoading = false,
                    sessionNonce = session
                )
                return@launch
            }

            inlinePlaybackState = InlineHeroPlaybackState(
                workId = work.id,
                episode = hydratedEp,
                activeLecteur = targetLecteur,
                iframeUrl = cleanUrl,
                isLoading = true,
                sessionNonce = session
            )

            val extracted = runCatching {
                extractor.extractWithFallback(
                    episode = hydratedEp,
                    primaryLecteur = targetLecteur,
                    timeoutPerServerMs = 6_000L,
                    maxCandidates = 1,
                    strictLanguage = targetLecteur.langue
                )
            }.getOrNull()

            if (inlinePlaybackState?.sessionNonce != session) return@launch

            if (extracted != null && extracted.streamUrl.isNotBlank()) {
                inlinePlaybackState = InlineHeroPlaybackState(
                    workId = work.id,
                    episode = hydratedEp,
                    activeLecteur = extracted.usedLecteur,
                    streamUrl = extracted.streamUrl,
                    iframeUrl = extractor.normalizeUrl(extracted.usedLecteur.urlIframe).ifBlank { cleanUrl },
                    referer = extracted.referer.ifBlank { cleanUrl },
                    userAgent = extracted.userAgent.ifBlank { chromeUa },
                    origin = extracted.origin,
                    cookie = extracted.cookie,
                    useWebPlayer = false,
                    isOffline = false,
                    isLoading = false,
                    sessionNonce = session
                )
            } else {
                inlinePlaybackState = InlineHeroPlaybackState(
                    workId = work.id,
                    episode = hydratedEp,
                    activeLecteur = targetLecteur,
                    streamUrl = "",
                    iframeUrl = cleanUrl,
                    referer = cleanUrl,
                    userAgent = chromeUa,
                    useWebPlayer = true,
                    isOffline = false,
                    isLoading = false,
                    sessionNonce = session
                )
            }
        }
    }

    fun tryNextInlineLecteur() {
        val current = inlinePlaybackState ?: return
        val work = selectedWork ?: return
        val candidates = current.episode.lecteurs
            .filter { it.statut == StatutLecteur.ACTIF && it.urlIframe.isNotBlank() }
        if (candidates.isEmpty()) return
        val idx = candidates.indexOfFirst { it.id == current.activeLecteur?.id }
        val next = if (idx < 0) candidates.first() else candidates[(idx + 1) % candidates.size]
        startInlinePlayback(work, current.episode, next)
    }

    fun expandInlineToFullscreen(useWebMode: Boolean) {
        val current = inlinePlaybackState ?: return
        val work = selectedWork ?: return
        closeInlinePlayer()
        if (current.isOffline) {
            val offlineDl = downloads.firstOrNull {
                it.id == current.episode.key && it.status == DownloadStatus.COMPLETED.name
            }
            if (offlineDl != null) {
                launchOfflineItem(offlineDl)
                return
            }
        }
        openPlayerIntent(
            work = work,
            episode = current.episode,
            streamUrl = if (useWebMode) "" else current.streamUrl,
            iframeUrl = current.iframeUrl,
            referer = current.referer,
            userAgent = current.userAgent,
            origin = current.origin,
            cookie = current.cookie,
            useWebPlayer = useWebMode,
            activeServerId = current.activeLecteur?.id.orEmpty()
        )
    }

    fun loadSpotlight(worksList: List<GroupedWork>, forceRefresh: Boolean = false) {
        if (worksList.isEmpty()) return
        spotlightJob?.cancel()
        spotlightJob = scope.launch {
            if (!forceRefresh && spotlight.popular.isEmpty() && spotlight.newest.isEmpty()) {
                val localSnap = FirebaseCatalogCacheRepository.loadLocalSpotlightSnapshot(context, worksList)
                if (localSnap != null) {
                    spotlight = localSnap.spotlight
                }
            }

            val hasVisibleSpotlight = spotlight.popular.isNotEmpty() || spotlight.newest.isNotEmpty()
            if (!hasVisibleSpotlight) {
                isLoadingSpotlight = true
            }

            var shouldRefreshInBackground = forceRefresh
            if (!forceRefresh) {
                val fbSnap = FirebaseCatalogCacheRepository.fetchHomeSpotlightFromFirebase(context, worksList)
                if (fbSnap != null) {
                    spotlight = fbSnap.spotlight
                    isLoadingSpotlight = false
                    shouldRefreshInBackground = FirebaseCatalogCacheRepository.isSpotlightStale(fbSnap.updatedAtMs)
                } else {
                    shouldRefreshInBackground = true
                }
            }

            if (shouldRefreshInBackground) {
                runCatching {
                    repository.fetchDiscoverySpotlight(context, worksList)
                }.onSuccess { fresh ->
                    spotlight = fresh
                    FirebaseCatalogCacheRepository.saveHomeSpotlightToFirebase(
                        context = context,
                        spotlight = fresh,
                        forceOverwrite = forceRefresh
                    )
                }
            }
            isLoadingSpotlight = false
        }
    }

    val lastSocialFetchRef = remember { java.util.concurrent.atomic.AtomicLong(0L) }

    fun loadSocial(silent: Boolean = false) {
        val nowMs = System.currentTimeMillis()
        val lastMs = lastSocialFetchRef.get()
        if (silent && lastMs > 0L && (nowMs - lastMs) in 0L until 5L * 60L * 1000L) {
            return
        }
        scope.launch {
            if (!silent) {
                isLoadingSocial = true
                socialError = null
            }
            runCatching {
                val loadedPosts = SocialRepository.fetchSocialPosts(context)
                val loadedRequests = SocialRepository.fetchAnimeRequests(context)
                loadedPosts to loadedRequests
            }.onSuccess { (posts, requests) ->
                lastSocialFetchRef.set(System.currentTimeMillis())
                socialPosts = posts
                animeRequests = requests
                if (activeTab == "social") {
                    val newestTs = maxOf(System.currentTimeMillis(), posts.maxOfOrNull { it.createdAt } ?: 0L)
                    VisitorIdentityManager.markSocialSeen(context, newestTs)
                    lastSeenSocialAt = newestTs
                }
            }.onFailure { err ->
                if (!silent) {
                    socialError = err.localizedMessage ?: "Impossible de charger le fil social."
                }
            }
            if (!silent) {
                isLoadingSocial = false
            }
        }
    }

    fun loadCatalog(forceResync: Boolean = false) {
        scope.launch {
            isLoading = true
            catalogError = null
            syncStatusMessage = null

            val currentSupaUrl = SupabaseManager.supabaseUrl.trim()
            val prevSupaUrl = prefs.getString("last_supabase_url", "").orEmpty()
            val dbChanged = currentSupaUrl.isNotBlank() && prevSupaUrl.isNotBlank() && prevSupaUrl != currentSupaUrl

            val cacheSchemaVersion = 3
            val currentVersionCode = BuildConfig.VERSION_CODE
            val prevVersionCode = prefs.getInt("last_cache_app_version_code", 0)
            val prevSchemaVersion = prefs.getInt("catalog_cache_schema_version", 0)
            val appUpdatedOrSchemaChanged =
                prevVersionCode < currentVersionCode || prevSchemaVersion < cacheSchemaVersion
            val needsFullCacheReset = dbChanged || appUpdatedOrSchemaChanged

            if (needsFullCacheReset) {
                repository.clearCatalogCachesPreservingUserData(context)
                lastWorkBgCheckMs.clear()
                prefs.edit()
                    .putBoolean("catalog_synced_v1", false)
                    .putInt("last_cache_app_version_code", currentVersionCode)
                    .putInt("catalog_cache_schema_version", cacheSchemaVersion)
                    .remove("last_catalog_sync_iso")
                    .remove("last_synced_film_id")
                    .remove("last_delta_check_ms")
                    .remove("last_manual_refresh_ms")
                    .remove("catalog_norm_migration_v2")
                    .apply()
            }

            val alreadySynced = !needsFullCacheReset && prefs.getBoolean("catalog_synced_v1", false)
            if (!needsFullCacheReset) {
                repository.migrateCachedCatalogIfNeeded(context)
            }
            val cached = if (needsFullCacheReset) emptyList() else repository.loadAllFromRoomAtoZ(context, "tout")
            if (cached.isNotEmpty() && alreadySynced) {
                val distinctCached = cached.distinctBy { it.id }
                catalog = distinctCached
                isLoading = false
                loadSpotlight(distinctCached)

                if (!SupabaseManager.isConfigured) {
                    return@launch
                }

                if (prevSupaUrl.isBlank() && currentSupaUrl.isNotBlank()) {
                    prefs.edit().putString("last_supabase_url", currentSupaUrl).apply()
                }
                val nowMs = System.currentTimeMillis()
                var lastSyncIso = prefs.getString("last_catalog_sync_iso", "").orEmpty()
                var lastSyncedFilmId = prefs.getLong("last_synced_film_id", 0L)
                if (lastSyncIso.isBlank() && lastSyncedFilmId <= 0L) {
                    val (srvMaxId, srvMaxDate) = repository.fetchLatestServerWatermark()
                    lastSyncIso = srvMaxDate ?: java.time.Instant.now().toString()
                    lastSyncedFilmId = srvMaxId
                    prefs.edit()
                        .putString("last_catalog_sync_iso", lastSyncIso)
                        .putLong("last_synced_film_id", lastSyncedFilmId)
                        .apply()
                    if (!forceResync) return@launch
                }

                // Cooldown 30s sur le bouton Actualiser pour éviter le spam
                val lastManualRefreshMs = prefs.getLong("last_manual_refresh_ms", 0L)
                if (forceResync && nowMs - lastManualRefreshMs < 30_000L) {
                    val remainingSec = ((30_000L - (nowMs - lastManualRefreshMs)) / 1000L).coerceAtLeast(1)
                    Toast.makeText(context, "Actualisé récemment. Patientez ${remainingSec}s.", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                if (forceResync) {
                    prefs.edit().putLong("last_manual_refresh_ms", nowMs).apply()
                }

                val delta = repository.syncIncrementalCatalogDelta(
                    context = context,
                    sinceIso = lastSyncIso,
                    lastSyncedFilmId = lastSyncedFilmId
                )
                if (delta != null) {
                    val editor = prefs.edit()
                        .putLong("last_delta_check_ms", nowMs)
                    if (delta.latestTimestamp.isNotBlank()) {
                        editor.putString("last_catalog_sync_iso", delta.latestTimestamp)
                    }
                    if (delta.latestFilmId > 0L) {
                        editor.putLong("last_synced_film_id", delta.latestFilmId)
                    }
                    editor.apply()

                    if (delta.addedOrUpdatedCount > 0) {
                        delta.updatedWorkIds.forEach { updatedId ->
                            lastWorkBgCheckMs.remove(updatedId)
                        }
                        repository.invalidateWorkMemoryCache(delta.updatedWorkIds)
                        val favIds = runCatching {
                            withContext(Dispatchers.IO) { favoriteWorkDao.getAllIds().toSet() }
                        }.getOrDefault(emptySet())
                        val matchedFavIds = delta.updatedWorkIds.intersect(favIds)
                        if (matchedFavIds.isNotEmpty()) {
                            val titles = matchedFavIds.mapNotNull { delta.updatedTitles[it] }
                            showLocalFavoriteUpdateNotification(context, matchedFavIds.size, titles)
                        }
                        val updatedRoom = repository.loadAllFromRoomAtoZ(context, "tout").distinctBy { it.id }
                        if (updatedRoom.isNotEmpty()) {
                            catalog = updatedRoom
                            loadSpotlight(updatedRoom, forceRefresh = true)
                            val activeWork = selectedWork
                            if (activeWork != null && delta.updatedWorkIds.contains(activeWork.id)) {
                                val updatedTarget = updatedRoom.firstOrNull { it.id == activeWork.id }
                                if (updatedTarget != null) {
                                    val refreshedFast = repository.loadWorkEpisodesFromFastCache(updatedTarget, context)
                                    if (refreshedFast != null && selectedWork?.id == activeWork.id) {
                                        selectedWork = refreshedFast.first
                                    }
                                }
                            }
                        }
                    }
                    if (forceResync) {
                        val msg = if (delta.addedOrUpdatedCount > 0) {
                            "${delta.addedOrUpdatedCount} animé(s) mis à jour"
                        } else {
                            "Catalogue déjà à jour"
                        }
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                } else if (!forceResync) {
                    return@launch
                }
            }

            if (cached.isNotEmpty() && !forceResync) {
                val distinctCached = cached.distinctBy { it.id }
                catalog = distinctCached
                isLoading = false
                loadSpotlight(distinctCached)
            }

            if (!SupabaseManager.isConfigured) {
                if (catalog.isEmpty()) {
                    catalogError = "Catalogue momentanément indisponible. Vérifiez votre connexion internet."
                }
                isLoading = false
                return@launch
            }

            syncStatusMessage = "Préparation du catalogue d'animés…"
            runCatching {
                repository.syncAllTitlesAtoZ(context) { count ->
                    syncStatusMessage = "Chargement des animés… ($count titres)"
                }
            }.onSuccess { synced ->
                val (serverMaxId, serverLatestDate) = repository.fetchLatestServerWatermark()
                val serverLatestIso = serverLatestDate ?: java.time.Instant.now().toString()
                prefs.edit()
                    .putBoolean("catalog_synced_v1", true)
                    .putString("last_supabase_url", currentSupaUrl)
                    .putString("last_catalog_sync_iso", serverLatestIso)
                    .putLong("last_synced_film_id", serverMaxId)
                    .putLong("last_delta_check_ms", System.currentTimeMillis())
                    .apply()
                val distinctSynced = synced.distinctBy { it.id }
                catalog = distinctSynced
                loadSpotlight(distinctSynced)
            }.onFailure {
                if (catalog.isEmpty()) {
                    catalogError = "Impossible de charger le catalogue pour le moment. Réessayez dans un instant."
                }
            }
            syncStatusMessage = null
            isLoading = false
        }
    }

    fun updateWorkInCatalog(updated: GroupedWork) {
        if (selectedWork?.id == updated.id) {
            selectedWork = updated
        }
    }

    fun refreshEpisodeLecteurs(workId: String, ep: GroupedEpisode, forceRefresh: Boolean = false) {
        scope.launch {
            isLoadingLecteurs = true
            runCatching {
                repository.fetchLecteursForEpisode(ep, forceRefresh = forceRefresh)
            }.onSuccess { hydratedEp ->
                selectedWork = selectedWork?.let { w ->
                    if (w.id != workId) w
                    else w.copy(episodes = w.episodes.map { if (it.key == hydratedEp.key) hydratedEp else it })
                }
                if (selectedEpisode?.key == hydratedEp.key) {
                    selectedEpisode = hydratedEp
                }
            }
            isLoadingLecteurs = false
        }
    }

    fun openWorkDetail(work: GroupedWork) {
        detailOpenJob?.cancel()
        closeInlinePlayer()
        selectedWork = work
        isLoadingEpisodes = work.episodes.isEmpty()
        isLoadingSeasonQualities = false

        detailOpenJob = scope.launch {
            suspend fun enrichTmdbAndMerge(target: GroupedWork): GroupedWork {
                val withPoster = repository.fetchSingleWorkTmdbDetail(target, context)
                if (withPoster.posterUrl.isNotBlank() || withPoster.backdropUrl.isNotBlank() || (withPoster.tmdbId ?: 0) > 0) {
                    catalog = catalog.map { item ->
                        if (item.id == withPoster.id) {
                            item.copy(
                                posterUrl = withPoster.posterUrl.ifBlank { item.posterUrl },
                                backdropUrl = withPoster.backdropUrl.ifBlank { item.backdropUrl },
                                synopsis = withPoster.synopsis.ifBlank { item.synopsis },
                                tmdbId = withPoster.tmdbId ?: item.tmdbId,
                                rating = maxOf(item.rating, withPoster.rating),
                                releaseYear = if (withPoster.releaseYear > 1900) withPoster.releaseYear else item.releaseYear
                            )
                        } else {
                            item
                        }
                    }
                }
                val (mergedSurvivor, mergedCatalog) = repository.mergeMatchingTmdbWorksInRoom(
                    context = context,
                    resolvedWork = withPoster,
                    currentCatalog = catalog
                )
                if (mergedCatalog.size != catalog.size) {
                    catalog = mergedCatalog
                }
                return mergedSurvivor
            }

            val fastCached = repository.loadWorkEpisodesFromFastCache(work, context)
            if (fastCached != null) {
                val cachedWork = fastCached.first
                catalog = catalog.map { item ->
                    if (item.id == cachedWork.id) {
                        cachedWork.copy(
                            episodes = emptyList(),
                            episodesCached = cachedWork.episodesCached,
                            cachedEpisodesCount = cachedWork.cachedEpisodesCount
                        )
                    } else {
                        item
                    }
                }
                var displayedWork = cachedWork
                if (selectedWork?.id == cachedWork.id) {
                    selectedWork = cachedWork
                }
                isLoadingEpisodes = false

                if (selectedWork?.id == cachedWork.id) {
                    displayedWork = enrichTmdbAndMerge(cachedWork)
                    if (selectedWork?.id == cachedWork.id || selectedWork?.id == displayedWork.id) {
                        selectedWork = displayedWork
                    }
                }

                // Mise à jour automatique en arrière-plan depuis Supabase (cooldown 60s par animé)
                val nowCheckMs = System.currentTimeMillis()
                val lastCheckForWork = lastWorkBgCheckMs[displayedWork.id] ?: 0L
                if (nowCheckMs - lastCheckForWork < 60_000L) {
                    return@launch
                }
                lastWorkBgCheckMs[displayedWork.id] = nowCheckMs

                val freshSupabase = runCatching {
                    repository.fetchWorkEpisodesFromSupabaseAndSync(
                        work = displayedWork,
                        context = context,
                        hydrateLecteurs = false,
                        persistCaches = false
                    )
                }.getOrNull()

                if (freshSupabase != null &&
                    freshSupabase.episodes.isNotEmpty() &&
                    FirebaseCatalogCacheRepository.hasEpisodeCatalogChanged(displayedWork.episodes, freshSupabase.episodes) &&
                    (selectedWork?.id == displayedWork.id || selectedWork?.id == freshSupabase.id)
                ) {
                    isLoadingEpisodes = true
                    val prevByKey = displayedWork.episodes.associateBy { it.key }
                    val mergedPreservingLecteurs = freshSupabase.copy(
                        episodes = freshSupabase.episodes.map { ep ->
                            val prevEp = prevByKey[ep.key]
                            val mergedLangs = if (prevEp != null) {
                                (prevEp.availableLanguages + ep.availableLanguages)
                                    .distinct()
                                    .sortedBy { it.priority }
                            } else {
                                ep.availableLanguages
                            }
                            if (prevEp != null && prevEp.lecteursLoaded) {
                                ep.copy(
                                    lecteurs = prevEp.lecteurs,
                                    lecteursLoaded = true,
                                    availableLanguages = mergedLangs
                                )
                            } else {
                                ep.copy(availableLanguages = mergedLangs)
                            }
                        }
                    )
                    val firstSeason = mergedPreservingLecteurs.seasons.firstOrNull() ?: 1
                    val hydratedUpdated = runCatching {
                        repository.hydrateSeasonLecteurs(mergedPreservingLecteurs, firstSeason, maxEpisodes = 50)
                    }.getOrDefault(mergedPreservingLecteurs)

                    repository.saveSyncedEpisodesToCaches(context, hydratedUpdated)

                    catalog = catalog.map { item ->
                        if (item.id == hydratedUpdated.id) {
                            hydratedUpdated.copy(
                                episodes = emptyList(),
                                episodesCached = hydratedUpdated.episodesCached,
                                cachedEpisodesCount = hydratedUpdated.cachedEpisodesCount
                            )
                        } else {
                            item
                        }
                    }
                    if (selectedWork?.id == displayedWork.id || selectedWork?.id == hydratedUpdated.id) {
                        selectedWork = hydratedUpdated
                    }
                    isLoadingEpisodes = false
                }
                return@launch
            }

            // Aucun cache Room/Firebase encore disponible : chargement complet depuis Supabase + sauvegarde Room/Firebase
            val fetched = runCatching {
                repository.fetchWorkEpisodesFromSupabaseAndSync(work, context, hydrateLecteurs = true)
            }.getOrDefault(work)

            catalog = catalog.map { item ->
                if (item.id == fetched.id) {
                    fetched.copy(
                        episodes = emptyList(),
                        episodesCached = fetched.episodesCached,
                        cachedEpisodesCount = fetched.cachedEpisodesCount
                    )
                } else {
                    item
                }
            }
            if (selectedWork?.id == fetched.id) {
                selectedWork = fetched
                isLoadingEpisodes = false
                val mergedSurvivor = enrichTmdbAndMerge(fetched)
                if (selectedWork?.id == fetched.id || selectedWork?.id == mergedSurvivor.id) {
                    selectedWork = mergedSurvivor
                }
            } else {
                isLoadingEpisodes = false
            }
        }
    }

    val lastResumeConfigCheckRef = remember { java.util.concurrent.atomic.AtomicLong(0L) }

    LaunchedEffect(Unit) {
        ensureReportNotificationChannel(context)
        loadCatalog()
        lastResumeConfigCheckRef.set(System.currentTimeMillis())
        launch {
            monetizationConfig = MonetizationRepository.fetchConfig(context)
        }
        launch {
            aboutContactConfig = AboutContactRepository.fetchConfig(context)
        }
        launch {
            publishedRatingConfig = AnalyticsRepository.fetchPublishedRating(context)
        }
        launch {
            com.cineflow.app.data.repository.RemoteControlRepository.fetchBroadcastConfig(context)
            AnalyticsRepository.recordDailyHeartbeat(context)
            AnalyticsRepository.syncCompletedDownloadsBackfill(context)
            kotlinx.coroutines.delay(2800L)
            if (com.cineflow.app.data.repository.RemoteControlRepository.remoteConfig.value.ratingPromptEnabled &&
                AnalyticsRepository.shouldShowRatingPrompt(context)
            ) {
                showRatingDialog = true
            }
        }
        launch {
            com.cineflow.app.data.repository.AdminDataCache.preloadIfAdminSignedIn(context)
        }
        launch {
            val cfg = AppUpdateRepository.fetchUpdateConfig(context)
            appUpdateConfig = cfg
            if (cfg.isObsolete(BuildConfig.VERSION_CODE) || cfg.isUpdateAvailable(BuildConfig.VERSION_CODE)) {
                showAppUpdateDialog = true
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val lifecycleOwner = remember(context) { context.findActivityLifecycleOwner() }
    DisposableEffect(lifecycleOwner) {
        if (lifecycleOwner == null) {
            onDispose { }
        } else {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    val nowResumeMs = System.currentTimeMillis()
                    if (nowResumeMs - lastResumeConfigCheckRef.get() >= 1_800_000L) {
                        lastResumeConfigCheckRef.set(nowResumeMs)
                        scope.launch {
                            runCatching {
                                monetizationConfig = MonetizationRepository.fetchConfig(context)
                            }
                            runCatching {
                                val cfg = AppUpdateRepository.fetchUpdateConfig(context)
                                appUpdateConfig = cfg
                                if (cfg.isObsolete(BuildConfig.VERSION_CODE) || cfg.isUpdateAvailable(BuildConfig.VERSION_CODE)) {
                                    showAppUpdateDialog = true
                                }
                            }
                        }
                    }
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
            }
        }
    }

    LaunchedEffect(visitorIdentity.visitorId) {
        CommunityRepository.observeVisitorNotifications(context, visitorIdentity.visitorId)
            .collect { list ->
                visitorNotifications = list
                val unread = list.filter { !it.read }
                if (unread.isNotEmpty()) {
                    val newlySeen = VisitorIdentityManager.markNotificationsNotified(
                        context,
                        unread.map { it.id }
                    )
                    unread.filter { it.id in newlySeen }.forEach { notif ->
                        showLocalReportResolvedNotification(context, notif)
                    }
                    if (newlySeen.isNotEmpty()) {
                        Toast.makeText(
                            context,
                            "Vous avez ${newlySeen.size} nouvelle(s) notification(s) !",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
    }

    LaunchedEffect(searchQuery) {
        val q = searchQuery.trim()
        if (q.equals("@admin", ignoreCase = true) && System.currentTimeMillis() <= adminArmedUntilMs) {
            adminArmedUntilMs = 0L
            searchQuery = ""
            searchResults = null
            isSearchingRemote = false
            triggerHaptic()
            showAdminAccessDialog = true
            return@LaunchedEffect
        }
        if (q.isBlank()) {
            searchResults = null
            isSearchingRemote = false
            return@LaunchedEffect
        }

        // Afficher immédiatement l'état "Recherche en cours…" sans flasher "0 résultat(s)"
        isSearchingRemote = true
        searchResults = null

        // Anti-rebond + exécution hors thread UI pour garder une frappe instantanée et fluide
        delay(160)
        val (memoryPool, combinedLocal) = withContext(Dispatchers.Default) {
            val pool = if (catalog.isNotEmpty()) {
                catalog
            } else {
                repository.loadAllFromRoomAtoZ(context, "tout")
            }
            val localAliasMatches = repository.searchLocalWithAliases(context, pool, q)
            val roomDirectMatches = if (localAliasMatches.isEmpty()) {
                repository.searchRoom(context, q, "tout")
            } else {
                emptyList()
            }
            pool to (localAliasMatches + roomDirectMatches).distinctBy { it.id }
        }
        searchResults = combinedLocal

        if (combinedLocal.isNotEmpty()) {
            isSearchingRemote = false
            return@LaunchedEffect
        }

        // 2. Économie de bande passante : ne pas appeler Supabase si le catalogue A–Z complet est déjà synchronisé
        val alreadySynced = prefs.getBoolean("catalog_synced_v1", false) && catalog.isNotEmpty()
        if (!alreadySynced && SupabaseManager.isConfigured) {
            delay(300)
            val remoteWorks = runCatching {
                repository.searchCatalogRemote(q)
            }.getOrDefault(emptyList())
            if (remoteWorks.isNotEmpty()) {
                repository.syncBatchToRoom(context, remoteWorks)
                searchResults = remoteWorks
                isSearchingRemote = false
                return@LaunchedEffect
            }
        }

        // 3. Repli léger TMDB + AniList à la demande uniquement si la recherche locale n'a rien trouvé
        if (q.length >= 3) {
            delay(450)
            val aliasWorks = runCatching {
                repository.searchWithExternalAliasFallback(context, q, memoryPool)
            }.getOrDefault(emptyList())
            if (aliasWorks.isNotEmpty()) {
                searchResults = aliasWorks
            }
        }
        isSearchingRemote = false
    }

    val hydratedSearchIds = remember { mutableSetOf<String>() }
    LaunchedEffect(searchResults) {
        val list = searchResults ?: return@LaunchedEffect
        val missing = list
            .asSequence()
            .filter { it.posterUrl.isBlank() && it.id !in hydratedSearchIds }
            .take(12)
            .toList()
        if (missing.isEmpty()) return@LaunchedEffect
        kotlinx.coroutines.delay(400L)
        missing.forEach { hydratedSearchIds.add(it.id) }
        val updates = runCatching {
            repository.hydrateWorksPostersFromCache(context, missing, maxItems = 12)
        }.getOrDefault(emptyMap())
        if (updates.isNotEmpty()) {
            searchResults = searchResults?.map { updates[it.id] ?: it }
            catalog = catalog.map { updates[it.id] ?: it }
        }
    }

    BackHandler(enabled = showAdminScreen || isExtracting || selectedEpisode != null || inlinePlaybackState != null || selectedWork != null || searchQuery.isNotBlank()) {
        when {
            showAdminScreen -> showAdminScreen = false
            isExtracting -> {
                extractionJob?.cancel()
                isExtracting = false
                pendingWebContext = null
            }
            selectedEpisode != null -> selectedEpisode = null
            inlinePlaybackState != null -> closeInlinePlayer()
            selectedWork != null -> {
                detailOpenJob?.cancel()
                closeInlinePlayer()
                isLoadingEpisodes = false
                isLoadingSeasonQualities = false
                selectedWork = null
            }
            searchQuery.isNotBlank() -> searchQuery = ""
        }
    }

    val view = LocalView.current
    val isDarkBg = activeTheme.bg.luminance() <= 0.42f
    val isDarkSurface = activeTheme.surface.luminance() <= 0.42f
    SideEffect {
        val window = (view.context as? Activity)?.window
        if (window != null) {
            @Suppress("DEPRECATION")
            window.statusBarColor = activeTheme.surface.toArgb()
            @Suppress("DEPRECATION")
            window.navigationBarColor = activeTheme.bg.toArgb()
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !isDarkSurface
                isAppearanceLightNavigationBars = !isDarkBg
            }
        }
    }

    val colorScheme = if (isDarkBg) {
        darkColorScheme(
            primary = activeTheme.accent,
            background = activeTheme.bg,
            surface = activeTheme.surface,
            onPrimary = activeTheme.textOnAccent,
            onBackground = activeTheme.textOnBg,
            onSurface = activeTheme.textOnSurface
        )
    } else {
        lightColorScheme(
            primary = activeTheme.accent,
            background = activeTheme.bg,
            surface = activeTheme.surface,
            onPrimary = activeTheme.textOnAccent,
            onBackground = activeTheme.textOnBg,
            onSurface = activeTheme.textOnSurface
        )
    }

    CompositionLocalProvider(LocalAnimstreamTheme provides activeTheme) {
        val theme = LocalAnimstreamTheme.current
        MaterialTheme(colorScheme = colorScheme) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(theme.bg)
            ) {
            val activeWork = selectedWork
            val activeEpisode = selectedEpisode

            when {
                showAdminScreen -> {
                    AdminScreen(
                        onBack = {
                            showAdminScreen = false
                            if (activeTab == "social") {
                                loadSocial(silent = true)
                            }
                            scope.launch {
                                monetizationConfig = MonetizationRepository.fetchConfig(context)
                                aboutContactConfig = AboutContactRepository.fetchConfig(context)
                                val cfg = AppUpdateRepository.fetchUpdateConfig(context)
                                appUpdateConfig = cfg
                                showAppUpdateDialog =
                                    cfg.isObsolete(BuildConfig.VERSION_CODE) ||
                                        cfg.isUpdateAvailable(BuildConfig.VERSION_CODE)
                            }
                        }
                    )
                }

                activeWork != null && activeEpisode != null -> {
                    val seasonEpisodes = activeWork.episodes.filter { it.saison == activeEpisode.saison }
                    ServerSelectionScreen(
                        episode = activeEpisode,
                        seasonEpisodes = seasonEpisodes,
                        workId = activeWork.id,
                        downloadedKeys = downloadedKeys,
                        downloadedLanguageMap = downloadedLanguageMap,
                        isLoadingLecteurs = isLoadingLecteurs,
                        onRefreshLecteurs = { refreshEpisodeLecteurs(activeWork.id, activeEpisode, forceRefresh = true) },
                        onBack = { selectedEpisode = null },
                        onPlayStream = { lecteur ->
                            launchEpisodePlayback(activeWork, activeEpisode, lecteur)
                        },
                        onDownloadEpisode = { lecteur, lang, quality ->
                            downloadQueueManager.enqueueEpisode(activeWork, activeEpisode, lecteur, quality, lang)
                            downloadBurstState.trigger(isSuperSpeed = DownloadPreferences.isSuperSpeed(context))
                            val msg = if (!DownloadPreferences.isDownloadAllowed(context)) {
                                "Ajouté à la file — en attente du Wi-Fi (${lang.label} · ${quality.label})"
                            } else {
                                "Téléchargement ajouté (${lang.label} · ${quality.label})"
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        },
                        onBatchDownloadSeason = { episodes, lang, quality ->
                            downloadQueueManager.enqueueSeasonBatch(activeWork, episodes, lang, quality)
                            val isTurbo = DownloadPreferences.isSuperSpeed(context)
                            downloadBurstState.trigger(
                                if (isTurbo) DownloadBurstStyle.SUPER_SPEED else DownloadBurstStyle.BATCH_SEASON
                            )
                            val msg = if (!DownloadPreferences.isDownloadAllowed(context)) {
                                "${episodes.size} épisode(s) en file — en attente du Wi-Fi (${lang.label} · ${quality.label})"
                            } else {
                                "${episodes.size} épisode(s) ajouté(s) (${lang.label} · ${quality.label})"
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    )
                }

                activeWork != null -> {
                    val effectiveInlineState = inlinePlaybackState?.let { st ->
                        val refreshedEp = activeWork.episodes.firstOrNull { it.key == st.episode.key }
                        if (refreshedEp != null) st.copy(episode = refreshedEp) else st
                    }
                    SeriesDetailScreen(
                        work = activeWork,
                        downloadedEpisodeKeys = downloadedKeys,
                        downloadedLanguageMap = downloadedLanguageMap,
                        playbackProgressMap = playbackProgressMap,
                        lastWatchedEpisodeKey = watchHistoryMap[activeWork.id]?.episodeKey,
                        isFavorite = activeWork.id in favoriteWorkIds,
                        isLoadingEpisodes = isLoadingEpisodes,
                        isLoadingSeasonQualities = isLoadingSeasonQualities,
                        inlinePlaybackState = effectiveInlineState,
                        commentsEnabled = liveRemoteConfig.commentsEnabled,
                        onBack = {
                            detailOpenJob?.cancel()
                            closeInlinePlayer()
                            isLoadingEpisodes = false
                            isLoadingSeasonQualities = false
                            selectedWork = null
                        },
                        onToggleFavorite = { toggleFavorite(activeWork) },
                        onSelectEpisode = { episode ->
                            closeInlinePlayer()
                            selectedEpisode = episode
                            if (!episode.lecteursLoaded) {
                                refreshEpisodeLecteurs(activeWork.id, episode)
                            }
                        },
                        onQuickPlayInline = { episode ->
                            scope.launch {
                                AnalyticsRepository.trackEpisodeWatched(
                                    context,
                                    activeWork.id,
                                    activeWork.titreSerie,
                                    episode.key,
                                    activeWork.posterUrl
                                )
                            }
                            startInlinePlayback(activeWork, episode)
                        },
                        onCloseInlinePlayer = {
                            closeInlinePlayer()
                        },
                        onExpandInlineFullscreen = { useWebMode ->
                            expandInlineToFullscreen(useWebMode)
                        },
                        onSelectInlineLecteur = { lecteur ->
                            val targetEp = effectiveInlineState?.episode ?: return@SeriesDetailScreen
                            startInlinePlayback(activeWork, targetEp, lecteur)
                        },
                        onTryNextInlineLecteur = {
                            tryNextInlineLecteur()
                        },
                        onSeasonSelected = { season ->
                            val targetWork = activeWork
                            val needsHydration = targetWork.episodes.any { it.saison == season && !it.lecteursLoaded }
                            scope.launch {
                                if (needsHydration) {
                                    isLoadingSeasonQualities = true
                                }
                                try {
                                    val updated = repository.hydrateSeasonLecteurs(targetWork, season, maxEpisodes = 50)
                                    val current = selectedWork
                                    if (current != null && current.id == targetWork.id) {
                                        val updatedByKey = updated.episodes.associateBy { it.key }
                                        val mergedEpisodes = current.episodes.map { ep ->
                                            updatedByKey[ep.key] ?: ep
                                        }
                                        val mergedWork = current.copy(episodes = mergedEpisodes)
                                        updateWorkInCatalog(mergedWork)
                                        if (updated.episodes != targetWork.episodes) {
                                            repository.persistHydratedWorkLocally(context, mergedWork)
                                        }
                                    }
                                } finally {
                                    isLoadingSeasonQualities = false
                                }
                            }
                        },
                        onHydrateVisibleEpisodes = { season, unloadedKeys ->
                            if (unloadedKeys.isEmpty()) return@SeriesDetailScreen
                            val targetWork = activeWork
                            scope.launch {
                                val updated = runCatching {
                                    repository.hydrateSeasonLecteurs(
                                        work = targetWork,
                                        season = season,
                                        maxEpisodes = unloadedKeys.size.coerceAtLeast(50),
                                        targetEpisodeKeys = unloadedKeys
                                    )
                                }.getOrNull() ?: return@launch
                                val current = selectedWork
                                if (current != null && current.id == targetWork.id && updated.episodes != targetWork.episodes) {
                                    val updatedByKey = updated.episodes.associateBy { it.key }
                                    val mergedEpisodes = current.episodes.map { ep ->
                                        val fresh = updatedByKey[ep.key]
                                        if (fresh != null && fresh.lecteursLoaded) fresh else ep
                                    }
                                    val mergedWork = current.copy(episodes = mergedEpisodes)
                                    updateWorkInCatalog(mergedWork)
                                    repository.persistHydratedWorkLocally(context, mergedWork)
                                }
                            }
                        },
                        onDownloadSeasonBatch = { _, episodes, lang, quality ->
                            downloadQueueManager.enqueueSeasonBatch(activeWork, episodes, lang, quality)
                            val isTurbo = DownloadPreferences.isSuperSpeed(context)
                            downloadBurstState.trigger(
                                if (isTurbo) DownloadBurstStyle.SUPER_SPEED else DownloadBurstStyle.BATCH_SEASON
                            )
                            val msg = if (!DownloadPreferences.isDownloadAllowed(context)) {
                                "${episodes.size} épisode(s) en file — en attente du Wi-Fi (${lang.label} · ${quality.label})"
                            } else {
                                "${episodes.size} épisode(s) ajouté(s) (${lang.label} · ${quality.label})"
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    )
                }

                else -> {
                    val activeDlCount = downloads.count {
                        it.status == DownloadStatus.DOWNLOADING.name ||
                            it.status == DownloadStatus.DETECTING.name ||
                            it.status == DownloadStatus.QUEUED.name
                    }
                    val unreadSocialCount = remember(socialPosts, lastSeenSocialAt, activeTab) {
                        if (activeTab == "social") 0
                        else socialPosts.count { it.createdAt > lastSeenSocialAt }
                    }
                    Scaffold(
                        containerColor = theme.bg,
                        contentWindowInsets = WindowInsets(0, 0, 0, 0),
                        bottomBar = {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        Brush.verticalGradient(
                                            colors = listOf(
                                                Color.Transparent,
                                                theme.bg.copy(alpha = 0.85f),
                                                theme.bg
                                            )
                                        )
                                    )
                                    .navigationBarsPadding()
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Surface(
                                    color = theme.surface.copy(alpha = 0.96f),
                                    shape = CircleShape,
                                    border = BorderStroke(1.dp, theme.textOnSurface.copy(alpha = 0.14f)),
                                    shadowElevation = 14.dp,
                                    modifier = Modifier.wrapContentWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        FloatingDockItem(
                                            label = "Anime",
                                            selected = activeTab == "catalog",
                                            badgeCount = 0,
                                            onClick = {
                                                triggerHaptic()
                                                activeTab = "catalog"
                                            }
                                        )
                                        if (liveRemoteConfig.socialEnabled) {
                                            FloatingDockItem(
                                                label = "Social",
                                                selected = activeTab == "social",
                                                badgeCount = unreadSocialCount,
                                                onClick = {
                                                    triggerHaptic()
                                                    activeTab = "social"
                                                    val newestTs = maxOf(
                                                        System.currentTimeMillis(),
                                                        socialPosts.maxOfOrNull { it.createdAt } ?: 0L
                                                    )
                                                    VisitorIdentityManager.markSocialSeen(context, newestTs)
                                                    lastSeenSocialAt = newestTs
                                                    loadSocial(silent = socialPosts.isNotEmpty())
                                                }
                                            )
                                        }
                                        FloatingDockItem(
                                            label = "Offline",
                                            selected = activeTab == "downloads",
                                            badgeCount = activeDlCount,
                                            onClick = {
                                                triggerHaptic()
                                                activeTab = "downloads"
                                            }
                                        )
                                    }
                                }

                                Text(
                                    text = "v${BuildConfig.VERSION_NAME}",
                                    color = theme.textOnBg.copy(alpha = 0.65f),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier
                                        .pointerInput(Unit) {
                                            awaitEachGesture {
                                                awaitFirstDown(requireUnconsumed = false)
                                                val startMs = System.currentTimeMillis()
                                                val upEvent = waitForUpOrCancellation()
                                                if (upEvent != null) {
                                                    val heldMs = System.currentTimeMillis() - startMs
                                                    if (heldMs in 1200L..3500L) {
                                                        adminArmedUntilMs = System.currentTimeMillis() + 30_000L
                                                        triggerHaptic()
                                                    }
                                                }
                                            }
                                        }
                                        .padding(horizontal = 28.dp, vertical = 4.dp)
                                )
                            }
                        }
                    ) { innerPadding ->
                        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                            when (activeTab) {
                                "downloads" -> {
                                    DownloadsScreen(
                                        downloads = downloads,
                                        playbackProgressMap = playbackProgressMap,
                                        onPlayOffline = { item -> launchOfflineItem(item) },
                                        onPause = { downloadQueueManager.pauseDownload(it) },
                                        onResume = { downloadQueueManager.resumeDownload(it) },
                                        onDelete = { downloadQueueManager.deleteDownload(it) },
                                        onResumeAll = { onlyIds -> downloadQueueManager.resumeAllFailedOrPaused(onlyIds) },
                                        onWifiOnlyChanged = { enabled ->
                                            downloadQueueManager.onWifiOnlyModeChanged(enabled)
                                        },
                                        transferEnabled = liveRemoteConfig.transferEnabled,
                                        superSpeedAllowed = liveRemoteConfig.superSpeedEnabled,
                                        onSuperSpeedChanged = { enabled ->
                                            if (enabled) {
                                                downloadBurstState.trigger(DownloadBurstStyle.SUPER_SPEED)
                                            }
                                            val msg = if (enabled) {
                                                "Mode Super Vitesse activé (débit max 100%)"
                                            } else {
                                                "Mode normal activé (vitesse réduite 1,8×)"
                                            }
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        }
                                    )
                                }

                                "social" -> {
                                    SocialScreen(
                                        allWorks = catalog,
                                        posts = socialPosts,
                                        requests = animeRequests,
                                        isLoading = isLoadingSocial,
                                        error = socialError,
                                        visitorIdentity = visitorIdentity,
                                        monetizationConfig = monetizationConfig,
                                        onIdentityChanged = { updatedIdentity ->
                                            visitorIdentity = updatedIdentity
                                        },
                                        onRefresh = { loadSocial(silent = false) },
                                        onPostsMutated = { socialPosts = it },
                                        onRequestsMutated = { animeRequests = it },
                                        onOpenWork = { work -> openWorkDetail(work) },
                                        onDownloadSeason = { work, episodes, lang, quality ->
                                            downloadQueueManager.enqueueSeasonBatch(work, episodes, lang, quality)
                                            val isTurbo = DownloadPreferences.isSuperSpeed(context)
                                            downloadBurstState.trigger(
                                                if (isTurbo) DownloadBurstStyle.SUPER_SPEED else DownloadBurstStyle.BATCH_SEASON
                                            )
                                            val msg = if (!DownloadPreferences.isDownloadAllowed(context)) {
                                                "${episodes.size} épisode(s) en file — en attente du Wi-Fi (${lang.label} · ${quality.label})"
                                            } else {
                                                "${episodes.size} épisode(s) ajouté(s) (${lang.label} · ${quality.label})"
                                            }
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        }
                                    )
                                }

                                else -> {
                                    CatalogHomeContent(
                                        allWorks = catalog,
                                        searchResults = searchResults,
                                        spotlight = spotlight,
                                        watchHistory = watchHistoryList,
                                        favorites = favoriteWorksList,
                                        favoriteWorkIds = favoriteWorkIds,
                                        playbackProgressMap = playbackProgressMap,
                                        isLoadingSpotlight = isLoadingSpotlight,
                                        sectionTab = sectionTab,
                                        onSectionSelect = { sectionTab = it },
                                        selectedLetter = selectedLetter,
                                        onLetterSelect = { selectedLetter = it },
                                        selectedSort = selectedSort,
                                        onSortSelect = { selectedSort = it },
                                        selectedPeriod = selectedPeriod,
                                        onPeriodSelect = { selectedPeriod = it },
                                        selectedLangFilter = selectedLangFilter,
                                        onLangFilterSelect = { selectedLangFilter = it },
                                        selectedGenre = selectedGenre,
                                        onGenreSelect = { selectedGenre = it },
                                        isListView = isListView,
                                        onToggleListView = { isListView = !isListView },
                                        isLoading = isLoading,
                                        syncStatusMessage = syncStatusMessage,
                                        isSearchingRemote = isSearchingRemote,
                                        error = catalogError,
                                        searchQuery = searchQuery,
                                        onSearchChange = { searchQuery = it },
                                        onRetry = { loadCatalog(forceResync = true) },
                                        onWorkClick = { openWorkDetail(it) },
                                        onToggleFavorite = { toggleFavorite(it) },
                                        unreadNotificationsCount = visitorNotifications.count { !it.read },
                                        onOpenNotifications = { showNotificationsDialog = true },
                                        onOpenThemeCustomizer = { showThemeCustomizer = true },
                                        onOpenAbout = { showAboutDialog = true },
                                        showDonateButton = monetizationConfig.hasDonateInfo,
                                        onOpenDonate = { showSupportDialog = true }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (isExtracting) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xAA000000)),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        color = theme.surface,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .padding(24.dp)
                            .border(1.dp, theme.textOnSurface.copy(alpha = 0.16f), RoundedCornerShape(18.dp))
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator(color = theme.accent)
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = "Préparation de la lecture…",
                                color = theme.textOnSurface,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                pendingWebContext?.let { (w, ep, lec) ->
                                    val directIframe = extractor.normalizeUrl(lec.urlIframe)
                                    if (directIframe.isNotBlank()) {
                                        Button(
                                            onClick = {
                                                extractionJob?.cancel()
                                                isExtracting = false
                                                pendingWebContext = null
                                                openPlayerIntent(
                                                    work = w,
                                                    episode = ep,
                                                    streamUrl = "",
                                                    iframeUrl = directIframe,
                                                    referer = directIframe,
                                                    userAgent = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36",
                                                    origin = "",
                                                    cookie = "",
                                                    useWebPlayer = true,
                                                    activeServerId = lec.id
                                                )
                                            },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = theme.accent,
                                                contentColor = theme.textOnAccent
                                            )
                                        ) {
                                            Text("Lecteur Web", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                                OutlinedButton(
                                    onClick = {
                                        extractionJob?.cancel()
                                        isExtracting = false
                                        pendingWebContext = null
                                    }
                                ) {
                                    Text("Annuler", color = theme.textOnSurface, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }

            if (showAdminAccessDialog) {
                AdminAccessDialog(
                    onDismiss = { showAdminAccessDialog = false },
                    onUnlockSuccess = {
                        showAdminAccessDialog = false
                        showAdminScreen = true
                    }
                )
            }

            if (showNotificationsDialog) {
                NotificationsDialog(
                    notifications = visitorNotifications,
                    visitorLabel = visitorIdentity.visitorLabel,
                    onDismiss = { showNotificationsDialog = false },
                    onMarkRead = { notif ->
                        scope.launch {
                            runCatching {
                                CommunityRepository.markNotificationRead(
                                    context,
                                    visitorIdentity.visitorId,
                                    notif.id
                                )
                            }
                        }
                    },
                    onMarkAllRead = {
                        scope.launch {
                            visitorNotifications.filter { !it.read }.forEach { notif ->
                                runCatching {
                                    CommunityRepository.markNotificationRead(
                                        context,
                                        visitorIdentity.visitorId,
                                        notif.id
                                    )
                                }
                            }
                        }
                    },
                    onDelete = { notif ->
                        scope.launch {
                            runCatching {
                                CommunityRepository.deleteNotification(
                                    context,
                                    visitorIdentity.visitorId,
                                    notif.id
                                )
                            }
                        }
                    }
                )
            }

            if (showSupportDialog) {
                SupportCreatorDialog(
                    config = monetizationConfig,
                    onDismiss = { showSupportDialog = false }
                )
            }

            if (!showAdminScreen &&
                showAppUpdateDialog &&
                (appUpdateConfig.isObsolete(BuildConfig.VERSION_CODE) || appUpdateConfig.isUpdateAvailable(BuildConfig.VERSION_CODE))
            ) {
                AppUpdateDialog(
                    config = appUpdateConfig,
                    currentVersionCode = BuildConfig.VERSION_CODE,
                    currentVersionName = BuildConfig.VERSION_NAME,
                    onDismiss = { showAppUpdateDialog = false }
                )
            }

            if (showAboutDialog) {
                AboutContactDialog(
                    config = aboutContactConfig,
                    publishedRating = publishedRatingConfig,
                    showDonateButton = monetizationConfig.hasDonateInfo,
                    onOpenDonate = {
                        showAboutDialog = false
                        showSupportDialog = true
                    },
                    onOpenThemeCustomizer = {
                        showAboutDialog = false
                        showThemeCustomizer = true
                    },
                    onDismiss = { showAboutDialog = false }
                )
            }

            if (showRatingDialog && !showIntro && !showAppUpdateDialog && !showAdminScreen) {
                AppRatingDialog(
                    onSubmit = { stars, comment ->
                        AnalyticsRepository.submitAppRating(context, stars, comment)
                    },
                    onLater = {
                        AnalyticsRepository.snoozeRatingPrompt(context)
                        showRatingDialog = false
                    }
                )
            }

            val liveBroadcastConfig by com.cineflow.app.data.repository.RemoteControlRepository.broadcastConfig.collectAsState()
            var dismissedBroadcastTick by remember { mutableIntStateOf(0) }
            val shouldDisplayBroadcast = remember(liveBroadcastConfig, dismissedBroadcastTick) {
                com.cineflow.app.data.repository.RemoteControlRepository.shouldShowBroadcast(context, liveBroadcastConfig)
            }
            val isCurrentVisitorBlocked = liveRemoteConfig.isVisitorBlocked(visitorIdentity.visitorId)

            if (isCurrentVisitorBlocked && !showAdminScreen && !showIntro) {
                AlertDialog(
                    onDismissRequest = { },
                    title = { Text("Accès suspendu", fontWeight = FontWeight.Bold) },
                    text = {
                        Text(
                            "Votre accès à Animstream a été restreint par l’administrateur.\nIdentifiant : ${visitorIdentity.visitorId.takeLast(8)}"
                        )
                    },
                    confirmButton = { }
                )
            } else if (liveRemoteConfig.maintenanceEnabled && !showAdminScreen && !showIntro) {
                AlertDialog(
                    onDismissRequest = { },
                    title = { Text("Maintenance en cours", fontWeight = FontWeight.Bold) },
                    text = { Text(liveRemoteConfig.maintenanceMessage) },
                    confirmButton = { }
                )
            } else if (showNicknameOnboarding && !showIntro && !showAdminScreen) {
                var nicknameDraft by remember {
                    mutableStateOf(
                        if (visitorIdentity.visitorLabel.startsWith("Visiteur #")) ""
                        else visitorIdentity.visitorLabel
                    )
                }
                var nicknameError by remember { mutableStateOf<String?>(null) }
                AlertDialog(
                    onDismissRequest = {
                        VisitorIdentityManager.markNicknamePromptSeen(context)
                        showNicknameOnboarding = false
                    },
                    title = { Text("Choisis ton pseudo", fontWeight = FontWeight.Bold) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "Il apparaîtra dans tes commentaires et dans le classement.",
                                fontSize = 13.sp
                            )
                            OutlinedTextField(
                                value = nicknameDraft,
                                onValueChange = {
                                    nicknameDraft = it.take(30)
                                    nicknameError = null
                                },
                                label = { Text("Pseudo (3 à 30 caractères)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (nicknameError != null) {
                                Text(nicknameError!!, color = Color(0xFFF87171), fontSize = 12.sp)
                            }
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            VisitorIdentityManager.markNicknamePromptSeen(context)
                            showNicknameOnboarding = false
                        }) {
                            Text("Plus tard")
                        }
                    },
                    confirmButton = {
                        Button(onClick = {
                            runCatching {
                                VisitorIdentityManager.updateVisitorLabel(context, nicknameDraft)
                            }.onSuccess { updated ->
                                VisitorIdentityManager.markNicknamePromptSeen(context)
                                visitorIdentity = updated
                                showNicknameOnboarding = false
                                scope.launch {
                                    AnalyticsRepository.syncVisitorNickname(context)
                                }
                                Toast.makeText(context, "Pseudo enregistré : ${updated.visitorLabel}", Toast.LENGTH_SHORT).show()
                            }.onFailure { err ->
                                nicknameError = err.localizedMessage ?: "Au moins 3 caractères requis."
                            }
                        }) {
                            Text("Valider")
                        }
                    }
                )
            } else if (shouldDisplayBroadcast && !showIntro && !showAdminScreen) {
                AlertDialog(
                    onDismissRequest = {
                        com.cineflow.app.data.repository.RemoteControlRepository.dismissBroadcast(context, liveBroadcastConfig.broadcastId)
                        dismissedBroadcastTick++
                    },
                    title = { Text(liveBroadcastConfig.title.ifBlank { "Annonce Animstream" }, fontWeight = FontWeight.Bold) },
                    text = { Text(liveBroadcastConfig.message) },
                    confirmButton = {
                        TextButton(onClick = {
                            com.cineflow.app.data.repository.RemoteControlRepository.dismissBroadcast(context, liveBroadcastConfig.broadcastId)
                            dismissedBroadcastTick++
                        }) {
                            Text("Compris")
                        }
                    }
                )
            }

            if (showThemeCustomizer) {
                ThemeCustomizerDialog(
                    currentPalette = activeTheme,
                    onPaletteChanged = { activeTheme = it },
                    onDismiss = { showThemeCustomizer = false }
                )
            }

            DownloadReactionBurstOverlay(state = downloadBurstState)

            AnimatedVisibility(
                visible = showIntro,
                exit = fadeOut(animationSpec = tween(durationMillis = 180))
            ) {
                AnimstreamIntroOverlay(onFinished = { showIntro = false })
            }
        }
    }
    }
}

@Composable
private fun AnimstreamBrandIcon(size: Dp, modifier: Modifier = Modifier) {
    val corner = (size * 0.24f)
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(0xFF0E1017), Color(0xFF07080C))
                )
            )
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(corner)),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val s = this.size.minDimension / 108f
            val aLeft = Path().apply {
                moveTo(54f * s, 24f * s)
                lineTo(30f * s, 80f * s)
                lineTo(39.5f * s, 80f * s)
                lineTo(45f * s, 66.5f * s)
                lineTo(53f * s, 66.5f * s)
                lineTo(53f * s, 58.5f * s)
                lineTo(48.2f * s, 58.5f * s)
                lineTo(54f * s, 43.2f * s)
                lineTo(61.8f * s, 56.5f * s)
                lineTo(70.2f * s, 56.5f * s)
                close()
            }
            drawPath(
                path = aLeft,
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFFFB7185), Color(0xFFE11D48), Color(0xFFBE123C)),
                    start = Offset(30f * s, 24f * s),
                    end = Offset(76f * s, 80f * s)
                )
            )
            val aRight = Path().apply {
                moveTo(55f * s, 58.5f * s)
                lineTo(78f * s, 58.5f * s)
                lineTo(55f * s, 73.5f * s)
                lineTo(55f * s, 66.8f * s)
                lineTo(65.5f * s, 60.8f * s)
                lineTo(55f * s, 60.8f * s)
                close()
                moveTo(66.5f * s, 67.5f * s)
                lineTo(72.5f * s, 80f * s)
                lineTo(63f * s, 80f * s)
                lineTo(59.4f * s, 71.8f * s)
                close()
            }
            drawPath(
                path = aRight,
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFFFB7185), Color(0xFFE11D48)),
                    start = Offset(55f * s, 58f * s),
                    end = Offset(78f * s, 80f * s)
                )
            )
        }
    }
}

@Composable
private fun AnimstreamIntroOverlay(onFinished: () -> Unit) {
    val theme = LocalAnimstreamTheme.current
    val scale = remember { Animatable(0.92f) }
    val alpha = remember { Animatable(0f) }
    val progress = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        launch {
            scale.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing)
            )
        }
        launch {
            alpha.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 180)
            )
        }
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing)
        )
        onFinished()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(theme.pillHover, theme.surface),
                    radius = 900f
                )
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onFinished
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
                this.alpha = alpha.value
            }
        ) {
            AnimstreamBrandIcon(size = 84.dp)
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "Animstream",
                color = Color.White,
                fontSize = 28.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.5).sp
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Streaming & hors-ligne animés",
                color = theme.textOnSurface.copy(alpha = 0.8f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.height(24.dp))
            Box(
                modifier = Modifier
                    .width(148.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(theme.textOnSurface.copy(alpha = 0.16f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress.value)
                        .fillMaxHeight()
                        .background(
                            Brush.horizontalGradient(listOf(HeartRed, theme.gold, Color(0xFFFEF08A)))
                        )
                )
            }
        }

        Text(
            text = "Toucher pour passer",
            color = theme.textOnSurface.copy(alpha = 0.6f),
            fontSize = 11.sp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 28.dp)
        )
    }
}

@Composable
private fun CatalogHomeContent(
    allWorks: List<GroupedWork>,
    searchResults: List<GroupedWork>?,
    spotlight: DiscoverySpotlight,
    watchHistory: List<WatchHistoryEntity> = emptyList(),
    favorites: List<FavoriteWorkEntity> = emptyList(),
    favoriteWorkIds: Set<String> = emptySet(),
    playbackProgressMap: Map<String, PlaybackProgressEntity> = emptyMap(),
    isLoadingSpotlight: Boolean,
    sectionTab: String,
    onSectionSelect: (String) -> Unit,
    selectedLetter: String,
    onLetterSelect: (String) -> Unit,
    selectedSort: String = "az",
    onSortSelect: (String) -> Unit = {},
    selectedPeriod: String = "all",
    onPeriodSelect: (String) -> Unit = {},
    selectedLangFilter: String = "all",
    onLangFilterSelect: (String) -> Unit = {},
    selectedGenre: String = "Tous",
    onGenreSelect: (String) -> Unit = {},
    isListView: Boolean,
    onToggleListView: () -> Unit,
    isLoading: Boolean,
    syncStatusMessage: String?,
    isSearchingRemote: Boolean,
    error: String?,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onRetry: () -> Unit,
    onWorkClick: (GroupedWork) -> Unit,
    onToggleFavorite: (GroupedWork) -> Unit = {},
    unreadNotificationsCount: Int = 0,
    onOpenNotifications: () -> Unit = {},
    onOpenThemeCustomizer: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    showDonateButton: Boolean = false,
    onOpenDonate: () -> Unit = {}
) {
    val theme = LocalAnimstreamTheme.current
    val textMuted = theme.textOnBg.copy(alpha = 0.80f)
    val borderColor = theme.textOnSurface.copy(alpha = 0.16f)
    val isSearchActive = searchQuery.isNotBlank()
    val worksById = remember(allWorks) { allWorks.associateBy { it.id } }
    val availableGenres = remember(allWorks) {
        allWorks.asSequence()
            .flatMap { it.genres.asSequence() }
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(10)
            .map { it.key }
    }
    val filteredAtoZ by produceState(
        initialValue = allWorks,
        allWorks,
        selectedLetter,
        selectedSort,
        selectedPeriod,
        selectedLangFilter,
        selectedGenre
    ) {
        value = withContext(Dispatchers.Default) {
            var list = allWorks.distinctBy { it.id }
            if (selectedLetter == "#") {
                list = list.filter { w ->
                    val ch = w.titreSerie.trim().firstOrNull()?.uppercaseChar()
                    ch == null || ch !in 'A'..'Z'
                }
            } else if (selectedLetter != "Tous") {
                list = list.filter { w ->
                    w.titreSerie.trim().startsWith(selectedLetter, ignoreCase = true)
                }
            }
            list = when (selectedPeriod) {
                "2024+" -> list.filter { it.releaseYear >= 2024 }
                "2020_2023" -> list.filter { it.releaseYear in 2020..2023 }
                "classic" -> list.filter { it.releaseYear in 1900..2019 }
                else -> list
            }
            list = when (selectedLangFilter) {
                "vf" -> list.filter { w ->
                    w.titreSerie.contains("VF", ignoreCase = true) ||
                        w.episodes.any { ep -> ep.availableLanguages.contains(LangueCode.VF) }
                }
                "vostfr" -> list.filter { w ->
                    w.titreSerie.contains("VOSTFR", ignoreCase = true) ||
                        w.episodes.any { ep -> ep.availableLanguages.contains(LangueCode.VOSTFR) } ||
                        !w.titreSerie.contains(" VF", ignoreCase = true)
                }
                else -> list
            }
            if (selectedGenre != "Tous") {
                list = list.filter { w ->
                    w.genres.any { it.equals(selectedGenre, ignoreCase = true) }
                }
            }
            when (selectedSort) {
                "recent" -> list.sortedWith(compareByDescending<GroupedWork> { it.releaseYear }.thenBy { it.titreSerie.lowercase() })
                "seasons" -> list.sortedWith(compareByDescending<GroupedWork> { it.seasons.size }.thenBy { it.titreSerie.lowercase() })
                "rating" -> list.sortedWith(compareByDescending<GroupedWork> { it.rating }.thenBy { it.titreSerie.lowercase() })
                else -> list.sortedBy { it.titreSerie.lowercase() }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(theme.bg)
    ) {
        Surface(
            color = theme.surface,
            shadowElevation = 6.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            onSearchChange("")
                            onSectionSelect("discover")
                        }
                        .padding(end = 6.dp)
                ) {
                    AnimstreamBrandIcon(size = 34.dp)
                    Text(
                        text = "Animstream",
                        color = Color.White,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.4).sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                var headerMenuExpanded by remember { mutableStateOf(false) }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = onOpenNotifications,
                        modifier = Modifier.size(40.dp)
                    ) {
                        BadgedBox(
                            badge = {
                                if (unreadNotificationsCount > 0) {
                                    Badge(containerColor = Color(0xFFE11D48)) {
                                        Text("$unreadNotificationsCount", color = Color.White, fontSize = 9.sp)
                                    }
                                }
                            }
                        ) {
                            Icon(
                                imageVector = CineFlowIcons.Notifications,
                                contentDescription = "Notifications",
                                tint = Color.White.copy(alpha = 0.88f),
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }

                    Box {
                        Surface(
                            shape = CircleShape,
                            color = Color.White.copy(alpha = 0.08f),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .clickable { headerMenuExpanded = true }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = "Menu",
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = headerMenuExpanded,
                            onDismissRequest = { headerMenuExpanded = false },
                            containerColor = theme.surfaceMuted
                        ) {
                            DropdownMenuItem(
                                text = { Text("Actualiser", color = theme.textOnSurface, fontSize = 14.sp) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = null,
                                        tint = theme.gold,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    headerMenuExpanded = false
                                    onRetry()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Apparence & couleurs", color = theme.textOnSurface, fontSize = 14.sp) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = CineFlowIcons.Palette,
                                        contentDescription = null,
                                        tint = theme.gold,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    headerMenuExpanded = false
                                    onOpenThemeCustomizer()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("À propos & note", color = theme.textOnSurface, fontSize = 14.sp) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = CineFlowIcons.Info,
                                        contentDescription = null,
                                        tint = theme.gold,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    headerMenuExpanded = false
                                    onOpenAbout()
                                }
                            )
                            if (showDonateButton) {
                                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                                DropdownMenuItem(
                                    text = { Text("Soutenir Animstream", color = Color(0xFFFDA4AF), fontSize = 14.sp) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = CineFlowIcons.Favorite,
                                            contentDescription = null,
                                            tint = Color(0xFFE11D48),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    onClick = {
                                        headerMenuExpanded = false
                                        onOpenDonate()
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp)
        ) {
            Spacer(modifier = Modifier.height(10.dp))

            Box(modifier = Modifier.fillMaxWidth()) {
                Surface(
                    shape = CircleShape,
                    color = theme.searchBg,
                    border = BorderStroke(2.dp, theme.searchBorder),
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxWidth(0.68f)
                        .height(44.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "Rechercher",
                            tint = theme.textOnBg.copy(alpha = 0.72f),
                            modifier = Modifier.size(22.dp)
                        )
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = "Rechercher…",
                                    color = theme.textOnBg.copy(alpha = 0.72f),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = onSearchChange,
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = theme.textOnBg,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                cursorBrush = SolidColor(theme.gold),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        when {
                            isSearchingRemote -> {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = theme.gold
                                )
                            }
                            searchQuery.isNotBlank() -> {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Effacer",
                                    tint = theme.textOnBg,
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clip(CircleShape)
                                        .clickable { onSearchChange("") }
                                )
                            }
                        }
                    }
                }
            }

            if (!isSearchActive) {
                Spacer(modifier = Modifier.height(10.dp))
                val tabs = listOf(
                    "discover" to "Découvrir",
                    "popular" to "Populaire",
                    "newest" to "Nouveautés",
                    "favorites" to if (favorites.isNotEmpty()) "Favoris (${favorites.size})" else "Favoris",
                    "catalog" to "Catalogue A–Z"
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(tabs) { (key, label) ->
                        val selected = sectionTab == key
                        Surface(
                            onClick = { onSectionSelect(key) },
                            color = if (selected) theme.accent else theme.pillInactive,
                            shape = CircleShape,
                            border = if (selected) BorderStroke(1.dp, theme.textOnAccent.copy(alpha = 0.22f)) else null,
                            modifier = Modifier.heightIn(min = 40.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                            ) {
                                Text(
                                    text = label,
                                    color = if (selected) theme.textOnAccent else theme.textOnSurface.copy(alpha = 0.90f),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            if (isSearchActive || sectionTab == "catalog" || sectionTab == "favorites") {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val searchCount = (searchResults ?: emptyList()).distinctBy { it.id }.size
                    val countLabel = when {
                        isSearchActive && isSearchingRemote && searchCount == 0 -> "Recherche en cours…"
                        isSearchActive && isSearchingRemote -> "$searchCount résultat(s) · recherche…"
                        isSearchActive -> "$searchCount résultat(s)"
                        sectionTab == "favorites" -> "${favorites.size} favori(s)"
                        else -> "${filteredAtoZ.size} animé(s)"
                    }
                    Text(
                        text = countLabel,
                        color = textMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Surface(
                        onClick = onToggleListView,
                        color = if (isListView) theme.accent else theme.pillInactive,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, borderColor)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            val chipTint = if (isListView) theme.textOnAccent else theme.textOnSurface
                            Icon(
                                imageVector = if (isListView) CineFlowIcons.ViewList else CineFlowIcons.GridView,
                                contentDescription = null,
                                tint = chipTint,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = if (isListView) "Liste" else "Grille",
                                color = chipTint,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            when {
                isLoading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = theme.gold)
                            if (!syncStatusMessage.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = syncStatusMessage,
                                    color = textMuted,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }

                error != null -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(20.dp)
                        ) {
                            Text(
                                text = error,
                                color = Color(0xFFFCA5A5),
                                fontSize = 14.sp,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Button(
                                onClick = onRetry,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = theme.accent,
                                    contentColor = theme.textOnAccent
                                )
                            ) {
                                Text("Réessayer", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                isSearchActive -> {
                    val results = remember(searchResults) { (searchResults ?: emptyList()).distinctBy { it.id } }
                    if (results.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            if (isSearchingRemote) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    CircularProgressIndicator(
                                        color = theme.gold,
                                        strokeWidth = 2.5.dp,
                                        modifier = Modifier.size(28.dp)
                                    )
                                    Text(
                                        text = "Recherche dans le catalogue…",
                                        color = textMuted,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            } else {
                                Text(
                                    text = "Aucun animé trouvé.",
                                    color = textMuted,
                                    fontSize = 14.sp
                                )
                            }
                        }
                    } else if (isListView) {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(bottom = 28.dp)
                        ) {
                            items(results, key = { it.id }) { work ->
                                WorkCompactRow(
                                    work = work,
                                    isFavorite = work.id in favoriteWorkIds,
                                    onToggleFavorite = { onToggleFavorite(work) },
                                    onClick = { onWorkClick(work) }
                                )
                            }
                        }
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 148.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(bottom = 28.dp)
                        ) {
                            items(results, key = { it.id }) { work ->
                                OverlaidAnimeCard(
                                    work = work,
                                    subtitle = "${work.releaseYear} · ${work.seasons.size} S",
                                    isFavorite = work.id in favoriteWorkIds,
                                    onToggleFavorite = { onToggleFavorite(work) },
                                    onClick = { onWorkClick(work) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(136.dp)
                                )
                            }
                        }
                    }
                }

                sectionTab == "discover" -> {
                    DiscoverOverviewContent(
                        spotlight = spotlight,
                        watchHistory = watchHistory,
                        worksById = worksById,
                        favoriteWorkIds = favoriteWorkIds,
                        playbackProgressMap = playbackProgressMap,
                        isLoadingSpotlight = isLoadingSpotlight,
                        totalCatalogCount = allWorks.size,
                        onOpenPopular = { onSectionSelect("popular") },
                        onOpenNewest = { onSectionSelect("newest") },
                        onOpenCatalog = { onSectionSelect("catalog") },
                        onToggleFavorite = onToggleFavorite,
                        onWorkClick = onWorkClick
                    )
                }

                sectionTab == "favorites" -> {
                    val favWorks = remember(favorites, worksById) {
                        favorites.map { fav ->
                            worksById[fav.workId] ?: GroupedWork(
                                id = fav.workId,
                                titreSerie = fav.titreSerie,
                                originalTitle = null,
                                type = fav.mediaType,
                                posterUrl = fav.posterUrl,
                                backdropUrl = fav.posterUrl,
                                synopsis = "",
                                releaseYear = fav.releaseYear,
                                rating = 0.0,
                                genres = emptyList(),
                                duration = null,
                                tmdbId = null,
                                seasons = (1..fav.seasonsCount.coerceAtLeast(1)).toList(),
                                episodes = emptyList()
                            )
                        }
                    }
                    if (favWorks.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(24.dp)
                            ) {
                                Icon(
                                    imageVector = CineFlowIcons.FavoriteBorder,
                                    contentDescription = null,
                                    tint = theme.gold,
                                    modifier = Modifier.size(40.dp)
                                )
                                Text(
                                    text = "Aucun favori pour l’instant",
                                    color = theme.textOnBg,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Appuyez sur le cœur sur une affiche pour retrouver vos animés ici.",
                                    color = textMuted,
                                    fontSize = 12.sp,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    } else if (isListView) {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(bottom = 28.dp)
                        ) {
                            items(favWorks, key = { it.id }) { work ->
                                WorkCompactRow(
                                    work = work,
                                    isFavorite = true,
                                    onToggleFavorite = { onToggleFavorite(work) },
                                    onClick = { onWorkClick(work) }
                                )
                            }
                        }
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(2),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(bottom = 28.dp)
                        ) {
                            items(favWorks, key = { it.id }) { work ->
                                OverlaidAnimeCard(
                                    work = work,
                                    subtitle = "${work.releaseYear} · ${work.seasons.size} S",
                                    isFavorite = true,
                                    onToggleFavorite = { onToggleFavorite(work) },
                                    onClick = { onWorkClick(work) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(136.dp)
                                )
                            }
                        }
                    }
                }

                sectionTab == "popular" || sectionTab == "newest" -> {
                    val list = if (sectionTab == "popular") spotlight.popular else spotlight.newest
                    if (list.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            if (isLoadingSpotlight) {
                                CircularProgressIndicator(color = theme.gold)
                            } else {
                                Text(
                                    text = "Sélection indisponible pour le moment.",
                                    color = textMuted,
                                    fontSize = 14.sp
                                )
                            }
                        }
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(2),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(bottom = 28.dp)
                        ) {
                            items(list, key = { it.id }) { work ->
                                OverlaidAnimeCard(
                                    work = work,
                                    subtitle = if (sectionTab == "popular") "Populaire" else "Nouveauté",
                                    isFavorite = work.id in favoriteWorkIds,
                                    onToggleFavorite = { onToggleFavorite(work) },
                                    onClick = { onWorkClick(work) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(138.dp)
                                )
                            }
                        }
                    }
                }

                else -> {
                    val alphabet = remember {
                        listOf("Tous", "#") + ('A'..'Z').map { it.toString() }
                    }
                    val sortOptions = remember {
                        listOf("az" to "A–Z", "recent" to "Récents", "seasons" to "Saisons+", "rating" to "Note ★")
                    }
                    val periodOptions = remember {
                        listOf("all" to "Toutes dates", "2024+" to "2024–2026", "2020_2023" to "2020–2023", "classic" to "<2020")
                    }
                    val langOptions = remember {
                        listOf("all" to "VF & VOSTFR", "vf" to "VF", "vostfr" to "VOSTFR")
                    }

                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(bottom = 6.dp)
                    ) {
                        items(sortOptions) { (key, label) ->
                            val active = selectedSort == key
                            Surface(
                                onClick = { onSortSelect(key) },
                                color = if (active) theme.accent else theme.pillInactive,
                                shape = CircleShape,
                                modifier = Modifier.border(
                                    1.dp,
                                    if (active) theme.textOnAccent.copy(alpha = 0.34f) else borderColor,
                                    CircleShape
                                )
                            ) {
                                Text(
                                    text = label,
                                    color = if (active) theme.textOnAccent else theme.textOnSurface.copy(alpha = 0.84f),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                        items(periodOptions) { (key, label) ->
                            val active = selectedPeriod == key
                            if (key != "all" || selectedPeriod != "all") {
                                Surface(
                                    onClick = { onPeriodSelect(if (active) "all" else key) },
                                    color = if (active) theme.gold.copy(alpha = 0.25f) else theme.pillInactive,
                                    shape = CircleShape,
                                    modifier = Modifier.border(
                                        1.dp,
                                        if (active) theme.gold else borderColor,
                                        CircleShape
                                    )
                                ) {
                                    Text(
                                        text = label,
                                        color = if (active) theme.textOnBg else theme.textOnSurface.copy(alpha = 0.84f),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                        items(langOptions) { (key, label) ->
                            if (key != "all" || selectedLangFilter != "all") {
                                val active = selectedLangFilter == key
                                Surface(
                                    onClick = { onLangFilterSelect(if (active) "all" else key) },
                                    color = if (active) theme.accent else theme.pillInactive,
                                    shape = CircleShape,
                                    modifier = Modifier.border(
                                        1.dp,
                                        if (active) theme.gold else borderColor,
                                        CircleShape
                                    )
                                ) {
                                    Text(
                                        text = label,
                                        color = if (active) theme.textOnAccent else theme.textOnSurface.copy(alpha = 0.84f),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                        if (availableGenres.isNotEmpty()) {
                            items(availableGenres) { genre ->
                                val active = selectedGenre == genre
                                Surface(
                                    onClick = { onGenreSelect(if (active) "Tous" else genre) },
                                    color = if (active) theme.accent else theme.pillInactive,
                                    shape = CircleShape,
                                    modifier = Modifier.border(
                                        1.dp,
                                        if (active) theme.gold else borderColor,
                                        CircleShape
                                    )
                                ) {
                                    Text(
                                        text = genre,
                                        color = if (active) theme.textOnAccent else theme.textOnSurface.copy(alpha = 0.84f),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }

                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(bottom = 10.dp)
                    ) {
                        items(alphabet) { letter ->
                            val active = selectedLetter == letter
                            Surface(
                                onClick = { onLetterSelect(letter) },
                                color = if (active) theme.accent else theme.pillInactive,
                                shape = CircleShape,
                                modifier = Modifier.border(
                                    1.dp,
                                    if (active) theme.textOnAccent.copy(alpha = 0.34f) else borderColor,
                                    CircleShape
                                )
                            ) {
                                Text(
                                    text = letter,
                                    color = if (active) theme.textOnAccent else theme.textOnSurface.copy(alpha = 0.84f),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }

                    if (filteredAtoZ.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "Aucun animé ne correspond à ces filtres.",
                                color = textMuted,
                                fontSize = 14.sp
                            )
                        }
                    } else if (isListView) {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(bottom = 28.dp)
                        ) {
                            items(filteredAtoZ, key = { it.id }) { work ->
                                WorkCompactRow(
                                    work = work,
                                    isFavorite = work.id in favoriteWorkIds,
                                    onToggleFavorite = { onToggleFavorite(work) },
                                    onClick = { onWorkClick(work) }
                                )
                            }
                        }
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(2),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(bottom = 28.dp)
                        ) {
                            items(filteredAtoZ, key = { it.id }) { work ->
                                OverlaidAnimeCard(
                                    work = work,
                                    subtitle = "${work.releaseYear} · ${work.seasons.size} S",
                                    isFavorite = work.id in favoriteWorkIds,
                                    onToggleFavorite = { onToggleFavorite(work) },
                                    onClick = { onWorkClick(work) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(136.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingDockItem(
    label: String,
    selected: Boolean,
    badgeCount: Int,
    onClick: () -> Unit
) {
    val theme = LocalAnimstreamTheme.current
    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        color = if (selected) theme.accent else Color.Transparent,
        shape = CircleShape,
        modifier = Modifier
            .tactilePressScale(interactionSource, pressedScale = 0.95f)
            .heightIn(min = 38.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                color = if (selected) theme.textOnAccent else theme.textOnSurface.copy(alpha = 0.88f),
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            if (badgeCount > 0) {
                Spacer(modifier = Modifier.width(6.dp))
                Surface(
                    color = if (selected) theme.gold else HeartRed,
                    shape = CircleShape
                ) {
                    Text(
                        text = "$badgeCount",
                        color = if (selected) theme.textOnGold else Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun DiscoverOverviewContent(
    spotlight: DiscoverySpotlight,
    watchHistory: List<WatchHistoryEntity> = emptyList(),
    worksById: Map<String, GroupedWork> = emptyMap(),
    favoriteWorkIds: Set<String> = emptySet(),
    playbackProgressMap: Map<String, PlaybackProgressEntity> = emptyMap(),
    isLoadingSpotlight: Boolean,
    totalCatalogCount: Int,
    onOpenPopular: () -> Unit,
    onOpenNewest: () -> Unit,
    onOpenCatalog: () -> Unit,
    onToggleFavorite: (GroupedWork) -> Unit,
    onWorkClick: (GroupedWork) -> Unit
) {
    val theme = LocalAnimstreamTheme.current
    val featured = spotlight.popular.firstOrNull() ?: spotlight.newest.firstOrNull()

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(20.dp),
        contentPadding = PaddingValues(bottom = 28.dp)
    ) {
        if (featured != null) {
            item {
                FeaturedSpotlightHero(
                    work = featured,
                    isFavorite = featured.id in favoriteWorkIds,
                    onToggleFavorite = { onToggleFavorite(featured) },
                    onClick = { onWorkClick(featured) }
                )
            }
        }

        // Section ▶ Reprendre la lecture
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = theme.textOnBg,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = "Reprendre la lecture",
                        color = theme.textOnBg,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
                if (watchHistory.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(watchHistory, key = { it.workId }) { hist ->
                            val targetWork = worksById[hist.workId] ?: GroupedWork(
                                id = hist.workId,
                                titreSerie = hist.titreSerie,
                                originalTitle = null,
                                type = "anime",
                                posterUrl = hist.posterUrl,
                                backdropUrl = hist.posterUrl,
                                synopsis = "",
                                releaseYear = 0,
                                rating = 0.0,
                                genres = emptyList(),
                                duration = null,
                                tmdbId = null,
                                seasons = listOf(hist.seasonNumber.coerceAtLeast(1)),
                                episodes = emptyList()
                            )
                            val savedProg = playbackProgressMap[hist.episodeKey]
                            val ratio = when {
                                savedProg != null && savedProg.durationMs > 0L ->
                                    (savedProg.positionMs.toFloat() / savedProg.durationMs.toFloat()).coerceIn(0.05f, 1f)
                                hist.durationMs > 0L ->
                                    (hist.positionMs.toFloat() / hist.durationMs.toFloat()).coerceIn(0.05f, 1f)
                                else -> 0.15f
                            }
                            OverlaidAnimeCard(
                                work = targetWork,
                                subtitle = "S${hist.seasonNumber} · Ép. ${hist.episodeNumber}",
                                progressRatio = ratio,
                                isFavorite = targetWork.id in favoriteWorkIds,
                                onToggleFavorite = { onToggleFavorite(targetWork) },
                                onClick = { onWorkClick(targetWork) },
                                modifier = Modifier
                                    .width(172.dp)
                                    .height(114.dp)
                            )
                        }
                    }
                } else {
                    Surface(
                        color = theme.surface,
                        shape = RoundedCornerShape(24.dp),
                        border = BorderStroke(1.dp, theme.textOnSurface.copy(alpha = 0.16f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Aucune lecture en cours",
                                    color = theme.textOnSurface,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Lancez un épisode pour reprendre ici à la seconde près.",
                                    color = theme.textOnSurface.copy(alpha = 0.78f),
                                    fontSize = 11.sp
                                )
                            }
                            if (featured != null) {
                                Surface(
                                    onClick = { onWorkClick(featured) },
                                    color = theme.accent,
                                    shape = CircleShape
                                ) {
                                    Text(
                                        text = "Commencer",
                                        color = theme.textOnAccent,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Section 🔥 Populaire (grille horizontale 2 rangées avec aperçu de la colonne suivante)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionHeaderRow(
                    title = "Populaire",
                    icon = CineFlowIcons.Flame,
                    iconTint = theme.textOnBg,
                    onSeeAll = onOpenPopular
                )
                when {
                    spotlight.popular.isNotEmpty() -> {
                        val popularList = remember(spotlight.popular) { spotlight.popular.take(10) }
                        LazyHorizontalGrid(
                            rows = GridCells.Fixed(2),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(260.dp)
                        ) {
                            items(popularList, key = { it.id }) { work ->
                                OverlaidAnimeCard(
                                    work = work,
                                    subtitle = if (work.rating > 0.0) "★ ${work.rating}" else null,
                                    isFavorite = work.id in favoriteWorkIds,
                                    onToggleFavorite = { onToggleFavorite(work) },
                                    onClick = { onWorkClick(work) },
                                    modifier = Modifier
                                        .width(164.dp)
                                        .fillMaxHeight()
                                )
                            }
                        }
                    }
                    isLoadingSpotlight -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = theme.gold, modifier = Modifier.size(24.dp))
                        }
                    }
                }
            }
        }

        // Section ✨ Nouveautés
        if (spotlight.newest.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionHeaderRow(
                        title = "Nouveautés",
                        icon = CineFlowIcons.Sparkles,
                        iconTint = theme.gold,
                        onSeeAll = onOpenNewest
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(spotlight.newest.take(10), key = { it.id }) { work ->
                            OverlaidAnimeCard(
                                work = work,
                                subtitle = "${work.releaseYear} · Nouveau",
                                isFavorite = work.id in favoriteWorkIds,
                                onToggleFavorite = { onToggleFavorite(work) },
                                onClick = { onWorkClick(work) },
                                modifier = Modifier
                                    .width(156.dp)
                                    .height(122.dp)
                            )
                        }
                    }
                }
            }
        }

        if (totalCatalogCount > 0) {
            item {
                val catInteraction = remember { MutableInteractionSource() }
                Surface(
                    onClick = onOpenCatalog,
                    interactionSource = catInteraction,
                    color = theme.surface,
                    shape = RoundedCornerShape(24.dp),
                    border = BorderStroke(1.dp, theme.textOnSurface.copy(alpha = 0.16f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .tactilePressScale(catInteraction)
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Catalogue complet A–Z",
                                color = theme.textOnSurface,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Black
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = "$totalCatalogCount animés classés de A à Z",
                                color = theme.textOnSurface.copy(alpha = 0.78f),
                                fontSize = 12.sp
                            )
                        }
                        Surface(
                            color = theme.accent,
                            shape = CircleShape
                        ) {
                            Text(
                                text = "Parcourir",
                                color = theme.textOnAccent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeaderRow(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: Color,
    onSeeAll: () -> Unit
) {
    val theme = LocalAnimstreamTheme.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = title,
                color = theme.textOnBg,
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }
        TextButton(onClick = onSeeAll, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
            Text(
                text = "Tout voir ›",
                color = theme.gold,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun FeaturedSpotlightHero(
    work: GroupedWork,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    onClick: () -> Unit
) {
    val theme = LocalAnimstreamTheme.current
    val ctx = LocalContext.current
    val heroImg = work.backdropUrl.ifBlank { work.posterUrl }
    val aura = remember(work.id, work.genres) { resolveAnimeAura(work.id, work.genres) }
    val interactionSource = remember { MutableInteractionSource() }

    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        color = theme.surface,
        shape = RoundedCornerShape(30.dp),
        shadowElevation = 10.dp,
        modifier = Modifier
            .fillMaxWidth()
            .height(246.dp)
            .tactilePressScale(interactionSource, pressedScale = 0.98f)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (heroImg.isNotBlank()) {
                AsyncImage(
                    model = remember(heroImg) {
                        ImageRequest.Builder(ctx)
                            .data(heroImg)
                            .size(720, 440)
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
                                colors = listOf(aura.surfaceTint, theme.surface)
                            )
                        )
                )
            }

            // Dégradé sombre en bas pour mettre le grand titre blanc en vedette
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0x12000000),
                                Color(0x88000000),
                                Color(0xF5000000)
                            )
                        )
                    )
            )

            // Bouton Cœur en haut à droite
            Surface(
                onClick = onToggleFavorite,
                color = Color(0x73000000),
                shape = CircleShape,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(14.dp)
                    .size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isFavorite) CineFlowIcons.Favorite else CineFlowIcons.FavoriteBorder,
                        contentDescription = if (isFavorite) "Retirer des favoris" else "Ajouter aux favoris",
                        tint = if (isFavorite) HeartRed else Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp)
            ) {
                Text(
                    text = work.titreSerie,
                    color = Color.White,
                    fontSize = 25.sp,
                    lineHeight = 29.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = buildString {
                        if (work.releaseYear > 0) append("${work.releaseYear} · ")
                        append("${work.seasons.size} saison(s)")
                        if (work.rating > 0.0) append(" · ★ ${work.rating}")
                    },
                    color = Color(0xCCDCD9EA),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun OverlaidAnimeCard(
    work: GroupedWork,
    subtitle: String? = null,
    progressRatio: Float? = null,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val theme = LocalAnimstreamTheme.current
    val ctx = LocalContext.current
    val imgUrl = work.backdropUrl.ifBlank { work.posterUrl }
    val aura = remember(work.id, work.genres) { resolveAnimeAura(work.id, work.genres) }
    val interactionSource = remember { MutableInteractionSource() }

    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        color = theme.surface,
        shape = RoundedCornerShape(24.dp),
        shadowElevation = 6.dp,
        modifier = modifier.tactilePressScale(interactionSource)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (imgUrl.isNotBlank()) {
                AsyncImage(
                    model = remember(imgUrl) {
                        ImageRequest.Builder(ctx)
                            .data(imgUrl)
                            .size(360, 260)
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
                            Brush.verticalGradient(
                                colors = listOf(theme.pillHover, theme.surface)
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = work.titreSerie.take(2).uppercase(),
                        color = aura.primary,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Black
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0x14000000),
                                Color(0x78000000),
                                Color(0xF5000000)
                            )
                        )
                    )
            )

            Surface(
                onClick = onToggleFavorite,
                color = Color(0x73000000),
                shape = CircleShape,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(28.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isFavorite) CineFlowIcons.Favorite else CineFlowIcons.FavoriteBorder,
                        contentDescription = null,
                        tint = if (isFavorite) HeartRed else Color.White,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = if (progressRatio != null) 12.dp else 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = work.titreSerie,
                    color = Color.White,
                    fontSize = 13.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        color = Color(0xCCDCD9EA),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (progressRatio != null && progressRatio > 0f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(4.dp)
                        .background(Color(0x4DFFFFFF))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progressRatio.coerceIn(0.05f, 1f))
                            .fillMaxHeight()
                            .background(theme.gold)
                    )
                }
            }
        }
    }
}

@Composable
private fun WorkCompactRow(
    work: GroupedWork,
    isFavorite: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    val theme = LocalAnimstreamTheme.current
    val aura = remember(work.id, work.genres) { resolveAnimeAura(work.id, work.genres) }
    val interactionSource = remember { MutableInteractionSource() }
    val cachedCount = if (work.episodesCached) {
        maxOf(work.cachedEpisodesCount, work.episodes.size)
    } else 0
    val subtitle = buildString {
        append(work.releaseYear)
        append(" · ${work.seasons.size} saison(s)")
        if (cachedCount > 0) {
            append(" · $cachedCount ép.")
        }
    }

    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        color = theme.surface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .tactilePressScale(interactionSource, pressedScale = 0.98f)
            .border(1.dp, theme.textOnSurface.copy(alpha = 0.15f), RoundedCornerShape(16.dp))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val rowCtx = LocalContext.current
            Box(
                modifier = Modifier
                    .width(44.dp)
                    .height(60.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(aura.surfaceTint, theme.surfaceMuted)
                        )
                    )
                    .border(
                        1.dp,
                        if (work.posterUrl.isNotBlank()) theme.textOnSurface.copy(alpha = 0.16f) else aura.primary.copy(alpha = 0.55f),
                        RoundedCornerShape(10.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (work.posterUrl.isNotBlank()) {
                    AsyncImage(
                        model = remember(work.posterUrl) {
                            ImageRequest.Builder(rowCtx)
                                .data(work.posterUrl)
                                .size(132, 180)
                                .crossfade(true)
                                .build()
                        },
                        contentDescription = work.titreSerie,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(
                        text = work.titreSerie.take(2).uppercase(),
                        color = aura.primary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Black
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = work.titreSerie,
                    color = theme.textOnSurface,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = subtitle,
                    color = theme.textOnSurface.copy(alpha = 0.72f),
                    fontSize = 11.sp,
                    maxLines = 1
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (onToggleFavorite != null) {
                    IconButton(
                        onClick = onToggleFavorite,
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            imageVector = if (isFavorite) CineFlowIcons.Favorite else CineFlowIcons.FavoriteBorder,
                            contentDescription = "Favori",
                            tint = if (isFavorite) HeartRed else theme.textOnSurface.copy(alpha = 0.78f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(theme.accent),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = theme.textOnAccent,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}
