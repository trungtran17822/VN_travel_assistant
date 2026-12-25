package com.smartheritage.feature.cameraar.components

import android.annotation.SuppressLint
import android.hardware.camera2.CaptureRequest
import android.util.Range
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.smartheritage.core.inputsource.InputFrame
import com.smartheritage.core.inputsource.LiveHardwareSource
import java.util.concurrent.Executors

/**
 * Full-screen camera stream surface:
 *  - In QDC Replay Mode (`isQdcReplayMode == true`): renders decoded JPG/MP4/asset replay frames
 *    from [QdcReplaySource] while every frame runs through the full real AI pipeline.
 *  - In Live Mode: binds CameraX [PreviewView] with [Camera2Interop] dynamic FPS range
 *    matching `SystemStateOrchestrator` (e.g., 15–20 fps in INTERACT, 30/60 fps in EXPLORE).
 */
@SuppressLint("UnsafeOptInUsageError")
@Composable
fun FullScreenCameraFeed(
    isQdcReplayMode: Boolean,
    hasCameraPermission: Boolean,
    targetFps: Int,
    latestFrame: InputFrame?,
    liveHardwareSource: LiveHardwareSource,
    modifier: Modifier = Modifier,
) {
    if (isQdcReplayMode) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF0A2920), Color(0xFF103B2F), Color(0xFF061A14)),
                    ),
                ),
        ) {
            latestFrame?.bitmap?.let { bmp ->
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "QDC Replay Camera Feed",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        return
    }

    if (!hasCameraPermission) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF0A2920), Color(0xFF123E31), Color(0xFF061913)),
                    ),
                ),
        ) {
            Text(
                text = "SmartHeritageKit • Camera Offline Preview",
                color = Color.White.copy(alpha = 0.65f),
                fontSize = 13.sp,
            )
        }
        return
    }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val analyzerExecutor = remember { Executors.newSingleThreadExecutor() }

    DisposableEffect(Unit) {
        onDispose { analyzerExecutor.shutdown() }
    }

    AndroidView(
        factory = { ctx ->
            PreviewView(ctx).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            }
        },
        update = { previewView ->
            val providerFuture = ProcessCameraProvider.getInstance(context)
            providerFuture.addListener(
                {
                    try {
                        val cameraProvider = providerFuture.get()
                        val fpsRange = Range(targetFps.coerceIn(15, 30), targetFps.coerceIn(15, 60))

                        val previewBuilder = Preview.Builder()
                        Camera2Interop.Extender(previewBuilder)
                            .setCaptureRequestOption(
                                CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                                fpsRange,
                            )
                        val preview = previewBuilder.build().also {
                            it.surfaceProvider = previewView.surfaceProvider
                        }

                        val analysis = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()
                            .also { imageAnalysis ->
                                imageAnalysis.setAnalyzer(analyzerExecutor) { imageProxy ->
                                    val yBuffer = imageProxy.planes.firstOrNull()?.buffer
                                    var hash = imageProxy.width * 31 + imageProxy.height
                                    if (yBuffer != null && yBuffer.remaining() >= 16) {
                                        val step = (yBuffer.remaining() / 16).coerceAtLeast(1)
                                        var idx = 0
                                        while (idx < yBuffer.limit()) {
                                            hash = 31 * hash + (yBuffer.get(idx).toInt() and 0xFF)
                                            idx += step
                                        }
                                    }
                                    val frameBitmap = runCatching { imageProxy.toBitmap() }.getOrNull()
                                    liveHardwareSource.submitLiveCameraFrame(
                                        bitmap = frameBitmap,
                                        width = imageProxy.width,
                                        height = imageProxy.height,
                                        luminanceHash = hash,
                                    )
                                    imageProxy.close()
                                }
                            }

                        cameraProvider.unbindAll()
                        cameraProvider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            analysis,
                        )
                    } catch (_: Exception) {
                        // Safe fallback on emulators without physical camera
                    }
                },
                ContextCompat.getMainExecutor(context),
            )
        },
        modifier = modifier.fillMaxSize(),
    )
}
