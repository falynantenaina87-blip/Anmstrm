package com.cineflow.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cineflow.app.ui.icons.CineFlowIcons
import com.cineflow.app.ui.theme.LocalAnimstreamTheme
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

enum class DownloadBurstStyle {
    STANDARD,
    SUPER_SPEED,
    BATCH_SEASON,
    COMPLETED
}

internal data class BubbleParticle(
    val id: Long,
    val icon: ImageVector,
    val tint: Color,
    val glowColor: Color,
    val startXRatio: Float,
    val targetYOffsetDp: Float,
    val driftXOffsetDp: Float,
    val baseScale: Float,
    val rotationDeg: Float,
    val delayMs: Long,
    val durationMs: Int,
    val wobbleAmpDp: Float
)

internal data class ShockwaveRipple(
    val id: Long,
    val color: Color
)

class DownloadBurstState {
    internal val activeBursts = mutableStateListOf<BubbleParticle>()
    internal val activeRipples = mutableStateListOf<ShockwaveRipple>()
    private var counter = 0L

    fun trigger(isSuperSpeed: Boolean = false) {
        trigger(if (isSuperSpeed) DownloadBurstStyle.SUPER_SPEED else DownloadBurstStyle.STANDARD)
    }

    fun trigger(style: DownloadBurstStyle) {
        val count = when (style) {
            DownloadBurstStyle.STANDARD -> 16
            DownloadBurstStyle.SUPER_SPEED -> 24
            DownloadBurstStyle.BATCH_SEASON -> 26
            DownloadBurstStyle.COMPLETED -> 20
        }

        val rippleColor = when (style) {
            DownloadBurstStyle.SUPER_SPEED -> Color(0xFFFBBF24)
            DownloadBurstStyle.COMPLETED -> Color(0xFF10B981)
            DownloadBurstStyle.BATCH_SEASON -> Color(0xFFA855F7)
            DownloadBurstStyle.STANDARD -> Color(0xFFEAB84B)
        }
        activeRipples.add(ShockwaveRipple(id = ++counter, color = rippleColor))

        val tintChoices = when (style) {
            DownloadBurstStyle.SUPER_SPEED -> listOf(
                Color(0xFFEAB84B),
                Color(0xFFFBBF24),
                Color(0xFF38BDF8),
                Color(0xFFA855F7),
                Color(0xFFFB7185)
            )
            DownloadBurstStyle.BATCH_SEASON -> listOf(
                Color(0xFFEAB84B),
                Color(0xFFA855F7),
                Color(0xFFFBBF24),
                Color(0xFFFB7185),
                Color(0xFF38BDF8)
            )
            DownloadBurstStyle.COMPLETED -> listOf(
                Color(0xFF34D399),
                Color(0xFF10B981),
                Color(0xFFFBBF24),
                Color(0xFF38BDF8)
            )
            DownloadBurstStyle.STANDARD -> listOf(
                Color(0xFFEAB84B),
                Color(0xFF5F222A),
                Color(0xFFFB7185),
                Color(0xFFFDA4AF),
                Color(0xFFFBBF24)
            )
        }

        val iconChoices = when (style) {
            DownloadBurstStyle.SUPER_SPEED -> listOf(
                CineFlowIcons.Bolt,
                CineFlowIcons.Download,
                CineFlowIcons.ArrowDownward,
                CineFlowIcons.CloudDownload,
                Icons.Default.Star
            )
            DownloadBurstStyle.BATCH_SEASON -> listOf(
                CineFlowIcons.Download,
                CineFlowIcons.CloudDownload,
                CineFlowIcons.PlaylistPlay,
                Icons.Default.Star,
                CineFlowIcons.ArrowDownward
            )
            DownloadBurstStyle.COMPLETED -> listOf(
                CineFlowIcons.DownloadDone,
                Icons.Default.Check,
                Icons.Default.Star,
                CineFlowIcons.CheckCircle
            )
            DownloadBurstStyle.STANDARD -> listOf(
                CineFlowIcons.Download,
                CineFlowIcons.ArrowDownward,
                CineFlowIcons.CloudDownload,
                Icons.Default.Check
            )
        }

        val newParticles = (0 until count).map { i ->
            val id = ++counter
            val randomTint = tintChoices[Random.nextInt(tintChoices.size)]
            val randomIcon = iconChoices[Random.nextInt(iconChoices.size)]

            val startX = 0.16f + (Random.nextFloat() * 0.68f)
            val driftX = (Random.nextFloat() - 0.5f) * 165f
            val targetY = -(240f + Random.nextFloat() * 340f)
            val scale = 0.78f + Random.nextFloat() * 0.62f
            val rotation = (Random.nextFloat() - 0.5f) * 44f
            val delayMs = (i * 22L) + Random.nextLong(0, 55)
            val duration = 1150 + Random.nextInt(480)
            val wobble = 14f + Random.nextFloat() * 14f

            BubbleParticle(
                id = id,
                icon = randomIcon,
                tint = randomTint,
                glowColor = randomTint.copy(alpha = 0.42f),
                startXRatio = startX,
                targetYOffsetDp = targetY,
                driftXOffsetDp = driftX,
                baseScale = scale,
                rotationDeg = rotation,
                delayMs = delayMs,
                durationMs = duration,
                wobbleAmpDp = wobble
            )
        }
        activeBursts.addAll(newParticles)
    }

    internal fun remove(particleId: Long) {
        activeBursts.removeAll { it.id == particleId }
    }

    internal fun removeRipple(rippleId: Long) {
        activeRipples.removeAll { it.id == rippleId }
    }
}

@Composable
fun rememberDownloadBurstState(): DownloadBurstState {
    return remember { DownloadBurstState() }
}

/**
 * Superposition visuelle non intrusive projetant des bulles d'icônes de téléchargement
 * effervescentes + onde de choc néon (style réactions stories) quand un téléchargement démarre ou finit.
 */
@Composable
fun DownloadReactionBurstOverlay(
    state: DownloadBurstState,
    modifier: Modifier = Modifier
) {
    if (state.activeBursts.isEmpty() && state.activeRipples.isEmpty()) return
    BoxWithConstraints(
        modifier = modifier.fillMaxSize()
    ) {
        val maxWidthDp = maxWidth
        state.activeRipples.forEach { ripple ->
            key(ripple.id) {
                ShockwaveRing(
                    ripple = ripple,
                    onFinished = { state.removeRipple(ripple.id) }
                )
            }
        }
        state.activeBursts.forEach { particle ->
            key(particle.id) {
                SingleBubbleParticle(
                    particle = particle,
                    containerWidth = maxWidthDp,
                    onFinished = { state.remove(particle.id) }
                )
            }
        }
    }
}

@Composable
private fun ShockwaveRing(
    ripple: ShockwaveRipple,
    onFinished: () -> Unit
) {
    val anim = remember { Animatable(0f) }
    LaunchedEffect(ripple.id) {
        anim.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 680, easing = FastOutSlowInEasing)
        )
        onFinished()
    }
    val p = anim.value
    if (p <= 0f) return

    Canvas(modifier = Modifier.fillMaxSize()) {
        val center = Offset(size.width * 0.5f, size.height - 96.dp.toPx())
        val maxRadius = size.width * 0.62f
        val radius = maxRadius * p
        val alpha = (1f - p).coerceIn(0f, 1f) * 0.55f
        drawCircle(
            color = ripple.color.copy(alpha = alpha),
            radius = radius,
            center = center,
            style = Stroke(width = (6.dp.toPx() * (1f - p * 0.65f)).coerceAtLeast(1.5f))
        )
    }
}

@Composable
private fun SingleBubbleParticle(
    particle: BubbleParticle,
    containerWidth: Dp,
    onFinished: () -> Unit
) {
    val progress = remember { Animatable(0f) }

    LaunchedEffect(particle.id) {
        if (particle.delayMs > 0L) {
            delay(particle.delayMs)
        }
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = particle.durationMs,
                easing = FastOutSlowInEasing
            )
        )
        onFinished()
    }

    val p = progress.value
    if (p <= 0f) return

    val scale = when {
        p < 0.18f -> (p / 0.18f) * 1.30f * particle.baseScale
        p < 0.34f -> (1.30f - ((p - 0.18f) / 0.16f) * 0.30f) * particle.baseScale
        p > 0.72f -> (1.0f - ((p - 0.72f) / 0.28f) * 0.45f) * particle.baseScale
        else -> 1.0f * particle.baseScale
    }

    val alpha = when {
        p < 0.14f -> (p / 0.14f)
        p > 0.64f -> 1.0f - ((p - 0.64f) / 0.36f)
        else -> 1.0f
    }

    val wobble = sin(p * PI.toFloat() * 2.2f) * particle.wobbleAmpDp
    val currentX = (containerWidth * particle.startXRatio) + (particle.driftXOffsetDp * p).dp + wobble.dp - 22.dp
    val currentYOffset = (particle.targetYOffsetDp * p).dp - 76.dp

    Box(
        modifier = Modifier
            .fillMaxSize()
            .offset(x = currentX, y = 0.dp),
        contentAlignment = Alignment.BottomStart
    ) {
        Box(
            modifier = Modifier
                .offset(y = currentYOffset)
                .scale(scale)
                .alpha(alpha)
                .rotate(particle.rotationDeg * (1f - p * 0.55f))
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            particle.glowColor,
                            particle.glowColor.copy(alpha = 0.16f),
                            Color.Transparent
                        )
                    )
                )
                .padding(5.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(35.dp)
                    .clip(CircleShape)
                    .background(LocalAnimstreamTheme.current.surface.copy(alpha = 0.93f))
                    .border(1.2.dp, particle.tint.copy(alpha = 0.72f), CircleShape)
                    .padding(6.dp),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = particle.icon,
                    contentDescription = null,
                    tint = particle.tint,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
