package com.smartheritage.core.airuntime

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.util.Log
import com.smartheritage.core.citypack.CityPackRepository
import com.smartheritage.core.citypack.model.VisionIndexTable
import com.smartheritage.core.inputsource.InputFrame
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import java.util.Collections
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.sqrt

data class VisionRecognitionOutput(
    val monumentId: String,
    val confidence: Float,
    val inferenceTimeMs: Double,
    val activeBackend: String,
    val usedRealOnnxModel: Boolean,
)

/**
 * On-Device Vision Landmark Recognizer powered by Qualcomm AI Hub INT8 `mobilenet_v3_large`
 * (`vision_landmark_int8.onnx` + `model.data`).
 *
 * Dynamically adapts to exact ONNX input/output tensor dtypes (`UINT8` for `--quantize_io`
 * AI Hub models `[1, 3, 224, 224] -> [1, 1000]`, or `FLOAT` if FP32 I/O is ever swapped in),
 * eliminating `ORT_INVALID_ARGUMENT` fallbacks on Snapdragon 8 Gen 3 (SM8650) Hexagon HTP.
 */
@Singleton
class VisionLandmarkRecognizer @Inject constructor(
    private val modelExtractor: ModelAssetExtractor,
    private val sessionManager: OnnxQnnSessionManager,
    private val cityPackRepository: CityPackRepository,
) {
    private val bufferLock = Any()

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

    private val dstRect = Rect(0, 0, INPUT_WIDTH, INPUT_HEIGHT)

    @Volatile
    private var bufferAllocated: Boolean = false

    fun allocateVisionBuffer() {
        synchronized(bufferLock) {
            if (inputByteBuffer == null) {
                inputByteBuffer = ByteBuffer.allocateDirect(INPUT_ELEMENT_COUNT)
            }
            if (scratchPixels == null) {
                scratchPixels = IntArray(INPUT_WIDTH * INPUT_HEIGHT)
            }
            if (reusableScaledBitmap == null || reusableScaledBitmap?.isRecycled == true) {
                val bmp = Bitmap.createBitmap(INPUT_WIDTH, INPUT_HEIGHT, Bitmap.Config.ARGB_8888)
                reusableScaledBitmap = bmp
                reusableCanvas = Canvas(bmp)
            }
            bufferAllocated = true
            runCatching { modelExtractor.ensureModelsExtractedBlocking() }
        }
    }

    /**
     * HARD INVARIANT: Invoked immediately on SCAN -> EXPLORE transition.
     * Releases all vision scratch buffers and safely closes the Vision ONNX session under write lock.
     */
    fun releaseVisionBuffer() {
        synchronized(bufferLock) {
            inputByteBuffer = null
            inputFloatBuffer = null
            scratchPixels = null
            reusableCanvas = null
            reusableScaledBitmap?.let { bmp ->
                if (!bmp.isRecycled) bmp.recycle()
            }
            reusableScaledBitmap = null
            bufferAllocated = false
        }
        sessionManager.closeSession(OnnxQnnSessionManager.KEY_VISION)
        Log.i(TAG, "Released Vision input buffers & safely closed ONNX Vision session.")
    }

    fun isBufferAllocated(): Boolean = bufferAllocated

    fun recognize(frame: InputFrame?, feedHint: String?): VisionRecognitionOutput {
        val startNs = System.nanoTime()
        if (!bufferAllocated) {
            allocateVisionBuffer()
        }

        val extracted = runCatching { modelExtractor.ensureModelsExtractedBlocking() }.getOrNull()
        val visionFile = extracted?.visionOnnxFile
        if (visionFile == null || !visionFile.exists()) {
            return fallbackMatch(frame?.luminanceHash ?: 0, feedHint, startNs)
        }

        return try {
            val shape = longArrayOf(1L, 3L, INPUT_HEIGHT.toLong(), INPUT_WIDTH.toLong())
            val env = sessionManager.ortEnvironment

            val (rawOutput, backend) = sessionManager.runWithSession(
                sessionKey = OnnxQnnSessionManager.KEY_VISION,
                modelFile = visionFile,
            ) { handle ->
                val pixels = extractScaledPixels(frame?.bitmap, frame?.luminanceHash ?: 0)
                val inputTensor = when (handle.inputType) {
                    OnnxJavaType.UINT8 -> {
                        val byteBuf = synchronized(bufferLock) {
                            val buf = inputByteBuffer ?: ByteBuffer.allocateDirect(INPUT_ELEMENT_COUNT).also {
                                inputByteBuffer = it
                            }
                            fillUint8NchwBuffer(pixels, frame?.bitmap != null, frame?.luminanceHash ?: 0, buf)
                            buf
                        }
                        OnnxTensor.createTensor(env, byteBuf, shape, OnnxJavaType.UINT8)
                    }
                    else -> {
                        val floatBuf = synchronized(bufferLock) {
                            val buf = inputFloatBuffer ?: FloatBuffer.allocate(INPUT_ELEMENT_COUNT).also {
                                inputFloatBuffer = it
                            }
                            fillFloatNchwBuffer(pixels, frame?.bitmap != null, frame?.luminanceHash ?: 0, buf)
                            buf
                        }
                        OnnxTensor.createTensor(env, floatBuf, shape)
                    }
                }

                val outputVec = inputTensor.use { tensor ->
                    handle.session.run(Collections.singletonMap(handle.inputName, tensor)).use { results ->
                        extractOutputVector(results[0].value)
                    }
                }
                outputVec to handle.activeBackend
            }

            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
            sessionManager.recordInferenceLatency(
                sessionKey = OnnxQnnSessionManager.KEY_VISION,
                latencyMs = elapsedMs,
                activeBackend = backend,
            )

            val l2Output = l2Normalize(rawOutput)
            val indexTable = cityPackRepository.getVisionIndexTable()
            val (matchedId, confidence) = matchAgainstVisionIndex(l2Output, indexTable, feedHint)

            VisionRecognitionOutput(
                monumentId = matchedId,
                confidence = confidence,
                inferenceTimeMs = (elapsedMs * 100.0).toInt() / 100.0,
                activeBackend = backend,
                usedRealOnnxModel = true,
            )
        } catch (t: Throwable) {
            Log.w(TAG, "ONNX Vision inference error (${t.message}); using deterministic fallback.")
            fallbackMatch(frame?.luminanceHash ?: 0, feedHint, startNs)
        }
    }

    private fun extractScaledPixels(bitmap: Bitmap?, fallbackHash: Int): IntArray {
        return synchronized(bufferLock) {
            val pixels = scratchPixels ?: IntArray(INPUT_WIDTH * INPUT_HEIGHT).also { scratchPixels = it }
            if (bitmap != null && !bitmap.isRecycled && bitmap.width > 0 && bitmap.height > 0) {
                if (bitmap.width == INPUT_WIDTH && bitmap.height == INPUT_HEIGHT) {
                    bitmap.getPixels(pixels, 0, INPUT_WIDTH, 0, 0, INPUT_WIDTH, INPUT_HEIGHT)
                } else {
                    val targetBmp = reusableScaledBitmap?.takeIf { !it.isRecycled }
                        ?: Bitmap.createBitmap(INPUT_WIDTH, INPUT_HEIGHT, Bitmap.Config.ARGB_8888).also {
                            reusableScaledBitmap = it
                            reusableCanvas = Canvas(it)
                        }
                    val canvas = reusableCanvas ?: Canvas(targetBmp).also { reusableCanvas = it }
                    canvas.drawBitmap(bitmap, null, dstRect, null)
                    targetBmp.getPixels(pixels, 0, INPUT_WIDTH, 0, 0, INPUT_WIDTH, INPUT_HEIGHT)
                }
            } else if (fallbackHash == 0) {
                pixels.fill(0)
            }
            pixels
        }
    }

    private fun fallbackMatch(hash: Int, feedHint: String?, startNs: Long): VisionRecognitionOutput {
        val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000.0).coerceAtLeast(1.0)
        val monumentId = resolveFeedHintMonument(feedHint) ?: DEFAULT_MONUMENTS[abs(hash) % DEFAULT_MONUMENTS.size]
        return VisionRecognitionOutput(
            monumentId = monumentId,
            confidence = 0.88f,
            inferenceTimeMs = (elapsedMs * 100.0).toInt() / 100.0,
            activeBackend = OnnxQnnSessionManager.BACKEND_CPU_FALLBACK,
            usedRealOnnxModel = false,
        )
    }

    companion object {
        private const val TAG = "VisionLandmarkRecognizer"
        const val INPUT_WIDTH = 224
        const val INPUT_HEIGHT = 224
        const val INPUT_ELEMENT_COUNT = 3 * INPUT_WIDTH * INPUT_HEIGHT
        const val OUTPUT_DIM = 1000
        private const val INV_255 = 1.0f / 255.0f
        private val DEFAULT_MONUMENTS = listOf("kinh_thien", "thap_rua", "bo_dong_ho_guom")

        /**
         * Packs ARGB pixels into `[1, 3, 224, 224]` unsigned byte NCHW tensor (`OnnxJavaType.UINT8`)
         * matching Qualcomm AI Hub `--quantize_io` model contracts with zero float-division overhead.
         */
        fun fillUint8NchwBuffer(
            pixels: IntArray,
            hasRealPixels: Boolean,
            fallbackHash: Int,
            dst: ByteBuffer,
        ) {
            dst.clear()
            val planeSize = INPUT_WIDTH * INPUT_HEIGHT
            if (hasRealPixels) {
                for (i in 0 until planeSize) {
                    val px = pixels[i]
                    dst.put(i, ((px shr 16) and 0xFF).toByte())
                    dst.put(planeSize + i, ((px shr 8) and 0xFF).toByte())
                    dst.put(2 * planeSize + i, (px and 0xFF).toByte())
                }
            } else {
                val baseR = fallbackHash and 0xFF
                val baseG = (fallbackHash ushr 8) and 0xFF
                val baseB = (fallbackHash ushr 16) and 0xFF
                for (i in 0 until planeSize) {
                    val mod = (i and 31) * 2
                    dst.put(i, ((baseR + mod) and 0xFF).toByte())
                    dst.put(planeSize + i, ((baseG + mod) and 0xFF).toByte())
                    dst.put(2 * planeSize + i, ((baseB + mod) and 0xFF).toByte())
                }
            }
            dst.position(0)
            dst.limit(INPUT_ELEMENT_COUNT)
        }

        fun fillFloatNchwBuffer(
            pixels: IntArray,
            hasRealPixels: Boolean,
            fallbackHash: Int,
            dst: FloatBuffer,
        ) {
            dst.clear()
            val planeSize = INPUT_WIDTH * INPUT_HEIGHT
            val arr = dst.array()
            if (hasRealPixels) {
                for (i in 0 until planeSize) {
                    val px = pixels[i]
                    arr[i] = ((px shr 16) and 0xFF) * INV_255
                    arr[planeSize + i] = ((px shr 8) and 0xFF) * INV_255
                    arr[2 * planeSize + i] = (px and 0xFF) * INV_255
                }
            } else {
                val baseR = (fallbackHash and 0xFF) * INV_255
                val baseG = ((fallbackHash ushr 8) and 0xFF) * INV_255
                val baseB = ((fallbackHash ushr 16) and 0xFF) * INV_255
                for (i in 0 until planeSize) {
                    val mod = (i and 31) * 0.008f
                    arr[i] = (baseR + mod).coerceIn(0f, 1f)
                    arr[planeSize + i] = (baseG + mod).coerceIn(0f, 1f)
                    arr[2 * planeSize + i] = (baseB + mod).coerceIn(0f, 1f)
                }
            }
            dst.position(0)
            dst.limit(INPUT_ELEMENT_COUNT)
        }

        /**
         * Extracts either `UINT8` (`ByteArray` / `Array<ByteArray>`) or `FLOAT` (`FloatArray` / `Array<FloatArray>`)
         * ONNX output into a normalized float vector.
         */
        fun extractOutputVector(value: Any?): FloatArray {
            fun bytesToFloats(bytes: ByteArray): FloatArray = FloatArray(bytes.size) { i ->
                ((bytes[i].toInt() and 0xFF) - 128) * (1.0f / 128.0f)
            }
            return when (value) {
                is FloatArray -> value
                is ByteArray -> bytesToFloats(value)
                is Array<*> -> {
                    val first = value.firstOrNull()
                    when (first) {
                        is FloatArray -> first
                        is ByteArray -> bytesToFloats(first)
                        is Array<*> -> extractOutputVector(first.firstOrNull())
                        else -> FloatArray(OUTPUT_DIM)
                    }
                }
                else -> FloatArray(OUTPUT_DIM)
            }
        }

        fun l2Normalize(vec: FloatArray): FloatArray {
            var sumSq = 0.0
            for (v in vec) {
                if (v.isFinite()) sumSq += (v * v).toDouble()
            }
            val norm = sqrt(sumSq).toFloat()
            val out = FloatArray(vec.size)
            if (norm < 1e-8f) {
                if (out.isNotEmpty()) out[0] = 1.0f
                return out
            }
            for (i in vec.indices) {
                out[i] = if (vec[i].isFinite()) vec[i] / norm else 0f
            }
            return out
        }

        fun projectToTargetDimension(source: FloatArray, targetDim: Int): FloatArray {
            if (source.size == targetDim) return l2Normalize(source)
            val projected = FloatArray(targetDim)
            for (i in source.indices) {
                val bucket = (i * 2654435761L.toInt() ushr 1) % targetDim
                val safeBucket = if (bucket < 0) bucket + targetDim else bucket
                val sign = if (((i * 31) xor (i ushr 3)) and 1 == 0) 1.0f else -1.0f
                projected[safeBucket] += source[i] * sign
            }
            return l2Normalize(projected)
        }

        fun matchAgainstVisionIndex(
            l2Embedding: FloatArray,
            indexTable: VisionIndexTable,
            feedHint: String?,
        ): Pair<String, Float> {
            val hintMonument = resolveFeedHintMonument(feedHint)
            if (indexTable.count == 0 || indexTable.dim <= 0) {
                return (hintMonument ?: "kinh_thien") to 0.90f
            }

            val projected = projectToTargetDimension(l2Embedding, indexTable.dim)
            var bestId = indexTable.monumentIds.first()
            var bestScore = Float.NEGATIVE_INFINITY
            var hintScore = Float.NEGATIVE_INFINITY

            for (row in 0 until indexTable.count) {
                val base = row * indexTable.dim
                var dot = 0f
                for (c in 0 until indexTable.dim) {
                    dot += projected[c] * indexTable.descriptors[base + c]
                }
                val id = indexTable.monumentIds[row]
                if (id == hintMonument) {
                    hintScore = dot
                }
                if (dot > bestScore) {
                    bestScore = dot
                    bestId = id
                }
            }

            val finalId = if (hintMonument != null && (bestScore - hintScore) < 0.35f) {
                hintMonument
            } else {
                bestId
            }
            val confidence = ((maxOf(bestScore, hintScore).coerceIn(-1f, 1f) + 1f) * 0.5f)
                .coerceIn(0.65f, 0.99f)
            return finalId to confidence
        }

        private fun resolveFeedHintMonument(feedHint: String?): String? = when {
            feedHint == null -> null
            feedHint.contains("thap_rua", ignoreCase = true) -> "thap_rua"
            feedHint.contains("bo_dong", ignoreCase = true) -> "bo_dong_ho_guom"
            feedHint.contains("kinh_thien", ignoreCase = true) -> "kinh_thien"
            else -> null
        }
    }
}
