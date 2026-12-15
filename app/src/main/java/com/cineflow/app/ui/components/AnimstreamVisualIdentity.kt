package com.cineflow.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cineflow.app.ui.theme.LocalAnimstreamTheme
import kotlin.math.abs

data class AnimeAuraColors(
    val primary: Color,
    val secondary: Color,
    val glow: Color,
    val surfaceTint: Color
)

private val CuratedAnimeAuras = listOf(
    AnimeAuraColors(
        primary = Color(0xFFEAB84B),
        secondary = Color(0xFFDC2626),
        glow = Color(0x445F222A),
        surfaceTint = Color(0xFF3A2338)
    ),
    AnimeAuraColors(
        primary = Color(0xFF7DD3FC),
        secondary = Color(0xFFEAB84B),
        glow = Color(0x4038BDF8),
        surfaceTint = Color(0xFF2F233C)
    ),
    AnimeAuraColors(
        primary = Color(0xFFD8B4FE),
        secondary = Color(0xFFEAB84B),
        glow = Color(0x42A855F7),
        surfaceTint = Color(0xFF36213B)
    ),
    AnimeAuraColors(
        primary = Color(0xFFEAB84B),
        secondary = Color(0xFFFDE047),
        glow = Color(0x40EAB84B),
        surfaceTint = Color(0xFF3A2338)
    ),
    AnimeAuraColors(
        primary = Color(0xFF34D399),
        secondary = Color(0xFFEAB84B),
        glow = Color(0x3D10B981),
        surfaceTint = Color(0xFF2B2438)
    )
)

fun resolveAnimeAura(seed: String, genres: List<String> = emptyList()): AnimeAuraColors {
    val genreJoined = genres.joinToString(" ").lowercase()
    return when {
        genreJoined.contains("cyber") || genreJoined.contains("sci") || genreJoined.contains("mecha") ->
            CuratedAnimeAuras[1]
        genreJoined.contains("fantas") || genreJoined.contains("magi") || genreJoined.contains("isekai") ->
            CuratedAnimeAuras[2]
        genreJoined.contains("aventure") || genreJoined.contains("sport") || genreJoined.contains("coméd") ->
            CuratedAnimeAuras[3]
        genreJoined.contains("horreur") || genreJoined.contains("action") || genreJoined.contains("thriller") ->
            CuratedAnimeAuras[0]
        else -> {
            val idx = abs(seed.hashCode()) % CuratedAnimeAuras.size
            CuratedAnimeAuras[idx]
        }
    }
}

@Composable
fun ShimmerProgressBar(
    progress: Float?,
    modifier: Modifier = Modifier,
    accentColor: Color = LocalAnimstreamTheme.current.accent,
    secondaryColor: Color = LocalAnimstreamTheme.current.gold,
    trackColor: Color = LocalAnimstreamTheme.current.surfaceMuted,
    height: Dp = 6.dp
) {
    val infiniteTransition = rememberInfiniteTransition(label = "shimmerBar")
    val shimmerFraction by infiniteTransition.animateFloat(
        initialValue = -0.35f,
        targetValue = 1.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1350, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmerOffset"
    )

    val shape = RoundedCornerShape(height / 2)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(shape)
            .background(trackColor)
    ) {
        if (progress == null) {
            // Indéterminé animé néon
            Canvas(modifier = Modifier.fillMaxSize()) {
                val barW = size.width * 0.45f
                val startX = (size.width + barW) * ((shimmerFraction + 0.35f) / 1.70f) - barW
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            accentColor,
                            secondaryColor,
                            accentColor,
                            Color.Transparent
                        ),
                        startX = startX,
                        endX = startX + barW
                    )
                )
            }
        } else {
            val clamped = progress.coerceIn(0f, 1f)
            if (clamped > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(clamped)
                        .fillMaxHeight()
                        .clip(shape)
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(accentColor, secondaryColor)
                            )
                        )
                ) {
                    if (clamped < 1f) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val glowW = size.width * 0.45f
                            val startX = size.width * shimmerFraction
                            drawRect(
                                brush = Brush.horizontalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        Color(0x88FFFFFF),
                                        Color.Transparent
                                    ),
                                    startX = startX - glowW * 0.5f,
                                    endX = startX + glowW * 0.5f
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CircularVaultProgressRing(
    completed: Int,
    total: Int,
    accentColor: Color = LocalAnimstreamTheme.current.gold,
    size: Dp = 44.dp,
    modifier: Modifier = Modifier
) {
    val ratio = if (total > 0) (completed.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
    val animatedRatio by animateFloatAsState(
        targetValue = ratio,
        animationSpec = tween(durationMillis = 550),
        label = "vaultRing"
    )
    val ringColor = if (completed >= total && total > 0) Color(0xFF10B981) else accentColor

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = 3.5.dp.toPx()
            drawArc(
                color = Color(0x33FFFFFF),
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
            if (animatedRatio > 0f) {
                drawArc(
                    brush = Brush.sweepGradient(
                        colors = listOf(ringColor, Color(0xFFFBBF24), ringColor)
                    ),
                    startAngle = -90f,
                    sweepAngle = 360f * animatedRatio,
                    useCenter = false,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
            }
        }
        Text(
            text = "$completed/$total",
            color = if (completed >= total && total > 0) Color(0xFF34D399) else Color.White,
            fontSize = 10.sp,
            fontWeight = FontWeight.Black
        )
    }
}

@Composable
fun NeonTagBadge(
    text: String,
    accentColor: Color,
    containerColor: Color = LocalAnimstreamTheme.current.surfaceMuted.copy(alpha = 0.85f),
    modifier: Modifier = Modifier
) {
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(7.dp),
        modifier = modifier.border(
            width = 1.dp,
            color = accentColor.copy(alpha = 0.55f),
            shape = RoundedCornerShape(7.dp)
        )
    ) {
        Text(
            text = text,
            color = accentColor,
            fontSize = 9.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 0.7.sp,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp)
        )
    }
}

fun Modifier.tactilePressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.96f
): Modifier = composed {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 500f),
        label = "tactileScale"
    )
    this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

@Composable
fun rememberHapticTrigger(): () -> Unit {
    val haptic = LocalHapticFeedback.current
    return remember(haptic) {
        {
            runCatching {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        }
    }
}
