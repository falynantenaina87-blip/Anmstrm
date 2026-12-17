package com.cineflow.app.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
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
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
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
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.cineflow.app.data.local.AppDatabase
import com.cineflow.app.data.local.PlaybackProgressEntity
import com.cineflow.app.data.model.GroupedEpisode
import com.cineflow.app.data.model.ResolvedLecteur
import com.cineflow.app.data.model.StatutLecteur
import com.cineflow.app.ui.icons.CineFlowIcons
import com.cineflow.app.ui.theme.LocalAnimstreamTheme
import com.cineflow.app.worker.CineFlowDownloadService
import com.cineflow.app.worker.CloudflareSessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

private fun formatInlineSeekMs(ms: Long): String {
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

data class InlineHeroPlaybackState(
    val workId: String,
    val episode: GroupedEpisode,
    val activeLecteur: ResolvedLecteur? = null,
    val streamUrl: String = "",
    val iframeUrl: String = "",
    val referer: String = "",
    val userAgent: String = "",
    val origin: String = "",
    val cookie: String = "",
    val useWebPlayer: Boolean = false,
    val isOffline: Boolean = false,
    val isLoading: Boolean = true,
    val errorMessage: String? = null,
    val sessionNonce: Int = 0
)

private tailrec fun Context.findInlineLifecycleOwner(): LifecycleOwner? = when (this) {
    is LifecycleOwner -> this
    is ContextWrapper -> baseContext.findInlineLifecycleOwner()
    else -> null
}

private fun isAllowedInlineOfflineFile(context: Context, rawPath: String): Boolean {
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

@OptIn(UnstableApi::class)
private fun buildInlineExoPlayer(
    context: Context,
    url: String,
    referer: String,
    userAgent: String,
    origin: String,
    cookie: String,
    isOffline: Boolean,
    episodeKey: String,
    offlineDownload: Download?
): ExoPlayer {
    val headers = buildMap {
        if (referer.isNotBlank()) put("Referer", referer)
        if (origin.isNotBlank()) put("Origin", origin)
        if (cookie.isNotBlank()) put("Cookie", cookie)
    }
    val effectiveUa = userAgent.ifBlank {
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    }
    val httpFactory = DefaultHttpDataSource.Factory()
        .setUserAgent(effectiveUa)
        .setDefaultRequestProperties(headers)
        .setConnectTimeoutMs(10_000)
        .setReadTimeoutMs(15_000)
        .setAllowCrossProtocolRedirects(true)

    val upstreamFactory = DefaultDataSource.Factory(context, httpFactory)
    val isLocalDiskFile = isOffline && isAllowedInlineOfflineFile(context, url)

    val dataSourceFactory = if (isOffline && !isLocalDiskFile) {
        val resilientUpstream = DefaultDataSource.Factory(
            context,
            CineFlowDownloadService.buildResilientDataSourceFactory(context)
        )
        CacheDataSource.Factory()
            .setCache(CineFlowDownloadService.getDownloadCache(context))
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
        val resolvedUri = if (isLocalDiskFile) {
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

    val selector = DefaultTrackSelector(context)
    return ExoPlayer.Builder(context)
        .setTrackSelector(selector)
        .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
        .build()
        .apply {
            setMediaItem(mediaItem)
            prepare()
            playWhenReady = true
        }
}

@OptIn(UnstableApi::class)
@Composable
fun InlineHeroVideoPlayer(
    state: InlineHeroPlaybackState,
    seriesTitle: String,
    onClose: () -> Unit,
    onExpandFullscreen: (useWebMode: Boolean) -> Unit,
    onSelectLecteur: (ResolvedLecteur) -> Unit,
    onTryNextLecteur: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val theme = LocalAnimstreamTheme.current
    val lifecycleOwner = remember(context) { context.findInlineLifecycleOwner() }
    val borderCol = theme.textOnSurface.copy(alpha = 0.16f)

    val activeServers = remember(state.episode.lecteurs) {
        state.episode.lecteurs
            .filter { it.statut == StatutLecteur.ACTIF && it.urlIframe.isNotBlank() }
    }
    val hasAnotherServer = remember(activeServers, state.activeLecteur) {
        activeServers.any { it.id != state.activeLecteur?.id }
    }

    var localUseWebMode by remember(state.sessionNonce, state.useWebPlayer) {
        mutableStateOf(state.useWebPlayer)
    }
    var localErrorText by remember(state.sessionNonce, state.errorMessage) {
        mutableStateOf(state.errorMessage)
    }
    var isBuffering by remember(state.sessionNonce) { mutableStateOf(false) }
    var isWebLoading by remember(state.sessionNonce) { mutableStateOf(false) }
    var webReloadNonce by remember(state.sessionNonce) { mutableIntStateOf(0) }
    var activeWebView by remember { mutableStateOf<WebView?>(null) }
    var seekHudVisible by remember(state.sessionNonce) { mutableStateOf(false) }
    var seekDeltaSec by remember(state.sessionNonce) { mutableIntStateOf(0) }
    var seekTargetMs by remember(state.sessionNonce) { mutableLongStateOf(0L) }
    var seekDurationMs by remember(state.sessionNonce) { mutableLongStateOf(0L) }
    var seekHudNonce by remember(state.sessionNonce) { mutableIntStateOf(0) }

    LaunchedEffect(seekHudNonce) {
        if (seekHudVisible) {
            delay(850L)
            seekHudVisible = false
        }
    }

    val offlineDownload = remember(state.isOffline, state.episode.key, state.sessionNonce) {
        if (state.isOffline && !isAllowedInlineOfflineFile(context, state.streamUrl)) {
            runCatching { CineFlowDownloadService.getExistingDownload(context, state.episode.key) }.getOrNull()
        } else {
            null
        }
    }
    val effectivePlayUrl = remember(state.streamUrl, state.isOffline, offlineDownload) {
        if (state.isOffline && isAllowedInlineOfflineFile(context, state.streamUrl)) {
            state.streamUrl
        } else if (state.isOffline && offlineDownload != null) {
            offlineDownload.request.uri.toString().ifBlank { state.streamUrl }
        } else {
            state.streamUrl
        }
    }

    val shouldUseNativePlayer = !state.isLoading &&
        localErrorText == null &&
        !localUseWebMode &&
        (effectivePlayUrl.isNotBlank() || offlineDownload != null)

    val exoPlayer = remember(
        state.sessionNonce,
        shouldUseNativePlayer,
        effectivePlayUrl
    ) {
        if (!shouldUseNativePlayer) {
            null
        } else {
            runCatching {
                buildInlineExoPlayer(
                    context = context,
                    url = effectivePlayUrl,
                    referer = state.referer,
                    userAgent = state.userAgent,
                    origin = state.origin,
                    cookie = state.cookie,
                    isOffline = state.isOffline,
                    episodeKey = state.episode.key,
                    offlineDownload = offlineDownload
                )
            }.getOrNull()
        }
    }

    val appDb = remember(context) {
        runCatching { AppDatabase.getDatabase(context.applicationContext) }.getOrNull()
    }
    val episodeKey = state.episode.key

    fun persistPlayerPosition(player: ExoPlayer?) {
        val active = player ?: return
        val dao = appDb?.playbackProgressDao() ?: return
        if (episodeKey.isBlank() || active.duration <= 0L) return
        val pos = active.currentPosition
        val dur = active.duration
        val historyDao = appDb.watchHistoryDao()
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                dao.saveProgress(
                    PlaybackProgressEntity(
                        episodeKey = episodeKey,
                        positionMs = pos,
                        durationMs = dur
                    )
                )
                historyDao.updatePositionForEpisode(episodeKey, pos, dur)
            }
        }
    }

    // Restauration et sauvegarde périodique de la position
    LaunchedEffect(exoPlayer, episodeKey) {
        val active = exoPlayer ?: return@LaunchedEffect
        val dao = appDb?.playbackProgressDao()
        if (dao != null && episodeKey.isNotBlank()) {
            val saved = runCatching { dao.getProgress(episodeKey) }.getOrNull()
            if (saved != null && saved.positionMs > 5_000L && saved.positionMs < saved.durationMs - 10_000L) {
                active.seekTo(saved.positionMs)
            }
        }
        while (true) {
            if (active.isPlaying && active.duration > 0L) {
                persistPlayerPosition(active)
            }
            delay(5_000L)
        }
    }

    // Listener erreur & buffering
    DisposableEffect(exoPlayer, state.iframeUrl, state.isOffline) {
        val active = exoPlayer
        if (active == null) return@DisposableEffect onDispose {}
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    localErrorText = null
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                if (state.iframeUrl.isNotBlank() && !state.isOffline) {
                    active.pause()
                    localUseWebMode = true
                } else {
                    localErrorText = if (state.isOffline) {
                        "Fichier hors-ligne indisponible ou incomplet."
                    } else {
                        "Ce lecteur ne répond pas."
                    }
                }
            }
        }
        active.addListener(listener)
        onDispose {
            active.removeListener(listener)
            persistPlayerPosition(active)
            runCatching {
                active.stop()
                active.release()
            }
        }
    }

    // Bascule auto vers WebView si buffering bloqué > 12s
    LaunchedEffect(exoPlayer, localUseWebMode, isBuffering, state.iframeUrl, state.isOffline) {
        val active = exoPlayer ?: return@LaunchedEffect
        if (!localUseWebMode && isBuffering && state.iframeUrl.isNotBlank() && !state.isOffline) {
            delay(12_000L)
            if (!active.isPlaying && active.playbackState == Player.STATE_BUFFERING) {
                active.pause()
                localUseWebMode = true
            }
        }
    }

    // Pause propre lorsque l'application passe en arrière-plan
    DisposableEffect(lifecycleOwner, exoPlayer, activeWebView) {
        val owner = lifecycleOwner
        if (owner == null) return@DisposableEffect onDispose {}
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    runCatching {
                        exoPlayer?.playWhenReady = false
                        exoPlayer?.pause()
                        persistPlayerPosition(exoPlayer)
                    }
                    runCatching {
                        activeWebView?.onPause()
                        activeWebView?.pauseTimers()
                        activeWebView?.evaluateJavascript(
                            "try { document.querySelectorAll('video, audio').forEach(function(v){ v.pause(); }); } catch(e){}",
                            null
                        )
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    runCatching {
                        activeWebView?.resumeTimers()
                        activeWebView?.onResume()
                    }
                }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
        }
    }

    val epCode = state.episode.codeEpisode ?: "S${state.episode.saison}E${state.episode.episode}"
    val activeServerLabel = when {
        state.isOffline -> "Hors-ligne"
        state.activeLecteur != null -> "${state.activeLecteur.nomServeur} · ${state.activeLecteur.langue.label}"
        else -> null
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Black)
    ) {
        // Barre supérieure sécurisée (titre + plein écran + fermer)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF0A0B10))
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "$epCode · ${state.episode.episodeTitle}",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = activeServerLabel ?: seriesTitle,
                    color = theme.gold,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (localUseWebMode && state.iframeUrl.isNotBlank() && !state.isLoading) {
                    IconButton(
                        onClick = { webReloadNonce++ },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Recharger le lecteur",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                if (!state.isLoading && (shouldUseNativePlayer || (localUseWebMode && state.iframeUrl.isNotBlank()))) {
                    Surface(
                        onClick = {
                            runCatching {
                                exoPlayer?.pause()
                                persistPlayerPosition(exoPlayer)
                            }
                            onExpandFullscreen(localUseWebMode)
                        },
                        color = Color(0xFF181B24),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = CineFlowIcons.Fullscreen,
                                contentDescription = "Plein écran",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Plein écran",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Surface(
                    onClick = {
                        runCatching {
                            exoPlayer?.pause()
                            persistPlayerPosition(exoPlayer)
                        }
                        onClose()
                    },
                    color = Color(0xFF181B24),
                    shape = CircleShape,
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Fermer la vidéo",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // Fenêtre vidéo 16:9 à l'emplacement des affiches
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            when {
                state.isLoading -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(20.dp)
                    ) {
                        CircularProgressIndicator(color = theme.accent, strokeWidth = 2.8.dp)
                        Text(
                            text = if (state.activeLecteur != null) {
                                "Démarrage de ${state.activeLecteur.nomServeur} (${state.activeLecteur.langue.label})…"
                            } else {
                                "Ouverture du 1er lecteur disponible…"
                            },
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                localErrorText != null && !(localUseWebMode && state.iframeUrl.isNotBlank()) -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(20.dp)
                    ) {
                        Text(
                            text = localErrorText ?: "Impossible de lire ce lecteur.",
                            color = Color(0xFFFCA5A5),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (state.iframeUrl.isNotBlank() && !state.isOffline) {
                                Button(
                                    onClick = {
                                        localErrorText = null
                                        localUseWebMode = true
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = theme.surface,
                                        contentColor = theme.textOnSurface
                                    ),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text("Lecteur Web", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            if (hasAnotherServer) {
                                Button(
                                    onClick = onTryNextLecteur,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = theme.accent,
                                        contentColor = theme.textOnAccent
                                    ),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text("Lecteur suivant", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                localUseWebMode && state.iframeUrl.isNotBlank() && !state.isOffline -> {
                    LockedInlineVideoWebPlayer(
                        url = state.iframeUrl,
                        initialReferer = state.referer,
                        reloadKey = state.sessionNonce * 100 + webReloadNonce,
                        onLoadingChanged = { isWebLoading = it },
                        onReloadRequested = { webReloadNonce++ },
                        onWebViewBound = { activeWebView = it },
                        modifier = Modifier.fillMaxSize()
                    )
                    if (isWebLoading) {
                        LinearProgressIndicator(
                            color = theme.accent,
                            trackColor = Color(0x33FFFFFF),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .align(Alignment.TopCenter)
                        )
                    }
                }

                exoPlayer != null -> {
                    key(state.sessionNonce, effectivePlayUrl) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                val touchSlop = maxOf(ViewConfiguration.get(ctx).scaledTouchSlop, 20)
                                val density = ctx.resources.displayMetrics.density
                                var downX = 0f
                                var downY = 0f
                                var isSeeking = false
                                var inBottomControls = false
                                var startPosMs = 0L
                                var durMs = 0L
                                var pendingTargetMs = 0L

                                PlayerView(ctx).apply {
                                    player = exoPlayer
                                    useController = true
                                    keepScreenOn = true
                                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                    controllerShowTimeoutMs = 3_000
                                    controllerHideOnTouch = true
                                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                                    setOnTouchListener { v, event ->
                                        val w = v.width.toFloat().coerceAtLeast(1f)
                                        val h = v.height.toFloat().coerceAtLeast(1f)
                                        val bottomSafePx = 48f * density

                                        when (event.actionMasked) {
                                            MotionEvent.ACTION_DOWN -> {
                                                downX = event.x
                                                downY = event.y
                                                isSeeking = false
                                                inBottomControls = downY > (h - bottomSafePx)
                                                if (inBottomControls) {
                                                    v.parent?.requestDisallowInterceptTouchEvent(true)
                                                }
                                                false
                                            }
                                            MotionEvent.ACTION_MOVE -> {
                                                if (inBottomControls) return@setOnTouchListener false
                                                val dx = event.x - downX
                                                val dy = event.y - downY
                                                val activeDur = exoPlayer.duration
                                                if (!isSeeking && activeDur > 0L && abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.15f) {
                                                    isSeeking = true
                                                    v.parent?.requestDisallowInterceptTouchEvent(true)
                                                    startPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                                                    durMs = activeDur.coerceAtLeast(1L)
                                                    pendingTargetMs = startPosMs
                                                }
                                                if (isSeeking) {
                                                    val fullSweepMs = 90_000f
                                                    val rawDeltaMs = ((dx / w) * fullSweepMs).toLong()
                                                    val maxTarget = (durMs - 1_000L).coerceAtLeast(0L)
                                                    val targetMs = (startPosMs + rawDeltaMs).coerceIn(0L, maxTarget)
                                                    pendingTargetMs = targetMs
                                                    seekHudVisible = true
                                                    seekDeltaSec = ((targetMs - startPosMs) / 1000L).toInt()
                                                    seekTargetMs = targetMs
                                                    seekDurationMs = durMs
                                                    seekHudNonce++
                                                    true
                                                } else {
                                                    false
                                                }
                                            }
                                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                                v.parent?.requestDisallowInterceptTouchEvent(false)
                                                val wasSeeking = isSeeking
                                                if (event.actionMasked == MotionEvent.ACTION_UP && wasSeeking) {
                                                    runCatching { exoPlayer.seekTo(pendingTargetMs) }
                                                    seekHudNonce++
                                                }
                                                isSeeking = false
                                                inBottomControls = false
                                                wasSeeking
                                            }
                                            else -> false
                                        }
                                    }
                                }
                            },
                            update = { pv ->
                                if (pv.player !== exoPlayer) {
                                    pv.player = exoPlayer
                                }
                            },
                            onRelease = { pv ->
                                pv.player = null
                            }
                        )
                    }
                }

                else -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(20.dp)
                    ) {
                        Text(
                            text = "Aucune source vidéo active pour cet épisode.",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (hasAnotherServer) {
                            Button(
                                onClick = onTryNextLecteur,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = theme.accent,
                                    contentColor = theme.textOnAccent
                                ),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Essayer un autre lecteur", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            if (seekHudVisible && exoPlayer != null && !localUseWebMode) {
                val sign = if (seekDeltaSec >= 0) "+" else ""
                val ratio = if (seekDurationMs > 0L) {
                    (seekTargetMs.toFloat() / seekDurationMs.toFloat()).coerceIn(0f, 1f)
                } else 0f
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xCC0D0F16))
                        .border(1.dp, Color(0x44FFFFFF), RoundedCornerShape(14.dp))
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.width(152.dp)
                    ) {
                        Text(
                            text = "${sign}${seekDeltaSec}s",
                            color = if (seekDeltaSec >= 0) theme.gold else Color(0xFFF43F5E),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Black
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = "${formatInlineSeekMs(seekTargetMs)} / ${formatInlineSeekMs(seekDurationMs)}",
                            color = Color.White,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { ratio },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp)),
                            color = theme.gold,
                            trackColor = Color(0x33FFFFFF)
                        )
                    }
                }
            }
        }

        // Barre de changement rapide de lecteur si le 1er ne fonctionne pas
        if (activeServers.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(theme.surface)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (state.isOffline) {
                            "Lecture hors-ligne · ou passer sur un lecteur en ligne :"
                        } else {
                            "Changer de lecteur si besoin :"
                        },
                        color = theme.textOnSurface.copy(alpha = 0.78f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (hasAnotherServer && !state.isLoading) {
                        TextButton(
                            onClick = onTryNextLecteur,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(26.dp)
                        ) {
                            Text(
                                text = "Lecteur suivant",
                                color = theme.gold,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    activeServers.forEachIndexed { idx, srv ->
                        val isCurrent = !state.isOffline && state.activeLecteur?.id == srv.id
                        Surface(
                            onClick = {
                                if (!isCurrent) {
                                    runCatching {
                                        exoPlayer?.pause()
                                        persistPlayerPosition(exoPlayer)
                                    }
                                    onSelectLecteur(srv)
                                }
                            },
                            color = if (isCurrent) theme.accent else theme.surfaceMuted,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(
                                1.dp,
                                if (isCurrent) theme.accent else borderCol
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                if (isCurrent) {
                                    Icon(
                                        imageVector = Icons.Default.PlayArrow,
                                        contentDescription = null,
                                        tint = theme.textOnAccent,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                                Text(
                                    text = "${idx + 1}. ${srv.nomServeur} · ${srv.langue.label}",
                                    color = if (isCurrent) theme.textOnAccent else theme.textOnSurface,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (isCurrent) FontWeight.ExtraBold else FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
        HorizontalDivider(color = borderCol, thickness = 1.dp)
    }
}

private fun extractInlineRegistrableDomain(host: String): String {
    val clean = host.lowercase().trim()
    val parts = clean.split(".").filter { it.isNotBlank() }
    return if (parts.size >= 2) "${parts[parts.size - 2]}.${parts[parts.size - 1]}" else clean
}

@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
private fun LockedInlineVideoWebPlayer(
    url: String,
    initialReferer: String = "",
    reloadKey: Int,
    onLoadingChanged: (Boolean) -> Unit,
    onReloadRequested: () -> Unit,
    onWebViewBound: (WebView?) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var webInitError by remember(url, reloadKey) { mutableStateOf<String?>(null) }
    var customFullscreenView by remember(url, reloadKey) { mutableStateOf<View?>(null) }
    var customViewCallback by remember(url, reloadKey) { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }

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
    }

    BackHandler(enabled = customFullscreenView != null) {
        runCatching { customViewCallback?.onCustomViewHidden() }
        customFullscreenView = null
        customViewCallback = null
    }

    DisposableEffect(url, reloadKey) {
        onDispose {
            runCatching { customViewCallback?.onCustomViewHidden() }
            customFullscreenView = null
            customViewCallback = null
            onLoadingChanged(false)
            onWebViewBound(null)
        }
    }

    if (webInitError != null) {
        Box(modifier = modifier.background(Color.Black).padding(16.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = webInitError ?: "Lecteur vidéo indisponible.",
                    color = Color(0xFFFCA5A5),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = {
                        webInitError = null
                        onReloadRequested()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                ) {
                    Text("Réessayer", fontSize = 12.sp)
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
                        val initialDomain = extractInlineRegistrableDomain(parsedHost)
                        var initialPageLoaded = false
                        val allowedDomains = mutableSetOf<String>().apply {
                            if (initialDomain.isNotBlank()) add(initialDomain)
                        }

                        WebView(ctx).apply {
                            onWebViewBound(this)
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            setLayerType(View.LAYER_TYPE_HARDWARE, null)
                            setBackgroundColor(android.graphics.Color.BLACK)
                            setOnTouchListener { v, event ->
                                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                                    v.parent?.requestDisallowInterceptTouchEvent(true)
                                }
                                false
                            }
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
                                    }
                                }

                                override fun onHideCustomView() {
                                    mainHandler.post {
                                        customFullscreenView = null
                                        customViewCallback = null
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
                                        val targetDomain = extractInlineRegistrableDomain(host)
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
                                        webInitError = "Le lecteur vidéo a redémarré. Appuyez sur Réessayer ou changez de lecteur."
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
                            webInitError = t.localizedMessage ?: "Erreur d’initialisation du lecteur."
                        }
                        FrameLayout(ctx)
                    }
                },
                onRelease = { view ->
                    onWebViewBound(null)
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
            Dialog(
                onDismissRequest = {
                    runCatching { customViewCallback?.onCustomViewHidden() }
                    customFullscreenView = null
                    customViewCallback = null
                },
                properties = DialogProperties(
                    usePlatformDefaultWidth = false,
                    decorFitsSystemWindows = false
                )
            ) {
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
}
