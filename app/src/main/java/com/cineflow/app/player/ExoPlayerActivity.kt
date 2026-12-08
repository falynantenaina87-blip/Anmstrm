package com.cineflow.app.player

import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.PlayerView
import com.cineflow.app.data.local.AppDatabase
import com.cineflow.app.data.local.PlaybackProgressDao
import com.cineflow.app.data.local.PlaybackProgressEntity
import com.cineflow.app.data.model.ResolvedLecteur
import com.cineflow.app.ui.icons.CineFlowIcons
import com.cineflow.app.worker.CineFlowDownloadService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.File

@OptIn(UnstableApi::class)
class ExoPlayerActivity : ComponentActivity() {
    private var exoPlayer: ExoPlayer? = null
    private var trackSelector: DefaultTrackSelector? = null
    private var progressDao: PlaybackProgressDao? = null
    private var currentEpisodeKey: String = ""
    private val jsonParser = Json { ignoreUnknownKeys = true; isLenient = true }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val playerColors = darkColorScheme(
            primary = Color(0xFFDC2626),
            background = Color.Black,
            surface = Color(0xFF18181B),
            onPrimary = Color.White,
            onBackground = Color.White,
            onSurface = Color.White
        )

        var fatalInitError: String? = null
        var title = ""
        var iframeUrl = ""
        var startInWebMode = true
        var isOffline = false
        var hasNextEpisode = false
        var activeServerId = ""
        var availableServers: List<ResolvedLecteur> = emptyList()
        var player: ExoPlayer? = null

        try {
            currentEpisodeKey = intent?.getStringExtra("EXTRA_EPISODE_KEY").orEmpty()
            title = intent?.getStringExtra("EXTRA_TITLE").orEmpty()
            val videoUrl = intent?.getStringExtra("EXTRA_VIDEO_URL").orEmpty()
            iframeUrl = intent?.getStringExtra("EXTRA_IFRAME_URL").orEmpty()
            val referer = intent?.getStringExtra("EXTRA_REFERER").orEmpty()
            val userAgent = intent?.getStringExtra("EXTRA_USER_AGENT")
                ?: "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
            val origin = intent?.getStringExtra("EXTRA_ORIGIN").orEmpty()
            val cookie = intent?.getStringExtra("EXTRA_COOKIE").orEmpty()
            hasNextEpisode = intent?.getBooleanExtra("EXTRA_HAS_NEXT", false) ?: false
            isOffline = intent?.getBooleanExtra("EXTRA_IS_OFFLINE", false) ?: false

            val hasLocalDiskFile = isOffline && videoUrl.isNotBlank() &&
                !videoUrl.startsWith("http", ignoreCase = true) &&
                File(videoUrl.removePrefix("file://")).let { it.exists() && it.length() > 0L }

            val offlineDownload = if (isOffline && !hasLocalDiskFile && currentEpisodeKey.isNotBlank()) {
                runCatching { CineFlowDownloadService.getExistingDownload(this, currentEpisodeKey) }.getOrNull()
            } else {
                null
            }
            val effectiveOfflineUrl = if (hasLocalDiskFile) {
                videoUrl
            } else {
                offlineDownload?.request?.uri?.toString()?.takeIf { it.isNotBlank() } ?: videoUrl
            }

            startInWebMode = if (isOffline) {
                false
            } else {
                (intent?.getBooleanExtra("EXTRA_USE_WEB_PLAYER", false) ?: false) || videoUrl.isBlank()
            }
            activeServerId = intent?.getStringExtra("EXTRA_ACTIVE_SERVER_ID").orEmpty()
            val serversJson = intent?.getStringExtra("EXTRA_SERVERS_JSON").orEmpty()
            availableServers = runCatching {
                if (serversJson.isNotBlank()) jsonParser.decodeFromString<List<ResolvedLecteur>>(serversJson)
                else emptyList()
            }.getOrDefault(emptyList())

            if (!startInWebMode && (effectiveOfflineUrl.isNotBlank() || offlineDownload != null)) {
                val dao = runCatching {
                    AppDatabase.getDatabase(applicationContext).playbackProgressDao()
                }.getOrNull()
                progressDao = dao

                val selector = runCatching { DefaultTrackSelector(this) }.getOrNull()
                trackSelector = selector

                if (selector != null) {
                    player = runCatching {
                        buildExoPlayer(
                            url = effectiveOfflineUrl,
                            referer = referer,
                            userAgent = userAgent,
                            origin = origin,
                            cookie = cookie,
                            isOffline = isOffline,
                            episodeKey = currentEpisodeKey,
                            offlineDownload = offlineDownload,
                            selector = selector
                        )
                    }.getOrNull()
                }
                exoPlayer = player

                if (player != null && dao != null) {
                    val activePlayer = player
                    lifecycleScope.launch {
                        val saved = runCatching { dao.getProgress(currentEpisodeKey) }.getOrNull()
                        if (saved != null && saved.positionMs > 5_000L && saved.positionMs < saved.durationMs - 10_000L) {
                            activePlayer.seekTo(saved.positionMs)
                        }
                        repeatOnLifecycle(Lifecycle.State.STARTED) {
                            while (true) {
                                if (activePlayer.isPlaying && activePlayer.duration > 0 && currentEpisodeKey.isNotBlank()) {
                                    runCatching {
                                        dao.saveProgress(
                                            PlaybackProgressEntity(
                                                episodeKey = currentEpisodeKey,
                                                positionMs = activePlayer.currentPosition,
                                                durationMs = activePlayer.duration
                                            )
                                        )
                                    }
                                }
                                delay(5_000L)
                            }
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            fatalInitError = t.localizedMessage ?: t.javaClass.simpleName
        }

        setContent {
            MaterialTheme(colorScheme = playerColors) {
                if (fatalInitError != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "Impossible d'ouvrir le lecteur : $fatalInitError",
                                color = Color(0xFFFCA5A5),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            OutlinedButton(onClick = { finish() }) {
                                Text("Retour", color = Color.White)
                            }
                        }
                    }
                } else {
                    NativePlayerOverlayScreen(
                        title = title,
                        player = player,
                        initialIframeUrl = iframeUrl,
                        initialWebMode = startInWebMode || (!isOffline && player == null),
                        isOffline = isOffline,
                        trackSelector = trackSelector,
                        hasNextEpisode = hasNextEpisode,
                        availableServers = availableServers,
                        initialServerId = activeServerId,
                        onSetLandscape = { landscape ->
                            requestedOrientation = if (landscape) {
                                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                            } else {
                                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                            }
                        },
                        onBack = { finish() },
                        onNextEpisode = {
                            setResult(RESULT_OK)
                            finish()
                        }
                    )
                }
            }
        }

        window.decorView.post {
            runCatching { enableImmersiveFullscreen() }
        }
    }

    override fun onStop() {
        super.onStop()
        val player = exoPlayer ?: return
        val dao = progressDao ?: return
        if (currentEpisodeKey.isNotBlank() && player.duration > 0) {
            val pos = player.currentPosition
            val dur = player.duration
            lifecycleScope.launch(Dispatchers.IO) {
                runCatching {
                    dao.saveProgress(
                        PlaybackProgressEntity(
                            episodeKey = currentEpisodeKey,
                            positionMs = pos,
                            durationMs = dur
                        )
                    )
                }
            }
        }
    }

    private fun buildExoPlayer(
        url: String,
        referer: String,
        userAgent: String,
        origin: String,
        cookie: String,
        isOffline: Boolean,
        episodeKey: String,
        offlineDownload: Download?,
        selector: DefaultTrackSelector
    ): ExoPlayer {
        val headers = buildMap {
            if (referer.isNotBlank()) put("Referer", referer)
            if (origin.isNotBlank()) put("Origin", origin)
            if (cookie.isNotBlank()) put("Cookie", cookie)
        }

        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(userAgent)
            .setDefaultRequestProperties(headers)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(15_000)
            .setAllowCrossProtocolRedirects(true)

        val upstreamFactory = DefaultDataSource.Factory(this, httpFactory)

        val isLocalDiskFile = isOffline && url.isNotBlank() &&
            !url.startsWith("http", ignoreCase = true) &&
            File(url.removePrefix("file://")).let { it.exists() && it.length() > 0L }

        val dataSourceFactory = if (isOffline && !isLocalDiskFile) {
            val resilientUpstream = DefaultDataSource.Factory(
                this,
                CineFlowDownloadService.buildResilientDataSourceFactory(this)
            )
            CacheDataSource.Factory()
                .setCache(CineFlowDownloadService.getDownloadCache(this))
                .setUpstreamDataSourceFactory(resilientUpstream)
                .setCacheWriteDataSinkFactory(null)
        } else {
            upstreamFactory
        }

        val mediaItem: MediaItem = if (isOffline && offlineDownload != null) {
            val baseItem = offlineDownload.request.toMediaItem()
            val reqUri = offlineDownload.request.uri.toString()
            val existingMime = baseItem.localConfiguration?.mimeType
            val inferredMime = when {
                existingMime != null -> existingMime
                reqUri.contains(".m3u8", ignoreCase = true) -> MimeTypes.APPLICATION_M3U8
                reqUri.contains(".mpd", ignoreCase = true) -> MimeTypes.APPLICATION_MPD
                else -> null
            }
            val needsCustomKey = baseItem.localConfiguration?.customCacheKey == null &&
                inferredMime != MimeTypes.APPLICATION_M3U8 &&
                inferredMime != MimeTypes.APPLICATION_MPD &&
                episodeKey.isNotBlank()

            if (inferredMime != existingMime || needsCustomKey) {
                baseItem.buildUpon().apply {
                    if (inferredMime != null) setMimeType(inferredMime)
                    if (needsCustomKey) setCustomCacheKey(episodeKey)
                }.build()
            } else {
                baseItem
            }
        } else {
            val resolvedUri = if (isOffline && url.isNotBlank() && !url.startsWith("http", ignoreCase = true) && !url.startsWith("file://", ignoreCase = true)) {
                val localFile = File(url)
                if (localFile.exists()) Uri.fromFile(localFile) else Uri.parse(url)
            } else {
                Uri.parse(url)
            }
            val mediaItemBuilder = MediaItem.Builder().setUri(resolvedUri)
            when {
                url.contains(".m3u8", ignoreCase = true) -> mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
                url.contains(".mpd", ignoreCase = true) -> mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_MPD)
                isOffline && episodeKey.isNotBlank() && !resolvedUri.scheme.equals("file", ignoreCase = true) ->
                    mediaItemBuilder.setCustomCacheKey(episodeKey)
            }
            mediaItemBuilder.build()
        }

        return ExoPlayer.Builder(this)
            .setTrackSelector(selector)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .build()
            .apply {
                setMediaItem(mediaItem)
                prepare()
                playWhenReady = true
            }
    }

    private fun enableImmersiveFullscreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let { controller ->
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                )
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        runCatching { exoPlayer?.release() }
        exoPlayer = null
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun NativePlayerOverlayScreen(
    title: String,
    player: ExoPlayer?,
    initialIframeUrl: String,
    initialWebMode: Boolean,
    isOffline: Boolean,
    trackSelector: DefaultTrackSelector?,
    hasNextEpisode: Boolean,
    availableServers: List<ResolvedLecteur>,
    initialServerId: String,
    onSetLandscape: (Boolean) -> Unit,
    onBack: () -> Unit,
    onNextEpisode: () -> Unit
) {
    val configuration = LocalConfiguration.current
    var isLandscape by remember {
        mutableStateOf(configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
    }
    LaunchedEffect(configuration.orientation) {
        isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var selectedQuality by remember { mutableStateOf("Auto") }
    var showQualityMenu by remember { mutableStateOf(false) }
    var showServerMenu by remember { mutableStateOf(false) }
    var currentIframeUrl by remember { mutableStateOf(initialIframeUrl) }
    var currentServerId by remember { mutableStateOf(initialServerId) }
    var reloadNonce by remember { mutableIntStateOf(0) }
    var useWebMode by remember { mutableStateOf(initialWebMode) }
    var playerErrorText by remember { mutableStateOf<String?>(null) }
    var isBuffering by remember { mutableStateOf(false) }
    var isWebLoading by remember { mutableStateOf(false) }
    var isVideoFullscreen by remember { mutableStateOf(false) }

    val speeds = listOf(0.5f, 1.0f, 1.25f, 1.5f, 2.0f)
    val qualities = listOf("Auto" to Int.MAX_VALUE, "1080p" to 1080, "720p" to 720, "480p" to 480)
    val activeServerLabel = remember(availableServers, currentServerId) {
        availableServers.firstOrNull { it.id == currentServerId }?.let {
            "${it.nomServeur} • ${it.langue.label}"
        }
    }

    DisposableEffect(player) {
        if (player == null) return@DisposableEffect onDispose {}
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    playerErrorText = null
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                if (currentIframeUrl.isNotBlank() && !isOffline) {
                    player.pause()
                    useWebMode = true
                } else {
                    playerErrorText = if (isOffline) {
                        "Vidéo hors-ligne introuvable ou incomplète dans le cache (${error.errorCodeName}). Essayez de retélécharger cet épisode."
                    } else {
                        error.localizedMessage ?: "Erreur de lecture du flux vidéo."
                    }
                }
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
        }
    }

    LaunchedEffect(useWebMode, isBuffering) {
        if (!useWebMode && isBuffering && player != null && currentIframeUrl.isNotBlank() && !isOffline) {
            delay(12_000L)
            if (!player.isPlaying && player.playbackState == Player.STATE_BUFFERING) {
                player.pause()
                useWebMode = true
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (useWebMode && currentIframeUrl.isNotBlank() && !isOffline) {
            LockedVideoWebPlayer(
                url = currentIframeUrl,
                reloadKey = reloadNonce,
                onLoadingChanged = { isWebLoading = it },
                onFullscreenChanged = { isVideoFullscreen = it },
                onReloadRequested = { reloadNonce++ },
                modifier = Modifier.fillMaxSize()
            )
            if (isWebLoading && !isVideoFullscreen) {
                LinearProgressIndicator(
                    color = Color(0xFFDC2626),
                    trackColor = Color(0x33FFFFFF),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .align(Alignment.TopCenter)
                )
            }
        } else if (playerErrorText != null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(24.dp)
                ) {
                    Text(
                        text = playerErrorText ?: "Impossible de lire ce flux.",
                        color = Color(0xFFFCA5A5),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (currentIframeUrl.isNotBlank() && !isOffline) {
                            Button(
                                onClick = {
                                    playerErrorText = null
                                    useWebMode = true
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                            ) {
                                Text("Ouvrir lecteur vidéo")
                            }
                        }
                        OutlinedButton(onClick = onBack) {
                            Text("Retour", color = Color.White)
                        }
                    }
                }
            }
        } else if (player != null) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        this.player = player
                        useController = true
                        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    }
                }
            )
        } else {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = if (isOffline) "Vidéo hors-ligne introuvable dans le cache local." else "Aucune source vidéo disponible.",
                        color = Color.White,
                        fontSize = 14.sp
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(onClick = onBack) {
                        Text("Retour", color = Color.White)
                    }
                }
            }
        }

        if (!isVideoFullscreen) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(Color(0x99000000))
                    .statusBarsPadding()
                    .displayCutoutPadding()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(0.85f)) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour", tint = Color.White)
                    }
                    Text(
                        text = title,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    modifier = Modifier
                        .weight(1.45f, fill = false)
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AssistChip(
                        onClick = {
                            val nextLandscape = !isLandscape
                            isLandscape = nextLandscape
                            onSetLandscape(nextLandscape)
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (isLandscape) CineFlowIcons.OrientationPortrait else CineFlowIcons.OrientationLandscape,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = {
                            Text(
                                text = if (isLandscape) "Portrait" else "Paysage",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    )

                    if (availableServers.isNotEmpty() && !isOffline) {
                        Box {
                            AssistChip(
                                onClick = { showServerMenu = true },
                                leadingIcon = { Icon(CineFlowIcons.Language, contentDescription = null, modifier = Modifier.size(15.dp)) },
                                label = {
                                    Text(
                                        text = activeServerLabel ?: "Serveurs (${availableServers.size})",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            )
                            DropdownMenu(expanded = showServerMenu, onDismissRequest = { showServerMenu = false }) {
                                availableServers.forEach { srv ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = "${srv.nomServeur} • ${srv.langue.label}",
                                                fontWeight = if (srv.id == currentServerId) FontWeight.Bold else FontWeight.Normal
                                            )
                                        },
                                        onClick = {
                                            showServerMenu = false
                                            val normalized = srv.urlIframe.trim().let { u ->
                                                if (u.startsWith("//")) "https:$u" else u
                                            }
                                            if (normalized.isNotBlank()) {
                                                player?.pause()
                                                currentServerId = srv.id
                                                currentIframeUrl = normalized
                                                useWebMode = true
                                                reloadNonce++
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    if (useWebMode && currentIframeUrl.isNotBlank()) {
                        IconButton(onClick = { reloadNonce++ }) {
                            Icon(Icons.Default.Refresh, contentDescription = "Recharger la vidéo", tint = Color.White)
                        }
                    }

                    if (!useWebMode && player != null && trackSelector != null) {
                        AssistChip(
                            onClick = {
                                val nextIdx = (speeds.indexOf(playbackSpeed) + 1) % speeds.size
                                playbackSpeed = speeds[nextIdx]
                                player.setPlaybackSpeed(playbackSpeed)
                            },
                            leadingIcon = { Icon(CineFlowIcons.Speed, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text("${playbackSpeed}x", fontWeight = FontWeight.Bold) }
                        )

                        Box {
                            AssistChip(
                                onClick = { showQualityMenu = true },
                                leadingIcon = { Icon(CineFlowIcons.Tune, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                label = { Text(selectedQuality, fontWeight = FontWeight.Bold) }
                            )
                            DropdownMenu(expanded = showQualityMenu, onDismissRequest = { showQualityMenu = false }) {
                                qualities.forEach { (label, maxHeight) ->
                                    DropdownMenuItem(
                                        text = { Text(label) },
                                        onClick = {
                                            selectedQuality = label
                                            showQualityMenu = false
                                            val builder = trackSelector.buildUponParameters()
                                            if (label == "Auto") {
                                                builder.clearVideoSizeConstraints()
                                            } else {
                                                builder.setMaxVideoSize(Int.MAX_VALUE, maxHeight)
                                            }
                                            trackSelector.parameters = builder.build()
                                        }
                                    )
                                }
                            }
                        }
                    }

                    if (hasNextEpisode) {
                        Button(
                            onClick = onNextEpisode,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Suivant", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(4.dp))
                            Icon(CineFlowIcons.SkipNext, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }
}

private fun extractRegistrableDomain(host: String): String {
    val clean = host.lowercase().trim()
    val parts = clean.split(".").filter { it.isNotBlank() }
    return if (parts.size >= 2) "${parts[parts.size - 2]}.${parts[parts.size - 1]}" else clean
}

/**
 * Lecteur WebView verrouillé exclusivement pour la lecture vidéo d'un lien iframe :
 * - Aucune barre d'adresse ni navigation libre vers d'autres sites
 * - Blocage des popups (window.open / onCreateWindow / boîtes JS) et des régies pub
 * - Gestion de onRenderProcessGone pour éviter qu'un crash du moteur Web ne ferme l'app
 * - Support natif du plein écran HTML5 vidéo (onShowCustomView / onHideCustomView)
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun LockedVideoWebPlayer(
    url: String,
    reloadKey: Int,
    onLoadingChanged: (Boolean) -> Unit,
    onFullscreenChanged: (Boolean) -> Unit,
    onReloadRequested: () -> Unit,
    modifier: Modifier = Modifier
) {
    val adDomains = remember {
        setOf(
            "doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "popads.net", "popcash.net", "adsterra.com", "exoclick.com",
            "propellerads.com", "juicyads.com", "adnxs.com", "trafficjunky.net",
            "mc.yandex.ru", "onclickalgo.com", "acscdn.com", "tsyndicate.com",
            "highperformanceformat.com", "realsrv.com", "clickadu.com", "hilltopads.net",
            "admaven.com", "monetag.com", "outbrain.com", "taboola.com"
        )
    }

    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var webInitError by remember(url, reloadKey) { mutableStateOf<String?>(null) }
    var customFullscreenView by remember(url, reloadKey) { mutableStateOf<View?>(null) }
    var customViewCallback by remember(url, reloadKey) { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }

    val antiPopupJs = remember {
        """
        (function() {
          try {
            window.open = function() { return null; };
            var anchors = document.querySelectorAll('a[target="_blank"]');
            for (var i = 0; i < anchors.length; i++) {
              anchors[i].removeAttribute('target');
            }
          } catch (e) {}
        })();
        """.trimIndent()
    }

    LaunchedEffect(url, reloadKey) {
        onLoadingChanged(true)
        onFullscreenChanged(false)
    }

    BackHandler(enabled = customFullscreenView != null) {
        runCatching { customViewCallback?.onCustomViewHidden() }
        customFullscreenView = null
        customViewCallback = null
        onFullscreenChanged(false)
    }

    DisposableEffect(url, reloadKey) {
        onDispose {
            runCatching { customViewCallback?.onCustomViewHidden() }
            customFullscreenView = null
            customViewCallback = null
            onFullscreenChanged(false)
            onLoadingChanged(false)
        }
    }

    if (webInitError != null) {
        Box(modifier = modifier.background(Color.Black).padding(24.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = webInitError ?: "Lecteur vidéo indisponible sur cet appareil.",
                    color = Color(0xFFFCA5A5),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = {
                        webInitError = null
                        onReloadRequested()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                ) {
                    Text("Réessayer")
                }
            }
        }
        return
    }

    Box(modifier = modifier.background(Color.Black)) {
        key(url, reloadKey) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    try {
                        val parsedHost = runCatching { Uri.parse(url).host.orEmpty() }.getOrDefault("")
                        val initialDomain = extractRegistrableDomain(parsedHost)
                        var initialPageLoaded = false
                        val allowedDomains = mutableSetOf<String>().apply {
                            if (initialDomain.isNotBlank()) add(initialDomain)
                        }

                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            setBackgroundColor(android.graphics.Color.BLACK)
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                mediaPlaybackRequiresUserGesture = false
                                setSupportMultipleWindows(false)
                                javaScriptCanOpenWindowsAutomatically = false
                                allowFileAccess = false
                                allowContentAccess = false
                                loadWithOverviewMode = true
                                useWideViewPort = true
                                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                val rawUa = userAgentString.orEmpty()
                                if (rawUa.isNotBlank()) {
                                    userAgentString = rawUa.replace("; wv)", ")").replace("Version/4.0 ", "")
                                }
                            }
                            runCatching {
                                CookieManager.getInstance().setAcceptCookie(true)
                                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            }
                            webChromeClient = object : WebChromeClient() {
                                override fun onCreateWindow(
                                    view: WebView?,
                                    isDialog: Boolean,
                                    isUserGesture: Boolean,
                                    resultMsg: Message?
                                ): Boolean = false

                                override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                                    result?.cancel()
                                    return true
                                }

                                override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                                    result?.cancel()
                                    return true
                                }

                                override fun onJsPrompt(
                                    view: WebView?,
                                    url: String?,
                                    message: String?,
                                    defaultValue: String?,
                                    result: JsPromptResult?
                                ): Boolean {
                                    result?.cancel()
                                    return true
                                }

                                override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                                    if (view == null) return
                                    mainHandler.post {
                                        runCatching { customViewCallback?.onCustomViewHidden() }
                                        customFullscreenView = view
                                        customViewCallback = callback
                                        onFullscreenChanged(true)
                                    }
                                }

                                override fun onHideCustomView() {
                                    mainHandler.post {
                                        customFullscreenView = null
                                        customViewCallback = null
                                        onFullscreenChanged(false)
                                    }
                                }
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val scheme = request?.url?.scheme?.lowercase().orEmpty()
                                    val host = request?.url?.host.orEmpty()
                                    if (scheme != "http" && scheme != "https") return true
                                    if (adDomains.any { host.contains(it, ignoreCase = true) }) return true

                                    if (request?.isForMainFrame == true) {
                                        val targetDomain = extractRegistrableDomain(host)
                                        if (!initialPageLoaded && targetDomain.isNotBlank()) {
                                            allowedDomains.add(targetDomain)
                                            return false
                                        }
                                        if (targetDomain.isNotBlank() && !allowedDomains.contains(targetDomain)) {
                                            return true
                                        }
                                    }
                                    return false
                                }

                                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                    super.onPageStarted(view, url, favicon)
                                    mainHandler.post { onLoadingChanged(true) }
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    initialPageLoaded = true
                                    mainHandler.post { onLoadingChanged(false) }
                                    runCatching { view?.evaluateJavascript(antiPopupJs, null) }
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?
                                ) {
                                    super.onReceivedError(view, request, error)
                                    if (request?.isForMainFrame == true) {
                                        mainHandler.post { onLoadingChanged(false) }
                                    }
                                }

                                override fun shouldInterceptRequest(
                                    view: WebView,
                                    request: WebResourceRequest
                                ): WebResourceResponse? {
                                    val host = request.url.host.orEmpty()
                                    if (adDomains.any { host.contains(it, ignoreCase = true) }) {
                                        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                                    }
                                    return super.shouldInterceptRequest(view, request)
                                }

                                override fun onRenderProcessGone(
                                    view: WebView?,
                                    detail: RenderProcessGoneDetail?
                                ): Boolean {
                                    mainHandler.post {
                                        onLoadingChanged(false)
                                        webInitError = "Le moteur vidéo a redémarré. Appuyez sur Réessayer ou changez de serveur."
                                    }
                                    return true
                                }
                            }
                            post { runCatching { loadUrl(url) } }
                        }
                    } catch (t: Throwable) {
                        mainHandler.post {
                            onLoadingChanged(false)
                            webInitError = t.localizedMessage ?: "Erreur d’initialisation du lecteur vidéo."
                        }
                        FrameLayout(ctx)
                    }
                },
                onRelease = { view ->
                    if (view is WebView) {
                        runCatching {
                            view.stopLoading()
                            view.webChromeClient = null
                            view.webViewClient = WebViewClient()
                            (view.parent as? ViewGroup)?.removeView(view)
                            view.removeAllViews()
                            view.destroy()
                        }
                    }
                }
            )
        }

        customFullscreenView?.let { fsView ->
            key(fsView) {
                AndroidView(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black),
                    factory = { ctx ->
                        FrameLayout(ctx).apply {
                            (fsView.parent as? ViewGroup)?.removeView(fsView)
                            addView(
                                fsView,
                                ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            )
                        }
                    },
                    onRelease = { container ->
                        runCatching { container.removeAllViews() }
                    }
                )
            }
        }
    }
}
