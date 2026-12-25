package com.smartheritage.core.airuntime

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.system.Os
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

data class OnnxSessionHandle(
    val session: OrtSession,
    val activeBackend: String,
    val isNpuAccelerated: Boolean,
    val inputName: String,
    val outputName: String,
)

data class OnnxRuntimeTelemetry(
    val activeBackend: String = OnnxQnnSessionManager.BACKEND_STANDBY,
    val isNpuActive: Boolean = false,
    val lastVisionInferenceMs: Double = 0.0,
    val lastDepthInferenceMs: Double = 0.0,
    val loadedSessionKeys: Set<String> = emptySet(),
)

/**
 * Manages ONNX Runtime sessions backed by Qualcomm QNN Execution Provider (`libQnnHtp.so` on
 * Hexagon NPU) with automatic fallback to `CPUExecutionProvider` when NPU is unavailable.
 *
 * Always opens models by absolute filesystem path (`ortEnv.createSession(modelFile.absolutePath, opts)`)
 * so ONNX External Data (`model.data`) resolves reliably without duplicating huge weight buffers in JVM RAM.
 */
@Singleton
class OnnxQnnSessionManager @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val envConfigured = AtomicBoolean(false)
    private val sessions = ConcurrentHashMap<String, OnnxSessionHandle>()
    private val sessionLock = Any()

    private val _telemetry = MutableStateFlow(OnnxRuntimeTelemetry())
    val telemetry: StateFlow<OnnxRuntimeTelemetry> = _telemetry.asStateFlow()

    val ortEnvironment: OrtEnvironment
        get() = OrtEnvironment.getEnvironment()

    fun getOrCreateSession(sessionKey: String, modelFile: File): OnnxSessionHandle {
        sessions[sessionKey]?.let { return it }

        synchronized(sessionLock) {
            sessions[sessionKey]?.let { return it }
            require(modelFile.exists() && modelFile.length() > 0L) {
                "Extracted ONNX model file missing: ${modelFile.absolutePath}"
            }

            ensureAdspLibraryPath()

            // Attempt #1: Qualcomm QNN Execution Provider on Hexagon NPU (HTP)
            val handle = tryCreateQnnHtpSession(modelFile)
                ?: createCpuFallbackSession(modelFile)

            sessions[sessionKey] = handle
            _telemetry.update { cur ->
                cur.copy(
                    activeBackend = handle.activeBackend,
                    isNpuActive = handle.isNpuAccelerated,
                    loadedSessionKeys = sessions.keys.toSet(),
                )
            }
            return handle
        }
    }

    fun recordInferenceLatency(sessionKey: String, latencyMs: Double, activeBackend: String) {
        val rounded = (latencyMs * 100.0).toInt() / 100.0
        _telemetry.update { cur ->
            when (sessionKey) {
                KEY_VISION -> cur.copy(
                    activeBackend = activeBackend,
                    lastVisionInferenceMs = rounded,
                )
                KEY_DEPTH -> cur.copy(
                    activeBackend = activeBackend,
                    lastDepthInferenceMs = rounded,
                )
                else -> cur.copy(activeBackend = activeBackend)
            }
        }
    }

    fun closeSession(sessionKey: String) {
        synchronized(sessionLock) {
            val removed = sessions.remove(sessionKey)
            if (removed != null) {
                runCatching { removed.session.close() }
                Log.i(TAG, "Closed ONNX session '$sessionKey' (${removed.activeBackend})")
                _telemetry.update { cur ->
                    cur.copy(loadedSessionKeys = sessions.keys.toSet())
                }
            }
        }
    }

    fun closeAllSessions() {
        synchronized(sessionLock) {
            sessions.keys.toList().forEach { key ->
                sessions.remove(key)?.let { handle ->
                    runCatching { handle.session.close() }
                }
            }
            _telemetry.update { cur ->
                cur.copy(
                    activeBackend = BACKEND_STANDBY,
                    isNpuActive = false,
                    loadedSessionKeys = emptySet(),
                )
            }
            Log.i(TAG, "Closed all ONNX Runtime sessions and freed native buffers.")
        }
    }

    private fun tryCreateQnnHtpSession(modelFile: File): OnnxSessionHandle? {
        var options: OrtSession.SessionOptions? = null
        return try {
            options = OrtSession.SessionOptions().apply {
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                setIntraOpNumThreads(2)
                val qnnOptions = mapOf(
                    "backend_path" to QNN_HTP_BACKEND_LIB,
                    "htp_performance_mode" to "burst",
                    "enable_htp_fp16_precision" to "0",
                )
                addQnn(qnnOptions)
            }
            // IMPORTANT: Open by absolute file path so adjacent `model.data` external weights resolve
            val session = ortEnvironment.createSession(modelFile.absolutePath, options)
            val inputName = session.inputNames.firstOrNull() ?: "image"
            val outputName = session.outputNames.firstOrNull() ?: "output_0"
            Log.i(
                TAG,
                "Loaded ${modelFile.name} on $BACKEND_HEXAGON_NPU (input=$inputName, output=$outputName)",
            )
            OnnxSessionHandle(
                session = session,
                activeBackend = BACKEND_HEXAGON_NPU,
                isNpuAccelerated = true,
                inputName = inputName,
                outputName = outputName,
            )
        } catch (t: Throwable) {
            Log.w(
                TAG,
                "QNN HTP unavailable for ${modelFile.name} (${t.message}); falling back to $BACKEND_CPU_FALLBACK",
            )
            null
        } finally {
            runCatching { options?.close() }
        }
    }

    private fun createCpuFallbackSession(modelFile: File): OnnxSessionHandle {
        val options = OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setIntraOpNumThreads(4)
            addCPU(true)
        }
        return try {
            val session = ortEnvironment.createSession(modelFile.absolutePath, options)
            val inputName = session.inputNames.firstOrNull() ?: "image"
            val outputName = session.outputNames.firstOrNull() ?: "output_0"
            Log.i(
                TAG,
                "Loaded ${modelFile.name} on $BACKEND_CPU_FALLBACK (input=$inputName, output=$outputName)",
            )
            OnnxSessionHandle(
                session = session,
                activeBackend = BACKEND_CPU_FALLBACK,
                isNpuAccelerated = false,
                inputName = inputName,
                outputName = outputName,
            )
        } finally {
            runCatching { options.close() }
        }
    }

    private fun ensureAdspLibraryPath() {
        if (!envConfigured.compareAndSet(false, true)) return
        try {
            val nativeLibDir = context.applicationInfo.nativeLibraryDir
            val adspPath = "$nativeLibDir;/system/lib/rfsa/adsp;/system/vendor/lib/rfsa/adsp;/dsp"
            Os.setenv("ADSP_LIBRARY_PATH", adspPath, true)
            Log.d(TAG, "Configured ADSP_LIBRARY_PATH=$adspPath")
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to set ADSP_LIBRARY_PATH: ${t.message}")
        }
    }

    companion object {
        private const val TAG = "OnnxQnnSessionManager"
        const val QNN_HTP_BACKEND_LIB = "libQnnHtp.so"
        const val BACKEND_HEXAGON_NPU = "Hexagon NPU (HTP)"
        const val BACKEND_CPU_FALLBACK = "CPU Fallback"
        const val BACKEND_STANDBY = "Standby (Low Power)"

        const val KEY_VISION = "vision_landmark_int8"
        const val KEY_DEPTH = "depth_small_int8"
    }
}
