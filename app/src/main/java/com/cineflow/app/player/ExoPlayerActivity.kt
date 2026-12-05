package com.cineflow.app.player

import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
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
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.PlayerView
import com.cineflow.app.data.local.AppDatabase
import com.cineflow.app.data.local.PlaybackProgressDao
import com.cineflow.app.data.local.PlaybackProgressEntity
import com.cineflow.app.worker.CineFlowDownloadService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.ByteArrayInputStream

@OptIn(UnstableApi::class)
class ExoPlayerActivity : ComponentActivity() {
    private var exoPlayer: ExoPlayer? = null
    private lateinit var trackSelector: DefaultTrackSelector
    private lateinit var progressDao: PlaybackProgressDao
    private var currentEpisodeKey: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        enableImmersiveFullscreen()

        currentEpisodeKey = intent.getStringExtra("EXTRA_EPISODE_KEY") ?: ""
        val title = intent.getStringExtra("EXTRA_TITLE") ?: ""
        val videoUrl = intent.getStringExtra("EXTRA_VIDEO_URL") ?: ""
        val iframeUrl = intent.getStringExtra("EXTRA_IFRAME_URL") ?: ""
        val referer = intent.getStringExtra("EXTRA_REFERER") ?: ""
        val userAgent = intent.getStringExtra("EXTRA_USER_AGENT") ?: "CineFlow-Android/1.0"
        val origin = intent.getStringExtra("EXTRA_ORIGIN") ?: ""
        val cookie = intent.getStringExtra("EXTRA_COOKIE") ?: ""
        val hasNextEpisode = intent.getBooleanExtra("EXTRA_HAS_NEXT", false)
        val isOffline = intent.getBooleanExtra("EXTRA_IS_OFFLINE", false)
        val startInWebMode = intent.getBooleanExtra("EXTRA_USE_WEB_PLAYER", false) || videoUrl.isBlank()

        progressDao = AppDatabase.getDatabase(applicationContext).playbackProgressDao()
        trackSelector = DefaultTrackSelector(this)

        val player: ExoPlayer? = if (videoUrl.isNotBlank()) {
            buildExoPlayer(
                url = videoUrl,
                referer = referer,
                userAgent = userAgent,
                origin = origin,
                cookie = cookie,
                isOffline = isOffline
            )
        } else {
            null
        }
        exoPlayer = player

        if (player != null) {
            lifecycleScope.launch {
                val saved = progressDao.getProgress(currentEpisodeKey)
                if (saved != null && saved.positionMs > 5_000L && saved.positionMs < saved.durationMs - 10_000L) {
                    player.seekTo(saved.positionMs)
                }
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    while (true) {
                        if (player.isPlaying && player.duration > 0 && currentEpisodeKey.isNotBlank()) {
                            progressDao.saveProgress(
                                PlaybackProgressEntity(
                                    episodeKey = currentEpisodeKey,
                                    positionMs = player.currentPosition,
                                    durationMs = player.duration
                                )
                            )
                        }
                        delay(5_000L)
                    }
                }
            }
        }

        setContent {
            NativePlayerOverlayScreen(
                title = title,
                player = player,
                iframeUrl = iframeUrl,
                initialWebMode = startInWebMode,
                isOffline = isOffline,
                trackSelector = trackSelector,
                hasNextEpisode = hasNextEpisode,
                onBack = { finish() },
                onNextEpisode = {
                    setResult(RESULT_OK)
                    finish()
                }
            )
        }
    }

    override fun onStop() {
        super.onStop()
        val player = exoPlayer ?: return
        if (currentEpisodeKey.isNotBlank() && player.duration > 0) {
            val pos = player.currentPosition
            val dur = player.duration
            lifecycleScope.launch(Dispatchers.IO) {
                progressDao.saveProgress(
                    PlaybackProgressEntity(
                        episodeKey = currentEpisodeKey,
                        positionMs = pos,
                        durationMs = dur
                    )
                )
            }
        }
    }

    private fun buildExoPlayer(
        url: String,
        referer: String,
        userAgent: String,
        origin: String,
        cookie: String,
        isOffline: Boolean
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

        val dataSourceFactory = if (isOffline) {
            CacheDataSource.Factory()
                .setCache(CineFlowDownloadService.getDownloadCache(this))
                .setUpstreamDataSourceFactory(upstreamFactory)
                .setCacheWriteDataSinkFactory(null)
        } else {
            upstreamFactory
        }

        val mediaItemBuilder = MediaItem.Builder().setUri(Uri.parse(url))
        when {
            url.contains(".m3u8", ignoreCase = true) -> mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
            url.contains(".mpd", ignoreCase = true) -> mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_MPD)
        }
        val mediaItem = mediaItemBuilder.build()

        return ExoPlayer.Builder(this)
            .setTrackSelector(trackSelector)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .build()
            .apply {
                when {
                    url.contains(".m3u8", ignoreCase = true) ->
                        setMediaSource(HlsMediaSource.Factory(dataSourceFactory).createMediaSource(mediaItem))
                    url.contains(".mpd", ignoreCase = true) ->
                        setMediaSource(DashMediaSource.Factory(dataSourceFactory).createMediaSource(mediaItem))
                    else -> setMediaItem(mediaItem)
                }
                prepare()
                playWhenReady = true
            }
    }

    private fun enableImmersiveFullscreen() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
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
        exoPlayer?.release()
        exoPlayer = null
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun NativePlayerOverlayScreen(
    title: String,
    player: ExoPlayer?,
    iframeUrl: String,
    initialWebMode: Boolean,
    isOffline: Boolean,
    trackSelector: DefaultTrackSelector,
    hasNextEpisode: Boolean,
    onBack: () -> Unit,
    onNextEpisode: () -> Unit
) {
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var selectedQuality by remember { mutableStateOf("Auto") }
    var showQualityMenu by remember { mutableStateOf(false) }
    var useWebMode by remember { mutableStateOf(initialWebMode || player == null) }
    var playerErrorText by remember { mutableStateOf<String?>(null) }
    var isBuffering by remember { mutableStateOf(false) }

    val speeds = listOf(0.5f, 1.0f, 1.25f, 1.5f, 2.0f)
    val qualities = listOf("Auto" to Int.MAX_VALUE, "1080p" to 1080, "720p" to 720, "480p" to 480)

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
                if (iframeUrl.isNotBlank() && !isOffline) {
                    player.pause()
                    useWebMode = true
                } else {
                    playerErrorText = error.localizedMessage ?: "Erreur de lecture du flux vidéo."
                }
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
        }
    }

    // Si ExoPlayer reste bloqué en buffering > 12s sans démarrer, basculer sur le lecteur Web intégré
    LaunchedEffect(useWebMode, isBuffering) {
        if (!useWebMode && isBuffering && player != null && iframeUrl.isNotBlank() && !isOffline) {
            delay(12_000L)
            if (!player.isPlaying && player.playbackState == Player.STATE_BUFFERING) {
                player.pause()
                useWebMode = true
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (useWebMode && iframeUrl.isNotBlank()) {
            AdBlockedWebPlayer(
                url = iframeUrl,
                modifier = Modifier.fillMaxSize()
            )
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
                        if (iframeUrl.isNotBlank()) {
                            Button(
                                onClick = {
                                    playerErrorText = null
                                    useWebMode = true
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                            ) {
                                Text("Ouvrir lecteur Web")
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
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(Color(0x88000000))
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour", tint = Color.White)
                }
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!useWebMode && player != null) {
                    AssistChip(
                        onClick = {
                            val nextIdx = (speeds.indexOf(playbackSpeed) + 1) % speeds.size
                            playbackSpeed = speeds[nextIdx]
                            player.setPlaybackSpeed(playbackSpeed)
                        },
                        leadingIcon = { Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("${playbackSpeed}x", fontWeight = FontWeight.Bold) }
                    )

                    Box {
                        AssistChip(
                            onClick = { showQualityMenu = true },
                            leadingIcon = { Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp)) },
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

                if (iframeUrl.isNotBlank() && !isOffline && player != null) {
                    AssistChip(
                        onClick = {
                            useWebMode = !useWebMode
                            if (useWebMode) player.pause() else player.play()
                        },
                        leadingIcon = { Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text(if (useWebMode) "Natif" else "Web", fontWeight = FontWeight.Bold) }
                    )
                }

                if (hasNextEpisode) {
                    Button(
                        onClick = onNextEpisode,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Suivant", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Default.SkipNext, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun AdBlockedWebPlayer(
    url: String,
    modifier: Modifier = Modifier
) {
    val adDomains = remember {
        setOf(
            "doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "popads.net", "popcash.net", "adsterra.com", "exoclick.com",
            "propellerads.com", "juicyads.com", "adnxs.com", "trafficjunky.net",
            "mc.yandex.ru", "onclickalgo.com", "acscdn.com", "tsyndicate.com",
            "highperformanceformat.com", "realsrv.com"
        )
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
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
                    loadWithOverviewMode = true
                    useWideViewPort = true
                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    userAgentString = userAgentString.replace("; wv)", ")").replace("Version/4.0 ", "")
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
                        return false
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
                }
                loadUrl(url)
            }
        }
    )
}
