package com.smartheritage.core.inputsource

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Qualcomm Device Cloud (QDC) Deterministic Replay Source.
 *
 * 1) Reads 1080p MP4 video or JPG/PNG stills from:
 *      `/sdcard/Android/data/<package>/files/qdc_feeds/`
 *    Falls back automatically to bundled `assets/qdc_samples/` if `qdc_feeds/` is empty.
 * 2) Emits authentic Hanoi GPS coordinates (Hoàng Thành Thăng Long / Hồ Hoàn Kiếm).
 * 3) Translates QDC browser touchscreen drag gestures into 3D camera orbit poses.
 * 4) Emits every decoded frame through the exact same [frames] stream so ALL real AI stages
 *    (Vision -> Depth -> Filament 3D -> Geo-RAG -> TTS) execute without skipping any layer.
 */
@Singleton
class QdcReplaySource @Inject constructor(
    @ApplicationContext private val context: Context,
) : FrameAndSensorSource {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var replayJob: Job? = null

    private val _frames = MutableSharedFlow<InputFrame>(
        replay = 1,
        extraBufferCapacity = 2,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val frames: SharedFlow<InputFrame> = _frames.asSharedFlow()

    private val _latestFrame = MutableStateFlow<InputFrame?>(null)
    override val latestFrame: StateFlow<InputFrame?> = _latestFrame.asStateFlow()

    private val _sensorPose = MutableStateFlow(
        SensorPose(yawDeg = 12f, pitchDeg = -8f, rollDeg = 0f, isTouchControlled = true),
    )
    override val sensorPose: StateFlow<SensorPose> = _sensorPose.asStateFlow()

    private val _gpsFix = MutableStateFlow(gpsForFeed("dien_kinh_thien"))
    override val gpsFix: StateFlow<GpsFix> = _gpsFix.asStateFlow()

    override val isReplayMode: Boolean = true
    override var activeFeedName: String = "dien_kinh_thien"
        private set

    fun getQdcFeedsDirectory(): File {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        return File(base, QDC_FEEDS_DIR_NAME).apply { mkdirs() }
    }

    override fun start(feedName: String) {
        stop()
        val normalizedFeed = feedName.ifBlank { "dien_kinh_thien" }
        activeFeedName = normalizedFeed
        _gpsFix.value = gpsForFeed(normalizedFeed)

        replayJob = scope.launch {
            val externalFile = resolveExternalFeedFile(normalizedFeed)
            if (externalFile != null && externalFile.extension.equals("mp4", ignoreCase = true)) {
                streamMp4Frames(externalFile, normalizedFeed)
            } else {
                val bitmap = externalFile?.let { BitmapFactory.decodeFile(it.absolutePath) }
                    ?: loadFallbackAssetBitmap(normalizedFeed)
                streamStillFrameLoop(bitmap, normalizedFeed, externalFile != null)
            }
        }
    }

    override fun stop() {
        replayJob?.cancel()
        replayJob = null
    }

    override fun applyTouchOrbitDelta(deltaYawDeg: Float, deltaPitchDeg: Float) {
        val cur = _sensorPose.value
        val nextYaw = (cur.yawDeg + deltaYawDeg) % 360f
        val nextPitch = (cur.pitchDeg + deltaPitchDeg).coerceIn(-55f, 45f)
        val q = LiveHardwareSource.eulerToQuaternion(nextYaw, nextPitch, 0f)
        _sensorPose.value = SensorPose(
            yawDeg = nextYaw,
            pitchDeg = nextPitch,
            rollDeg = 0f,
            qx = q[0],
            qy = q[1],
            qz = q[2],
            qw = q[3],
            gyroAngularVelocityRad = 0f,
            isTouchControlled = true,
        )
    }

    private suspend fun streamMp4Frames(videoFile: File, feedName: String) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(videoFile.absolutePath)
            val durationMs = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION,
            )?.toLongOrNull()?.coerceAtLeast(1_000L) ?: 5_000L

            var cursorUs = 0L
            val stepUs = 100_000L // 10 Hz deterministic frame cadence for full Vision+Depth replay
            while (scope.isActive) {
                val frameBitmap = retriever.getFrameAtTime(
                    cursorUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                )
                if (frameBitmap != null) {
                    emitFrame(frameBitmap, "QDC_MP4_FEED", feedName)
                }
                cursorUs += stepUs
                if (cursorUs >= durationMs * 1_000L) {
                    cursorUs = 0L
                }
                delay(100L)
            }
        } catch (_: Exception) {
            val fallback = loadFallbackAssetBitmap(feedName)
            streamStillFrameLoop(fallback, feedName, isExternal = false)
        } finally {
            runCatching { retriever.release() }
        }
    }

    private suspend fun streamStillFrameLoop(bitmap: Bitmap?, feedName: String, isExternal: Boolean) {
        val tag = if (isExternal) "QDC_JPG_FEED" else "QDC_ASSET_FALLBACK"
        var tick = 0
        while (scope.isActive) {
            emitFrame(bitmap, tag, feedName, tick++)
            delay(125L) // 8 Hz replay frame delivery into full Vision/Depth/AR pipeline
        }
    }

    private fun emitFrame(bitmap: Bitmap?, sourceTag: String, feedName: String, tick: Int = 0) {
        val hash = computeBitmapLuminanceHash(bitmap, feedName, tick)
        val frame = InputFrame(
            bitmap = bitmap,
            width = bitmap?.width ?: 1920,
            height = bitmap?.height ?: 1080,
            timestampNs = System.nanoTime(),
            luminanceHash = hash,
            sourceTag = sourceTag,
            feedName = feedName,
        )
        _latestFrame.value = frame
        _frames.tryEmit(frame)
    }

    private fun resolveExternalFeedFile(feedName: String): File? {
        val dir = getQdcFeedsDirectory()
        val candidates = listOf(
            File(dir, "$feedName.mp4"),
            File(dir, "$feedName.jpg"),
            File(dir, "$feedName.jpeg"),
            File(dir, "$feedName.png"),
        )
        candidates.firstOrNull { it.exists() && it.length() > 0 }?.let { return it }

        // If exact feedName not found, pick first valid media file in qdc_feeds/
        return dir.listFiles()
            ?.firstOrNull { f ->
                f.isFile && f.length() > 0 &&
                    f.extension.lowercase() in setOf("mp4", "jpg", "jpeg", "png")
            }
    }

    private fun loadFallbackAssetBitmap(feedName: String): Bitmap? {
        val assetCandidates = listOf(
            "$QDC_SAMPLES_ASSET_DIR/$feedName.jpg",
            "$QDC_SAMPLES_ASSET_DIR/$feedName.png",
            "$QDC_SAMPLES_ASSET_DIR/dien_kinh_thien.png",
        )
        for (assetPath in assetCandidates) {
            try {
                context.assets.open(assetPath).use { stream ->
                    val decoded = BitmapFactory.decodeStream(stream)
                    if (decoded != null) return decoded
                }
            } catch (_: Exception) {
                // Try next fallback candidate
            }
        }
        return null
    }

    private fun computeBitmapLuminanceHash(bitmap: Bitmap?, feedName: String, tick: Int): Int {
        if (bitmap == null) return feedName.hashCode() xor tick
        var h = feedName.hashCode()
        val stepX = (bitmap.width / 8).coerceAtLeast(1)
        val stepY = (bitmap.height / 8).coerceAtLeast(1)
        for (y in 0 until bitmap.height step stepY) {
            for (x in 0 until bitmap.width step stepX) {
                h = 31 * h + bitmap.getPixel(x, y)
            }
        }
        return h
    }

    private fun gpsForFeed(feedName: String): GpsFix = when {
        feedName.contains("thap_rua", ignoreCase = true) -> GpsFix(
            latitude = 21.0278,
            longitude = 105.8523,
            accuracyMeters = 3.0f,
            locationLabel = "QDC Replay: Hồ Hoàn Kiếm – Tháp Rùa",
            isSimulated = true,
        )
        feedName.contains("bo_dong", ignoreCase = true) -> GpsFix(
            latitude = 21.0289,
            longitude = 105.8541,
            accuracyMeters = 3.0f,
            locationLabel = "QDC Replay: Bờ Đông Hồ Gươm",
            isSimulated = true,
        )
        else -> GpsFix(
            latitude = 21.0352,
            longitude = 105.8403,
            accuracyMeters = 3.0f,
            locationLabel = "QDC Replay: Hoàng Thành Thăng Long",
            isSimulated = true,
        )
    }

    companion object {
        const val QDC_FEEDS_DIR_NAME = "qdc_feeds"
        const val QDC_SAMPLES_ASSET_DIR = "qdc_samples"
    }
}
