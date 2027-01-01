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
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.smartheritage.core.citypack.model.Monument
import com.smartheritage.core.citypack.model.TimelineEra
import com.smartheritage.core.inputsource.InputFrame
import com.smartheritage.core.inputsource.LiveHardwareSource
import com.smartheritage.feature.timelensar.HeritageEnvironmentBackdrop
import com.smartheritage.feature.timelensar.TemporalImageProcessor
import java.util.concurrent.Executors

/**
 * Full-bleed Spatial Camera & Heritage Environment Backdrop:
 *  - Base Layer: Always renders [HeritageEnvironmentBackdrop] synchronized to [selectedYear]
 *    so QDC rack devices, covered lenses, or SnapshotAR thermal pauses NEVER produce black voids.
 *  - QDC Replay Mode: Displays external MP4/JPG feeds only when bright & valid; synthetic
 *    `QDC_ASSET_FALLBACK` keeps running 100% through ONNX/QNN while displaying high-res `.webp` backdrops.
 *  - Live Mode: Continuously samples Y-plane mean luminance (`DARK_LUMA_THRESHOLD = 12`) and
 *    smoothly fades live CameraX in ONLY when bright real frames arrive.
 */
@SuppressLint("UnsafeOptInUsageError")
@Composable
fun FullScreenCameraFeed(
    isQdcReplayMode: Boolean,
    hasCameraPermission: Boolean,
    targetFps: Int,
    monument: Monument?,
    selectedYear: Int,
    latestFrame: InputFrame?,
    isCameraDark: Boolean,
    liveHardwareSource: LiveHardwareSource,
    onCameraDarknessChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize()) {
        HeritageEnvironmentBackdrop(
            monument = monument,
            selectedEra = TimelineEra.nearestForYear(selectedYear),
            selectedYear = selectedYear,
            modifier = Modifier.fillMaxSize(),
        )

        if (isQdcReplayMode) {
            val frame = latestFrame
            if (
                frame != null &&
                frame.sourceTag != "QDC_ASSET_FALLBACK" &&
                TemporalImageProcessor.isBitmapVisuallyUsable(frame.bitmap)
            ) {
                Image(
                    bitmap = frame.bitmap!!.asImageBitmap(),
                    contentDescription = "QDC Replay Camera Feed",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            return
        }

        if (!hasCameraPermission) {
            return
        }

        val context = LocalContext.current
        val lifecycleOwner = LocalLifecycleOwner.current
        val analyzerExecutor = remember { Executors.newSingleThreadExecutor() }
        var previewViewRef by remember { mutableStateOf<PreviewView?>(null) }

        DisposableEffect(Unit) {
            onDispose {
                runCatching { ProcessCameraProvider.getInstance(context).get().unbindAll() }
                analyzerExecutor.shutdown()
            }
        }

        LaunchedEffect(previewViewRef, lifecycleOwner, targetFps) {
            val previewView = previewViewRef ?: return@LaunchedEffect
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

                        var darkFramesStreak = 0
                        var brightFramesStreak = 0

                        val analysis = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()
                            .also { imageAnalysis ->
                                imageAnalysis.setAnalyzer(analyzerExecutor) { imageProxy ->
                                    val yBuffer = imageProxy.planes.firstOrNull()?.buffer
                                    var hash = imageProxy.width * 31 + imageProxy.height
                                    var lumaSum = 0L
                                    var sampleCount = 0
                                    if (yBuffer != null && yBuffer.remaining() >= 32) {
                                        val step = (yBuffer.remaining() / 32).coerceAtLeast(1)
                                        var idx = 0
                                        while (idx < yBuffer.limit()) {
                                            val yVal = yBuffer.get(idx).toInt() and 0xFF
                                            hash = 31 * hash + yVal
                                            lumaSum += yVal
                                            sampleCount++
                                            idx += step
                                        }
                                    }

                                    val meanLuma = if (sampleCount > 0) lumaSum / sampleCount else 0L
                                    if (meanLuma < DARK_LUMA_THRESHOLD) {
                                        darkFramesStreak++
                                        brightFramesStreak = 0
                                        if (darkFramesStreak >= 3) {
                                            onCameraDarknessChanged(true)
                                        }
                                    } else {
                                        brightFramesStreak++
                                        darkFramesStreak = 0
                                        if (brightFramesStreak >= 3) {
                                            onCameraDarknessChanged(false)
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
                        onCameraDarknessChanged(true)
                    }
                },
                ContextCompat.getMainExecutor(context),
            )
        }

        val previewAlpha by animateFloatAsState(
            targetValue = if (isCameraDark) 0f else 1f,
            animationSpec = tween(durationMillis = 350),
            label = "cameraPreviewAlpha",
        )

        AndroidView(
            factory = { ctx ->
                PreviewView(ctx).apply {
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    previewViewRef = this
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .alpha(previewAlpha),
        )
    }
}

private const val DARK_LUMA_THRESHOLD = 12L
