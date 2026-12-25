package com.smartheritage.core.orchestrator

import com.smartheritage.core.thermal.ModelLod
import com.smartheritage.core.thermal.ThermalTier

/**
 * State-Based Time-Multiplexing states for 100% Offline Snapdragon Edge-AI execution.
 * Strictly 4 states so NPU Vision, Adreno Vulkan 3D AR, and On-Device SLM never contend
 * simultaneously for peak RAM/VRAM/thermal budgets.
 */
enum class SystemState {
    IDLE,
    SCAN,
    EXPLORE,
    INTERACT,
}

enum class ActiveBackend(val displayName: String) {
    STANDBY("Standby (Low Power)"),
    HEXAGON_NPU_HTP("Hexagon NPU (HTP)"),
    CPU_FALLBACK("CPU Fallback"),
    ADRENO_VULKAN_GPU("Adreno GPU (Filament Vulkan)"),
    HYBRID_NPU_CPU_SLM("Hybrid NPU + Kryo CPU (SLM/TTS)"),
}

data class SystemTelemetry(
    val state: SystemState = SystemState.IDLE,
    val activeBackend: ActiveBackend = ActiveBackend.STANDBY,
    val runtimeBackendLabel: String = "Standby (Low Power)",
    val visionLatencyMs: Double = 0.0,
    val depthLatencyMs: Double = 0.0,
    val geoRagLatencyMs: Double = 0.0,
    val actualFps: Int = 30,
    val targetArFps: Int = 30,
    val depthFps: Int = 0,
    val ramMb: Int = 0,
    val nativeHeapMb: Int = 0,
    val jvmHeapMb: Int = 0,
    val ramWarningActive: Boolean = false,
    val cachePurgeCount: Int = 0,
    val vramMb: Int = 0,
    val thermalTier: ThermalTier = ThermalTier.COOL,
    val temperatureCelsius: Float = 34.5f,
    val activeLod: ModelLod = ModelLod.HIGH,
    val snapshotArMode: Boolean = false,
    val visionBufferAllocated: Boolean = false,
    val lockedMonumentId: String? = null,
    val transitionCount: Int = 0,
    val visionBufferReleaseCount: Int = 0,
    val gpuVramReleaseCount: Int = 0,
)
