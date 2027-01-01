package com.smartheritage.core.airuntime

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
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
import java.util.concurrent.locks.ReentrantReadWriteLock
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.concurrent.read
import kotlin.concurrent.write

data class OnnxSessionHandle(
    val session: OrtSession,
    val activeBackend: String,
    val isNpuAccelerated: Boolean,
    val inputName: String,
    val outputName: String,
    val inputType: OnnxJavaType,
    val outputType: OnnxJavaType,
)

data class OnnxRuntimeTelemetry(
    val activeBackend: String = OnnxQnnSessionManager.BACKEND_STANDBY,
    val isNpuActive: Boolean = false,
    val lastVisionInferenceMs: Double = 0.0,
    val lastDepthInferenceMs: Double = 0.0,
    val loadedSessionKeys: Set<String> = emptySet(),
    val fallbackReason: String? = null,
)

/**
 * Thread-safe ONNX Runtime + Qualcomm QNN Execution Provider (`libQnnHtp.so` on Hexagon NPU) manager.
 *
 * Key Safety & Performance Guarantees:
 *  1. Opens sessions strictly via absolute filesystem path (`ortEnv.createSession(file.absolutePath, opts)`)
 *     so adjacent ONNX External Data (`model.data`) resolves without copying multi-MB weights to JVM RAM.
 *  2. Introspects exact [OnnxJavaType] (`UINT8` vs `FLOAT`) from `session.inputInfo` / `session.outputInfo`
 *     to prevent `ORT_INVALID_ARGUMENT` dtype mismatches on `--quantize_io` AI Hub models.
 *  3. Serializes `run()` (read lock) vs `closeSession()` / `closeAllSessions()` (write lock) per session
 *     using [ReentrantReadWriteLock], eliminating use-after-close native crashes & race conditions.
 */
@Singleton
class OnnxQnnSessionManager @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val envConfigured = AtomicBoolean(false)
    private val sessions = ConcurrentHashMap<String, OnnxSessionHandle>()
    private val sessionLocks = ConcurrentHashMap<String, ReentrantReadWriteLock>()
    private val creationLock = Any()

    private val _telemetry = MutableStateFlow(OnnxRuntimeTelemetry())
    val telemetry: StateFlow<OnnxRuntimeTelemetry> = _telemetry.asStateFlow()

    val ortEnvironment: OrtEnvironment
        get() = OrtEnvironment.getEnvironment()

    private fun lockFor(sessionKey: String): ReentrantReadWriteLock =
        sessionLocks.computeIfAbsent(sessionKey) { ReentrantReadWriteLock() }

    /**
     * Executes [block] while holding a read lock on [sessionKey] so concurrent `closeSession()`
     * calls cleanly wait for the in-flight `session.run()` to finish before destroying native memory.
     */
    fun <T> runWithSession(
        sessionKey: String,
        modelFile: File,
        block: (OnnxSessionHandle) -> T,
    ): T {
        val rwLock = lockFor(sessionKey)
        // Fast path: session already loaded -> acquire read lock and run immediately
        rwLock.read {
            sessions[sessionKey]?.let { handle ->
                return block(handle)
            }
        }

        // Slow path: initialize session under write lock, then downgrade to read lock for execution
        val handle = rwLock.write {
            sessions[sessionKey] ?: createAndStoreSessionLocked(sessionKey, modelFile)
        }
        return rwLock.read {
            val active = sessions[sessionKey] ?: handle
            block(active)
        }
    }

    fun getOrCreateSession(sessionKey: String, modelFile: File): OnnxSessionHandle {
        val rwLock = lockFor(sessionKey)
        rwLock.read {
            sessions[sessionKey]?.let { return it }
        }
        return rwLock.write {
            sessions[sessionKey] ?: createAndStoreSessionLocked(sessionKey, modelFile)
        }
    }

    private fun createAndStoreSessionLocked(sessionKey: String, modelFile: File): OnnxSessionHandle {
        synchronized(creationLock) {
            sessions[sessionKey]?.let { return it }
            require(modelFile.exists() && modelFile.length() > 0L) {
                "Extracted ONNX model file missing: ${modelFile.absolutePath}"
            }

            ensureAdspLibraryPath()

            var fallbackReason: String? = null
            val handle = tryCreateQnnHtpSession(modelFile) { reason ->
                fallbackReason = reason
            } ?: createCpuFallbackSession(modelFile)

            sessions[sessionKey] = handle
            _telemetry.update { cur ->
                cur.copy(
                    activeBackend = handle.activeBackend,
                    isNpuActive = handle.isNpuAccelerated,
                    loadedSessionKeys = sessions.keys.toSet(),
                    fallbackReason = fallbackReason,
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
        val rwLock = lockFor(sessionKey)
        rwLock.write {
            val removed = sessions.remove(sessionKey)
            if (removed != null) {
                runCatching { removed.session.close() }
                Log.i(TAG, "Safely closed ONNX session '$sessionKey' (${removed.activeBackend})")
                _telemetry.update { cur ->
                    cur.copy(loadedSessionKeys = sessions.keys.toSet())
                }
            }
        }
    }

    fun closeAllSessions() {
        val keys = sessions.keys.toList()
        for (key in keys) {
            closeSession(key)
        }
        _telemetry.update { cur ->
            cur.copy(
                activeBackend = BACKEND_STANDBY,
                isNpuActive = false,
                loadedSessionKeys = emptySet(),
            )
        }
        Log.i(TAG, "Safely closed all ONNX Runtime sessions and freed native buffers.")
    }

    private fun tryCreateQnnHtpSession(
        modelFile: File,
        onFallbackReason: (String) -> Unit,
    ): OnnxSessionHandle? {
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
            val session = ortEnvironment.createSession(modelFile.absolutePath, options)
            buildHandle(session, BACKEND_HEXAGON_NPU, isNpu = true, modelFile = modelFile)
        } catch (t: Throwable) {
            val reason = t.message ?: t.javaClass.simpleName
            onFallbackReason(reason)
            Log.w(
                TAG,
                "QNN HTP unavailable for ${modelFile.name} ($reason); falling back to $BACKEND_CPU_FALLBACK",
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
            buildHandle(session, BACKEND_CPU_FALLBACK, isNpu = false, modelFile = modelFile)
        } finally {
            runCatching { options.close() }
        }
    }

    private fun buildHandle(
        session: OrtSession,
        backend: String,
        isNpu: Boolean,
        modelFile: File,
    ): OnnxSessionHandle {
        val inputName = session.inputNames.firstOrNull() ?: "image"
        val outputName = session.outputNames.firstOrNull() ?: "output_0"
        val inputType = (session.inputInfo[inputName]?.info as? TensorInfo)?.type ?: OnnxJavaType.UINT8
        val outputType = (session.outputInfo[outputName]?.info as? TensorInfo)?.type ?: OnnxJavaType.UINT8

        Log.i(
            TAG,
            "Loaded ${modelFile.name} on $backend (input=$inputName:$inputType, output=$outputName:$outputType)",
        )
        return OnnxSessionHandle(
            session = session,
            activeBackend = backend,
            isNpuAccelerated = isNpu,
            inputName = inputName,
            outputName = outputName,
            inputType = inputType,
            outputType = outputType,
        )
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
