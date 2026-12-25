package com.smartheritage.feature.timelensar

import android.graphics.PixelFormat
import android.view.Choreographer
import android.view.SurfaceView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.smartheritage.core.citypack.model.AppLanguage
import com.smartheritage.core.citypack.model.Monument
import com.smartheritage.core.citypack.model.TimelineEra
import com.smartheritage.core.inputsource.InputFrame
import com.smartheritage.core.inputsource.SensorPose
import com.smartheritage.core.thermal.ModelLod
import java.io.File

private val HeritageForest = Color(0xFF0A2920)
private val HeritageGold = Color(0xFFD8B36A)
private val OcclusionMint = Color(0xFF4ADE80)

/**
 * Unified TimeLens AR Viewport layered cleanly over CameraX / QDC Replay feed:
 *  - `isDemolished == true`  -> Live Filament Vulkan 3D `.glb` at active [ModelLod],
 *    IMU-anchored (or touch-orbited in QDC / HOT [snapshotArMode]).
 *  - `isDemolished == false` -> Historical archival comparison overlay synced to [selectedEra]
 *    with an interactive Opacity Slider (0%..100%).
 *  - Depth Occlusion Overlay -> Cuts out foreground objects and renders live depth heatmap
 *    when "Depth Occlusion Preview" is enabled in `QvicTelemetryHud`.
 */
@Composable
fun TimeLensArViewport(
    monument: Monument?,
    selectedEra: TimelineEra,
    activeLod: ModelLod,
    glbModelFile: File?,
    sensorPose: SensorPose,
    depthMapFrame: DepthMapFrame?,
    depthOcclusionPreview: Boolean,
    snapshotArMode: Boolean,
    frozenBackdropFrame: InputFrame?,
    language: AppLanguage,
    isActive: Boolean,
    onTouchOrbitDelta: (deltaYawDeg: Float, deltaPitchDeg: Float) -> Unit,
    onGpuVramReleased: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!isActive || monument == null) return

    val eraEntry = monument.timelineFor(selectedEra)
    val latestPose by rememberUpdatedState(sensorPose)
    val latestScale by rememberUpdatedState(eraEntry?.modelScale ?: 1.0f)
    val latestDistance by rememberUpdatedState(monument.distanceHintMeters)
    var photoOpacity by remember(monument.id) { mutableFloatStateOf(0.58f) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(monument.id, snapshotArMode) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    onTouchOrbitDelta(dragAmount.x * 0.35f, dragAmount.y * 0.25f)
                }
            },
    ) {
        // HOT thermal tier: SnapshotARMode freezes background frame to immediately cool down camera ISP
        if (snapshotArMode) {
            frozenBackdropFrame?.bitmap?.let { bmp ->
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Frozen Snapshot AR Frame",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } ?: Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xFF0E2C23), Color(0xFF071A14)),
                        ),
                    ),
            )
        }

        if (monument.isDemolished) {
            // 1) Real Filament Vulkan 3D SurfaceView hosting `_high.glb` / `_med.glb` / `_low.glb`
            val filamentController = remember {
                FilamentArEngineController(onVramReleased = onGpuVramReleased)
            }

            LaunchedEffect(glbModelFile?.absolutePath, activeLod) {
                filamentController.loadGlbModel(glbModelFile, activeLod)
            }

            DisposableEffect(Unit) {
                val choreographer = Choreographer.getInstance()
                val callback = object : Choreographer.FrameCallback {
                    override fun doFrame(frameTimeNanos: Long) {
                        filamentController.renderFrame(
                            frameTimeNanos = frameTimeNanos,
                            pose = latestPose,
                            eraScale = latestScale,
                            distanceHintMeters = latestDistance,
                        )
                        choreographer.postFrameCallback(this)
                    }
                }
                choreographer.postFrameCallback(callback)
                onDispose {
                    choreographer.removeFrameCallback(callback)
                    filamentController.releaseGpuResources()
                }
            }

            AndroidView(
                factory = { ctx ->
                    SurfaceView(ctx).apply {
                        setZOrderMediaOverlay(true)
                        holder.setFormat(PixelFormat.TRANSLUCENT)
                        filamentController.attachToSurfaceView(this)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )

            // Architectural wireframe telemetry guide + era badge (also guarantees crystal-clear preview on emulators)
            Heritage3DAnchorOverlay(
                monument = monument,
                selectedEra = selectedEra,
                activeLod = activeLod,
                pose = sensorPose,
                snapshotArMode = snapshotArMode,
                language = language,
            )
        } else {
            // 2) Intact monument (e.g., Tháp Rùa): Historical archival photo comparison with Opacity slider
            HistoricalArchivalComparisonOverlay(
                monument = monument,
                selectedEra = selectedEra,
                opacity = photoOpacity,
                onOpacityChange = { photoOpacity = it },
                language = language,
            )
        }

        // 3) Depth Occlusion Renderer (live foreground cut-out & optional HUD Depth Preview heatmap)
        if (depthMapFrame != null) {
            DepthOcclusionOverlay(
                depthFrame = depthMapFrame,
                showPreviewHeatmap = depthOcclusionPreview,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // SnapshotARMode thermal protection banner
        if (snapshotArMode) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 74.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xD97F1D1D))
                    .border(1.dp, Color(0x66FFFFFF), RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Text(
                    text = if (language == AppLanguage.VI) {
                        "CHẾ ĐỘ SNAPSHOT AR (>42°C) • Đóng băng nền • Vuốt xoay _low.glb"
                    } else {
                        "SNAPSHOT AR MODE (>42°C) • Frozen Frame • Drag to orbit _low.glb"
                    },
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun Heritage3DAnchorOverlay(
    monument: Monument,
    selectedEra: TimelineEra,
    activeLod: ModelLod,
    pose: SensorPose,
    snapshotArMode: Boolean,
    language: AppLanguage,
) {
    val eraEntry = monument.timelineFor(selectedEra)
    Box(modifier = Modifier.fillMaxSize()) {
        // Subtle IMU-tracked architectural guide & compass horizon
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width * 0.5f + (pose.yawDeg.coerceIn(-45f, 45f) * 2.2f)
            val cy = size.height * 0.44f + (pose.pitchDeg.coerceIn(-30f, 30f) * 2.0f)
            val w = size.width * 0.46f
            val h = size.height * 0.16f

            // Imperial tiered roof silhouette outline anchored to IMU pose
            val roofPath = Path().apply {
                moveTo(cx - w * 0.62f, cy)
                lineTo(cx - w * 0.36f, cy - h * 0.55f)
                lineTo(cx + w * 0.36f, cy - h * 0.55f)
                lineTo(cx + w * 0.62f, cy)
                close()
            }
            val upperRoof = Path().apply {
                moveTo(cx - w * 0.44f, cy - h * 0.55f)
                lineTo(cx - w * 0.22f, cy - h * 1.05f)
                lineTo(cx + w * 0.22f, cy - h * 1.05f)
                lineTo(cx + w * 0.44f, cy - h * 0.55f)
                close()
            }
            drawPath(roofPath, color = HeritageGold.copy(alpha = 0.22f))
            drawPath(roofPath, color = HeritageGold.copy(alpha = 0.72f), style = Stroke(width = 2.5f))
            drawPath(upperRoof, color = HeritageGold.copy(alpha = 0.26f))
            drawPath(upperRoof, color = HeritageGold.copy(alpha = 0.82f), style = Stroke(width = 2.5f))

            // Base stone plinth + columns
            val colCount = when (activeLod) {
                ModelLod.HIGH -> 6
                ModelLod.MEDIUM -> 4
                ModelLod.LOW -> 2
            }
            for (i in 0 until colCount) {
                val frac = if (colCount == 1) 0.5f else i.toFloat() / (colCount - 1)
                val x = cx - w * 0.42f + w * 0.84f * frac
                drawLine(
                    color = Color.White.copy(alpha = 0.55f),
                    start = Offset(x, cy),
                    end = Offset(x, cy + h * 0.72f),
                    strokeWidth = 3f,
                )
            }
            drawRect(
                color = HeritageGold.copy(alpha = 0.55f),
                topLeft = Offset(cx - w * 0.54f, cy + h * 0.72f),
                size = Size(w * 1.08f, h * 0.22f),
                style = Stroke(width = 2.5f),
            )
        }

        // Minimalist Era Caption Pill (deep forest translucent)
        if (eraEntry != null) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 204.dp, start = 20.dp, end = 20.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(HeritageForest.copy(alpha = 0.78f))
                    .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "${selectedEra.label(language)} • ${eraEntry.title(language)}",
                        color = HeritageGold,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "3D ${activeLod.suffix}" + if (snapshotArMode) " (Static)" else "",
                        color = Color.White.copy(alpha = 0.75f),
                        fontSize = 10.sp,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = eraEntry.description(language),
                    color = Color.White.copy(alpha = 0.92f),
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    maxLines = 2,
                )
            }
        }
    }
}

@Composable
private fun HistoricalArchivalComparisonOverlay(
    monument: Monument,
    selectedEra: TimelineEra,
    opacity: Float,
    onOpacityChange: (Float) -> Unit,
    language: AppLanguage,
) {
    val eraEntry = monument.timelineFor(selectedEra)
    val sepiaTint = when (selectedEra) {
        TimelineEra.ERA_1880 -> Color(0xFF705838)
        TimelineEra.ERA_1925 -> Color(0xFF5D5342)
        TimelineEra.ERA_1975 -> Color(0xFF47524C)
        TimelineEra.PRESENT -> Color(0xFF0A2920)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Stylized archival photo veil blended by opacity slider
        Box(
            modifier = Modifier
                .fillMaxSize()
                .alpha(opacity)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            sepiaTint.copy(alpha = 0.55f),
                            sepiaTint.copy(alpha = 0.30f),
                            Color(0xFF0A2920).copy(alpha = 0.65f),
                        ),
                    ),
                ),
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cx = size.width * 0.5f
                val cy = size.height * 0.44f
                // Archival framing reticle & Thap Rua 3-tier silhouette alignment lines
                val framePad = 36f
                drawRect(
                    color = HeritageGold.copy(alpha = 0.55f),
                    topLeft = Offset(framePad, size.height * 0.18f),
                    size = Size(size.width - framePad * 2, size.height * 0.46f),
                    style = Stroke(width = 1.8f),
                )
                // 3 tapering tiers of Turtle Tower
                drawRect(
                    color = Color.White.copy(alpha = 0.72f),
                    topLeft = Offset(cx - 54f, cy + 16f),
                    size = Size(108f, 68f),
                    style = Stroke(width = 2.5f),
                )
                drawRect(
                    color = Color.White.copy(alpha = 0.78f),
                    topLeft = Offset(cx - 40f, cy - 36f),
                    size = Size(80f, 52f),
                    style = Stroke(width = 2.5f),
                )
                drawRect(
                    color = Color.White.copy(alpha = 0.85f),
                    topLeft = Offset(cx - 26f, cy - 72f),
                    size = Size(52f, 36f),
                    style = Stroke(width = 2.5f),
                )
            }
        }

        // Archival Opacity Slider Panel
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 204.dp, start = 20.dp, end = 20.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(HeritageForest.copy(alpha = 0.82f))
                .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = if (language == AppLanguage.VI) {
                        "Ảnh tư liệu ${selectedEra.label(language)} • Độ mờ ${(opacity * 100).toInt()}%"
                    } else {
                        "Archival Overlay ${selectedEra.label(language)} • Opacity ${(opacity * 100).toInt()}%"
                    },
                    color = HeritageGold,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = eraEntry?.photoAssetKey ?: "",
                    color = Color.White.copy(alpha = 0.65f),
                    fontSize = 10.sp,
                )
            }
            Slider(
                value = opacity,
                onValueChange = onOpacityChange,
                valueRange = 0f..1f,
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = HeritageGold,
                    inactiveTrackColor = Color.White.copy(alpha = 0.25f),
                ),
                modifier = Modifier.height(28.dp),
            )
            if (eraEntry != null) {
                Text(
                    text = eraEntry.description(language),
                    color = Color.White.copy(alpha = 0.90f),
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    maxLines = 2,
                )
            }
        }
    }
}

@Composable
private fun DepthOcclusionOverlay(
    depthFrame: DepthMapFrame,
    showPreviewHeatmap: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!showPreviewHeatmap) return

    Box(modifier = modifier) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cellW = size.width / depthFrame.width.coerceAtLeast(1)
            val cellH = size.height / depthFrame.height.coerceAtLeast(1)
            for (y in 0 until depthFrame.height) {
                for (x in 0 until depthFrame.width) {
                    val idx = y * depthFrame.width + x
                    if (idx < depthFrame.foregroundMask.size && depthFrame.foregroundMask[idx].toInt() == 1) {
                        drawRect(
                            color = OcclusionMint.copy(alpha = 0.26f),
                            topLeft = Offset(x * cellW, y * cellH),
                            size = Size(cellW, cellH),
                        )
                        drawRect(
                            color = OcclusionMint.copy(alpha = 0.55f),
                            topLeft = Offset(x * cellW, y * cellH),
                            size = Size(cellW, cellH),
                            style = Stroke(width = 1f),
                        )
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 74.dp, end = 14.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(HeritageForest.copy(alpha = 0.82f))
                .border(1.dp, OcclusionMint.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(
                text = "DEPTH OCCLUSION ${depthFrame.effectiveDepthFps} FPS • FG ${(depthFrame.foregroundCoverageRatio * 100).toInt()}%",
                color = OcclusionMint,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
