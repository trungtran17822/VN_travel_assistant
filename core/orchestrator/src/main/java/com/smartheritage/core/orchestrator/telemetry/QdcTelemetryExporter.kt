package com.smartheritage.core.orchestrator.telemetry

import android.content.Context
import android.util.Log
import com.smartheritage.core.orchestrator.SystemStateOrchestrator
import com.smartheritage.core.orchestrator.SystemTelemetry
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Qualcomm Device Cloud (QDC) & QVIC Judge Telemetry Exporter.
 *
 * Every 1 second:
 *  1) Prints structured `[QVIC_METRIC]` line to Android logcat containing:
 *     State, Backend, Vision ms, Depth FPS, Geo-RAG ms, RAM MB, Thermal Tier.
 *  2) Persists cumulative JSON report to:
 *     `/sdcard/Android/data/<package>/files/qdc_report.json`
 *     (via `context.getExternalFilesDir(null)`).
 */
@Singleton
class QdcTelemetryExporter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val orchestrator: SystemStateOrchestrator,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var exportJob: Job? = null
    private val samples = JSONArray()

    @Volatile
    private var sessionFeedName: String = "live_camera"

    @Volatile
    private var qdcModeEnabled: Boolean = false

    fun start(qdcMode: Boolean, feedName: String) {
        qdcModeEnabled = qdcMode
        sessionFeedName = feedName
        if (exportJob?.isActive == true) return

        exportJob = scope.launch {
            while (isActive) {
                val snapshot = orchestrator.telemetry.value
                emitLogcatMetric(snapshot)
                appendAndPersistReport(snapshot)
                delay(1_000L)
            }
        }
    }

    fun stop() {
        exportJob?.cancel()
        exportJob = null
    }

    fun getReportFile(): File {
        val externalDir = context.getExternalFilesDir(null) ?: context.filesDir
        return File(externalDir, REPORT_FILE_NAME)
    }

    internal fun formatLogcatLine(t: SystemTelemetry): String {
        return String.format(
            Locale.US,
            "[QVIC_METRIC] state=%s backend=\"%s\" vision_ms=%.2f depth_ms=%.2f depth_fps=%d georag_ms=%.2f ram_mb=%d(native=%d,jvm=%d,warn=%s) vram_mb=%d ar_fps=%d/%d thermal=%s temp_c=%.1f lod=%s snapshot_ar=%s",
            t.state.name,
            t.runtimeBackendLabel,
            t.visionLatencyMs,
            t.depthLatencyMs,
            t.depthFps,
            t.geoRagLatencyMs,
            t.ramMb,
            t.nativeHeapMb,
            t.jvmHeapMb,
            t.ramWarningActive,
            t.vramMb,
            t.actualFps,
            t.targetArFps,
            t.thermalTier.name,
            t.temperatureCelsius,
            t.activeLod.label,
            t.snapshotArMode,
        )
    }

    private fun emitLogcatMetric(t: SystemTelemetry) {
        Log.i(LOG_TAG, formatLogcatLine(t))
    }

    private fun appendAndPersistReport(t: SystemTelemetry) {
        val sample = JSONObject().apply {
            put("timestamp_ms", System.currentTimeMillis())
            put("state", t.state.name)
            put("backend", t.runtimeBackendLabel)
            put("vision_ms", t.visionLatencyMs)
            put("depth_ms", t.depthLatencyMs)
            put("depth_fps", t.depthFps)
            put("georag_ms", t.geoRagLatencyMs)
            put("ram_mb", t.ramMb)
            put("native_heap_mb", t.nativeHeapMb)
            put("jvm_heap_mb", t.jvmHeapMb)
            put("ram_warning_over_2500mb", t.ramWarningActive)
            put("cache_purge_count", t.cachePurgeCount)
            put("vram_mb", t.vramMb)
            put("ar_fps", t.actualFps)
            put("target_ar_fps", t.targetArFps)
            put("thermal_tier", t.thermalTier.name)
            put("temperature_c", t.temperatureCelsius.toDouble())
            put("active_lod", t.activeLod.label)
            put("snapshot_ar_mode", t.snapshotArMode)
            put("locked_monument_id", t.lockedMonumentId ?: JSONObject.NULL)
        }
        synchronized(samples) {
            samples.put(sample)
            // Keep rolling last 600 samples (10 min at 1 Hz) to stay lightweight on QDC storage
            while (samples.length() > MAX_SAMPLES) {
                samples.remove(0)
            }
            val root = JSONObject().apply {
                put("app", "SmartHeritageKit")
                put("offline_only", true)
                put("qdc_mode", qdcModeEnabled)
                put("feed_name", sessionFeedName)
                put("sample_count", samples.length())
                put("samples", samples)
            }
            try {
                val reportFile = getReportFile()
                reportFile.parentFile?.mkdirs()
                reportFile.writeText(root.toString(2))
            } catch (e: Exception) {
                Log.w(LOG_TAG, "[QVIC_METRIC] Unable to persist qdc_report.json: ${e.message}")
            }
        }
    }

    companion object {
        const val LOG_TAG = "QVIC_METRIC"
        const val REPORT_FILE_NAME = "qdc_report.json"
        private const val MAX_SAMPLES = 600
    }
}
