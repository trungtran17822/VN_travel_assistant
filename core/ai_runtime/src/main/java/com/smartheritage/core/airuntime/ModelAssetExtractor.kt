package com.smartheritage.core.airuntime

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton

data class ExtractedModelFiles(
    val visionDir: File,
    val visionOnnxFile: File,
    val depthDir: File,
    val depthOnnxFile: File,
)

/**
 * External-Data-Safe Asset Extractor for Qualcomm AI Hub ONNX INT8 models.
 *
 * CRITICAL: Both `vision_landmark_int8.onnx` and `depth_small_int8.onnx` reference external
 * `model.data` weight files in the same directory. Therefore we MUST NEVER load them via
 * `createSession(ByteArray)`. Instead we copy the entire `assets/models/vision/` and
 * `assets/models/depth/` directories to `context.filesDir/models/<subdir>/` (skipping files
 * that already exist with identical byte size) and pass absolute file paths to ONNX Runtime.
 */
@Singleton
class ModelAssetExtractor @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val extractMutex = Mutex()

    @Volatile
    private var cachedFiles: ExtractedModelFiles? = null

    suspend fun ensureModelsExtracted(): ExtractedModelFiles = extractMutex.withLock {
        cachedFiles?.let { existing ->
            if (existing.visionOnnxFile.exists() && existing.depthOnnxFile.exists()) {
                return@withLock existing
            }
        }

        val extracted = withContext(Dispatchers.IO) {
            val visionTargetDir = File(context.filesDir, "models/vision").apply { mkdirs() }
            val depthTargetDir = File(context.filesDir, "models/depth").apply { mkdirs() }

            copyAssetDirectoryIfNeeded(ASSET_VISION_DIR, visionTargetDir)
            copyAssetDirectoryIfNeeded(ASSET_DEPTH_DIR, depthTargetDir)

            ExtractedModelFiles(
                visionDir = visionTargetDir,
                visionOnnxFile = File(visionTargetDir, VISION_ONNX_FILENAME),
                depthDir = depthTargetDir,
                depthOnnxFile = File(depthTargetDir, DEPTH_ONNX_FILENAME),
            )
        }
        cachedFiles = extracted
        extracted
    }

    /**
     * Synchronous check/extraction helper for callers invoked on background executors.
     */
    fun ensureModelsExtractedBlocking(): ExtractedModelFiles {
        cachedFiles?.let { existing ->
            if (existing.visionOnnxFile.exists() && existing.depthOnnxFile.exists()) {
                return existing
            }
        }
        synchronized(this) {
            cachedFiles?.let { existing ->
                if (existing.visionOnnxFile.exists() && existing.depthOnnxFile.exists()) {
                    return existing
                }
            }
            val visionTargetDir = File(context.filesDir, "models/vision").apply { mkdirs() }
            val depthTargetDir = File(context.filesDir, "models/depth").apply { mkdirs() }

            copyAssetDirectoryIfNeeded(ASSET_VISION_DIR, visionTargetDir)
            copyAssetDirectoryIfNeeded(ASSET_DEPTH_DIR, depthTargetDir)

            val extracted = ExtractedModelFiles(
                visionDir = visionTargetDir,
                visionOnnxFile = File(visionTargetDir, VISION_ONNX_FILENAME),
                depthDir = depthTargetDir,
                depthOnnxFile = File(depthTargetDir, DEPTH_ONNX_FILENAME),
            )
            cachedFiles = extracted
            return extracted
        }
    }

    private fun copyAssetDirectoryIfNeeded(assetDir: String, targetDir: File) {
        val children = context.assets.list(assetDir) ?: emptyArray()
        for (name in children) {
            val assetPath = "$assetDir/$name"
            val subChildren = context.assets.list(assetPath)
            if (subChildren != null && subChildren.isNotEmpty()) {
                val subTarget = File(targetDir, name).apply { mkdirs() }
                copyAssetDirectoryIfNeeded(assetPath, subTarget)
            } else {
                copySingleAssetIfNeeded(assetPath, File(targetDir, name))
            }
        }
    }

    private fun copySingleAssetIfNeeded(assetPath: String, destFile: File) {
        val expectedBytes = resolveAssetByteSize(assetPath)
        if (destFile.exists() && expectedBytes > 0L && destFile.length() == expectedBytes) {
            Log.d(TAG, "Skip unchanged model asset: ${destFile.name} ($expectedBytes bytes)")
            return
        }

        val tempFile = File(destFile.parentFile, "${destFile.name}.tmp")
        context.assets.open(assetPath).use { input ->
            FileOutputStream(tempFile).use { output ->
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                }
                output.fd.sync()
            }
        }
        if (destFile.exists()) {
            destFile.delete()
        }
        if (!tempFile.renameTo(destFile)) {
            tempFile.copyTo(destFile, overwrite = true)
            tempFile.delete()
        }
        Log.i(TAG, "Extracted ONNX asset -> ${destFile.absolutePath} (${destFile.length()} bytes)")
    }

    private fun resolveAssetByteSize(assetPath: String): Long {
        return try {
            context.assets.openFd(assetPath).use { it.length }
        } catch (_: Exception) {
            // Asset was compressed in APK; measure stream length cleanly
            try {
                context.assets.open(assetPath).use { input ->
                    var total = 0L
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                    }
                    total
                }
            } catch (_: Exception) {
                -1L
            }
        }
    }

    companion object {
        private const val TAG = "ModelAssetExtractor"
        private const val COPY_BUFFER_BYTES = 128 * 1024
        const val ASSET_VISION_DIR = "models/vision"
        const val ASSET_DEPTH_DIR = "models/depth"
        const val VISION_ONNX_FILENAME = "vision_landmark_int8.onnx"
        const val DEPTH_ONNX_FILENAME = "depth_small_int8.onnx"
    }
}
