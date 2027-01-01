package com.smartheritage.core.orchestrator.pipeline

import com.smartheritage.core.airuntime.DepthEstimator
import com.smartheritage.core.airuntime.OnnxQnnSessionManager
import com.smartheritage.core.airuntime.RuntimeMemoryMonitor
import com.smartheritage.core.airuntime.VisionLandmarkRecognizer
import com.smartheritage.core.inputsource.InputFrame
import com.smartheritage.core.orchestrator.ActiveBackend
import com.smartheritage.core.thermal.ModelLod
import com.smartheritage.feature.timelensar.DepthMapFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Production On-Device Snapdragon Edge-AI Hardware Pipeline.
 *
 * Replaces [FakeHardwarePipeline] in [com.smartheritage.core.orchestrator.di.OrchestratorModule]
 * using the 2 real Qualcomm AI Hub INT8 ONNX models:
 *  - `vision_landmark_int8.onnx` + `model.data` via [VisionLandmarkRecognizer]
 *  - `depth_small_int8.onnx` + `model.data` via [DepthEstimator]
 * backed by [OnnxQnnSessionManager] (`libQnnHtp.so` Hexagon NPU with automatic CPU Fallback)
 * and real-time process RAM monitoring via [RuntimeMemoryMonitor].
 */
@Singleton
class OnDeviceHardwarePipeline @Inject constructor(
    private val visionRecognizer: VisionLandmarkRecognizer,
    private val depthEstimator: DepthEstimator,
    private val sessionManager: OnnxQnnSessionManager,
    private val memoryMonitor: RuntimeMemoryMonitor,
) : HardwarePipeline {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _metrics = MutableStateFlow(HardwareMetricsSnapshot())
    override val metrics: StateFlow<HardwareMetricsSnapshot> = _metrics.asStateFlow()

    init {
        // Register automatic cache eviction hook when real process RAM approaches 2.8 GB
        memoryMonitor.registerCacheCleanupHook {
            visionRecognizer.releaseVisionBuffer()
            depthEstimator.releaseDepthResources()
            sessionManager.closeAllSessions()
        }

        // Real-time RAM sampling loop (Native Heap + JVM Heap) -> HUD & QDC telemetry
        scope.launch {
            while (isActive) {
                refreshRamMetrics()
                delay(1_000L)
            }
        }
    }

    override fun allocateVisionBuffer() {
        visionRecognizer.allocateVisionBuffer()
        val ram = memoryMonitor.sampleNow()
        _metrics.update { cur ->
            cur.copy(
                visionBufferAllocated = true,
                ramMb = ram.totalRamMb,
                nativeHeapMb = ram.nativeHeapMb,
                jvmHeapMb = ram.jvmHeapMb,
                ramWarningActive = ram.warningActive,
                cachePurgeCount = ram.cachePurgeCount,
            )
        }
    }

    override fun releaseVisionBuffer() {
        visionRecognizer.releaseVisionBuffer()
        val ram = memoryMonitor.sampleNow()
        _metrics.update { cur ->
            cur.copy(
                visionBufferAllocated = false,
                visionBufferReleaseCount = cur.visionBufferReleaseCount + 1,
                ramMb = ram.totalRamMb,
                nativeHeapMb = ram.nativeHeapMb,
                jvmHeapMb = ram.jvmHeapMb,
                ramWarningActive = ram.warningActive,
                cachePurgeCount = ram.cachePurgeCount,
            )
        }
    }

    override fun setArTargetFps(fps: Int) {
        val clamped = fps.coerceIn(10, 60)
        _metrics.update { it.copy(targetArFps = clamped, actualFps = clamped) }
    }

    override fun setDepthFps(fps: Int) {
        val clamped = fps.coerceIn(0, 15)
        if (clamped == 0) {
            depthEstimator.releaseDepthResources()
        }
        _metrics.update { it.copy(depthFps = clamped) }
    }

    override fun setActiveBackend(backend: ActiveBackend) {
        val ortTelemetry = sessionManager.telemetry.value
        val ortBackend = ortTelemetry.activeBackend
        val hasRealFallback = ortBackend == OnnxQnnSessionManager.BACKEND_CPU_FALLBACK &&
            ortTelemetry.fallbackReason != null
        val resolvedLabel = when (backend) {
            ActiveBackend.HEXAGON_NPU_HTP ->
                if (hasRealFallback) ortBackend else OnnxQnnSessionManager.BACKEND_HEXAGON_NPU
            ActiveBackend.ADRENO_VULKAN_GPU ->
                when {
                    ortTelemetry.isNpuActive -> "Adreno Vulkan + Hexagon HTP"
                    hasRealFallback -> "Adreno Vulkan (CPU Fallback)"
                    else -> "Adreno Vulkan · HTP Ready"
                }
            ActiveBackend.HYBRID_NPU_CPU_SLM ->
                if (hasRealFallback) "Hybrid CPU · Offline RAG" else "Hexagon HTP · Offline RAG"
            else -> backend.displayName
        }
        _metrics.update { cur ->
            val estVram = when (backend) {
                ActiveBackend.STANDBY -> 0
                ActiveBackend.HEXAGON_NPU_HTP, ActiveBackend.CPU_FALLBACK -> 66
                ActiveBackend.ADRENO_VULKAN_GPU -> lodVramMb(cur.activeLod)
                ActiveBackend.HYBRID_NPU_CPU_SLM -> lodVramMb(cur.activeLod) / 2
            }
            cur.copy(
                activeBackend = backend,
                runtimeBackendLabel = resolvedLabel,
                vramMb = estVram,
            )
        }
    }

    override fun applyModelLod(lod: ModelLod, snapshotArMode: Boolean) {
        if (snapshotArMode) {
            depthEstimator.releaseDepthResources()
        }
        _metrics.update { cur ->
            val vram = if (cur.activeBackend == ActiveBackend.STANDBY) 0 else lodVramMb(lod)
            cur.copy(
                activeLod = lod,
                snapshotArMode = snapshotArMode,
                vramMb = vram,
            )
        }
    }

    override fun startVoiceInteractSession() {
        // Release Depth ONNX session during INTERACT to maximize RAM headroom for ASR + SLM + TTS
        depthEstimator.releaseDepthResources()
        refreshRamMetrics()
    }

    override fun stopVoiceInteractSession() {
        refreshRamMetrics()
    }

    override fun releaseGpuVram() {
        depthEstimator.releaseDepthResources()
        val ram = memoryMonitor.sampleNow()
        _metrics.update { cur ->
            cur.copy(
                vramMb = 0,
                depthFps = 0,
                gpuVramReleaseCount = cur.gpuVramReleaseCount + 1,
                ramMb = ram.totalRamMb,
                nativeHeapMb = ram.nativeHeapMb,
                jvmHeapMb = ram.jvmHeapMb,
                ramWarningActive = ram.warningActive,
                cachePurgeCount = ram.cachePurgeCount,
            )
        }
    }

    override fun reportVisionLatency(latencyMs: Double) {
        _metrics.update { it.copy(visionLatencyMs = latencyMs) }
    }

    override fun reportGeoRagLatency(latencyMs: Double) {
        _metrics.update { it.copy(geoRagLatencyMs = latencyMs) }
    }

    override fun runOfflineVisionInference(frameLuminanceHash: Int, feedHint: String?): VisionMatchResult {
        val syntheticFrame = InputFrame(
            bitmap = null,
            width = VisionLandmarkRecognizer.INPUT_WIDTH,
            height = VisionLandmarkRecognizer.INPUT_HEIGHT,
            timestampNs = System.nanoTime(),
            luminanceHash = frameLuminanceHash,
            sourceTag = "HASH_FALLBACK",
            feedName = feedHint,
        )
        return runVisionOnFrame(syntheticFrame, feedHint)
    }

    override fun runVisionOnFrame(frame: InputFrame?, feedHint: String?): VisionMatchResult {
        val result = visionRecognizer.recognize(frame, feedHint ?: frame?.feedName)
        val ram = memoryMonitor.sampleNow()
        val mappedBackend = if (result.activeBackend == OnnxQnnSessionManager.BACKEND_HEXAGON_NPU) {
            ActiveBackend.HEXAGON_NPU_HTP
        } else {
            ActiveBackend.CPU_FALLBACK
        }

        _metrics.update { cur ->
            cur.copy(
                activeBackend = mappedBackend,
                runtimeBackendLabel = result.activeBackend,
                visionLatencyMs = result.inferenceTimeMs,
                ramMb = ram.totalRamMb,
                nativeHeapMb = ram.nativeHeapMb,
                jvmHeapMb = ram.jvmHeapMb,
                ramWarningActive = ram.warningActive,
                cachePurgeCount = ram.cachePurgeCount,
            )
        }

        return VisionMatchResult(
            monumentId = result.monumentId,
            confidence = result.confidence,
            latencyMs = result.inferenceTimeMs,
            activeBackend = result.activeBackend,
        )
    }

    override fun runDepthOnFrame(frame: InputFrame, monumentDistanceMeters: Float): DepthMapFrame? {
        val result = depthEstimator.estimateAndSubmitIfDue(frame, monumentDistanceMeters)
        if (!result.skippedByThermalThrottle) {
            val ram = memoryMonitor.sampleNow()
            _metrics.update { cur ->
                cur.copy(
                    runtimeBackendLabel = result.activeBackend,
                    depthLatencyMs = result.inferenceTimeMs,
                    ramMb = ram.totalRamMb,
                    nativeHeapMb = ram.nativeHeapMb,
                    jvmHeapMb = ram.jvmHeapMb,
                    ramWarningActive = ram.warningActive,
                    cachePurgeCount = ram.cachePurgeCount,
                )
            }
        }
        return result.depthMapFrame
    }

    private fun refreshRamMetrics() {
        val ram = memoryMonitor.sampleNow()
        _metrics.update { cur ->
            cur.copy(
                ramMb = ram.totalRamMb,
                nativeHeapMb = ram.nativeHeapMb,
                jvmHeapMb = ram.jvmHeapMb,
                ramWarningActive = ram.warningActive,
                cachePurgeCount = ram.cachePurgeCount,
            )
        }
    }

    private fun lodVramMb(lod: ModelLod): Int = when (lod) {
        ModelLod.HIGH -> 186
        ModelLod.MEDIUM -> 104
        ModelLod.LOW -> 46
    }
}
