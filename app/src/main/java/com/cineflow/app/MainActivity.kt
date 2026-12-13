package com.cineflow.app

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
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
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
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
import com.cineflow.app.data.repository.AppUpdateConfig
import com.cineflow.app.data.repository.AppUpdateRepository
import com.cineflow.app.ui.components.AboutContactDialog
import com.cineflow.app.ui.components.AdminAccessDialog
import com.cineflow.app.ui.components.AppUpdateDialog
import com.cineflow.app.ui.components.DownloadBurstStyle
import com.cineflow.app.ui.components.DownloadReactionBurstOverlay
import com.cineflow.app.ui.components.NeonTagBadge
import com.cineflow.app.ui.components.NotificationsDialog
import com.cineflow.app.ui.components.SupportCreatorDialog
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
import com.cineflow.app.worker.CineFlowDownloadService
import com.cineflow.app.worker.DownloadQueueManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val ObsidianBg = Color(0xFF08090C)
private val ObsidianSurface = Color(0xFF11131B)
private val ObsidianSurfaceMuted = Color(0xFF171A24)
private val ObsidianBorder = Color(0xFF242938)
private val CrimsonAccent = Color(0xFFE11D48)
private val CrimsonBright = Color(0xFFF43F5E)
private val TextMuted = Color(0xFF94A3B8)
private val TextSubtle = Color(0xFF64748B)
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

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    var visitorIdentity by remember { mutableStateOf(VisitorIdentityManager.getOrCreateIdentity(context)) }
    var visitorNotifications by remember { mutableStateOf<List<VisitorNotification>>(emptyList()) }
    var showNotificationsDialog by remember { mutableStateOf(false) }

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
        extractionJob?.cancel()
        isExtracting = false
        pendingWebContext = null
        val cleanUrl = extractor.normalizeUrl(lecteur.urlIframe)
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
                userAgent = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36",
                origin = "",
                cookie = "",
                useWebPlayer = false,
                activeServerId = lecteur.id
            )
        } else {
            openPlayerIntent(
                work = work,
                episode = episode,
                streamUrl = "",
                iframeUrl = cleanUrl,
                referer = cleanUrl,
                userAgent = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36",
                origin = "",
                cookie = "",
                useWebPlayer = true,
                activeServerId = lecteur.id
            )
        }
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

    fun loadSocial(silent: Boolean = false) {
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
            if (dbChanged) {
                runCatching { AppDatabase.getDatabase(context).cachedWorkDao().clearAll() }
                runCatching { AppDatabase.getDatabase(context).cachedEpisodeDao().clearAll() }
                prefs.edit()
                    .putBoolean("catalog_synced_v1", false)
                    .remove("last_catalog_sync_iso")
                    .remove("last_delta_check_ms")
                    .apply()
            }

            val alreadySynced = !dbChanged && prefs.getBoolean("catalog_synced_v1", false)
            if (!dbChanged) {
                repository.migrateCachedCatalogIfNeeded(context)
            }
            val cached = if (dbChanged) emptyList() else repository.loadAllFromRoomAtoZ(context, "tout")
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
                val lastCheckMs = prefs.getLong("last_delta_check_ms", 0L)
                var lastSyncIso = prefs.getString("last_catalog_sync_iso", "").orEmpty()
                if (lastSyncIso.isBlank()) {
                    lastSyncIso = repository.fetchLatestServerDateAjout() ?: java.time.Instant.now().toString()
                    prefs.edit().putString("last_catalog_sync_iso", lastSyncIso).apply()
                    if (!forceResync) return@launch
                }

                // Cooldown 30s sur le bouton Actualiser pour éviter le spam et économiser 100% de la bande passante
                val lastManualRefreshMs = prefs.getLong("last_manual_refresh_ms", 0L)
                if (forceResync && nowMs - lastManualRefreshMs < 30_000L) {
                    val remainingSec = ((30_000L - (nowMs - lastManualRefreshMs)) / 1000L).coerceAtLeast(1)
                    Toast.makeText(context, "Actualisé récemment. Patientez ${remainingSec}s.", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                if (forceResync) {
                    prefs.edit().putLong("last_manual_refresh_ms", nowMs).apply()
                }

                // Cooldown 15 min au démarrage pour économiser la bande passante; bouton Actualiser force un delta immédiat
                if (!forceResync && nowMs - lastCheckMs < 15L * 60L * 1000L) {
                    return@launch
                }

                val delta = repository.syncIncrementalCatalogDelta(context, lastSyncIso)
                if (delta != null) {
                    prefs.edit()
                        .putLong("last_delta_check_ms", nowMs)
                        .putString("last_catalog_sync_iso", delta.latestTimestamp)
                        .apply()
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
                val serverLatestIso = repository.fetchLatestServerDateAjout() ?: java.time.Instant.now().toString()
                prefs.edit()
                    .putBoolean("catalog_synced_v1", true)
                    .putString("last_supabase_url", currentSupaUrl)
                    .putString("last_catalog_sync_iso", serverLatestIso)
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

                // Mise à jour automatique en arrière-plan depuis Supabase (cooldown 15 min par animé)
                val nowCheckMs = System.currentTimeMillis()
                val lastCheckForWork = lastWorkBgCheckMs[displayedWork.id] ?: 0L
                if (nowCheckMs - lastCheckForWork < 15L * 60L * 1000L) {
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
                        repository.hydrateSeasonLecteurs(mergedPreservingLecteurs, firstSeason, maxEpisodes = 12)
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

    LaunchedEffect(Unit) {
        ensureReportNotificationChannel(context)
        loadCatalog()
        loadSocial(silent = false)
        launch {
            monetizationConfig = MonetizationRepository.fetchConfig(context)
        }
        launch {
            aboutContactConfig = AboutContactRepository.fetchConfig(context)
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
                            "Bonne nouvelle : ${newlySeen.size} signalement(s) réglé(s) !",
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
            isSearchingRemote = true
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
            isSearchingRemote = true
            val aliasWorks = runCatching {
                repository.searchWithExternalAliasFallback(context, q, memoryPool)
            }.getOrDefault(emptyList())
            if (aliasWorks.isNotEmpty()) {
                searchResults = aliasWorks
            }
            isSearchingRemote = false
        } else {
            isSearchingRemote = false
        }
    }

    BackHandler(enabled = showAdminScreen || isExtracting || selectedEpisode != null || selectedWork != null || searchQuery.isNotBlank()) {
        when {
            showAdminScreen -> showAdminScreen = false
            isExtracting -> {
                extractionJob?.cancel()
                isExtracting = false
                pendingWebContext = null
            }
            selectedEpisode != null -> selectedEpisode = null
            selectedWork != null -> {
                detailOpenJob?.cancel()
                isLoadingEpisodes = false
                isLoadingSeasonQualities = false
                selectedWork = null
            }
            searchQuery.isNotBlank() -> searchQuery = ""
        }
    }

    val darkColors = darkColorScheme(
        primary = CrimsonAccent,
        background = ObsidianBg,
        surface = ObsidianSurface,
        onPrimary = Color.White,
        onBackground = Color.White,
        onSurface = Color.White
    )

    MaterialTheme(colorScheme = darkColors) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ObsidianBg)
        ) {
            val activeWork = selectedWork
            val activeEpisode = selectedEpisode

            when {
                showAdminScreen -> {
                    AdminScreen(
                        onBack = {
                            showAdminScreen = false
                            loadSocial(silent = true)
                            scope.launch {
                                monetizationConfig = MonetizationRepository.fetchConfig(context)
                                aboutContactConfig = AboutContactRepository.fetchConfig(context)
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
                    SeriesDetailScreen(
                        work = activeWork,
                        downloadedEpisodeKeys = downloadedKeys,
                        downloadedLanguageMap = downloadedLanguageMap,
                        playbackProgressMap = playbackProgressMap,
                        lastWatchedEpisodeKey = watchHistoryMap[activeWork.id]?.episodeKey,
                        isFavorite = activeWork.id in favoriteWorkIds,
                        isLoadingEpisodes = isLoadingEpisodes,
                        isLoadingSeasonQualities = isLoadingSeasonQualities,
                        onBack = {
                            detailOpenJob?.cancel()
                            isLoadingEpisodes = false
                            isLoadingSeasonQualities = false
                            selectedWork = null
                        },
                        onToggleFavorite = { toggleFavorite(activeWork) },
                        onSelectEpisode = { episode ->
                            selectedEpisode = episode
                            if (!episode.lecteursLoaded) {
                                refreshEpisodeLecteurs(activeWork.id, episode)
                            }
                        },
                        onSeasonSelected = { season ->
                            val targetWork = activeWork
                            val needsHydration = targetWork.episodes.any { it.saison == season && !it.lecteursLoaded }
                            scope.launch {
                                if (needsHydration) {
                                    isLoadingSeasonQualities = true
                                }
                                try {
                                    val updated = repository.hydrateSeasonLecteurs(targetWork, season, maxEpisodes = 12)
                                    val current = selectedWork
                                    if (current != null && current.id == targetWork.id) {
                                        val updatedByKey = updated.episodes.associateBy { it.key }
                                        val mergedEpisodes = current.episodes.map { ep ->
                                            updatedByKey[ep.key] ?: ep
                                        }
                                        updateWorkInCatalog(current.copy(episodes = mergedEpisodes))
                                    }
                                } finally {
                                    isLoadingSeasonQualities = false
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
                        containerColor = ObsidianBg,
                        bottomBar = {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        Brush.verticalGradient(
                                            colors = listOf(
                                                Color.Transparent,
                                                Color(0xD808090C),
                                                Color(0xFF08090C)
                                            )
                                        )
                                    )
                                    .navigationBarsPadding()
                                    .padding(horizontal = 16.dp, vertical = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Surface(
                                    color = Color(0xEB0E111A),
                                    shape = RoundedCornerShape(24.dp),
                                    border = BorderStroke(
                                        width = 1.dp,
                                        brush = Brush.horizontalGradient(
                                            colors = listOf(
                                                Color(0x55E11D48),
                                                Color(0x4438BDF8),
                                                Color(0x55A855F7)
                                            )
                                        )
                                    ),
                                    shadowElevation = 14.dp,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 6.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        FloatingDockItem(
                                            label = "Animés",
                                            icon = CineFlowIcons.Movie,
                                            selected = activeTab == "catalog",
                                            badgeCount = 0,
                                            onClick = {
                                                triggerHaptic()
                                                activeTab = "catalog"
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                        FloatingDockItem(
                                            label = "Social",
                                            icon = CineFlowIcons.Forum,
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
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                        FloatingDockItem(
                                            label = "Hors-ligne",
                                            icon = CineFlowIcons.Download,
                                            selected = activeTab == "downloads",
                                            badgeCount = activeDlCount,
                                            onClick = {
                                                triggerHaptic()
                                                activeTab = "downloads"
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }

                                Text(
                                    text = "v${BuildConfig.VERSION_NAME}",
                                    color = TextSubtle.copy(alpha = 0.72f),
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
                                        .padding(horizontal = 28.dp, vertical = 6.dp)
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
                                        unreadNotificationsCount = visitorNotifications.count { !it.read },
                                        onOpenNotifications = { showNotificationsDialog = true },
                                        showDonateButton = monetizationConfig.hasDonateInfo,
                                        onOpenDonate = { showSupportDialog = true },
                                        onOpenAbout = { showAboutDialog = true }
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
                        color = ObsidianSurface,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .padding(24.dp)
                            .border(1.dp, ObsidianBorder, RoundedCornerShape(18.dp))
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator(color = CrimsonAccent)
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = "Préparation de la lecture…",
                                color = Color.White,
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
                                                    userAgent = "Animstream-Android/1.0",
                                                    origin = "",
                                                    cookie = "",
                                                    useWebPlayer = true
                                                )
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = CrimsonAccent)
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
                                    Text("Annuler", color = Color.White, fontSize = 12.sp)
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

            if (showAppUpdateDialog && (appUpdateConfig.isObsolete(BuildConfig.VERSION_CODE) || appUpdateConfig.isUpdateAvailable(BuildConfig.VERSION_CODE))) {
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
                    onDismiss = { showAboutDialog = false }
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

@Composable
private fun AnimstreamLogoMark(size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val radius = w * 0.25f

        drawRoundRect(
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFF171A24), Color(0xFF0A0B10)),
                start = Offset.Zero,
                end = Offset(w, h)
            ),
            cornerRadius = CornerRadius(radius, radius)
        )
        drawRoundRect(
            color = Color(0x55F43F5E),
            cornerRadius = CornerRadius(radius, radius),
            style = Stroke(width = w * 0.032f)
        )

        val aPath = Path().apply {
            moveTo(w * 0.24f, h * 0.78f)
            lineTo(w * 0.50f, h * 0.20f)
            lineTo(w * 0.76f, h * 0.78f)
        }
        drawPath(
            path = aPath,
            brush = Brush.linearGradient(
                colors = listOf(CrimsonBright, Color(0xFFBE123C)),
                start = Offset(w * 0.24f, h * 0.20f),
                end = Offset(w * 0.76f, h * 0.78f)
            ),
            style = Stroke(
                width = w * 0.115f,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        )

        val barPath = Path().apply {
            moveTo(w * 0.36f, h * 0.58f)
            lineTo(w * 0.64f, h * 0.58f)
        }
        drawPath(
            path = barPath,
            color = Color.White,
            style = Stroke(width = w * 0.09f, cap = StrokeCap.Round)
        )
    }
}

@Composable
private fun AnimstreamIntroOverlay(onFinished: () -> Unit) {
    val scale = remember { Animatable(0.92f) }
    val alpha = remember { Animatable(0f) }
    val progress = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        launch {
            scale.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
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
            animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing)
        )
        onFinished()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF200C16), ObsidianBg),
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
            AnimstreamLogoMark(size = 96.dp)
            Spacer(modifier = Modifier.height(20.dp))
            Text(
                text = "ANIMSTREAM",
                color = Color.White,
                fontSize = 28.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 2.5.sp
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "ANIMÉS · STREAMING & HORS-LIGNE",
                color = TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.6.sp
            )
            Spacer(modifier = Modifier.height(28.dp))
            Box(
                modifier = Modifier
                    .width(148.dp)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(ObsidianBorder)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress.value)
                        .fillMaxHeight()
                        .background(
                            Brush.horizontalGradient(listOf(CrimsonAccent, CrimsonBright))
                        )
                )
            }
        }

        Text(
            text = "Toucher pour passer",
            color = TextSubtle,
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
    unreadNotificationsCount: Int = 0,
    onOpenNotifications: () -> Unit = {},
    showDonateButton: Boolean = false,
    onOpenDonate: () -> Unit = {},
    onOpenAbout: () -> Unit = {}
) {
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

    Box(modifier = Modifier.fillMaxSize()) {
        // Halo d'ambiance cinéma néon discret en haut de l'écran
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x28E11D48), Color.Transparent),
                    center = Offset(size.width * 0.12f, 40.dp.toPx()),
                    radius = size.width * 0.72f
                ),
                center = Offset(size.width * 0.12f, 40.dp.toPx()),
                radius = size.width * 0.72f
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x1C6366F1), Color.Transparent),
                    center = Offset(size.width * 0.92f, 90.dp.toPx()),
                    radius = size.width * 0.65f
                ),
                center = Offset(size.width * 0.92f, 90.dp.toPx()),
                radius = size.width * 0.65f
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(Color(0x33E11D48)),
                        contentAlignment = Alignment.Center
                    ) {
                        AnimstreamLogoMark(size = 34.dp)
                    }
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Animstream",
                                color = Color.White,
                                fontSize = 21.sp,
                                fontWeight = FontWeight.Black,
                                letterSpacing = (-0.4).sp
                            )
                            NeonTagBadge(
                                text = "HD",
                                accentColor = CrimsonBright,
                                containerColor = Color(0xFF1A0E16)
                            )
                        }
                        if (allWorks.isNotEmpty()) {
                            Text(
                                text = "${allWorks.size} animés · Streaming & Hors-ligne",
                                color = TextMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (isSearchActive || sectionTab == "catalog" || sectionTab == "favorites") {
                        FilterChip(
                            selected = isListView,
                            onClick = onToggleListView,
                            label = {
                                Text(
                                    text = if (isListView) "Liste" else "Grille",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CrimsonAccent,
                                selectedLabelColor = Color.White,
                                containerColor = ObsidianSurface,
                                labelColor = TextMuted
                            )
                        )
                    }
                    if (showDonateButton) {
                        Surface(
                            onClick = onOpenDonate,
                            color = Color(0x26E11D48),
                            shape = CircleShape,
                            modifier = Modifier
                                .size(38.dp)
                                .border(1.dp, Color(0x66F43F5E), CircleShape)
                        ) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = CineFlowIcons.Favorite,
                                    contentDescription = "Soutenir Animstream",
                                    tint = CrimsonBright,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                    Surface(
                        onClick = onOpenNotifications,
                        color = ObsidianSurface,
                        shape = CircleShape,
                        modifier = Modifier
                            .size(38.dp)
                            .border(
                                1.dp,
                                if (unreadNotificationsCount > 0) Color(0x88F43F5E) else ObsidianBorder,
                                CircleShape
                            )
                    ) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            BadgedBox(
                                badge = {
                                    if (unreadNotificationsCount > 0) {
                                        Badge(containerColor = CrimsonAccent) {
                                            Text("$unreadNotificationsCount", color = Color.White)
                                        }
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = CineFlowIcons.Notifications,
                                    contentDescription = "Notifications",
                                    tint = if (unreadNotificationsCount > 0) CrimsonBright else TextMuted,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    }
                    Surface(
                        onClick = onOpenAbout,
                        color = ObsidianSurface,
                        shape = CircleShape,
                        modifier = Modifier
                            .size(38.dp)
                            .border(1.dp, ObsidianBorder, CircleShape)
                    ) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = CineFlowIcons.Info,
                                contentDescription = "À propos et contact",
                                tint = TextMuted,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                    Surface(
                        onClick = onRetry,
                        color = ObsidianSurface,
                        shape = CircleShape,
                        modifier = Modifier
                            .size(38.dp)
                            .border(1.dp, ObsidianBorder, CircleShape)
                    ) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.Refresh,
                                contentDescription = "Actualiser",
                                tint = TextMuted,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                placeholder = { Text("Rechercher un animé (FR ou EN)…", color = TextSubtle, fontSize = 14.sp) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = CrimsonBright) },
                trailingIcon = {
                    when {
                        isSearchingRemote -> {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = CrimsonAccent
                            )
                        }
                        searchQuery.isNotBlank() -> {
                            IconButton(onClick = { onSearchChange("") }) {
                                Icon(Icons.Default.Close, contentDescription = "Effacer", tint = TextMuted)
                            }
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = CrimsonBright,
                    unfocusedBorderColor = ObsidianBorder,
                    focusedContainerColor = Color(0xE6111420),
                    unfocusedContainerColor = Color(0xCC10121B),
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White
                ),
                modifier = Modifier.fillMaxWidth()
            )

            if (!isSearchActive) {
                Spacer(modifier = Modifier.height(10.dp))
                val tabs = listOf(
                    "discover" to "Découvrir",
                    "popular" to "Populaires",
                    "newest" to "Nouveautés",
                    "favorites" to if (favorites.isNotEmpty()) "Favoris (${favorites.size})" else "Favoris",
                    "catalog" to "Catalogue A–Z"
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(tabs) { (key, label) ->
                        val selected = sectionTab == key
                        Surface(
                            onClick = { onSectionSelect(key) },
                            color = if (selected) Color.Transparent else Color(0xCC11131B),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .then(
                                    if (selected) {
                                        Modifier.background(
                                            Brush.horizontalGradient(
                                                colors = listOf(CrimsonAccent, Color(0xFFBE123C))
                                            )
                                        )
                                    } else {
                                        Modifier.border(1.dp, ObsidianBorder, RoundedCornerShape(12.dp))
                                    }
                                )
                        ) {
                            Text(
                                text = label,
                                color = if (selected) Color.White else TextMuted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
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
                        CircularProgressIndicator(color = CrimsonAccent)
                        if (!syncStatusMessage.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = syncStatusMessage,
                                color = TextMuted,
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
                            fontSize = 14.sp
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(
                            onClick = onRetry,
                            colors = ButtonDefaults.buttonColors(containerColor = CrimsonAccent)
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
                        Text(
                            text = if (isSearchingRemote) "Recherche dans le catalogue…" else "Aucun animé trouvé.",
                            color = TextMuted,
                            fontSize = 14.sp
                        )
                    }
                } else if (isListView) {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        items(results, key = { it.id }) { work ->
                            WorkCompactRow(work = work, onClick = { onWorkClick(work) })
                        }
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 148.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        items(results, key = { it.id }) { work ->
                            WorkCatalogCard(work = work, onClick = { onWorkClick(work) })
                        }
                    }
                }
            }

            sectionTab == "discover" -> {
                DiscoverOverviewContent(
                    spotlight = spotlight,
                    watchHistory = watchHistory,
                    worksById = worksById,
                    isLoadingSpotlight = isLoadingSpotlight,
                    totalCatalogCount = allWorks.size,
                    onOpenPopular = { onSectionSelect("popular") },
                    onOpenNewest = { onSectionSelect("newest") },
                    onOpenCatalog = { onSectionSelect("catalog") },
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
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(24.dp)
                        ) {
                            Icon(
                                imageVector = CineFlowIcons.FavoriteBorder,
                                contentDescription = null,
                                tint = CrimsonBright,
                                modifier = Modifier.size(38.dp)
                            )
                            Text(
                                text = "Aucun favori pour l’instant",
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Appuyez sur le cœur dans la fiche d’un animé pour le retrouver ici et recevoir une alerte dès qu’un nouvel épisode sort.",
                                color = TextMuted,
                                fontSize = 12.sp
                            )
                        }
                    }
                } else if (isListView) {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        items(favWorks, key = { it.id }) { work ->
                            WorkCompactRow(work = work, onClick = { onWorkClick(work) })
                        }
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 148.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        items(favWorks, key = { it.id }) { work ->
                            WorkCatalogCard(work = work, onClick = { onWorkClick(work) })
                        }
                    }
                }
            }

            sectionTab == "popular" || sectionTab == "newest" -> {
                val list = if (sectionTab == "popular") spotlight.popular else spotlight.newest
                if (list.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (isLoadingSpotlight) {
                            CircularProgressIndicator(color = CrimsonAccent)
                        } else {
                            Text(
                                text = "Sélection indisponible pour le moment.",
                                color = TextMuted,
                                fontSize = 14.sp
                            )
                        }
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        items(list, key = { it.id }) { work ->
                            SpotlightPosterCard(
                                work = work,
                                badgeLabel = if (sectionTab == "popular") "Populaire" else "Nouveau",
                                onClick = { onWorkClick(work) },
                                modifier = Modifier.fillMaxWidth()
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
                            color = if (active) Color(0x33E11D48) else ObsidianSurface,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.border(
                                1.dp,
                                if (active) CrimsonBright else ObsidianBorder,
                                RoundedCornerShape(8.dp)
                            )
                        ) {
                            Text(
                                text = label,
                                color = if (active) Color.White else TextMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                    items(periodOptions) { (key, label) ->
                        val active = selectedPeriod == key
                        if (key != "all" || selectedPeriod != "all") {
                            Surface(
                                onClick = { onPeriodSelect(if (active) "all" else key) },
                                color = if (active) Color(0x3338BDF8) else ObsidianSurface,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.border(
                                    1.dp,
                                    if (active) Color(0xFF38BDF8) else ObsidianBorder,
                                    RoundedCornerShape(8.dp)
                                )
                            ) {
                                Text(
                                    text = label,
                                    color = if (active) Color(0xFFBAE6FD) else TextMuted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                    items(langOptions) { (key, label) ->
                        if (key != "all" || selectedLangFilter != "all") {
                            val active = selectedLangFilter == key
                            Surface(
                                onClick = { onLangFilterSelect(if (active) "all" else key) },
                                color = if (active) Color(0x33A855F7) else ObsidianSurface,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.border(
                                    1.dp,
                                    if (active) Color(0xFFA855F7) else ObsidianBorder,
                                    RoundedCornerShape(8.dp)
                                )
                            ) {
                                Text(
                                    text = label,
                                    color = if (active) Color(0xFFE9D5FF) else TextMuted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                    if (availableGenres.isNotEmpty()) {
                        items(availableGenres) { genre ->
                            val active = selectedGenre == genre
                            Surface(
                                onClick = { onGenreSelect(if (active) "Tous" else genre) },
                                color = if (active) Color(0x3310B981) else ObsidianSurface,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.border(
                                    1.dp,
                                    if (active) Color(0xFF34D399) else ObsidianBorder,
                                    RoundedCornerShape(8.dp)
                                )
                            ) {
                                Text(
                                    text = genre,
                                    color = if (active) Color(0xFFA7F3D0) else TextMuted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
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
                            color = if (active) CrimsonAccent else ObsidianSurface,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.border(
                                1.dp,
                                if (active) CrimsonAccent else ObsidianBorder,
                                RoundedCornerShape(8.dp)
                            )
                        ) {
                            Text(
                                text = letter,
                                color = if (active) Color.White else TextMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                if (filteredAtoZ.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "Aucun animé ne correspond à ces filtres.",
                            color = TextMuted,
                            fontSize = 14.sp
                        )
                    }
                } else if (isListView) {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        items(filteredAtoZ, key = { it.id }) { work ->
                            WorkCompactRow(work = work, onClick = { onWorkClick(work) })
                        }
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 148.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        items(filteredAtoZ, key = { it.id }) { work ->
                            WorkCatalogCard(work = work, onClick = { onWorkClick(work) })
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
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    badgeCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        color = Color.Transparent,
        shape = RoundedCornerShape(18.dp),
        modifier = modifier
            .tactilePressScale(interactionSource, pressedScale = 0.95f)
            .clip(RoundedCornerShape(18.dp))
            .then(
                if (selected) {
                    Modifier
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(Color(0x3BE11D48), Color(0x28A855F7))
                            )
                        )
                        .border(
                            1.dp,
                            Brush.horizontalGradient(
                                colors = listOf(Color(0x88F43F5E), Color(0x5538BDF8))
                            ),
                            RoundedCornerShape(18.dp)
                        )
                } else {
                    Modifier
                }
            )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BadgedBox(
                badge = {
                    if (badgeCount > 0) {
                        Badge(containerColor = CrimsonAccent) {
                            Text("$badgeCount", color = Color.White, fontSize = 9.sp)
                        }
                    }
                }
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = if (selected) CrimsonBright else TextSubtle,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                color = if (selected) Color.White else TextMuted,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DiscoverOverviewContent(
    spotlight: DiscoverySpotlight,
    watchHistory: List<WatchHistoryEntity> = emptyList(),
    worksById: Map<String, GroupedWork> = emptyMap(),
    isLoadingSpotlight: Boolean,
    totalCatalogCount: Int,
    onOpenPopular: () -> Unit,
    onOpenNewest: () -> Unit,
    onOpenCatalog: () -> Unit,
    onWorkClick: (GroupedWork) -> Unit
) {
    val featured = spotlight.popular.firstOrNull() ?: spotlight.newest.firstOrNull()

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(20.dp),
        contentPadding = PaddingValues(bottom = 28.dp)
    ) {
        if (featured != null) {
            item {
                FeaturedSpotlightHero(work = featured, onClick = { onWorkClick(featured) })
            }
        }

        if (watchHistory.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(4.dp)
                                .height(18.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(Color(0xFF38BDF8), CrimsonBright)
                                    )
                                )
                        )
                        Text(
                            text = "Reprendre la lecture",
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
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
                            ContinueWatchingCard(
                                entry = hist,
                                fallbackPosterUrl = targetWork.posterUrl,
                                onClick = { onWorkClick(targetWork) }
                            )
                        }
                    }
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionHeaderRow(
                    title = "Populaires du moment",
                    onSeeAll = onOpenPopular
                )
                when {
                    spotlight.popular.isNotEmpty() -> {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(spotlight.popular, key = { it.id }) { work ->
                                SpotlightPosterCard(
                                    work = work,
                                    badgeLabel = null,
                                    onClick = { onWorkClick(work) },
                                    modifier = Modifier.width(134.dp)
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
                            CircularProgressIndicator(color = CrimsonAccent, modifier = Modifier.size(24.dp))
                        }
                    }
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionHeaderRow(
                    title = "Nouveautés",
                    onSeeAll = onOpenNewest
                )
                if (spotlight.newest.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(spotlight.newest, key = { it.id }) { work ->
                            SpotlightPosterCard(
                                work = work,
                                badgeLabel = "Récent",
                                onClick = { onWorkClick(work) },
                                modifier = Modifier.width(134.dp)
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
                    color = ObsidianSurface,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .tactilePressScale(catInteraction)
                        .border(
                            1.dp,
                            Brush.horizontalGradient(
                                colors = listOf(Color(0x66E11D48), ObsidianBorder, Color(0x5538BDF8))
                            ),
                            RoundedCornerShape(18.dp)
                        )
                ) {
                    Row(
                        modifier = Modifier
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(Color(0x1EE11D48), Color.Transparent)
                                )
                            )
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Catalogue complet A–Z",
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Black
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = "$totalCatalogCount animés classés de A à Z",
                                color = TextMuted,
                                fontSize = 12.sp
                            )
                        }
                        Surface(
                            color = CrimsonAccent,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = "Parcourir",
                                color = Color.White,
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

@Composable
private fun SectionHeaderRow(title: String, onSeeAll: () -> Unit) {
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
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(CrimsonBright, Color(0xFFA855F7))
                        )
                    )
            )
            Text(
                text = title,
                color = Color.White,
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }
        TextButton(onClick = onSeeAll, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
            Text(
                text = "Tout voir →",
                color = CrimsonBright,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun FeaturedSpotlightHero(
    work: GroupedWork,
    onClick: () -> Unit
) {
    val ctx = LocalContext.current
    val heroImg = work.backdropUrl.ifBlank { work.posterUrl }
    val aura = remember(work.id, work.genres) { resolveAnimeAura(work.id, work.genres) }
    val interactionSource = remember { MutableInteractionSource() }

    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        color = ObsidianSurface,
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(236.dp)
            .tactilePressScale(interactionSource, pressedScale = 0.98f)
            .border(
                1.2.dp,
                Brush.linearGradient(
                    colors = listOf(aura.primary.copy(alpha = 0.72f), ObsidianBorder, aura.secondary.copy(alpha = 0.55f))
                ),
                RoundedCornerShape(22.dp)
            )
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
                                colors = listOf(aura.surfaceTint, ObsidianSurface)
                            )
                        )
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0x1A08090C),
                                Color(0x9908090C),
                                Color(0xFA08090C)
                            )
                        )
                    )
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                aura.glow.copy(alpha = 0.24f),
                                Color.Transparent
                            )
                        )
                    )
            )

            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                NeonTagBadge(
                    text = "À LA UNE · TENDANCE",
                    accentColor = aura.primary,
                    containerColor = Color(0xDD0A0C12)
                )
                if (work.rating > 0.0) {
                    NeonTagBadge(
                        text = "★ ${work.rating}",
                        accentColor = Color(0xFFFBBF24),
                        containerColor = Color(0xDD0A0C12)
                    )
                }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(16.dp)
            ) {
                Text(
                    text = work.titreSerie,
                    color = Color.White,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (work.genres.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        work.genres.take(2).forEach { g ->
                            Surface(
                                color = Color(0x99121623),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.border(0.6.dp, Color(0x44FFFFFF), RoundedCornerShape(6.dp))
                            ) {
                                Text(
                                    text = g,
                                    color = Color(0xFFE4E4E7),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val meta = buildString {
                        append("${work.releaseYear}")
                        append(" · ${work.seasons.size} saison(s)")
                    }
                    Text(
                        text = meta,
                        color = Color(0xFFCBD5E1),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Surface(
                        color = Color.Transparent,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(CrimsonAccent, aura.primary)
                                )
                            )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Regarder",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SpotlightPosterCard(
    work: GroupedWork,
    badgeLabel: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current
    val aura = remember(work.id, work.genres) { resolveAnimeAura(work.id, work.genres) }
    val interactionSource = remember { MutableInteractionSource() }

    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        color = ObsidianSurface,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .tactilePressScale(interactionSource)
            .border(
                1.dp,
                Brush.verticalGradient(
                    colors = listOf(aura.primary.copy(alpha = 0.42f), ObsidianBorder)
                ),
                RoundedCornerShape(16.dp)
            )
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.70f)
                    .background(aura.surfaceTint),
                contentAlignment = Alignment.Center
            ) {
                if (work.posterUrl.isNotBlank()) {
                    AsyncImage(
                        model = remember(work.posterUrl) {
                            ImageRequest.Builder(ctx)
                                .data(work.posterUrl)
                                .size(320, 450)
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
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Black
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Transparent, Color(0xB808090C))
                            )
                        )
                )

                if (!badgeLabel.isNullOrBlank()) {
                    NeonTagBadge(
                        text = badgeLabel.uppercase(),
                        accentColor = aura.primary,
                        containerColor = Color(0xD808090C),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                    )
                }

                if (work.rating > 0.0) {
                    Surface(
                        color = Color(0xCC08090C),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(7.dp)
                            .border(0.7.dp, Color(0x66FBBF24), RoundedCornerShape(6.dp))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                Icons.Default.Star,
                                contentDescription = null,
                                tint = Color(0xFFFBBF24),
                                modifier = Modifier.size(10.dp)
                            )
                            Text(
                                text = "${work.rating}",
                                color = Color(0xFFFBBF24),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                    }
                }
            }

            Column(modifier = Modifier.padding(10.dp)) {
                Text(
                    text = work.titreSerie,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "${work.releaseYear} · ${work.seasons.size} S",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun WorkCompactRow(
    work: GroupedWork,
    onClick: () -> Unit
) {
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
        color = ObsidianSurface,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .tactilePressScale(interactionSource, pressedScale = 0.98f)
            .border(1.dp, ObsidianBorder, RoundedCornerShape(14.dp))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val rowCtx = LocalContext.current
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(aura.surfaceTint, ObsidianSurfaceMuted)
                        )
                    )
                    .border(1.dp, aura.primary.copy(alpha = 0.55f), RoundedCornerShape(11.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (work.posterUrl.isNotBlank()) {
                    AsyncImage(
                        model = remember(work.posterUrl) {
                            ImageRequest.Builder(rowCtx)
                                .data(work.posterUrl)
                                .size(120, 160)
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
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = subtitle,
                    color = TextSubtle,
                    fontSize = 11.sp,
                    maxLines = 1
                )
            }

            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(aura.surfaceTint)
                    .border(0.8.dp, aura.primary.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = aura.primary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun WorkCatalogCard(
    work: GroupedWork,
    onClick: () -> Unit
) {
    val aura = remember(work.id, work.genres) { resolveAnimeAura(work.id, work.genres) }
    val interactionSource = remember { MutableInteractionSource() }
    val cachedCount = if (work.episodesCached) {
        maxOf(work.cachedEpisodesCount, work.episodes.size)
    } else 0

    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        color = ObsidianSurface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .tactilePressScale(interactionSource)
            .border(
                1.dp,
                Brush.verticalGradient(
                    colors = listOf(aura.primary.copy(alpha = 0.35f), ObsidianBorder)
                ),
                RoundedCornerShape(16.dp)
            )
    ) {
        Column(
            modifier = Modifier
                .background(
                    Brush.verticalGradient(
                        colors = listOf(aura.surfaceTint.copy(alpha = 0.45f), Color.Transparent)
                    )
                )
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val cardCtx = LocalContext.current
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(aura.surfaceTint)
                        .border(1.dp, aura.primary.copy(alpha = 0.6f), RoundedCornerShape(11.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    if (work.posterUrl.isNotBlank()) {
                        AsyncImage(
                            model = remember(work.posterUrl) {
                                ImageRequest.Builder(cardCtx)
                                    .data(work.posterUrl)
                                    .size(120, 160)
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

                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = aura.primary.copy(alpha = 0.8f),
                    modifier = Modifier.size(16.dp)
                )
            }

            Text(
                text = work.titreSerie,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = if (cachedCount > 0) {
                    "${work.releaseYear} · $cachedCount ép."
                } else {
                    "${work.releaseYear} · ${work.seasons.size} saison(s)"
                },
                color = TextSubtle,
                fontSize = 11.sp,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ContinueWatchingCard(
    entry: WatchHistoryEntity,
    fallbackPosterUrl: String,
    onClick: () -> Unit
) {
    val ctx = LocalContext.current
    val poster = entry.posterUrl.ifBlank { fallbackPosterUrl }
    val aura = remember(entry.workId) { resolveAnimeAura(entry.workId, emptyList()) }
    val interactionSource = remember { MutableInteractionSource() }
    val progressRatio = if (entry.durationMs > 0L) {
        (entry.positionMs.toFloat() / entry.durationMs.toFloat()).coerceIn(0.03f, 1f)
    } else 0f

    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        color = ObsidianSurface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .width(156.dp)
            .tactilePressScale(interactionSource)
            .border(
                1.dp,
                Brush.verticalGradient(
                    colors = listOf(Color(0x6638BDF8), ObsidianBorder)
                ),
                RoundedCornerShape(16.dp)
            )
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp)
                    .background(aura.surfaceTint),
                contentAlignment = Alignment.Center
            ) {
                if (poster.isNotBlank()) {
                    AsyncImage(
                        model = remember(poster) {
                            ImageRequest.Builder(ctx)
                                .data(poster)
                                .size(320, 200)
                                .crossfade(true)
                                .build()
                        },
                        contentDescription = entry.titreSerie,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(
                        text = entry.titreSerie.take(2).uppercase(),
                        color = aura.primary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Black
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color(0xCC08090C))
                            )
                        )
                )

                Surface(
                    color = Color(0xCC08090C),
                    shape = CircleShape,
                    modifier = Modifier
                        .size(34.dp)
                        .border(1.dp, Color(0x8838BDF8), CircleShape)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Reprendre",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Surface(
                    color = Color(0xDD08090C),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                ) {
                    Text(
                        text = "S${entry.seasonNumber.toString().padStart(2, '0')}E${entry.episodeNumber.toString().padStart(2, '0')}",
                        color = Color(0xFF7DD3FC),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }

                if (progressRatio > 0f) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .height(3.dp)
                            .background(Color(0x55FFFFFF))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(progressRatio)
                                .fillMaxHeight()
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(Color(0xFF38BDF8), CrimsonBright)
                                    )
                                )
                        )
                    }
                }
            }

            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                Text(
                    text = entry.titreSerie,
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (entry.episodeTitle.isNotBlank()) entry.episodeTitle else "Épisode ${entry.episodeNumber}",
                    color = TextMuted,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

