package com.cineflow.app.player

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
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
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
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
import com.cineflow.app.worker.CloudflareSessionStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class PlayerGestureSide {
    CONTRAST,
    VOLUME,
    SEEK
}

private fun formatSeekMs(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L) / 1000L)
    val hrs = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hrs > 0L) {
        String.format("%d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format("%02d:%02d", mins, secs)
    }
}

@OptIn(UnstableApi::class)
class ExoPlayerActivity : ComponentActivity() {
    private var exoPlayer: ExoPlayer? = null
    private var trackSelector: DefaultTrackSelector? = null
    private var progressDao: PlaybackProgressDao? = null
    private var currentEpisodeKey: String = ""
    private var activeWebPlayerView: WebView? = null
    private val jsonParser = Json { ignoreUnknownKeys = true; isLenient = true }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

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
        var initialReferer = ""
        var availableServers: List<ResolvedLecteur> = emptyList()
        var player: ExoPlayer? = null

        try {
            currentEpisodeKey = intent?.getStringExtra("EXTRA_EPISODE_KEY").orEmpty()
            title = intent?.getStringExtra("EXTRA_TITLE").orEmpty()
            val videoUrl = intent?.getStringExtra("EXTRA_VIDEO_URL").orEmpty()
            iframeUrl = intent?.getStringExtra("EXTRA_IFRAME_URL").orEmpty()
            val referer = intent?.getStringExtra("EXTRA_REFERER").orEmpty()
            initialReferer = referer
            val userAgent = intent?.getStringExtra("EXTRA_USER_AGENT")
                ?: "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
            val origin = intent?.getStringExtra("EXTRA_ORIGIN").orEmpty()
            val cookie = intent?.getStringExtra("EXTRA_COOKIE").orEmpty()
            hasNextEpisode = intent?.getBooleanExtra("EXTRA_HAS_NEXT", false) ?: false
            isOffline = intent?.getBooleanExtra("EXTRA_IS_OFFLINE", false) ?: false

            val hasLocalDiskFile = isOffline && isAllowedLocalOfflineFile(this, videoUrl)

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
                val appDb = runCatching { AppDatabase.getDatabase(applicationContext) }.getOrNull()
                val dao = appDb?.playbackProgressDao()
                val historyDao = appDb?.watchHistoryDao()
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
                                    val pos = activePlayer.currentPosition
                                    val dur = activePlayer.duration
                                    runCatching {
                                        dao.saveProgress(
                                            PlaybackProgressEntity(
                                                episodeKey = currentEpisodeKey,
                                                positionMs = pos,
                                                durationMs = dur
                                            )
                                        )
                                        historyDao?.updatePositionForEpisode(currentEpisodeKey, pos, dur)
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
                        initialReferer = initialReferer,
                        initialWebMode = startInWebMode || (!isOffline && player == null),
                        isOffline = isOffline,
                        trackSelector = trackSelector,
                        hasNextEpisode = hasNextEpisode,
                        availableServers = availableServers,
                        initialServerId = activeServerId,
                        onAdjustContrast = { brightnessFraction ->
                            runCatching {
                                val lp = window.attributes
                                lp.screenBrightness = brightnessFraction.coerceIn(0.01f, 1.0f)
                                window.attributes = lp
                            }
                        },
                        readInitialContrast = {
                            val current = window.attributes.screenBrightness
                            if (current >= 0f) {
                                current.coerceIn(0.01f, 1.0f)
                            } else {
                                val sys = runCatching {
                                    Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
                                }.getOrDefault(128)
                                (sys / 255f).coerceIn(0.05f, 1.0f)
                            }
                        },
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
                        },
                        onWebViewBound = { wv -> activeWebPlayerView = wv }
                    )
                }
            }
        }

        window.decorView.post {
            runCatching { enableImmersiveFullscreen() }
        }
    }

    override fun onResume() {
        super.onResume()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        runCatching { enableImmersiveFullscreen() }
        runCatching {
            activeWebPlayerView?.resumeTimers()
            activeWebPlayerView?.onResume()
        }
    }

    override fun onPause() {
        super.onPause()
        runCatching {
            exoPlayer?.playWhenReady = false
            exoPlayer?.pause()
        }
        runCatching {
            activeWebPlayerView?.onPause()
            activeWebPlayerView?.pauseTimers()
            activeWebPlayerView?.evaluateJavascript(
                "try { document.querySelectorAll('video, audio').forEach(function(v){ v.pause(); }); } catch(e){}",
                null
            )
        }
    }

    override fun onStop() {
        super.onStop()
        runCatching {
            exoPlayer?.playWhenReady = false
            exoPlayer?.pause()
        }
        runCatching {
            activeWebPlayerView?.onPause()
            activeWebPlayerView?.pauseTimers()
            activeWebPlayerView?.evaluateJavascript(
                "try { document.querySelectorAll('video, audio').forEach(function(v){ v.pause(); }); } catch(e){}",
                null
            )
        }
        val player = exoPlayer ?: return
        val dao = progressDao ?: return
        if (currentEpisodeKey.isNotBlank() && player.duration > 0) {
            val pos = player.currentPosition
            val dur = player.duration
            val historyDao = runCatching { AppDatabase.getDatabase(applicationContext).watchHistoryDao() }.getOrNull()
            lifecycleScope.launch(Dispatchers.IO) {
                runCatching {
                    dao.saveProgress(
                        PlaybackProgressEntity(
                            episodeKey = currentEpisodeKey,
                            positionMs = pos,
                            durationMs = dur
                        )
                    )
                    historyDao?.updatePositionForEpisode(currentEpisodeKey, pos, dur)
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

        val isLocalDiskFile = isOffline && isAllowedLocalOfflineFile(this, url)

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
            val resolvedUri = if (isOffline && isAllowedLocalOfflineFile(this, url)) {
                val localFile = File(url.removePrefix("file://")).canonicalFile
                Uri.fromFile(localFile)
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

    private fun isAllowedLocalOfflineFile(context: Context, rawPath: String): Boolean {
        val cleaned = rawPath.trim()
        if (cleaned.isBlank() || cleaned.startsWith("http", ignoreCase = true)) return false
        val filePath = cleaned.removePrefix("file://")
        return runCatching {
            val candidate = File(filePath).canonicalFile
            if (!candidate.exists() || candidate.length() <= 0L) return@runCatching false
            val allowedRoots = listOfNotNull(
                runCatching { context.filesDir.canonicalPath }.getOrNull(),
                runCatching { context.cacheDir.canonicalPath }.getOrNull(),
                runCatching { context.getExternalFilesDir(null)?.canonicalPath }.getOrNull()
            )
            allowedRoots.any { root ->
                candidate.path.startsWith(root + File.separator)
            }
        }.getOrDefault(false)
    }

    override fun onDestroy() {
        runCatching { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        super.onDestroy()
        runCatching {
            exoPlayer?.stop()
            exoPlayer?.release()
        }
        exoPlayer = null
        runCatching {
            activeWebPlayerView?.stopLoading()
            activeWebPlayerView?.loadUrl("about:blank")
            activeWebPlayerView?.destroy()
        }
        activeWebPlayerView = null
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun NativePlayerOverlayScreen(
    title: String,
    player: ExoPlayer?,
    initialIframeUrl: String,
    initialReferer: String = "",
    initialWebMode: Boolean,
    isOffline: Boolean,
    trackSelector: DefaultTrackSelector?,
    hasNextEpisode: Boolean,
    availableServers: List<ResolvedLecteur>,
    initialServerId: String,
    onAdjustContrast: (Float) -> Unit,
    readInitialContrast: () -> Float,
    onSetLandscape: (Boolean) -> Unit,
    onBack: () -> Unit,
    onNextEpisode: () -> Unit,
    onWebViewBound: (WebView?) -> Unit = {}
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

    // Barre supérieure non permanente : synchronisée avec le contrôleur PlayerView ou auto-masquée en mode Web
    var controlsVisible by remember { mutableStateOf(true) }
    var webControlsTimerNonce by remember { mutableIntStateOf(0) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }

    // Verrouillage tactile de l'écran et lecture rapide ×2 par appui maintenu
    var isLocked by remember { mutableStateOf(false) }
    var showUnlockOverlay by remember { mutableStateOf(false) }
    var lockHintNonce by remember { mutableIntStateOf(0) }
    var isHolding2x by remember { mutableStateOf(false) }
    val latestIsLocked = rememberUpdatedState(isLocked)
    val latestPlaybackSpeed = rememberUpdatedState(playbackSpeed)
    val latestControlsVisible = rememberUpdatedState(controlsVisible)

    // HUD gestuel Volume (droite) / Contraste-Luminosité (gauche) / Avance-Retour (horizontal)
    var gestureHudSide by remember { mutableStateOf<PlayerGestureSide?>(null) }
    var gestureHudPercent by remember { mutableIntStateOf(0) }
    var gestureSeekDeltaSec by remember { mutableIntStateOf(0) }
    var gestureSeekTargetMs by remember { mutableLongStateOf(0L) }
    var gestureSeekDurationMs by remember { mutableLongStateOf(0L) }
    var gestureHudNonce by remember { mutableIntStateOf(0) }
    var introSkippedManually by remember { mutableStateOf(false) }
    var showSkipIntro by remember { mutableStateOf(false) }

    BackHandler(enabled = isLocked) {
        showUnlockOverlay = true
        lockHintNonce++
    }

    LaunchedEffect(isLocked, showUnlockOverlay, lockHintNonce) {
        if (isLocked && showUnlockOverlay) {
            delay(2_600L)
            showUnlockOverlay = false
        } else if (!isLocked) {
            showUnlockOverlay = false
        }
    }

    LaunchedEffect(isLocked) {
        if (isLocked) {
            showQualityMenu = false
            showServerMenu = false
            controlsVisible = false
            playerViewRef?.hideController()
            if (isHolding2x && player != null) {
                isHolding2x = false
                runCatching { player.setPlaybackSpeed(playbackSpeed) }
            }
        }
    }

    LaunchedEffect(player, useWebMode, introSkippedManually) {
        if (player == null || useWebMode || introSkippedManually) {
            showSkipIntro = false
            return@LaunchedEffect
        }
        while (true) {
            val pos = player.currentPosition
            val dur = player.duration
            showSkipIntro = dur > 95_000L && pos in 0L..240_000L
            if (pos > 240_000L) break
            delay(1_000L)
        }
    }

    val speeds = listOf(0.5f, 1.0f, 1.25f, 1.5f, 2.0f)
    val qualities = listOf("Auto" to Int.MAX_VALUE, "1080p" to 1080, "720p" to 720, "480p" to 480)
    val activeServerLabel = remember(availableServers, currentServerId) {
        availableServers.firstOrNull { it.id == currentServerId }?.let {
            "${it.nomServeur} • ${it.langue.label}"
        }
    }

    LaunchedEffect(useWebMode, controlsVisible, webControlsTimerNonce, showServerMenu) {
        if (useWebMode && controlsVisible && !showServerMenu) {
            delay(3_500L)
            if (!showServerMenu) {
                controlsVisible = false
            }
        }
    }

    LaunchedEffect(showQualityMenu, showServerMenu) {
        if (!useWebMode && (showQualityMenu || showServerMenu)) {
            playerViewRef?.showController()
        }
    }

    LaunchedEffect(gestureHudNonce) {
        if (gestureHudSide != null) {
            delay(950L)
            gestureHudSide = null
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
                initialReferer = initialReferer,
                reloadKey = reloadNonce,
                onLoadingChanged = { isWebLoading = it },
                onFullscreenChanged = { isVideoFullscreen = it },
                onReloadRequested = { reloadNonce++ },
                onWebViewBound = onWebViewBound,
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
                    val audioManager = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                    val maxVolume = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
                    val touchSlop = maxOf(ViewConfiguration.get(ctx).scaledTouchSlop, 22)
                    val density = ctx.resources.displayMetrics.density
                    val holdHandler = Handler(Looper.getMainLooper())

                    var downX = 0f
                    var downY = 0f
                    var isDragging = false
                    var dragSide: PlayerGestureSide? = null
                    var startContrast = 0.5f
                    var startVolRatio = 0.5f
                    var startSeekPosMs = 0L
                    var seekDurationMs = 0L
                    var pendingSeekTargetMs = 0L
                    var inDeadZone = false
                    var holdActivated = false
                    var speedBeforeHold = 1.0f
                    var pendingHoldRunnable: Runnable? = null

                    PlayerView(ctx).apply {
                        playerViewRef = this
                        this.player = player
                        useController = !latestIsLocked.value
                        keepScreenOn = true
                        controllerShowTimeoutMs = 3_000
                        controllerHideOnTouch = true
                        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                        setControllerVisibilityListener(
                            PlayerView.ControllerVisibilityListener { visibility ->
                                controlsVisible = (visibility == View.VISIBLE)
                            }
                        )

                        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                            override fun onViewAttachedToWindow(v: View) = Unit
                            override fun onViewDetachedFromWindow(v: View) {
                                pendingHoldRunnable?.let { holdHandler.removeCallbacks(it) }
                                pendingHoldRunnable = null
                                if (holdActivated) {
                                    holdActivated = false
                                    isHolding2x = false
                                    runCatching { player.setPlaybackSpeed(speedBeforeHold) }
                                }
                            }
                        })

                        setOnTouchListener { v, event ->
                            if (latestIsLocked.value) {
                                pendingHoldRunnable?.let { holdHandler.removeCallbacks(it) }
                                pendingHoldRunnable = null
                                isDragging = false
                                dragSide = null
                                if (holdActivated) {
                                    holdActivated = false
                                    isHolding2x = false
                                    runCatching { player.setPlaybackSpeed(speedBeforeHold) }
                                }
                                return@setOnTouchListener true
                            }

                            val w = v.width.toFloat().coerceAtLeast(1f)
                            val h = v.height.toFloat().coerceAtLeast(1f)
                            // Zones mortes haut et bas : protègent contre les gestes système (notifications, barre de navigation)
                            val topDeadPx = maxOf(h * 0.18f, 56f * density).coerceAtMost(h * 0.28f)
                            val bottomDeadPx = maxOf(h * 0.18f, 56f * density).coerceAtMost(h * 0.28f)

                            when (event.actionMasked) {
                                MotionEvent.ACTION_DOWN -> {
                                    downX = event.x
                                    downY = event.y
                                    isDragging = false
                                    dragSide = null
                                    holdActivated = false
                                    pendingHoldRunnable?.let { holdHandler.removeCallbacks(it) }
                                    pendingHoldRunnable = null

                                    inDeadZone = downY < topDeadPx || downY > (h - bottomDeadPx)
                                    if (inDeadZone) {
                                        // En bas, si les contrôles sont visibles, laisser les clics sur la barre de progression
                                        if (latestControlsVisible.value && downY > (h - bottomDeadPx)) {
                                            false
                                        } else {
                                            true
                                        }
                                    } else {
                                        speedBeforeHold = latestPlaybackSpeed.value
                                        val runnable = Runnable {
                                            if (!isDragging && !latestIsLocked.value && !inDeadZone) {
                                                holdActivated = true
                                                isHolding2x = true
                                                runCatching { player.setPlaybackSpeed(2.0f) }
                                                runCatching { v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }
                                            }
                                        }
                                        pendingHoldRunnable = runnable
                                        holdHandler.postDelayed(runnable, 320L)
                                        false
                                    }
                                }

                                MotionEvent.ACTION_MOVE -> {
                                    if (inDeadZone) {
                                        return@setOnTouchListener !(latestControlsVisible.value && downY > (h - bottomDeadPx))
                                    }
                                    if (holdActivated) {
                                        return@setOnTouchListener true
                                    }
                                    val dx = event.x - downX
                                    val dy = event.y - downY
                                    if (abs(dx) > touchSlop * 0.8f || abs(dy) > touchSlop * 0.8f) {
                                        pendingHoldRunnable?.let { holdHandler.removeCallbacks(it) }
                                        pendingHoldRunnable = null
                                    }
                                    val inGestureVerticalZone = downY >= topDeadPx && downY <= (h - bottomDeadPx)

                                    if (!isDragging && inGestureVerticalZone) {
                                        if (abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.15f && player.duration > 0L) {
                                            isDragging = true
                                            dragSide = PlayerGestureSide.SEEK
                                            startSeekPosMs = player.currentPosition.coerceAtLeast(0L)
                                            seekDurationMs = player.duration.coerceAtLeast(1L)
                                            pendingSeekTargetMs = startSeekPosMs
                                        } else if (abs(dy) > touchSlop && abs(dy) > abs(dx) * 1.15f) {
                                            isDragging = true
                                            dragSide = if (downX < w * 0.5f) {
                                                PlayerGestureSide.CONTRAST
                                            } else {
                                                PlayerGestureSide.VOLUME
                                            }
                                            if (dragSide == PlayerGestureSide.CONTRAST) {
                                                startContrast = readInitialContrast()
                                            } else {
                                                val curVol = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
                                                startVolRatio = (curVol.toFloat() / maxVolume.toFloat()).coerceIn(0f, 1f)
                                            }
                                        }
                                    }

                                    if (isDragging && dragSide != null) {
                                        if (dragSide == PlayerGestureSide.SEEK) {
                                            val fullSweepMs = 90_000f
                                            val rawDeltaMs = ((dx / w) * fullSweepMs).toLong()
                                            val maxTarget = (seekDurationMs - 1_000L).coerceAtLeast(0L)
                                            val targetMs = (startSeekPosMs + rawDeltaMs).coerceIn(0L, maxTarget)
                                            pendingSeekTargetMs = targetMs
                                            gestureHudSide = PlayerGestureSide.SEEK
                                            gestureSeekDeltaSec = ((targetMs - startSeekPosMs) / 1000L).toInt()
                                            gestureSeekTargetMs = targetMs
                                            gestureSeekDurationMs = seekDurationMs
                                            gestureHudPercent = ((targetMs.toFloat() / seekDurationMs.toFloat()) * 100f)
                                                .roundToInt()
                                                .coerceIn(0, 100)
                                            gestureHudNonce++
                                        } else {
                                            val deltaRatio = -dy / (h * 0.62f)
                                            if (dragSide == PlayerGestureSide.CONTRAST) {
                                                val updated = (startContrast + deltaRatio).coerceIn(0.01f, 1.0f)
                                                onAdjustContrast(updated)
                                                gestureHudSide = PlayerGestureSide.CONTRAST
                                                gestureHudPercent = (updated * 100f).roundToInt().coerceIn(1, 100)
                                                gestureHudNonce++
                                            } else {
                                                val updatedRatio = (startVolRatio + deltaRatio).coerceIn(0f, 1f)
                                                val targetStep = (updatedRatio * maxVolume).roundToInt().coerceIn(0, maxVolume)
                                                audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, targetStep, 0)
                                                gestureHudSide = PlayerGestureSide.VOLUME
                                                gestureHudPercent = (updatedRatio * 100f).roundToInt().coerceIn(0, 100)
                                                gestureHudNonce++
                                            }
                                        }
                                        true
                                    } else {
                                        false
                                    }
                                }

                                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                    pendingHoldRunnable?.let { holdHandler.removeCallbacks(it) }
                                    pendingHoldRunnable = null
                                    val wasHolding = holdActivated
                                    if (wasHolding) {
                                        holdActivated = false
                                        isHolding2x = false
                                        runCatching { player.setPlaybackSpeed(speedBeforeHold) }
                                    }
                                    if (event.actionMasked == MotionEvent.ACTION_UP &&
                                        isDragging &&
                                        dragSide == PlayerGestureSide.SEEK
                                    ) {
                                        runCatching { player.seekTo(pendingSeekTargetMs) }
                                    }
                                    val wasDeadConsumed = inDeadZone && !(latestControlsVisible.value && downY > (h - bottomDeadPx))
                                    val consumed = isDragging || wasHolding || wasDeadConsumed
                                    isDragging = false
                                    dragSide = null
                                    inDeadZone = false
                                    if (consumed && !wasHolding && !wasDeadConsumed) {
                                        gestureHudNonce++
                                    }
                                    consumed
                                }

                                else -> false
                            }
                        }
                    }
                },
                update = { pv ->
                    pv.useController = !isLocked
                    if (isLocked) {
                        pv.hideController()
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

        // HUD visuel Volume (droite) / Contraste-Luminosité (gauche)
        val activeHudSide = gestureHudSide
        if (activeHudSide != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xCC0D0F16))
                    .border(1.dp, Color(0x44FFFFFF), RoundedCornerShape(16.dp))
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.width(if (activeHudSide == PlayerGestureSide.SEEK) 172.dp else 148.dp)
                ) {
                    if (activeHudSide == PlayerGestureSide.SEEK) {
                        val sign = if (gestureSeekDeltaSec >= 0) "+" else ""
                        Text(
                            text = "${sign}${gestureSeekDeltaSec}s",
                            color = if (gestureSeekDeltaSec >= 0) Color(0xFFFBBF24) else Color(0xFFF43F5E),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Black
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "${formatSeekMs(gestureSeekTargetMs)} / ${formatSeekMs(gestureSeekDurationMs)}",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    } else {
                        Icon(
                            imageVector = if (activeHudSide == PlayerGestureSide.CONTRAST) {
                                CineFlowIcons.ContrastBrightness
                            } else {
                                CineFlowIcons.VolumeUp
                            },
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(26.dp)
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = if (activeHudSide == PlayerGestureSide.CONTRAST) {
                                "Contraste · $gestureHudPercent%"
                            } else {
                                "Volume · $gestureHudPercent%"
                            },
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { (gestureHudPercent / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = when (activeHudSide) {
                            PlayerGestureSide.CONTRAST -> Color(0xFFFBBF24)
                            PlayerGestureSide.SEEK -> Color(0xFFFBBF24)
                            PlayerGestureSide.VOLUME -> Color(0xFFE11D48)
                        },
                        trackColor = Color(0x33FFFFFF)
                    )
                }
            }
        }

        // Indicateur de lecture rapide ×2 pendant l'appui maintenu
        AnimatedVisibility(
            visible = isHolding2x && !isLocked,
            enter = fadeIn(animationSpec = tween(120)),
            exit = fadeOut(animationSpec = tween(120)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(top = 14.dp)
        ) {
            Surface(
                color = Color(0xD90D0F16),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.border(1.dp, Color(0x88E11D48), RoundedCornerShape(20.dp))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = CineFlowIcons.Speed,
                        contentDescription = null,
                        tint = Color(0xFFF43F5E),
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Lecture ×2",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        }

        // Bouton Passer l'intro (+85s) pendant les 4 premières minutes de lecture native
        AnimatedVisibility(
            visible = !isLocked && !useWebMode && player != null && showSkipIntro && !introSkippedManually,
            enter = fadeIn(animationSpec = tween(180)),
            exit = fadeOut(animationSpec = tween(180)),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .displayCutoutPadding()
                .padding(end = 20.dp, bottom = 74.dp)
        ) {
            Button(
                onClick = {
                    val active = player ?: return@Button
                    val target = (active.currentPosition + 85_000L).coerceAtMost((active.duration - 2_000L).coerceAtLeast(0L))
                    active.seekTo(target)
                    introSkippedManually = true
                    showSkipIntro = false
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xD9E11D48)),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                modifier = Modifier.border(1.dp, Color(0x66FFFFFF), RoundedCornerShape(12.dp))
            ) {
                Text(
                    text = "Passer l'intro (+85s)",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Spacer(modifier = Modifier.width(4.dp))
                Icon(CineFlowIcons.SkipNext, contentDescription = null, modifier = Modifier.size(16.dp))
            }
        }

        // Bouton discret de réouverture de la barre supérieure en mode WebView lorsqu'elle est masquée
        if (!isLocked && !isVideoFullscreen && useWebMode && !controlsVisible) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color(0x88000000),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .displayCutoutPadding()
                    .padding(10.dp)
                    .clickable {
                        controlsVisible = true
                        webControlsTimerNonce++
                    }
            ) {
                Text(
                    text = "Contrôles",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        AnimatedVisibility(
            visible = !isLocked && !isVideoFullscreen && (controlsVisible || showQualityMenu || showServerMenu),
            enter = fadeIn(animationSpec = tween(180)) + slideInVertically(initialOffsetY = { -it }),
            exit = fadeOut(animationSpec = tween(220)) + slideOutVertically(targetOffsetY = { -it }),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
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
                            webControlsTimerNonce++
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
                                onClick = {
                                    showServerMenu = true
                                    webControlsTimerNonce++
                                },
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
                                                webControlsTimerNonce++
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    if (useWebMode && currentIframeUrl.isNotBlank()) {
                        IconButton(onClick = {
                            reloadNonce++
                            webControlsTimerNonce++
                        }) {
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

                    AssistChip(
                        onClick = {
                            isLocked = true
                            showUnlockOverlay = true
                            lockHintNonce++
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = CineFlowIcons.Lock,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                        },
                        label = {
                            Text(
                                text = "Verrouiller",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    )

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

        // Bouclier tactile intégral lorsque l'écran est verrouillé
        if (isLocked) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            val up = waitForUpOrCancellation()
                            if (up != null) {
                                showUnlockOverlay = !showUnlockOverlay
                                if (showUnlockOverlay) lockHintNonce++
                            }
                        }
                    }
            ) {
                AnimatedVisibility(
                    visible = showUnlockOverlay,
                    enter = fadeIn(animationSpec = tween(160)),
                    exit = fadeOut(animationSpec = tween(180)),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .displayCutoutPadding()
                        .padding(bottom = 32.dp)
                ) {
                    Button(
                        onClick = {
                            isLocked = false
                            showUnlockOverlay = false
                            controlsVisible = true
                            webControlsTimerNonce++
                            if (!useWebMode) {
                                playerViewRef?.showController()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xE611131B)),
                        shape = RoundedCornerShape(24.dp),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                        modifier = Modifier.border(1.dp, Color(0x88F43F5E), RoundedCornerShape(24.dp))
                    ) {
                        Icon(
                            imageVector = CineFlowIcons.LockOpen,
                            contentDescription = null,
                            tint = Color(0xFFF43F5E),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Écran verrouillé · Appuyer pour déverrouiller",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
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
    initialReferer: String = "",
    reloadKey: Int,
    onLoadingChanged: (Boolean) -> Unit,
    onFullscreenChanged: (Boolean) -> Unit,
    onReloadRequested: () -> Unit,
    onWebViewBound: (WebView?) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycleOwner = remember(context) {
        (context as? LifecycleOwner) ?: (context as? android.content.ContextWrapper)?.baseContext as? LifecycleOwner
    }
    var currentWebView by remember { mutableStateOf<WebView?>(null) }

    DisposableEffect(lifecycleOwner, currentWebView) {
        val wv = currentWebView
        val owner = lifecycleOwner
        if (wv == null || owner == null) return@DisposableEffect onDispose {}
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    runCatching {
                        wv.onPause()
                        wv.pauseTimers()
                        wv.evaluateJavascript(
                            "try { document.querySelectorAll('video, audio').forEach(function(v){ v.pause(); }); } catch(e){}",
                            null
                        )
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    runCatching {
                        wv.resumeTimers()
                        wv.onResume()
                    }
                }
                else -> {}
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
        }
    }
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

    val adUrlKeywords = remember {
        listOf(
            "doubleclick", "googlesyndication", "popads", "popcash", "adsterra", "exoclick",
            "propellerads", "juicyads", "trafficjunky", "onclickalgo", "acscdn", "tsyndicate",
            "hilltopads", "monetag", "admaven", "/afu.php", "casino", "1xbet"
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
            try {
              Object.defineProperty(navigator, 'webdriver', { get: function() { return false; }, configurable: true });
            } catch (e) {}
            try {
              if (!window.chrome) { window.chrome = { runtime: {} }; }
            } catch (e) {}
            window.open = function() {
              return {
                closed: false,
                focus: function() {},
                blur: function() {},
                close: function() {},
                location: { href: '' },
                document: { write: function() {}, close: function() {} }
              };
            };
            var anchors = document.querySelectorAll('a[target="_blank"]');
            for (var i = 0; i < anchors.length; i++) {
              anchors[i].removeAttribute('target');
            }
            var videos = document.querySelectorAll('video');
            for (var j = 0; j < videos.length; j++) {
              var v = videos[j];
              v.setAttribute('playsinline', 'true');
              v.setAttribute('webkit-playsinline', 'true');
              if (document.body && document.body.children.length <= 2 && v.parentElement === document.body) {
                v.style.width = '100%';
                v.style.height = '100%';
                v.style.maxWidth = '100vw';
                v.style.maxHeight = '100vh';
                v.style.objectFit = 'contain';
              }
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
            onWebViewBound(null)
            currentWebView = null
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
                        val initialUrl = url
                        val loadStartedAt = SystemClock.uptimeMillis()
                        val parsedHost = runCatching { Uri.parse(initialUrl).host.orEmpty() }.getOrDefault("")
                        val initialDomain = extractRegistrableDomain(parsedHost)
                        var initialPageLoaded = false
                        val allowedDomains = mutableSetOf<String>().apply {
                            if (initialDomain.isNotBlank()) add(initialDomain)
                        }

                        WebView(ctx).apply {
                            onWebViewBound(this)
                            currentWebView = this
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            setLayerType(View.LAYER_TYPE_HARDWARE, null)
                            setBackgroundColor(android.graphics.Color.BLACK)
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                databaseEnabled = true
                                mediaPlaybackRequiresUserGesture = false
                                setSupportMultipleWindows(false)
                                javaScriptCanOpenWindowsAutomatically = false
                                allowFileAccess = false
                                allowContentAccess = false
                                @Suppress("DEPRECATION")
                                allowFileAccessFromFileURLs = false
                                @Suppress("DEPRECATION")
                                allowUniversalAccessFromFileURLs = false
                                @Suppress("DEPRECATION")
                                setGeolocationEnabled(false)
                                @Suppress("DEPRECATION")
                                saveFormData = false
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                    safeBrowsingEnabled = true
                                }
                                loadWithOverviewMode = true
                                useWideViewPort = true
                                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                                val rawUa = userAgentString.orEmpty()
                                if (rawUa.isNotBlank()) {
                                    userAgentString = rawUa.replace("; wv)", ")").replace("Version/4.0 ", "")
                                }
                            }
                            runCatching {
                                val cm = CookieManager.getInstance()
                                cm.setAcceptCookie(true)
                                cm.setAcceptThirdPartyCookies(this, true)
                                val savedCookie = CloudflareSessionStore.getCookie(ctx.applicationContext, initialUrl)
                                if (savedCookie.isNotBlank()) {
                                    savedCookie.split(";").map { it.trim() }.filter { it.contains("=") }.forEach { pair ->
                                        cm.setCookie(initialUrl, pair)
                                    }
                                    cm.flush()
                                }
                            }
                            webChromeClient = object : WebChromeClient() {
                                override fun getDefaultVideoPoster(): Bitmap {
                                    return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
                                }

                                override fun onPermissionRequest(request: PermissionRequest?) {
                                    if (request == null) return
                                    val protectedMediaOnly = request.resources?.filter {
                                        it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID
                                    }.orEmpty()
                                    if (protectedMediaOnly.isNotEmpty()) {
                                        request.grant(protectedMediaOnly.toTypedArray())
                                    } else {
                                        request.deny()
                                    }
                                }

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
                                    val targetUrlStr = request?.url?.toString().orEmpty()
                                    val scheme = request?.url?.scheme?.lowercase().orEmpty()
                                    val host = request?.url?.host.orEmpty()
                                    if (scheme != "http" && scheme != "https") return true
                                    if (adDomains.any { host.contains(it, ignoreCase = true) }) return true
                                    val lowerTarget = targetUrlStr.lowercase()
                                    if (adUrlKeywords.any { lowerTarget.contains(it) }) return true

                                    if (request?.isForMainFrame == true) {
                                        val targetDomain = extractRegistrableDomain(host)
                                        val withinBootWindow = (SystemClock.uptimeMillis() - loadStartedAt) < 8_000L
                                        val isRedirect = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && request.isRedirect
                                        val looksLikePlayerStep = lowerTarget.contains("/embed") ||
                                            lowerTarget.contains("/e/") ||
                                            lowerTarget.contains("/v/") ||
                                            lowerTarget.contains(".m3u8") ||
                                            lowerTarget.contains(".mp4")
                                        if ((!initialPageLoaded || isRedirect || withinBootWindow || looksLikePlayerStep) &&
                                            targetDomain.isNotBlank()
                                        ) {
                                            allowedDomains.add(targetDomain)
                                            return false
                                        }
                                        if (targetDomain.isNotBlank() && !allowedDomains.contains(targetDomain)) {
                                            return true
                                        }
                                    }
                                    return false
                                }

                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    super.onPageStarted(view, url, favicon)
                                    mainHandler.post { onLoadingChanged(true) }
                                    runCatching { view?.evaluateJavascript(antiPopupJs, null) }
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    initialPageLoaded = true
                                    mainHandler.post { onLoadingChanged(false) }
                                    runCatching { view?.evaluateJavascript(antiPopupJs, null) }
                                    runCatching {
                                        val cm = CookieManager.getInstance()
                                        val c1 = url?.let { cm.getCookie(it) }.orEmpty()
                                        val c2 = cm.getCookie(initialUrl).orEmpty()
                                        val combined = listOf(c1, c2).filter { it.isNotBlank() }.distinct().joinToString("; ")
                                        val ua = view?.settings?.userAgentString.orEmpty()
                                        if (combined.isNotBlank()) {
                                            if (!url.isNullOrBlank()) {
                                                CloudflareSessionStore.saveSession(ctx.applicationContext, url, combined, ua)
                                            }
                                            CloudflareSessionStore.saveSession(ctx.applicationContext, initialUrl, combined, ua)
                                            cm.flush()
                                        }
                                    }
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
                                    val scheme = request.url.scheme?.lowercase().orEmpty()
                                    if (scheme != "http" && scheme != "https" && scheme != "blob" && scheme != "data") {
                                        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                                    }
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
                            post {
                                val cleanScheme = runCatching { Uri.parse(url).scheme?.lowercase() }.getOrNull()
                                if (cleanScheme == "http" || cleanScheme == "https") {
                                    val extraHeaders = mutableMapOf<String, String>()
                                    val safeRef = initialReferer.trim()
                                    if (safeRef.startsWith("http://") || safeRef.startsWith("https://")) {
                                        extraHeaders["Referer"] = safeRef
                                    }
                                    runCatching {
                                        if (extraHeaders.isNotEmpty()) loadUrl(url, extraHeaders) else loadUrl(url)
                                    }
                                } else {
                                    webInitError = "URL de lecteur invalide."
                                    onLoadingChanged(false)
                                }
                            }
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
                    onWebViewBound(null)
                    currentWebView = null
                    if (view is WebView) {
                        runCatching {
                            view.stopLoading()
                            view.loadUrl("about:blank")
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
