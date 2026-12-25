package com.smartheritage.core.airuntime

import ai.onnxruntime.OnnxTensor
import android.graphics.Bitmap
import android.util.Log
import com.smartheritage.core.inputsource.InputFrame
import com.smartheritage.core.thermal.ThermalAdaptiveController
import com.smartheritage.core.thermal.ThermalTier
import com.smartheritage.feature.timelensar.DepthMapFrame
import com.smartheritage.feature.timelensar.DepthOcclusionRenderer
import java.nio.FloatBuffer
import java.util.Collections
import javax.inject.Inject
import javax.inject.Singleton

data class DepthInferenceResult(
    val depthMapFrame: DepthMapFrame?,
    val inferenceTimeMs: Double,
    val activeBackend: String,
    val skippedByThermalThrottle: Boolean,
)

/**
 * On-Device Monocular Depth Estimator backed by Qualcomm AI Hub INT8 `depth_anything_v2`
 * (`depth_small_int8.onnx` + `model.data`, input `[1, 3, 518, 518]` float32 NCHW,
 * output `[1, 1, 518, 518]` float32).
 *
 * Strictly honors [ThermalAdaptiveController] FPS cadence:
 *  - COOL (< 38°C)      : 8 fps (125 ms interval)
 *  - WARM (38°C..42°C)  : 3 fps (333 ms interval)
 *  - HOT  (> 42°C)      : 0 fps (disabled; SnapshotARMode cools SoC immediately)
 */
@Singleton
class DepthEstimator @Inject constructor(
    private val modelExtractor: ModelAssetExtractor,
    private val sessionManager: OnnxQnnSessionManager,
    private val thermalController: ThermalAdaptiveController,
    private val depthOcclusionRenderer: DepthOcclusionRenderer,
) {
    private val lock = Any()

    @Volatile
    private var lastRunTimestampNs: Long = 0L

    @Volatile
    private var inputFloatBuffer: FloatBuffer? = null

    @Volatile
    private var scratchPixels: IntArray? = null

    /**
     * Evaluates thermal cadence and executes `depth_small_int8.onnx` when due,
     * normalizing `[1, 1, 518, 518]` output directly into [DepthOcclusionRenderer].
     */
    fun estimateAndSubmitIfDue(
        frame: InputFrame,
        monumentDistanceMeters: Float,
    ): DepthInferenceResult {
        val policy = thermalController.currentPolicy.value
        val targetDepthFps = policy.depthFps

        // HOT tier (> 42°C): depth estimation is strictly disabled (0 fps)
        if (policy.tier == ThermalTier.HOT || targetDepthFps <= 0) {
            return DepthInferenceResult(
                depthMapFrame = depthOcclusionRenderer.latestDepthMap.value,
                inferenceTimeMs = 0.0,
                activeBackend = sessionManager.telemetry.value.activeBackend,
                skippedByThermalThrottle = true,
            )
        }

        val minIntervalNs = 1_000_000_000L / targetDepthFps.coerceIn(1, 15)
        val nowNs = System.nanoTime()
        if (nowNs - lastRunTimestampNs < minIntervalNs) {
            return DepthInferenceResult(
                depthMapFrame = depthOcclusionRenderer.latestDepthMap.value,
                inferenceTimeMs = sessionManager.telemetry.value.lastDepthInferenceMs,
                activeBackend = sessionManager.telemetry.value.activeBackend,
                skippedByThermalThrottle = true,
            )
        }
        lastRunTimestampNs = nowNs

        val extracted = runCatching { modelExtractor.ensureModelsExtractedBlocking() }.getOrNull()
        val depthFile = extracted?.depthOnnxFile
        if (depthFile == null || !depthFile.exists()) {
            val fallback = depthOcclusionRenderer.processFrameIfDue(frame, monumentDistanceMeters, targetDepthFps)
            return DepthInferenceResult(
                depthMapFrame = fallback,
                inferenceTimeMs = 0.0,
                activeBackend = OnnxQnnSessionManager.BACKEND_CPU_FALLBACK,
                skippedByThermalThrottle = false,
            )
        }

        val startNs = System.nanoTime()
        return try {
            val handle = sessionManager.getOrCreateSession(OnnxQnnSessionManager.KEY_DEPTH, depthFile)
            val tensorBuffer = synchronized(lock) {
                val buf = inputFloatBuffer ?: FloatBuffer.allocate(INPUT_ELEMENT_COUNT).also {
                    inputFloatBuffer = it
                }
                val pixels = scratchPixels ?: IntArray(INPUT_SIZE * INPUT_SIZE).also {
                    scratchPixels = it
                }
                preprocessDepthInput(frame.bitmap, frame.luminanceHash, pixels, buf)
                buf
            }

            val env = sessionManager.ortEnvironment
            val shape = longArrayOf(1L, 3L, INPUT_SIZE.toLong(), INPUT_SIZE.toLong())
            val rawDepthGrid: FloatArray = OnnxTensor.createTensor(env, tensorBuffer, shape).use { inputTensor ->
                handle.session.run(Collections.singletonMap(handle.inputName, inputTensor)).use { results ->
                    downsampleAndNormalizeOutput(
                        outputValue = results[0].value,
                        targetW = OCCLUSION_GRID_W,
                        targetH = OCCLUSION_GRID_H,
                    )
                }
            }

            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
            sessionManager.recordInferenceLatency(
                sessionKey = OnnxQnnSessionManager.KEY_DEPTH,
                latencyMs = elapsedMs,
                activeBackend = handle.activeBackend,
            )

            val submitted = depthOcclusionRenderer.submitDepthMap(
                width = OCCLUSION_GRID_W,
                height = OCCLUSION_GRID_H,
                depthMeters = rawDepthGrid,
                monumentDistanceMeters = monumentDistanceMeters,
                targetDepthFps = targetDepthFps,
            )

            DepthInferenceResult(
                depthMapFrame = submitted,
                inferenceTimeMs = (elapsedMs * 100.0).toInt() / 100.0,
                activeBackend = handle.activeBackend,
                skippedByThermalThrottle = false,
            )
        } catch (t: Throwable) {
            Log.w(TAG, "ONNX Depth inference error (${t.message}); falling back to renderer heuristic.")
            val fallback = depthOcclusionRenderer.processFrameIfDue(frame, monumentDistanceMeters, targetDepthFps)
            DepthInferenceResult(
                depthMapFrame = fallback,
                inferenceTimeMs = ((System.nanoTime() - startNs) / 1_000_000.0),
                activeBackend = OnnxQnnSessionManager.BACKEND_CPU_FALLBACK,
                skippedByThermalThrottle = false,
            )
        }
    }

    fun releaseDepthResources() {
        synchronized(lock) {
            inputFloatBuffer = null
            scratchPixels = null
            sessionManager.closeSession(OnnxQnnSessionManager.KEY_DEPTH)
            Log.i(TAG, "Released Depth scratch buffers & ONNX Depth session.")
        }
    }

    private fun preprocessDepthInput(
        bitmap: Bitmap?,
        fallbackHash: Int,
        pixels: IntArray,
        dst: FloatBuffer,
    ) {
        dst.clear()
        val planeSize = INPUT_SIZE * INPUT_SIZE
        val arr = dst.array()
        if (bitmap != null && !bitmap.isRecycled && bitmap.width > 0 && bitmap.height > 0) {
            val scaled = if (bitmap.width == INPUT_SIZE && bitmap.height == INPUT_SIZE) {
                bitmap
            } else {
                Bitmap.createScaledBitmap(bitmap, INPUT_SIZE, INPUT_SIZE, true)
            }
            scaled.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
            if (scaled !== bitmap) {
                scaled.recycle()
            }
            for (i in 0 until planeSize) {
                val px = pixels[i]
                arr[i] = ((px shr 16) and 0xFF) * INV_255
                arr[planeSize + i] = ((px shr 8) and 0xFF) * INV_255
                arr[2 * planeSize + i] = (px and 0xFF) * INV_255
            }
        } else {
            val seed = (fallbackHash and 0xFF) * INV_255
            for (y in 0 until INPUT_SIZE) {
                val v = y.toFloat() / INPUT_SIZE
                val rowBase = y * INPUT_SIZE
                for (x in 0 until INPUT_SIZE) {
                    val idx = rowBase + x
                    arr[idx] = (seed * 0.4f + v * 0.6f).coerceIn(0f, 1f)
                    arr[planeSize + idx] = (0.3f + v * 0.5f).coerceIn(0f, 1f)
                    arr[2 * planeSize + idx] = (0.25f + (1f - v) * 0.5f).coerceIn(0f, 1f)
                }
            }
        }
        dst.position(0)
        dst.limit(INPUT_ELEMENT_COUNT)
    }

    /**
     * Converts `[1, 1, 518, 518]` float32 relative inverse-depth output from Depth-Anything-V2
     * into a normalized metric depth grid (`[1.0m .. 36.0m]`) for [DepthOcclusionRenderer].
     * Higher relative disparity = closer foreground object (smaller metric distance).
     */
    @Suppress("UNCHECKED_CAST")
    private fun downsampleAndNormalizeOutput(
        outputValue: Any?,
        targetW: Int,
        targetH: Int,
    ): FloatArray {
        val outGrid = FloatArray(targetW * targetH)
        var minVal = Float.POSITIVE_INFINITY
        var maxVal = Float.NEGATIVE_INFINITY

        // Depth-Anything-V2 ONNX output shape: [1, 1, 518, 518] -> Array<Array<Array<FloatArray>>>
        val matrix2D: Array<FloatArray>? = try {
            when (outputValue) {
                is Array<*> -> {
                    val b0 = outputValue.firstOrNull() as? Array<*>
                    val c0 = b0?.firstOrNull()
                    when (c0) {
                        is Array<*> -> c0 as? Array<FloatArray>
                        is FloatArray -> arrayOf(c0)
                        else -> null
                    }
                }
                else -> null
            }
        } catch (_: Throwable) {
            null
        }

        if (matrix2D != null && matrix2D.isNotEmpty() && matrix2D[0].isNotEmpty()) {
            val srcH = matrix2D.size
            val srcW = matrix2D[0].size
            for (gy in 0 until targetH) {
                val sy = ((gy + 0.5f) * srcH / targetH).toInt().coerceIn(0, srcH - 1)
                val srcRow = matrix2D[sy]
                for (gx in 0 until targetW) {
                    val sx = ((gx + 0.5f) * srcW / targetW).toInt().coerceIn(0, srcW - 1)
                    val v = srcRow[sx]
                    val safeV = if (v.isFinite()) v else 0f
                    outGrid[gy * targetW + gx] = safeV
                    if (safeV < minVal) minVal = safeV
                    if (safeV > maxVal) maxVal = safeV
                }
            }
        } else {
            // Safe geometric gradient if tensor layout differed unexpectedly
            for (gy in 0 until targetH) {
                val v = gy.toFloat() / (targetH - 1).coerceAtLeast(1)
                for (gx in 0 until targetW) {
                    outGrid[gy * targetW + gx] = v
                }
            }
            minVal = 0f
            maxVal = 1f
        }

        val span = (maxVal - minVal).coerceAtLeast(1e-5f)
        for (i in outGrid.indices) {
            // Depth-Anything outputs inverse relative depth (larger = closer)
            val normCloseness = ((outGrid[i] - minVal) / span).coerceIn(0f, 1f)
            val metricMeters = MAX_DEPTH_METERS - normCloseness * (MAX_DEPTH_METERS - MIN_DEPTH_METERS)
            outGrid[i] = metricMeters.coerceIn(MIN_DEPTH_METERS, MAX_DEPTH_METERS)
        }
        return outGrid
    }

    companion object {
        private const val TAG = "DepthEstimator"
        const val INPUT_SIZE = 518
        const val INPUT_ELEMENT_COUNT = 3 * INPUT_SIZE * INPUT_SIZE
        private const val OCCLUSION_GRID_W = 48
        private const val OCCLUSION_GRID_H = 32
        private const val MIN_DEPTH_METERS = 1.0f
        private const val MAX_DEPTH_METERS = 36.0f
        private const val INV_255 = 1.0f / 255.0f
    }
}
