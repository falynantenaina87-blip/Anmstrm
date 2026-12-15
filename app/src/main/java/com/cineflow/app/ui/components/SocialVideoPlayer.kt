package com.cineflow.app.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.cineflow.app.player.ExoPlayerActivity
import com.cineflow.app.ui.icons.CineFlowIcons
import com.cineflow.app.ui.theme.LocalAnimstreamTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

enum class SocialVideoMode {
    NATIVE_EXOPLAYER,
    WEB_EMBED,
    UNSUPPORTED
}

data class ResolvedSocialVideo(
    val mode: SocialVideoMode,
    val playbackUrl: String,
    val hostLabel: String,
    val originalUrl: String
)

object SocialVideoUrlHelper {
    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    private val privateIpPattern = Regex(
        "^(localhost|127\\..*|10\\..*|192\\.168\\..*|169\\.254\\..*|172\\.(1[6-9]|2[0-9]|3[0-1])\\..*|0\\.0\\.0\\.0|\\[::1\\])$",
        RegexOption.IGNORE_CASE
    )

    fun isSafeExternalHttpsUrl(raw: String): Boolean {
        val clean = raw.replace("\r", "").replace("\n", "").trim()
        if (clean.isBlank() || clean.length > 500 || !clean.startsWith("https://")) return false
        val uri = runCatching { Uri.parse(clean) }.getOrNull() ?: return false
        val host = uri.host?.trim().orEmpty()
        if (host.isBlank() || !host.contains('.')) return false
        if (privateIpPattern.matches(host)) return false
        return uri.scheme.equals("https", ignoreCase = true)
    }

    private fun extractYouTubeId(uri: Uri): String? {
        val host = uri.host.orEmpty().lowercase()
        return when {
            host.contains("youtu.be") -> uri.pathSegments.firstOrNull()?.takeIf { it.length in 6..20 }
            host.contains("youtube.com") || host.contains("youtube-nocookie.com") -> {
                uri.getQueryParameter("v")?.takeIf { it.length in 6..20 }
                    ?: uri.pathSegments.let { segs ->
                        val idx = segs.indexOfFirst { it == "shorts" || it == "embed" || it == "live" }
                        if (idx >= 0) segs.getOrNull(idx + 1)?.takeIf { it.length in 6..20 } else null
                    }
            }
            else -> null
        }
    }

    private fun extractStreamableShortcode(uri: Uri): String? {
        val host = uri.host.orEmpty().lowercase()
        if (!host.contains("streamable.com")) return null
        val segs = uri.pathSegments
        val candidate = if (segs.firstOrNull() == "e") segs.getOrNull(1) else segs.firstOrNull()
        return candidate?.takeIf { it.matches(Regex("^[a-zA-Z0-9]{3,16}$")) }
    }

    private fun extractGoogleDriveId(uri: Uri): String? {
        val host = uri.host.orEmpty().lowercase()
        if (!host.contains("drive.google.com")) return null
        val segs = uri.pathSegments
        val dIdx = segs.indexOf("d")
        if (dIdx >= 0) {
            return segs.getOrNull(dIdx + 1)?.takeIf { it.length in 10..80 }
        }
        return uri.getQueryParameter("id")?.takeIf { it.length in 10..80 }
    }

    fun resolveQuick(rawUrl: String): ResolvedSocialVideo {
        val clean = rawUrl.replace("\r", "").replace("\n", "").trim()
        if (!isSafeExternalHttpsUrl(clean)) {
            return ResolvedSocialVideo(SocialVideoMode.UNSUPPORTED, "", "Lien invalide", clean)
        }
        val uri = Uri.parse(clean)
        val host = uri.host.orEmpty().lowercase()
        val pathLower = uri.path.orEmpty().lowercase()

        if (pathLower.endsWith(".mp4") ||
            pathLower.endsWith(".m3u8") ||
            pathLower.endsWith(".webm") ||
            pathLower.endsWith(".mov") ||
            pathLower.endsWith(".mpd") ||
            host.contains("catbox.moe")
        ) {
            val label = if (host.contains("catbox.moe")) "Catbox · Direct" else "Vidéo directe"
            return ResolvedSocialVideo(SocialVideoMode.NATIVE_EXOPLAYER, clean, label, clean)
        }

        if (host.contains("imgur.com") && pathLower.endsWith(".gifv")) {
            val mp4Url = clean.substringBeforeLast(".gifv") + ".mp4"
            return ResolvedSocialVideo(SocialVideoMode.NATIVE_EXOPLAYER, mp4Url, "Imgur MP4", clean)
        }

        if (host.contains("dropbox.com")) {
            val direct = clean
                .replace("www.dropbox.com", "dl.dropboxusercontent.com")
                .replace("?dl=0", "")
                .replace("&dl=0", "")
            val finalUrl = if (direct.contains("raw=1")) direct
            else if (direct.contains("?")) "$direct&raw=1" else "$direct?raw=1"
            return ResolvedSocialVideo(SocialVideoMode.NATIVE_EXOPLAYER, finalUrl, "Dropbox · Direct", clean)
        }

        extractStreamableShortcode(uri)?.let { code ->
            return ResolvedSocialVideo(
                SocialVideoMode.WEB_EMBED,
                "https://streamable.com/e/$code?autoplay=1&muted=1&loop=1",
                "Streamable",
                clean
            )
        }

        extractYouTubeId(uri)?.let { id ->
            return ResolvedSocialVideo(
                SocialVideoMode.WEB_EMBED,
                "https://www.youtube-nocookie.com/embed/$id?autoplay=1&mute=1&playsinline=1&rel=0&loop=1&playlist=$id",
                "YouTube",
                clean
            )
        }

        extractGoogleDriveId(uri)?.let { id ->
            return ResolvedSocialVideo(
                SocialVideoMode.WEB_EMBED,
                "https://drive.google.com/file/d/$id/preview",
                "Google Drive",
                clean
            )
        }

        if (host.contains("vimeo.com")) {
            val vid = uri.pathSegments.lastOrNull()?.takeIf { it.all(Char::isDigit) }
            if (!vid.isNullOrBlank()) {
                return ResolvedSocialVideo(
                    SocialVideoMode.WEB_EMBED,
                    "https://player.vimeo.com/video/$vid?autoplay=1&muted=1&loop=1",
                    "Vimeo",
                    clean
                )
            }
        }

        if (host.contains("dailymotion.com") || host.contains("dai.ly")) {
            val vid = if (host.contains("dai.ly")) {
                uri.pathSegments.firstOrNull()
            } else {
                val idx = uri.pathSegments.indexOf("video")
                if (idx >= 0) uri.pathSegments.getOrNull(idx + 1) else null
            }
            if (!vid.isNullOrBlank()) {
                return ResolvedSocialVideo(
                    SocialVideoMode.WEB_EMBED,
                    "https://www.dailymotion.com/embed/video/$vid?autoplay=1&mute=1",
                    "Dailymotion",
                    clean
                )
            }
        }

        return ResolvedSocialVideo(SocialVideoMode.WEB_EMBED, clean, "Lecteur Web", clean)
    }

    /**
     * Résolution asynchrone : tente d'extraire le flux MP4 direct sur Streamable
     * afin de lire en natif dans ExoPlayer sans WebView ni publicité.
     */
    suspend fun resolveForAutoplay(rawUrl: String): ResolvedSocialVideo = withContext(Dispatchers.IO) {
        val quick = resolveQuick(rawUrl)
        if (quick.mode != SocialVideoMode.WEB_EMBED) return@withContext quick

        val uri = runCatching { Uri.parse(quick.originalUrl) }.getOrNull() ?: return@withContext quick
        val streamableCode = extractStreamableShortcode(uri)
        if (streamableCode != null) {
            val directMp4 = runCatching {
                val req = Request.Builder()
                    .url("https://api.streamable.com/videos/$streamableCode")
                    .header("User-Agent", "Animstream-Android/1.0")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val body = resp.body?.string().orEmpty()
                    if (body.isBlank()) return@use null
                    val files = JSONObject(body).optJSONObject("files") ?: return@use null
                    val mp4Obj = files.optJSONObject("mp4") ?: files.optJSONObject("mp4-mobile")
                    val rawMp4 = mp4Obj?.optString("url").orEmpty().let { url ->
                        if (url.startsWith("//")) "https:$url" else url
                    }
                    rawMp4.takeIf { isSafeExternalHttpsUrl(it) }
                }
            }.getOrNull()

            if (!directMp4.isNullOrBlank()) {
                return@withContext ResolvedSocialVideo(
                    mode = SocialVideoMode.NATIVE_EXOPLAYER,
                    playbackUrl = directMp4,
                    hostLabel = "Streamable · HD",
                    originalUrl = quick.originalUrl
                )
            }
        }

        quick
    }
}

private tailrec fun Context.findLifecycleOwner(): LifecycleOwner? = when (this) {
    is LifecycleOwner -> this
    is ContextWrapper -> baseContext.findLifecycleOwner()
    else -> null
}

@OptIn(UnstableApi::class)
@Composable
fun SocialFeedVideoPlayer(
    title: String,
    videoUrl: String,
    thumbnailUrl: String,
    isActiveOnScreen: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val theme = LocalAnimstreamTheme.current
    val lifecycleOwner = remember(context) { context.findLifecycleOwner() }
    var resolved by remember(videoUrl) {
        mutableStateOf(SocialVideoUrlHelper.resolveQuick(videoUrl))
    }
    var isResolving by remember(videoUrl) { mutableStateOf(true) }
    var isMuted by remember(videoUrl) { mutableStateOf(true) }
    var isPausedByUser by remember(videoUrl) { mutableStateOf(false) }
    var playbackError by remember(videoUrl) { mutableStateOf(false) }

    LaunchedEffect(videoUrl) {
        isResolving = true
        playbackError = false
        resolved = SocialVideoUrlHelper.resolveForAutoplay(videoUrl)
        isResolving = false
    }

    if (resolved.mode == SocialVideoMode.UNSUPPORTED) {
        return
    }

    val shouldPlayNow = isActiveOnScreen && !isPausedByUser

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(14.dp))
            .background(theme.surfaceMuted)
            .border(1.dp, theme.textOnSurface.copy(alpha = 0.16f), RoundedCornerShape(14.dp))
    ) {
        if (!isActiveOnScreen || playbackError) {
            if (thumbnailUrl.isNotBlank()) {
                AsyncImage(
                    model = thumbnailUrl,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x66000000))
                    .clickable { playbackError = false; isPausedByUser = false },
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    color = theme.surface.copy(alpha = 0.85f),
                    shape = CircleShape,
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Lire la vidéo",
                            tint = theme.textOnSurface,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
            }
        } else if (resolved.mode == SocialVideoMode.NATIVE_EXOPLAYER) {
            val exoPlayer = remember(resolved.playbackUrl) {
                val httpFactory = DefaultHttpDataSource.Factory()
                    .setUserAgent("Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36")
                    .setAllowCrossProtocolRedirects(true)
                val mediaBuilder = MediaItem.Builder().setUri(Uri.parse(resolved.playbackUrl))
                if (resolved.playbackUrl.contains(".m3u8", ignoreCase = true)) {
                    mediaBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
                }
                ExoPlayer.Builder(context)
                    .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
                    .build()
                    .apply {
                        repeatMode = Player.REPEAT_MODE_ONE
                        volume = 0f
                        setMediaItem(mediaBuilder.build())
                        prepare()
                        playWhenReady = true
                    }
            }

            LaunchedEffect(exoPlayer, isMuted) {
                exoPlayer.volume = if (isMuted) 0f else 1f
            }

            LaunchedEffect(exoPlayer, shouldPlayNow) {
                exoPlayer.playWhenReady = shouldPlayNow
            }

            DisposableEffect(exoPlayer) {
                val listener = object : Player.Listener {
                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        playbackError = true
                    }
                }
                exoPlayer.addListener(listener)
                onDispose {
                    exoPlayer.removeListener(listener)
                    exoPlayer.release()
                }
            }

            DisposableEffect(lifecycleOwner, exoPlayer) {
                val owner = lifecycleOwner
                if (owner == null) {
                    onDispose { }
                } else {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                            exoPlayer.playWhenReady = false
                            runCatching { exoPlayer.pause() }
                        } else if (event == Lifecycle.Event.ON_RESUME && shouldPlayNow) {
                            exoPlayer.playWhenReady = true
                        }
                    }
                    owner.lifecycle.addObserver(observer)
                    onDispose { owner.lifecycle.removeObserver(observer) }
                }
            }

            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        player = exoPlayer
                    }
                },
                update = { view ->
                    if (view.player !== exoPlayer) {
                        view.player = exoPlayer
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .clickable { isPausedByUser = !isPausedByUser }
            )
        } else {
            InlineSocialWebVideo(
                embedUrl = resolved.playbackUrl,
                shouldPlay = shouldPlayNow,
                modifier = Modifier.fillMaxSize()
            )
        }

        // Badge source vidéo + état lecture
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = theme.surfaceMuted.copy(alpha = 0.78f),
                shape = RoundedCornerShape(8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = CineFlowIcons.Videocam,
                        contentDescription = null,
                        tint = theme.gold,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = resolved.hostLabel,
                        color = theme.textOnSurface,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            if (isResolving) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = theme.gold
                )
            }
        }

        // Contrôles flottants (Son + Plein écran)
        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (resolved.mode == SocialVideoMode.NATIVE_EXOPLAYER) {
                Surface(
                    onClick = { isMuted = !isMuted },
                    color = Color(0xCC08090C),
                    shape = CircleShape,
                    modifier = Modifier.size(34.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isMuted) CineFlowIcons.VolumeOff else CineFlowIcons.VolumeUp,
                            contentDescription = if (isMuted) "Activer le son" else "Couper le son",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            Surface(
                onClick = {
                    val intent = Intent(context, ExoPlayerActivity::class.java).apply {
                        putExtra("EXTRA_EPISODE_KEY", "social_${videoUrl.hashCode()}")
                        putExtra("EXTRA_TITLE", title.ifBlank { "Vidéo Social" })
                        if (resolved.mode == SocialVideoMode.NATIVE_EXOPLAYER) {
                            putExtra("EXTRA_VIDEO_URL", resolved.playbackUrl)
                            putExtra("EXTRA_IFRAME_URL", resolved.originalUrl)
                            putExtra("EXTRA_USE_WEB_PLAYER", false)
                        } else {
                            putExtra("EXTRA_VIDEO_URL", "")
                            putExtra("EXTRA_IFRAME_URL", resolved.playbackUrl)
                            putExtra("EXTRA_USE_WEB_PLAYER", true)
                        }
                        putExtra("EXTRA_REFERER", resolved.originalUrl)
                        putExtra("EXTRA_USER_AGENT", "Animstream-Android/1.0")
                        putExtra("EXTRA_IS_OFFLINE", false)
                        putExtra("EXTRA_HAS_NEXT", false)
                    }
                    runCatching { context.startActivity(intent) }
                },
                color = Color(0xCC08090C),
                shape = CircleShape,
                modifier = Modifier.size(34.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = CineFlowIcons.Fullscreen,
                        contentDescription = "Plein écran",
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun InlineSocialWebVideo(
    embedUrl: String,
    shouldPlay: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val webViewRef = remember { mutableStateOf<WebView?>(null) }
    val lifecycleOwner = remember(context) { context.findLifecycleOwner() }

    DisposableEffect(lifecycleOwner, webViewRef.value) {
        val wv = webViewRef.value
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
                    if (shouldPlay) {
                        runCatching {
                            wv.resumeTimers()
                            wv.onResume()
                        }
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

    LaunchedEffect(shouldPlay, webViewRef.value) {
        val wv = webViewRef.value ?: return@LaunchedEffect
        if (shouldPlay) {
            wv.resumeTimers()
            wv.onResume()
        } else {
            wv.onPause()
            wv.pauseTimers()
            wv.evaluateJavascript(
                "try { document.querySelectorAll('video, audio').forEach(function(v){ v.pause(); }); } catch(e){}",
                null
            )
        }
    }

    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setBackgroundColor(android.graphics.Color.BLACK)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                @Suppress("DEPRECATION")
                settings.allowFileAccessFromFileURLs = false
                @Suppress("DEPRECATION")
                settings.allowUniversalAccessFromFileURLs = false
                @Suppress("DEPRECATION")
                settings.setGeolocationEnabled(false)
                @Suppress("DEPRECATION")
                settings.saveFormData = false
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    settings.safeBrowsingEnabled = true
                }
                settings.javaScriptCanOpenWindowsAutomatically = false
                settings.setSupportMultipleWindows(false)
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                runCatching {
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onCreateWindow(
                        view: WebView?,
                        isDialog: Boolean,
                        isUserGesture: Boolean,
                        resultMsg: android.os.Message?
                    ): Boolean = false

                    override fun onJsAlert(
                        view: WebView?,
                        url: String?,
                        message: String?,
                        result: android.webkit.JsResult?
                    ): Boolean {
                        result?.cancel()
                        return true
                    }

                    override fun onJsConfirm(
                        view: WebView?,
                        url: String?,
                        message: String?,
                        result: android.webkit.JsResult?
                    ): Boolean {
                        result?.cancel()
                        return true
                    }

                    override fun onJsPrompt(
                        view: WebView?,
                        url: String?,
                        message: String?,
                        defaultValue: String?,
                        result: android.webkit.JsPromptResult?
                    ): Boolean {
                        result?.cancel()
                        return true
                    }
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val url = request?.url?.toString().orEmpty()
                        return !url.startsWith("https://")
                    }
                }
                if (embedUrl.startsWith("https://")) {
                    tag = embedUrl
                    loadUrl(embedUrl)
                }
                webViewRef.value = this
            }
        },
        update = { wv ->
            if (wv.tag != embedUrl && embedUrl.startsWith("https://")) {
                wv.tag = embedUrl
                wv.loadUrl(embedUrl)
            }
        },
        onRelease = { wv ->
            runCatching {
                wv.stopLoading()
                wv.loadUrl("about:blank")
                wv.webChromeClient = null
                wv.webViewClient = WebViewClient()
                wv.removeAllViews()
                wv.destroy()
            }
        },
        modifier = modifier
    )
}
