package com.cineflow.app.ui.components

import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cineflow.app.transfer.QrCodeUtils
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@Composable
fun QrScannerView(
    accentColor: Color,
    hintText: String,
    onQrScanned: (String) -> Unit,
    onError: (String) -> Unit,
    onClose: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val alreadyHandled = remember { AtomicBoolean(false) }
    var activeCamera by remember { mutableStateOf<Camera?>(null) }
    var torchOn by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { activeCamera?.cameraControl?.enableTorch(false) }
            runCatching { analysisExecutor.shutdown() }
        }
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(22.dp))
            .background(Color.Black)
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val previewView = PreviewView(ctx).apply {
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                }
                val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                cameraProviderFuture.addListener(
                    {
                        runCatching {
                            val provider = cameraProviderFuture.get()
                            val preview = Preview.Builder().build().also {
                                it.setSurfaceProvider(previewView.surfaceProvider)
                            }
                            val analysis = ImageAnalysis.Builder()
                                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                .build()
                                .also { imgAnalysis ->
                                    imgAnalysis.setAnalyzer(analysisExecutor) { imageProxy ->
                                        try {
                                            if (!alreadyHandled.get()) {
                                                val decoded = QrCodeUtils.decodeQrFromImageProxy(imageProxy)
                                                if (!decoded.isNullOrBlank() && alreadyHandled.compareAndSet(false, true)) {
                                                    ContextCompat.getMainExecutor(ctx).execute {
                                                        onQrScanned(decoded)
                                                    }
                                                }
                                            }
                                        } finally {
                                            imageProxy.close()
                                        }
                                    }
                                }
                            provider.unbindAll()
                            activeCamera = provider.bindToLifecycle(
                                lifecycleOwner,
                                CameraSelector.DEFAULT_BACK_CAMERA,
                                preview,
                                analysis
                            )
                        }.onFailure { err ->
                            ContextCompat.getMainExecutor(ctx).execute {
                                onError(err.localizedMessage ?: "Caméra indisponible pour scanner le QR code.")
                            }
                        }
                    },
                    ContextCompat.getMainExecutor(ctx)
                )
                previewView
            }
        )

        // Viseur semi-transparent avec cadre d'angles lumineux
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        ) {
            drawRect(Color.Black.copy(alpha = 0.45f))
            val frameSize = size.minDimension * 0.62f
            val left = (size.width - frameSize) / 2f
            val top = (size.height - frameSize) / 2f
            drawRoundRect(
                color = Color.Transparent,
                topLeft = Offset(left, top),
                size = Size(frameSize, frameSize),
                cornerRadius = CornerRadius(24.dp.toPx(), 24.dp.toPx()),
                blendMode = BlendMode.Clear
            )
            drawRoundRect(
                color = accentColor.copy(alpha = 0.35f),
                topLeft = Offset(left, top),
                size = Size(frameSize, frameSize),
                cornerRadius = CornerRadius(24.dp.toPx(), 24.dp.toPx()),
                style = Stroke(width = 1.5.dp.toPx())
            )
            val corner = 26.dp.toPx()
            val stroke = 4.dp.toPx()
            val right = left + frameSize
            val bottom = top + frameSize
            // Top-left
            drawLine(accentColor, Offset(left, top + corner), Offset(left, top), stroke, StrokeCap.Round)
            drawLine(accentColor, Offset(left, top), Offset(left + corner, top), stroke, StrokeCap.Round)
            // Top-right
            drawLine(accentColor, Offset(right - corner, top), Offset(right, top), stroke, StrokeCap.Round)
            drawLine(accentColor, Offset(right, top), Offset(right, top + corner), stroke, StrokeCap.Round)
            // Bottom-left
            drawLine(accentColor, Offset(left, bottom - corner), Offset(left, bottom), stroke, StrokeCap.Round)
            drawLine(accentColor, Offset(left, bottom), Offset(left + corner, bottom), stroke, StrokeCap.Round)
            // Bottom-right
            drawLine(accentColor, Offset(right - corner, bottom), Offset(right, bottom), stroke, StrokeCap.Round)
            drawLine(accentColor, Offset(right, bottom - corner), Offset(right, bottom), stroke, StrokeCap.Round)
        }

        // Actions haut de vue (Torche + Fermer)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (activeCamera?.cameraInfo?.hasFlashUnit() == true) {
                Surface(
                    onClick = {
                        torchOn = !torchOn
                        runCatching { activeCamera?.cameraControl?.enableTorch(torchOn) }
                    },
                    color = Color.Black.copy(alpha = 0.6f),
                    shape = CircleShape
                ) {
                    Text(
                        text = if (torchOn) "Flash ON" else "Flash",
                        color = if (torchOn) accentColor else Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            } else {
                Spacer(modifier = Modifier.width(1.dp))
            }

            if (onClose != null) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(34.dp)
                        .background(Color.Black.copy(alpha = 0.6f), CircleShape)
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Fermer la caméra", tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }
        }

        // Légende bas de vue
        Surface(
            color = Color.Black.copy(alpha = 0.68f),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Text(
                text = hintText,
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
            )
        }
    }
}
