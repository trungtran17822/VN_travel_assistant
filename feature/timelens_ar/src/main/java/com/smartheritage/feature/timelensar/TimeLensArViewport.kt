package com.smartheritage.feature.timelensar

import android.graphics.Bitmap
import android.view.Choreographer
import android.view.TextureView
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import com.smartheritage.core.citypack.model.AppLanguage
import com.smartheritage.core.citypack.model.HeritageViewMode
import com.smartheritage.core.citypack.model.HistoricalTimeline
import com.smartheritage.core.citypack.model.Monument
import com.smartheritage.core.citypack.model.TimelineEra
import com.smartheritage.core.inputsource.InputFrame
import com.smartheritage.core.inputsource.SensorPose
import com.smartheritage.core.thermal.ModelLod
import java.io.File
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private val GlassSurface = Color(0xD90E1513)
private val IvoryText = Color(0xFFF5F2EB)
private val HeritageGold = Color(0xFFD9B36C)
private val VerifiedJade = Color(0xFF35C292)

/**
 * Spatial 2-Mode TimeLens Heritage Stage (`PHOTO_TIME_TRAVEL` vs `RECONSTRUCTION_3D`).
 *
 * Strict UX Separation Guarantee:
 *  - **[HeritageViewMode.PHOTO_TIME_TRAVEL]** (default for `STILL_EXISTS` / `PARTIAL_RUINS` like
 *    Tháp Hòa Phong, Tháp Rùa, Điện Kính Thiên foundation): preserves the real scanned snapshot or
 *    verified offline landmark `.webp` photo with Before/After Swipe Curtain Divider and era-calibrated
 *    visual transformation. ZERO 3D mesh stickers ever pasted on top of the photograph!
 *  - **[HeritageViewMode.RECONSTRUCTION_3D]** (dedicated full-screen stage opened via `Phục dựng 3D`
 *    or for `DEMOLISHED` monuments): renders the single grounded multi-material Filament 3D diorama
 *    over an era-reactive atmospheric sky & horizon environment (`forcePainterlyTerrain = true` —
 *    NEVER pitch-black!) with mathematically locked fixed-pivot Orbit Camera (drag to orbit, pinch
 *    to zoom, `⟲ Đặt lại góc` reset pill).
 */
@Composable
fun TimeLensArViewport(
    monument: Monument?,
    viewMode: HeritageViewMode,
    selectedYear: Int,
    photoCompareMode: PhotoCompareMode,
    activeLod: ModelLod,
    glbModelFile: File?,
    sensorPoseProvider: () -> SensorPose,
    depthMapFrame: DepthMapFrame?,
    depthOcclusionPreview: Boolean,
    snapshotArMode: Boolean,
    scannedSnapshotBitmap: Bitmap?,
    frozenBackdropFrame: InputFrame?,
    language: AppLanguage,
    isActive: Boolean,
    onTouchOrbitDelta: (deltaYawDeg: Float, deltaPitchDeg: Float) -> Unit,
    onGpuVramReleased: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!isActive || monument == null) return

    val isBeforeFounding = !monument.existedByYear(selectedYear)
    val effectiveSnapshot = scannedSnapshotBitmap
        ?: frozenBackdropFrame?.bitmap?.takeIf { TemporalImageProcessor.isBitmapVisuallyUsable(it) }

    Crossfade(
        targetState = viewMode,
        animationSpec = tween(durationMillis = 320),
        label = "heritageViewModeCrossfade",
        modifier = modifier
            .fillMaxSize()
            .clipToBounds(),
    ) { mode ->
        when (mode) {
            HeritageViewMode.PHOTO_TIME_TRAVEL -> {
                PhotoTimeTravelStage(
                    monument = monument,
                    selectedYear = selectedYear,
                    scannedSnapshot = effectiveSnapshot,
                    compareMode = photoCompareMode,
                    language = language,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            HeritageViewMode.RECONSTRUCTION_3D -> {
                Dedicated3DReconstructionStage(
                    monument = monument,
                    selectedYear = selectedYear,
                    isBeforeFounding = isBeforeFounding,
                    activeLod = activeLod,
                    glbModelFile = glbModelFile,
                    sensorPoseProvider = sensorPoseProvider,
                    depthMapFrame = depthMapFrame,
                    depthOcclusionPreview = depthOcclusionPreview,
                    language = language,
                    onTouchOrbitDelta = onTouchOrbitDelta,
                    onGpuVramReleased = onGpuVramReleased,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun Dedicated3DReconstructionStage(
    monument: Monument,
    selectedYear: Int,
    isBeforeFounding: Boolean,
    activeLod: ModelLod,
    glbModelFile: File?,
    sensorPoseProvider: () -> SensorPose,
    depthMapFrame: DepthMapFrame?,
    depthOcclusionPreview: Boolean,
    language: AppLanguage,
    onTouchOrbitDelta: (deltaYawDeg: Float, deltaPitchDeg: Float) -> Unit,
    onGpuVramReleased: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val nearestEra = TimelineEra.nearestForYear(selectedYear)
    val eraEntry = monument.timelineFor(nearestEra)
    val animatedEraScale by animateFloatAsState(
        targetValue = if (isBeforeFounding) 0.01f else (eraEntry?.modelScale ?: 1.0f),
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "eraModelScale",
    )

    var orbitCamera by remember(monument.id) { mutableStateOf(OrbitCameraState()) }
    val smoothYaw by animateFloatAsState(
        targetValue = orbitCamera.yawDeg,
        animationSpec = spring(stiffness = 280f, dampingRatio = 0.85f),
        label = "orbitYaw",
    )
    val smoothPitch by animateFloatAsState(
        targetValue = orbitCamera.pitchDeg,
        animationSpec = spring(stiffness = 280f, dampingRatio = 0.85f),
        label = "orbitPitch",
    )
    val smoothDist by animateFloatAsState(
        targetValue = orbitCamera.distance,
        animationSpec = spring(stiffness = 280f, dampingRatio = 0.85f),
        label = "orbitDist",
    )

    val latestScale by rememberUpdatedState(animatedEraScale)
    val latestOrbit by rememberUpdatedState(OrbitCameraState(smoothYaw, smoothPitch, smoothDist))

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .pointerInput(monument.id) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val dYaw = -pan.x * 0.34f
                    val dPitch = pan.y * 0.22f
                    orbitCamera = orbitCamera
                        .withOrbitDelta(dYaw, dPitch)
                        .withZoomFactor(zoom)
                    onTouchOrbitDelta(dYaw, dPitch)
                }
            },
    ) {
        // Guaranteed luminous sky + horizon + ground plane backdrop (NEVER pitch black!)
        HeritageEnvironmentBackdrop(
            monument = monument,
            selectedYear = selectedYear,
            forcePainterlyTerrain = true,
            isWaterIsletStage = monument.id == "thap_rua",
            modifier = Modifier.fillMaxSize(),
        )

        var filamentReady by remember(monument.id, glbModelFile?.absolutePath) { mutableStateOf(false) }
        var showSpecDialog by remember(monument.id) { mutableStateOf(false) }

        if (!isBeforeFounding) {
            // Soft elliptical ground contact shadow right under the centered diorama footprint
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val shadowCenter = Offset(size.width * 0.5f, size.height * 0.525f)
                        val shadowRx = min(size.width, size.height) * 0.40f
                        val shadowBrush = Brush.radialGradient(
                            colors = listOf(Color(0x6E040807), Color(0x2A040807), Color.Transparent),
                            center = shadowCenter,
                            radius = shadowRx,
                        )
                        onDrawBehind {
                            drawOval(
                                brush = shadowBrush,
                                topLeft = Offset(shadowCenter.x - shadowRx, shadowCenter.y - shadowRx * 0.24f),
                                size = Size(shadowRx * 2f, shadowRx * 0.48f),
                            )
                        }
                    },
            )

            // Guaranteed grounded rotatable 3D procedural monument canvas whenever Filament hasn't reported ready yet
            if (!filamentReady || glbModelFile == null) {
                Procedural3DMonumentCanvas(
                    monument = monument,
                    orbitCamera = latestOrbit,
                    eraScale = animatedEraScale,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            if (glbModelFile != null) {
                val filamentController = remember {
                    FilamentArEngineController(
                        onVramReleased = onGpuVramReleased,
                        onModelLoadedChanged = { ready -> filamentReady = ready },
                    )
                }

                LaunchedEffect(glbModelFile.absolutePath, activeLod) {
                    filamentController.loadGlbModel(glbModelFile, activeLod)
                }

                DisposableEffect(Unit) {
                    val choreographer = Choreographer.getInstance()
                    val callback = object : Choreographer.FrameCallback {
                        override fun doFrame(frameTimeNanos: Long) {
                            filamentController.renderFrame(
                                frameTimeNanos = frameTimeNanos,
                                orbitCamera = latestOrbit,
                                eraScale = latestScale,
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
                        TextureView(ctx).apply {
                            isOpaque = false
                            filamentController.attachToTextureView(this)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // Discreet clickable `ℹ Nguồn tư liệu` provenance pill (top-left under top bar)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(top = 114.dp, start = 14.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(GlassSurface)
                    .border(0.75.dp, HeritageGold.copy(alpha = 0.42f), RoundedCornerShape(999.dp))
                    .clickable { showSpecDialog = true }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Info,
                    contentDescription = "3D Historical Provenance",
                    tint = HeritageGold,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = if (language == AppLanguage.VI) "Nguồn tư liệu" else "3D Spec",
                    color = IvoryText,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                )
            }

            // Subtle compact `⟲ Đặt lại góc` camera reset pill (top-right under top bar)
            val isMoved = orbitCamera != OrbitCameraState()
            if (isMoved) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 114.dp, end = 14.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(GlassSurface)
                        .border(0.75.dp, HeritageGold.copy(alpha = 0.40f), RoundedCornerShape(999.dp))
                        .clickable { orbitCamera = OrbitCameraState() }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Reset Orbit Camera",
                        tint = HeritageGold,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = if (language == AppLanguage.VI) "Đặt lại góc" else "Reset view",
                        color = IvoryText,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        if (showSpecDialog) {
            Historical3DSpecDialog(
                monument = monument,
                language = language,
                onDismiss = { showSpecDialog = false },
            )
        }

        if (depthMapFrame != null && depthOcclusionPreview) {
            DepthOcclusionOverlay(
                depthFrame = depthMapFrame,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun DepthOcclusionOverlay(
    depthFrame: DepthMapFrame,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cellW = size.width / depthFrame.width.coerceAtLeast(1)
            val cellH = size.height / depthFrame.height.coerceAtLeast(1)
            for (y in 0 until depthFrame.height) {
                for (x in 0 until depthFrame.width) {
                    val idx = y * depthFrame.width + x
                    if (idx < depthFrame.foregroundMask.size && depthFrame.foregroundMask[idx].toInt() == 1) {
                        drawRect(
                            color = VerifiedJade.copy(alpha = 0.20f),
                            topLeft = Offset(x * cellW, y * cellH),
                            size = Size(cellW, cellH),
                        )
                        drawRect(
                            color = VerifiedJade.copy(alpha = 0.42f),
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
                .padding(top = 114.dp, end = 14.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(GlassSurface)
                .border(0.75.dp, VerifiedJade.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(
                text = "Depth ${depthFrame.effectiveDepthFps} fps · FG ${(depthFrame.foregroundCoverageRatio * 100).toInt()}%",
                color = VerifiedJade,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/**
 * Grounded Fixed-Pivot Perspective 3D Architectural Canvas Fallback.
 *
 * Uses the exact same [OrbitCameraState] `(yawDeg, pitchDeg, distance)` orbiting around world origin
 * `(0, 0, 0)` so that even while Filament's Vulkan SwapChain is warming up (or on devices without
 * Vulkan support), tapping `Phục dựng 3D` immediately renders a crisp, grounded, rotatable 3D
 * diorama matching the documented proportions in `docs/3D_HISTORICAL_SPEC.md`.
 */
@Composable
private fun Procedural3DMonumentCanvas(
    monument: Monument,
    orbitCamera: OrbitCameraState,
    eraScale: Float,
    modifier: Modifier = Modifier,
) {
    val style = monument.modelPrefix.ifBlank { monument.id }
    val boxes = remember(style) { buildProceduralMonumentBoxes(style) }

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val cx = w * 0.5f
        val cy = h * 0.50f

        val yawRad = Math.toRadians(orbitCamera.yawDeg.toDouble())
        val pitchRad = Math.toRadians(orbitCamera.pitchDeg.toDouble())
        val cosY = cos(yawRad).toFloat()
        val sinY = sin(yawRad).toFloat()
        val cosP = cos(pitchRad).toFloat()
        val sinP = sin(pitchRad).toFloat()

        val zoomRatio = (OrbitCameraState.DEFAULT_DISTANCE / orbitCamera.distance.coerceIn(7f, 24f))
        val focal = min(w, h) * 0.044f * zoomRatio * eraScale.coerceIn(0.8f, 1.1f)
        val camDist = 20.5f

        fun project(x: Float, y: Float, z: Float): Triple<Float, Float, Float> {
            val rx = x * cosY - z * sinY
            val rz = x * sinY + z * cosY
            val py = (y - 2.6f) * cosP - rz * sinP
            val pz = (y - 2.6f) * sinP + rz * cosP + camDist
            val persp = camDist / pz.coerceAtLeast(3.0f)
            return Triple(cx + rx * focal * persp, cy - py * focal * persp, pz)
        }

        // Collect all visible quads sorted back-to-front (painter's algorithm)
        val quads = ArrayList<ProjectedQuad>(boxes.size * 5)
        for (b in boxes) {
            val x0 = b.cx - b.w * 0.5f
            val x1 = b.cx + b.w * 0.5f
            val y0 = b.yBase
            val y1 = b.yBase + b.h
            val z0 = b.cz - b.d * 0.5f
            val z1 = b.cz + b.d * 0.5f
            val inset = if (b.isRoof) 0.52f else 1.0f
            val tx0 = b.cx - b.w * 0.5f * inset
            val tx1 = b.cx + b.w * 0.5f * inset
            val tz0 = b.cz - b.d * 0.5f * inset
            val tz1 = b.cz + b.d * 0.5f * inset

            val p000 = project(x0, y0, z0)
            val p100 = project(x1, y0, z0)
            val p101 = project(x1, y0, z1)
            val p001 = project(x0, y0, z1)
            val p010 = project(tx0, y1, tz0)
            val p110 = project(tx1, y1, tz0)
            val p111 = project(tx1, y1, tz1)
            val p011 = project(tx0, y1, tz1)

            // Top face (bright sunlight)
            quads.add(ProjectedQuad(p010, p110, p111, p011, b.topColor))
            // Front (+Z), Back (-Z), Right (+X), Left (-X)
            quads.add(ProjectedQuad(p001, p101, p111, p011, b.frontColor))
            quads.add(ProjectedQuad(p100, p000, p010, p110, b.backColor))
            quads.add(ProjectedQuad(p101, p100, p110, p111, b.sideColor))
            quads.add(ProjectedQuad(p000, p001, p011, p010, b.sideColor.copy(alpha = 0.96f)))
        }

        quads.sortByDescending { it.avgDepth }
        val path = Path()
        for (q in quads) {
            path.reset()
            path.moveTo(q.a.first, q.a.second)
            path.lineTo(q.b.first, q.b.second)
            path.lineTo(q.c.first, q.c.second)
            path.lineTo(q.d.first, q.d.second)
            path.close()
            drawPath(path = path, color = q.color)
            drawPath(path = path, color = Color(0x28090D0C), style = Stroke(width = 0.85f))
        }
    }
}

private data class ProceduralBox(
    val cx: Float,
    val yBase: Float,
    val cz: Float,
    val w: Float,
    val h: Float,
    val d: Float,
    val topColor: Color,
    val frontColor: Color,
    val sideColor: Color,
    val backColor: Color,
    val isRoof: Boolean = false,
)

private data class ProjectedQuad(
    val a: Triple<Float, Float, Float>,
    val b: Triple<Float, Float, Float>,
    val c: Triple<Float, Float, Float>,
    val d: Triple<Float, Float, Float>,
    val color: Color,
) {
    val avgDepth: Float = (a.third + b.third + c.third + d.third) * 0.25f
}

private fun buildProceduralMonumentBoxes(style: String): List<ProceduralBox> {
    val courtyardTop = Color(0xFF5D5347)
    val courtyardSide = Color(0xFF3F3831)
    val stoneTop = Color(0xFFD7CEBC)
    val stoneFront = Color(0xFFBDB29D)
    val stoneSide = Color(0xFF9C917D)
    val timberFront = Color(0xFF7D3526)
    val timberSide = Color(0xFF5A241A)
    val roofTop = Color(0xFFC27932)
    val roofFront = Color(0xFF9E5A22)
    val roofSide = Color(0xFF7A4319)
    val bronze = Color(0xFFE0BA67)
    val lakeTop = Color(0xFF285C56)
    val lakeSide = Color(0xFF1A3E3A)
    val grassTop = Color(0xFF3E6A49)
    val grassSide = Color(0xFF2B4B34)

    return when {
        style.contains("thap_rua") -> listOf(
            // Lake & islet base + Documented 8.8m 3-tier Turtle Tower (6.28x4.54 -> 4.80x3.64 -> 2.97x1.90)
            ProceduralBox(0f, 0f, 0f, 12.5f, 0.22f, 11.5f, lakeTop, lakeSide, lakeSide, lakeSide),
            ProceduralBox(0f, 0.22f, 0f, 8.2f, 0.44f, 6.8f, grassTop, grassSide, grassSide, grassSide),
            ProceduralBox(0f, 0.66f, 0f, 6.8f, 0.78f, 5.1f, stoneTop, stoneFront, stoneSide, stoneSide),
            ProceduralBox(0f, 1.44f, 0f, 6.28f, 2.20f, 4.54f, stoneTop, stoneFront, stoneSide, stoneSide),
            ProceduralBox(0f, 3.64f, 0f, 4.80f, 1.92f, 3.64f, stoneTop, stoneFront, stoneSide, stoneSide),
            ProceduralBox(0f, 5.56f, 0f, 2.97f, 1.42f, 1.90f, stoneTop, stoneFront, stoneSide, stoneSide),
            ProceduralBox(0f, 6.98f, 0f, 3.75f, 1.45f, 2.65f, roofTop, roofFront, roofSide, roofSide, isRoof = true),
            ProceduralBox(0f, 8.43f, 0f, 0.45f, 0.55f, 0.45f, bronze, bronze, roofSide, roofSide),
        )
        style.contains("bo_dong") || style.contains("hoa_phong") -> listOf(
            // Chùa Báo Ân courtyard + Triple Gate (Tam Quan) + Flanking 3-tier square Hòa Phong Stupa
            ProceduralBox(0f, 0f, 0f, 14.4f, 0.26f, 9.6f, courtyardTop, courtyardSide, courtyardSide, courtyardSide),
            ProceduralBox(-1.4f, 0.26f, 0f, 8.6f, 0.56f, 4.4f, stoneTop, stoneFront, stoneSide, stoneSide),
            ProceduralBox(-1.4f, 0.82f, 0f, 7.6f, 2.60f, 2.4f, stoneTop, stoneFront, stoneSide, stoneSide),
            ProceduralBox(-4.0f, 3.42f, 0f, 3.2f, 1.15f, 3.0f, roofTop, roofFront, roofSide, roofSide, isRoof = true),
            ProceduralBox(1.2f, 3.42f, 0f, 3.2f, 1.15f, 3.0f, roofTop, roofFront, roofSide, roofSide, isRoof = true),
            ProceduralBox(-1.4f, 3.42f, 0f, 3.4f, 1.85f, 2.4f, timberFront, timberFront, timberSide, timberSide),
            ProceduralBox(-1.4f, 5.27f, 0f, 5.2f, 1.65f, 3.8f, roofTop, roofFront, roofSide, roofSide, isRoof = true),
            // Surviving 3-tier square brick Hòa Phong Stupa flanking East Bank
            ProceduralBox(4.7f, 0.26f, 1.2f, 2.8f, 0.50f, 2.8f, stoneTop, stoneFront, stoneSide, stoneSide),
            ProceduralBox(4.7f, 0.76f, 1.2f, 2.5f, 2.15f, 2.5f, stoneTop, stoneFront, stoneSide, stoneSide),
            ProceduralBox(4.7f, 2.91f, 1.2f, 1.95f, 1.50f, 1.95f, stoneTop, stoneFront, stoneSide, stoneSide),
            ProceduralBox(4.7f, 4.41f, 1.2f, 1.40f, 0.95f, 1.40f, stoneTop, stoneFront, stoneSide, stoneSide),
            ProceduralBox(4.7f, 5.36f, 1.2f, 1.80f, 0.85f, 1.80f, roofTop, roofFront, roofSide, roofSide, isRoof = true),
            ProceduralBox(4.7f, 6.21f, 1.2f, 0.42f, 0.72f, 0.42f, bronze, bronze, roofSide, roofSide),
        )
        else -> listOf(
            // Điện Kính Thiên (Hoàng Thành Thăng Long): stone terrace + dragon steps + double-tiered timber palace hall
            ProceduralBox(0f, 0f, 0f, 14.5f, 0.26f, 10.6f, courtyardTop, courtyardSide, courtyardSide, courtyardSide),
            ProceduralBox(0f, 0.26f, 0f, 10.6f, 0.95f, 6.6f, stoneTop, stoneFront, stoneSide, stoneSide),
            ProceduralBox(0f, 0.26f, 3.9f, 2.8f, 0.85f, 1.6f, bronze, stoneFront, stoneSide, stoneSide),
            ProceduralBox(0f, 1.21f, 0f, 8.2f, 2.80f, 4.2f, timberFront, timberFront, timberSide, timberSide),
            ProceduralBox(0f, 4.01f, 0f, 11.4f, 1.45f, 6.8f, roofTop, roofFront, roofSide, roofSide, isRoof = true),
            ProceduralBox(0f, 5.46f, 0f, 8.6f, 1.75f, 4.6f, roofTop, roofFront, roofSide, roofSide, isRoof = true),
            ProceduralBox(0f, 7.21f, 0f, 4.2f, 0.30f, 0.38f, bronze, bronze, roofSide, roofSide),
        )
    }
}

@Composable
private fun Historical3DSpecDialog(
    monument: Monument,
    language: AppLanguage,
    onDismiss: () -> Unit,
) {
    val (verifiedFacts, estimatedFacts, sources) = remember(monument.id, language) {
        when (monument.id) {
            "thap_rua" -> Triple(
                if (language == AppLanguage.VI) {
                    "• Xây dựng 1884–1886 trên gò Rùa (~350 m²)\n• Chiều cao tổng 8,8 m; nền bệ cao 0,8 m\n• Tầng 1: 6,28 × 4,54 m (10 cửa vòm Gothic); Tầng 2: 4,80 × 3,64 m; Tầng 3: 2,97 × 1,90 m, ô tròn mặt Đông 0,68 m"
                } else {
                    "• Built 1884–1886 on Turtle Islet (~350 m²)\n• Total height 8.8 m; 0.8 m plinth\n• Tiers: 6.28×4.54 m (10 Gothic arches), 4.80×3.64 m, 2.97×1.90 m with 0.68 m eastern oculus"
                },
                if (language == AppLanguage.VI) {
                    "Tỷ lệ mái đầu đao (~2 m) và cảnh quan thảm cỏ mặt hồ được giản lược cho dựng hình thời gian thực 60 FPS."
                } else {
                    "Curved roof-ridge silhouette (~2 m) and islet foliage simplified for 60 FPS on-device rendering."
                },
                "Viện Bảo tồn Di tích / Ban Quản lý Hồ Hoàn Kiếm · Wikimedia Archival Plates (1900–1925)",
            )
            "bo_dong_ho_guom" -> Triple(
                if (language == AppLanguage.VI) {
                    "• Chùa Báo Ân (1842, phá bỏ ~1888): ~180 gian, 36 nóc nhà quanh hào sen\n• Tháp Hòa Phong (hiện tồn): tháp gạch vuông 3 tầng, 4 cửa vòm tứ phương, tầng 2 có 4 nghê đá, đỉnh bầu rượu đá"
                } else {
                    "• Bao An Pagoda (1842, demolished ~1888): ~180 bays, 36 roofs around lotus moat\n• Hoa Phong Stupa (surviving): 3-tier square brick stupa with 4 arched portals, stone nghe & gourd finial"
                },
                if (language == AppLanguage.VI) {
                    "Khối Tam Quan – Gác Chuông là phục dựng ước lượng tỷ lệ theo ảnh tư liệu cuối thế kỷ XIX và bản vẽ EFEO năm 1920."
                } else {
                    "Triple-gate & bell-pavilion volumes are scholarly proportional reconstructions based on 1880s archival plates & 1920 EFEO drawing."
                },
                "Viện Viễn Đông Bác Cổ (EFEO 1920) · Trung tâm Lưu trữ / Wikimedia Tonkin Collection (~1884–1888)",
            )
            else -> Triple(
                if (language == AppLanguage.VI) {
                    "• Khởi dựng năm 1428 (Lê Thái Tổ), chính điện gỗ phá dỡ năm 1886\n• Nền điện còn lại ~57 × 41,5 m, cao 2,1–2,3 m\n• Thềm rồng đá Nam (1467, Bảo vật Quốc gia): rộng ~13,7 m, 3 lối, rồng dài 5,3 m"
                } else {
                    "• Founded 1428 (Le Thai To); wooden hall demolished in 1886\n• Surviving plinth ~57 × 41.5 m, height 2.1–2.3 m\n• 1467 Southern dragon steps (National Treasure): ~13.7 m wide, 5.3 m carved stone dragons"
                },
                if (language == AppLanguage.VI) {
                    "Khối chính điện mái trùng diêm phía trên nền rồng là phục dựng giả thuyết tham khảo ảnh chụp năm 1884–1885 của C.É. Hocquard (chưa có bản vẽ kích thước gỗ gốc thời Lê sơ)."
                } else {
                    "Double-tiered timber hall above the plinth is a scholarly estimate informed by C.É. Hocquard's 1884–1885 photograph (original 15th-century timber blueprints do not survive)."
                },
                "UNESCO World Heritage #1328 · Trung tâm Bảo tồn Di sản Thăng Long – Hà Nội · C.É. Hocquard Archive (1884)",
            )
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xF5111917))
                .border(0.8.dp, HeritageGold.copy(alpha = 0.42f), RoundedCornerShape(22.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (language == AppLanguage.VI) "Nguồn tư liệu Phục dựng 3D" else "3D Historical Provenance",
                    color = HeritageGold,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Close",
                    tint = IvoryText,
                    modifier = Modifier
                        .size(20.dp)
                        .clickable(onClick = onDismiss),
                )
            }
            Text(
                text = if (language == AppLanguage.VI) "Thông số đã xác thực" else "Verified measurements",
                color = VerifiedJade,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = verifiedFacts,
                color = IvoryText,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
            Text(
                text = if (language == AppLanguage.VI) "Phần ước lượng / phục dựng học thuật" else "Scholarly estimation",
                color = HeritageGold,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = estimatedFacts,
                color = Color(0xFFB8C2BE),
                fontSize = 11.5.sp,
                lineHeight = 16.5.sp,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = sources,
                color = Color(0xFF8C9B96),
                fontSize = 10.5.sp,
                lineHeight = 14.5.sp,
            )
        }
    }
}
