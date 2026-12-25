package com.smartheritage.core.orchestrator.pipeline

import com.smartheritage.core.inputsource.InputFrame
import com.smartheritage.core.orchestrator.ActiveBackend
import com.smartheritage.core.thermal.ModelLod
import com.smartheritage.feature.timelensar.DepthMapFrame
import kotlinx.coroutines.flow.StateFlow

data class HardwareMetricsSnapshot(
    val activeBackend: ActiveBackend = ActiveBackend.STANDBY,
    val runtimeBackendLabel: String = ActiveBackend.STANDBY.displayName,
    val visionLatencyMs: Double = 0.0,
    val depthLatencyMs: Double = 0.0,
    val geoRagLatencyMs: Double = 0.0,
    val actualFps: Int = 30,
    val targetArFps: Int = 30,
    val depthFps: Int = 0,
    val ramMb: Int = 285,
    val nativeHeapMb: Int = 180,
    val jvmHeapMb: Int = 105,
    val ramWarningActive: Boolean = false,
    val cachePurgeCount: Int = 0,
    val vramMb: Int = 0,
    val visionBufferAllocated: Boolean = false,
    val activeLod: ModelLod = ModelLod.HIGH,
    val snapshotArMode: Boolean = false,
    val visionBufferReleaseCount: Int = 0,
    val gpuVramReleaseCount: Int = 0,
)

/**
 * Hardware abstraction boundary for Snapdragon NPU Vision, ONNX QNN Depth, Adreno GPU AR,
 * and On-Device Voice/SLM. Bound to [OnDeviceHardwarePipeline] in production DI (`OrchestratorModule`)
 * while [FakeHardwarePipeline] remains available for fast JVM unit tests.
 */
interface HardwarePipeline {
    val metrics: StateFlow<HardwareMetricsSnapshot>

    fun allocateVisionBuffer()

    /**
     * HARD INVARIANT: Must be called immediately on SCAN -> EXPLORE transition
     * to free NPU vision tensor/image buffers before 3D heritage assets load.
     */
    fun releaseVisionBuffer()

    /**
     * HARD INVARIANT: Must clamp to 15..20 fps when entering INTERACT state.
     */
    fun setArTargetFps(fps: Int)

    fun setDepthFps(fps: Int)

    fun setActiveBackend(backend: ActiveBackend)

    fun applyModelLod(lod: ModelLod, snapshotArMode: Boolean)

    fun startVoiceInteractSession()

    fun stopVoiceInteractSession()

    /**
     * Frees Filament/Vulkan 3D meshes, textures, and Depth buffers on IDLE or monument change.
     */
    fun releaseGpuVram()

    fun reportVisionLatency(latencyMs: Double)

    fun reportGeoRagLatency(latencyMs: Double)

    /**
     * Runs an offline vision inference pass on an incoming frame (from LiveHardwareSource or QdcReplaySource).
     */
    fun runOfflineVisionInference(frameLuminanceHash: Int, feedHint: String?): VisionMatchResult

    fun runVisionOnFrame(frame: InputFrame?, feedHint: String?): VisionMatchResult {
        return runOfflineVisionInference(frame?.luminanceHash ?: 0, feedHint ?: frame?.feedName)
    }

    /**
     * Runs on-device Depth estimation (`depth_small_int8.onnx`) according to current thermal FPS cadence.
     */
    fun runDepthOnFrame(frame: InputFrame, monumentDistanceMeters: Float): DepthMapFrame? = null
}

data class VisionMatchResult(
    val monumentId: String,
    val confidence: Float,
    val latencyMs: Double,
    val activeBackend: String = "Hexagon NPU (HTP)",
)
