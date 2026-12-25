package com.smartheritage.core.airuntime

import android.os.Debug
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CopyOnWriteArrayList
import javax.inject.Inject
import javax.inject.Singleton

data class RamTelemetry(
    val totalRamMb: Int = 0,
    val nativeHeapMb: Int = 0,
    val jvmHeapMb: Int = 0,
    val warningActive: Boolean = false,
    val cachePurgeCount: Int = 0,
)

/**
 * Real-time Process RAM Monitor combining:
 *  - Native Heap (`Debug.getNativeHeapAllocatedSize()` — ONNX Runtime QNN, Filament Vulkan, GLB)
 *  - JVM Heap (`Runtime.getRuntime().totalMemory() - freeMemory()`)
 *
 * Guardrails:
 *  - > 2.5 GB (2,560 MB): raises warning flag for `QvicTelemetryHud`
 *  - >= 2.8 GB (2,800 MB): automatically triggers registered cache-eviction callbacks
 *    (ONNX idle sessions, scratch buffers, audio cache) to prevent Android LMK OOM kills.
 */
@Singleton
class RuntimeMemoryMonitor @Inject constructor() {

    private val _ramTelemetry = MutableStateFlow(sampleOnceInternal(allowEvict = false))
    val ramTelemetry: StateFlow<RamTelemetry> = _ramTelemetry.asStateFlow()

    private val cacheCleanupHooks = CopyOnWriteArrayList<() -> Unit>()

    @Volatile
    private var purgeCount = 0

    @Volatile
    private var lastPurgeMs = 0L

    fun registerCacheCleanupHook(hook: () -> Unit) {
        cacheCleanupHooks.add(hook)
    }

    fun sampleNow(): RamTelemetry {
        val sampled = sampleOnceInternal(allowEvict = true)
        _ramTelemetry.value = sampled
        return sampled
    }

    private fun sampleOnceInternal(allowEvict: Boolean): RamTelemetry {
        val nativeBytes = runCatching { Debug.getNativeHeapAllocatedSize() }.getOrDefault(0L)
        val runtime = Runtime.getRuntime()
        val jvmBytes = (runtime.totalMemory() - runtime.freeMemory()).coerceAtLeast(0L)

        val nativeMb = (nativeBytes / BYTES_PER_MB).toInt()
        val jvmMb = (jvmBytes / BYTES_PER_MB).toInt()
        val totalMb = nativeMb + jvmMb

        val warning = totalMb >= WARNING_THRESHOLD_MB
        if (allowEvict && totalMb >= EVICT_THRESHOLD_MB) {
            val now = System.currentTimeMillis()
            if (now - lastPurgeMs >= PURGE_COOLDOWN_MS) {
                lastPurgeMs = now
                purgeCount++
                Log.w(
                    TAG,
                    "RAM approaching 2.8 GB ($totalMb MB = Native $nativeMb MB + JVM $jvmMb MB). Auto-purging caches (#$purgeCount).",
                )
                cacheCleanupHooks.forEach { hook -> runCatching { hook() } }
                System.gc()
            }
        }

        return RamTelemetry(
            totalRamMb = totalMb,
            nativeHeapMb = nativeMb,
            jvmHeapMb = jvmMb,
            warningActive = warning,
            cachePurgeCount = purgeCount,
        )
    }

    companion object {
        private const val TAG = "RuntimeMemoryMonitor"
        private const val BYTES_PER_MB = 1024L * 1024L
        const val WARNING_THRESHOLD_MB = 2_560 // 2.5 GB
        const val EVICT_THRESHOLD_MB = 2_800   // 2.8 GB auto-evict ceiling
        private const val PURGE_COOLDOWN_MS = 3_000L
    }
}
