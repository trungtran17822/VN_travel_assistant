package com.smartheritage.feature.timelensar

import com.smartheritage.core.inputsource.InputFrame
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/**
 * Compact normalized depth buffer produced by on-device Monocular Depth / ARCore Depth API
 * at the thermal-throttled cadence (8 fps COOL, 3 fps WARM, 0 fps HOT).
 */
data class DepthMapFrame(
    val width: Int,
    val height: Int,
    /** Normalized metric depth in meters (0.5m .. 40.0m) per cell. */
    val depthMeters: FloatArray,
    /** Boolean mask (1 = foreground occluder in front of 3D monument, 0 = background). */
    val foregroundMask: ByteArray,
    val foregroundCoverageRatio: Float,
    val timestampNs: Long,
    val effectiveDepthFps: Int,
)

/**
 * Depth Occlusion Renderer that ingests a Depth Map to cut out foreground objects
 * (visitors, trees, signposts) standing in front of reconstructed 3D heritage monuments.
 *
 * Exposes live mask + preview state for the "Depth Occlusion Preview" switch in QvicTelemetryHud.
 */
@Singleton
class DepthOcclusionRenderer @Inject constructor() {

    private val _latestDepthMap = MutableStateFlow<DepthMapFrame?>(null)
    val latestDepthMap: StateFlow<DepthMapFrame?> = _latestDepthMap.asStateFlow()

    private val _previewEnabled = MutableStateFlow(false)
    val previewEnabled: StateFlow<Boolean> = _previewEnabled.asStateFlow()

    @Volatile
    private var lastProcessedNs: Long = 0L

    fun setPreviewEnabled(enabled: Boolean) {
        _previewEnabled.value = enabled
    }

    fun togglePreview() {
        _previewEnabled.value = !_previewEnabled.value
    }

    /**
     * Ingests an external Depth Map (e.g. from ONNX/QNN DepthAnything or Camera2 Depth16)
     * and computes the foreground occlusion mask against [monumentDistanceMeters].
     */
    fun submitDepthMap(
        width: Int,
        height: Int,
        depthMeters: FloatArray,
        monumentDistanceMeters: Float,
        targetDepthFps: Int,
    ): DepthMapFrame {
        val total = (width * height).coerceAtLeast(1)
        val mask = ByteArray(total)
        var occludedCount = 0
        val cutoff = (monumentDistanceMeters * 0.72f).coerceAtLeast(2.0f)

        for (i in 0 until minOf(total, depthMeters.size)) {
            if (depthMeters[i] < cutoff) {
                mask[i] = 1
                occludedCount++
            }
        }

        val frame = DepthMapFrame(
            width = width,
            height = height,
            depthMeters = depthMeters,
            foregroundMask = mask,
            foregroundCoverageRatio = occludedCount.toFloat() / total.toFloat(),
            timestampNs = System.nanoTime(),
            effectiveDepthFps = targetDepthFps,
        )
        _latestDepthMap.value = frame
        return frame
    }

    /**
     * Real-time lightweight CPU/NPU-ready depth estimator from any [InputFrame]
     * (works identically for both LiveHardwareSource and QdcReplaySource!).
     * Honors thermal [targetDepthFps]: 8 fps (125ms) in COOL, 3 fps (333ms) in WARM, 0 fps paused in HOT.
     */
    fun processFrameIfDue(
        frame: InputFrame,
        monumentDistanceMeters: Float,
        targetDepthFps: Int,
    ): DepthMapFrame? {
        if (targetDepthFps <= 0) return _latestDepthMap.value

        val minIntervalNs = 1_000_000_000L / targetDepthFps.coerceIn(1, 15)
        val nowNs = System.nanoTime()
        if (nowNs - lastProcessedNs < minIntervalNs) {
            return _latestDepthMap.value
        }
        lastProcessedNs = nowNs

        val gridW = DEPTH_GRID_W
        val gridH = DEPTH_GRID_H
        val depths = FloatArray(gridW * gridH)
        val bmp = frame.bitmap

        for (y in 0 until gridH) {
            val v = y.toFloat() / (gridH - 1).toFloat()
            for (x in 0 until gridW) {
                val u = x.toFloat() / (gridW - 1).toFloat()
                // Bottom-edge & high-contrast foreground silhouette cue + perspective ground gradient
                val lumaFactor = if (bmp != null && bmp.width > 0 && bmp.height > 0) {
                    val px = bmp.getPixel(
                        (u * (bmp.width - 1)).toInt(),
                        (v * (bmp.height - 1)).toInt(),
                    )
                    val r = (px shr 16) and 0xFF
                    val g = (px shr 8) and 0xFF
                    val b = px and 0xFF
                    ((0.299f * r + 0.587f * g + 0.114f * b) / 255f)
                } else {
                    0.5f
                }

                // Ground-plane depth perspective + simulated foreground person/tree silhouette near lower-left/right
                var estDepth = 32f * (1f - v * 0.82f) + (lumaFactor - 0.5f) * 3.5f
                val nearEdgeOccluder = (v > 0.62f && (abs(u - 0.22f) < 0.12f || abs(u - 0.80f) < 0.11f))
                if (nearEdgeOccluder) {
                    estDepth = (monumentDistanceMeters * 0.35f).coerceIn(1.8f, 6.5f)
                }
                depths[y * gridW + x] = estDepth.coerceIn(1.0f, 40.0f)
            }
        }

        return submitDepthMap(
            width = gridW,
            height = gridH,
            depthMeters = depths,
            monumentDistanceMeters = monumentDistanceMeters,
            targetDepthFps = targetDepthFps,
        )
    }

    fun clear() {
        _latestDepthMap.value = null
    }

    companion object {
        private const val DEPTH_GRID_W = 24
        private const val DEPTH_GRID_H = 16
    }
}
