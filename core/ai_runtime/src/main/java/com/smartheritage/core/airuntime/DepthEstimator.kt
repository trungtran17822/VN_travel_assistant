package com.smartheritage.core.airuntime

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.util.Log
import com.smartheritage.core.inputsource.InputFrame
import com.smartheritage.core.thermal.ThermalAdaptiveController
import com.smartheritage.core.thermal.ThermalTier
import com.smartheritage.feature.timelensar.DepthMapFrame
import com.smartheritage.feature.timelensar.DepthOcclusionRenderer
import java.nio.ByteBuffer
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
 * (`depth_small_int8.onnx` + `model.data`).
 *
 * Dynamically adapts to exact ONNX I/O dtype (`UINT8` `[1, 3, 518, 518] -> [1, 1, 518, 518]`
 * for `--quantize_io` models, or `FLOAT32`), reuses pre-allocated bitmaps/buffers to prevent
 * per-frame GC spikes, and strictly executes under [OnnxQnnSessionManager.runWithSession].
 */
@Singleton
class DepthEstimator @Inject constructor(
    private val modelExtractor: ModelAssetExtractor,
    private val sessionManager: OnnxQnnSessionManager,
    private val thermalController: ThermalAdaptiveController,
    private val depthOcclusionRenderer: DepthOcclusionRenderer,
) {
    private val bufferLock = Any()

    @Volatile
    private var lastRunTimestampNs: Long = 0L

    @Volatile
    private var inputByteBuffer: ByteBuffer? = null

    @Volatile
    private var inputFloatBuffer: FloatBuffer? = null

    @Volatile
    private var scratchPixels: IntArray? = null

    @Volatile
    private var reusableScaledBitmap: Bitmap? = null

    @Volatile
    private var reusableCanvas: Canvas? = null

    private val dstRect = Rect(0, 0, INPUT_SIZE, INPUT_SIZE)

    fun estimateAndSubmitIfDue(
        frame: InputFrame,
        monumentDistanceMeters: Float,
    ): DepthInferenceResult {
        val policy = thermalController.currentPolicy.value
        val targetDepthFps = policy.depthFps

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
            val shape = longArrayOf(1L, 3L, INPUT_SIZE.toLong(), INPUT_SIZE.toLong())
            val env = sessionManager.ortEnvironment

            val (rawDepthGrid, backend) = sessionManager.runWithSession(
                sessionKey = OnnxQnnSessionManager.KEY_DEPTH,
                modelFile = depthFile,
            ) { handle ->
                val pixels = extractScaledPixels(frame.bitmap)
                val hasRealBitmap = frame.bitmap != null && !frame.bitmap!!.isRecycled
                val inputTensor = when (handle.inputType) {
                    OnnxJavaType.UINT8 -> {
                        val byteBuf = synchronized(bufferLock) {
                            val buf = inputByteBuffer ?: ByteBuffer.allocateDirect(INPUT_ELEMENT_COUNT).also {
                                inputByteBuffer = it
                            }
                            fillUint8DepthBuffer(pixels, hasRealBitmap, frame.luminanceHash, buf)
                            buf
                        }
                        OnnxTensor.createTensor(env, byteBuf, shape, OnnxJavaType.UINT8)
                    }
                    else -> {
                        val floatBuf = synchronized(bufferLock) {
                            val buf = inputFloatBuffer ?: FloatBuffer.allocate(INPUT_ELEMENT_COUNT).also {
                                inputFloatBuffer = it
                            }
                            fillFloatDepthBuffer(pixels, hasRealBitmap, frame.luminanceHash, buf)
                            buf
                        }
                        OnnxTensor.createTensor(env, floatBuf, shape)
                    }
                }

                val grid = inputTensor.use { tensor ->
                    handle.session.run(Collections.singletonMap(handle.inputName, tensor)).use { results ->
                        downsampleAndNormalizeOutput(
                            outputValue = results[0].value,
                            targetW = OCCLUSION_GRID_W,
                            targetH = OCCLUSION_GRID_H,
                        )
                    }
                }
                grid to handle.activeBackend
            }

            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
            sessionManager.recordInferenceLatency(
                sessionKey = OnnxQnnSessionManager.KEY_DEPTH,
                latencyMs = elapsedMs,
                activeBackend = backend,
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
                activeBackend = backend,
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
        synchronized(bufferLock) {
            inputByteBuffer = null
            inputFloatBuffer = null
            scratchPixels = null
            reusableCanvas = null
            reusableScaledBitmap?.let { bmp ->
                if (!bmp.isRecycled) bmp.recycle()
            }
            reusableScaledBitmap = null
        }
        sessionManager.closeSession(OnnxQnnSessionManager.KEY_DEPTH)
        Log.i(TAG, "Released Depth scratch buffers & safely closed ONNX Depth session.")
    }

    private fun extractScaledPixels(bitmap: Bitmap?): IntArray {
        return synchronized(bufferLock) {
            val pixels = scratchPixels ?: IntArray(INPUT_SIZE * INPUT_SIZE).also { scratchPixels = it }
            if (bitmap != null && !bitmap.isRecycled && bitmap.width > 0 && bitmap.height > 0) {
                if (bitmap.width == INPUT_SIZE && bitmap.height == INPUT_SIZE) {
                    bitmap.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
                } else {
                    val targetBmp = reusableScaledBitmap?.takeIf { !it.isRecycled }
                        ?: Bitmap.createBitmap(INPUT_SIZE, INPUT_SIZE, Bitmap.Config.ARGB_8888).also {
                            reusableScaledBitmap = it
                            reusableCanvas = Canvas(it)
                        }
                    val canvas = reusableCanvas ?: Canvas(targetBmp).also { reusableCanvas = it }
                    canvas.drawBitmap(bitmap, null, dstRect, null)
                    targetBmp.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
                }
            }
            pixels
        }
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

        fun fillUint8DepthBuffer(
            pixels: IntArray,
            hasRealPixels: Boolean,
            fallbackHash: Int,
            dst: ByteBuffer,
        ) {
            dst.clear()
            val planeSize = INPUT_SIZE * INPUT_SIZE
            if (hasRealPixels) {
                for (i in 0 until planeSize) {
                    val px = pixels[i]
                    dst.put(i, ((px shr 16) and 0xFF).toByte())
                    dst.put(planeSize + i, ((px shr 8) and 0xFF).toByte())
                    dst.put(2 * planeSize + i, (px and 0xFF).toByte())
                }
            } else {
                val seed = fallbackHash and 0xFF
                for (y in 0 until INPUT_SIZE) {
                    val v = (y * 255) / INPUT_SIZE
                    val rowBase = y * INPUT_SIZE
                    val rByte = (((seed * 4 + v * 6) / 10) and 0xFF).toByte()
                    val gByte = ((76 + v / 2) and 0xFF).toByte()
                    val bByte = ((64 + (255 - v) / 2) and 0xFF).toByte()
                    for (x in 0 until INPUT_SIZE) {
                        val idx = rowBase + x
                        dst.put(idx, rByte)
                        dst.put(planeSize + idx, gByte)
                        dst.put(2 * planeSize + idx, bByte)
                    }
                }
            }
            dst.position(0)
            dst.limit(INPUT_ELEMENT_COUNT)
        }

        fun fillFloatDepthBuffer(
            pixels: IntArray,
            hasRealPixels: Boolean,
            fallbackHash: Int,
            dst: FloatBuffer,
        ) {
            dst.clear()
            val planeSize = INPUT_SIZE * INPUT_SIZE
            val arr = dst.array()
            if (hasRealPixels) {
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
         * Converts `[1, 1, 518, 518]` output (either `UINT8` `Array<Array<Array<ByteArray>>>`
         * or `FLOAT32` `Array<Array<Array<FloatArray>>>`) into normalized metric depth grid
         * (`[1.0m .. 36.0m]`) for [DepthOcclusionRenderer].
         */
        @Suppress("UNCHECKED_CAST")
        fun downsampleAndNormalizeOutput(
            outputValue: Any?,
            targetW: Int,
            targetH: Int,
        ): FloatArray {
            val outGrid = FloatArray(targetW * targetH)
            var minVal = Float.POSITIVE_INFINITY
            var maxVal = Float.NEGATIVE_INFINITY

            var decoded = false

            // Case 1: UINT8 output [1, 1, H, W] -> Array<Array<Array<ByteArray>>>
            val byteMatrix2D: Array<ByteArray>? = runCatching {
                val b0 = (outputValue as? Array<*>)?.firstOrNull() as? Array<*>
                val c0 = b0?.firstOrNull()
                when (c0) {
                    is Array<*> -> if (c0.firstOrNull() is ByteArray) c0 as Array<ByteArray> else null
                    is ByteArray -> arrayOf(c0)
                    else -> null
                }
            }.getOrNull()

            if (byteMatrix2D != null && byteMatrix2D.isNotEmpty() && byteMatrix2D[0].isNotEmpty()) {
                val srcH = byteMatrix2D.size
                val srcW = byteMatrix2D[0].size
                for (gy in 0 until targetH) {
                    val sy = ((gy + 0.5f) * srcH / targetH).toInt().coerceIn(0, srcH - 1)
                    val srcRow = byteMatrix2D[sy]
                    for (gx in 0 until targetW) {
                        val sx = ((gx + 0.5f) * srcW / targetW).toInt().coerceIn(0, srcW - 1)
                        val v = (srcRow[sx].toInt() and 0xFF).toFloat()
                        outGrid[gy * targetW + gx] = v
                        if (v < minVal) minVal = v
                        if (v > maxVal) maxVal = v
                    }
                }
                decoded = true
            }

            // Case 2: FLOAT32 output [1, 1, H, W] -> Array<Array<Array<FloatArray>>>
            if (!decoded) {
                val floatMatrix2D: Array<FloatArray>? = runCatching {
                    val b0 = (outputValue as? Array<*>)?.firstOrNull() as? Array<*>
                    val c0 = b0?.firstOrNull()
                    when (c0) {
                        is Array<*> -> if (c0.firstOrNull() is FloatArray) c0 as Array<FloatArray> else null
                        is FloatArray -> arrayOf(c0)
                        else -> null
                    }
                }.getOrNull()

                if (floatMatrix2D != null && floatMatrix2D.isNotEmpty() && floatMatrix2D[0].isNotEmpty()) {
                    val srcH = floatMatrix2D.size
                    val srcW = floatMatrix2D[0].size
                    for (gy in 0 until targetH) {
                        val sy = ((gy + 0.5f) * srcH / targetH).toInt().coerceIn(0, srcH - 1)
                        val srcRow = floatMatrix2D[sy]
                        for (gx in 0 until targetW) {
                            val sx = ((gx + 0.5f) * srcW / targetW).toInt().coerceIn(0, srcW - 1)
                            val v = srcRow[sx]
                            val safeV = if (v.isFinite()) v else 0f
                            outGrid[gy * targetW + gx] = safeV
                            if (safeV < minVal) minVal = safeV
                            if (safeV > maxVal) maxVal = safeV
                        }
                    }
                    decoded = true
                }
            }

            if (!decoded) {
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
                val normCloseness = ((outGrid[i] - minVal) / span).coerceIn(0f, 1f)
                val metricMeters = MAX_DEPTH_METERS - normCloseness * (MAX_DEPTH_METERS - MIN_DEPTH_METERS)
                outGrid[i] = metricMeters.coerceIn(MIN_DEPTH_METERS, MAX_DEPTH_METERS)
            }
            return outGrid
        }
    }
}
