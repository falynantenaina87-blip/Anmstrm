package com.cineflow.app.player

import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
        val referer = intent.getStringExtra("EXTRA_REFERER") ?: ""
        val userAgent = intent.getStringExtra("EXTRA_USER_AGENT") ?: "CineFlow-Android/1.0"
        val origin = intent.getStringExtra("EXTRA_ORIGIN") ?: ""
        val hasNextEpisode = intent.getBooleanExtra("EXTRA_HAS_NEXT", false)
        val isOffline = intent.getBooleanExtra("EXTRA_IS_OFFLINE", false)

        progressDao = AppDatabase.getDatabase(applicationContext).playbackProgressDao()
        trackSelector = DefaultTrackSelector(this)

        val player = buildExoPlayer(
            url = videoUrl,
            referer = referer,
            userAgent = userAgent,
            origin = origin,
            isOffline = isOffline
        )
        exoPlayer = player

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

        setContent {
            NativePlayerOverlayScreen(
                title = title,
                player = player,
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
        isOffline: Boolean
    ): ExoPlayer {
        val headers = buildMap {
            if (referer.isNotEmpty()) put("Referer", referer)
            if (origin.isNotEmpty()) put("Origin", origin)
        }

        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(userAgent)
            .setDefaultRequestProperties(headers)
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
    player: ExoPlayer,
    trackSelector: DefaultTrackSelector,
    hasNextEpisode: Boolean,
    onBack: () -> Unit,
    onNextEpisode: () -> Unit
) {
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var selectedQuality by remember { mutableStateOf("Auto") }
    var showQualityMenu by remember { mutableStateOf(false) }

    val speeds = listOf(0.5f, 1.0f, 1.25f, 1.5f, 2.0f)
    val qualities = listOf("Auto" to Int.MAX_VALUE, "1080p" to 1080, "720p" to 720, "480p" to 480)

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    this.player = player
                    useController = true
                    setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
                }
            }
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(Color(0x88000000))
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour", tint = Color.White)
                }
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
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

                if (hasNextEpisode) {
                    Button(
                        onClick = onNextEpisode,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Épisode suivant", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Default.SkipNext, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}
