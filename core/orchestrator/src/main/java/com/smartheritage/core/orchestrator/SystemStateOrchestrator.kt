package com.smartheritage.core.orchestrator

import com.smartheritage.core.orchestrator.pipeline.HardwarePipeline
import com.smartheritage.core.thermal.ThermalAdaptiveController
import com.smartheritage.core.thermal.ThermalPolicy
import com.smartheritage.core.thermal.ThermalState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * State-Based Time-Multiplexing Orchestrator for SmartHeritageKit.
 *
 * Manages exactly 4 exclusive operating states: IDLE, SCAN, EXPLORE, INTERACT.
 *
 * Hard Architectural Constraints Enforced:
 *  1) Transitioning SCAN -> EXPLORE MUST call hardwarePipeline.releaseVisionBuffer() IMMEDIATELY
 *     before activating EXPLORE rendering.
 *  2) Transitioning into INTERACT MUST lower target AR FPS to strictly 15..20 fps so
 *     on-device ASR / SLM / TTS executes within Snapdragon RAM & thermal limits.
 *  3) Transitioning to IDLE or switching locked monuments releases GPU/VRAM assets cleanly.
 */
@Singleton
class SystemStateOrchestrator @Inject constructor(
    private val hardwarePipeline: HardwarePipeline,
    private val thermalController: ThermalAdaptiveController,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val transitionMutex = Mutex()

    private val _currentState = MutableStateFlow(SystemState.IDLE)
    val currentState: StateFlow<SystemState> = _currentState.asStateFlow()

    private val _lockedMonumentId = MutableStateFlow<String?>(null)
    val lockedMonumentId: StateFlow<String?> = _lockedMonumentId.asStateFlow()

    private val _transitionCount = MutableStateFlow(0)

    private val _telemetry = MutableStateFlow(SystemTelemetry())
    val telemetry: StateFlow<SystemTelemetry> = _telemetry.asStateFlow()

    init {
        thermalController.startMonitoring()

        // Reactively adjust AR FPS, Depth FPS & LOD whenever thermal tier changes
        thermalController.thermalState
            .onEach { thermal ->
                applyThermalBudgetForState(_currentState.value, thermal)
            }
            .launchIn(scope)

        // Aggregate live telemetry stream for QvicTelemetryHud & QdcTelemetryExporter
        combine(
            _currentState,
            _lockedMonumentId,
            _transitionCount,
            hardwarePipeline.metrics,
            thermalController.thermalState,
        ) { state, monumentId, transitions, hw, thermal ->
            SystemTelemetry(
                state = state,
                activeBackend = hw.activeBackend,
                runtimeBackendLabel = hw.runtimeBackendLabel,
                visionLatencyMs = hw.visionLatencyMs,
                depthLatencyMs = hw.depthLatencyMs,
                geoRagLatencyMs = hw.geoRagLatencyMs,
                actualFps = hw.actualFps,
                targetArFps = hw.targetArFps,
                depthFps = hw.depthFps,
                ramMb = hw.ramMb,
                nativeHeapMb = hw.nativeHeapMb,
                jvmHeapMb = hw.jvmHeapMb,
                ramWarningActive = hw.ramWarningActive,
                cachePurgeCount = hw.cachePurgeCount,
                vramMb = hw.vramMb,
                thermalTier = thermal.tier,
                temperatureCelsius = thermal.temperatureCelsius,
                activeLod = hw.activeLod,
                snapshotArMode = hw.snapshotArMode,
                visionBufferAllocated = hw.visionBufferAllocated,
                lockedMonumentId = monumentId,
                transitionCount = transitions,
                visionBufferReleaseCount = hw.visionBufferReleaseCount,
                gpuVramReleaseCount = hw.gpuVramReleaseCount,
            )
        }.onEach { snapshot ->
            _telemetry.value = snapshot
        }.launchIn(scope)
    }

    /**
     * Performs an atomic, constraint-enforced state transition.
     */
    suspend fun transitionTo(
        targetState: SystemState,
        monumentId: String? = _lockedMonumentId.value,
    ): SystemState = transitionMutex.withLock {
        val previousState = _currentState.value
        val previousMonument = _lockedMonumentId.value
        val thermal = thermalController.thermalState.value

        // Switching monument releases previous GPU/VRAM assets before loading new ones
        if (monumentId != null && previousMonument != null && monumentId != previousMonument) {
            hardwarePipeline.releaseGpuVram()
        }

        // HARD CONSTRAINT #1: SCAN -> EXPLORE must call releaseVisionBuffer() IMMEDIATELY
        if (previousState == SystemState.SCAN && targetState == SystemState.EXPLORE) {
            hardwarePipeline.releaseVisionBuffer()
        } else if (previousState == SystemState.SCAN && targetState != SystemState.SCAN) {
            // Also release vision buffer cleanly when leaving SCAN for IDLE or INTERACT
            hardwarePipeline.releaseVisionBuffer()
        }

        if (previousState == SystemState.INTERACT && targetState != SystemState.INTERACT) {
            hardwarePipeline.stopVoiceInteractSession()
        }

        when (targetState) {
            SystemState.IDLE -> {
                hardwarePipeline.releaseGpuVram()
                hardwarePipeline.setActiveBackend(ActiveBackend.STANDBY)
                hardwarePipeline.setArTargetFps(30)
                hardwarePipeline.setDepthFps(0)
                _lockedMonumentId.value = null
            }

            SystemState.SCAN -> {
                hardwarePipeline.setActiveBackend(ActiveBackend.HEXAGON_NPU_HTP)
                hardwarePipeline.allocateVisionBuffer()
                hardwarePipeline.setArTargetFps(30)
                hardwarePipeline.setDepthFps(0)
            }

            SystemState.EXPLORE -> {
                _lockedMonumentId.value = monumentId ?: previousMonument ?: DEFAULT_MONUMENT_ID
                hardwarePipeline.setActiveBackend(ActiveBackend.ADRENO_VULKAN_GPU)
                applyThermalBudgetForState(SystemState.EXPLORE, thermal)
            }

            SystemState.INTERACT -> {
                if (monumentId != null) {
                    _lockedMonumentId.value = monumentId
                }
                // HARD CONSTRAINT #2: Lower AR target FPS strictly to 15..20 fps
                val interactFps = thermalController.computeEffectiveArFps(isInteractMode = true)
                    .coerceIn(INTERACT_MIN_AR_FPS, INTERACT_MAX_AR_FPS)
                hardwarePipeline.setArTargetFps(interactFps)
                hardwarePipeline.setDepthFps(0)
                hardwarePipeline.setActiveBackend(ActiveBackend.HYBRID_NPU_CPU_SLM)
                hardwarePipeline.startVoiceInteractSession()
            }
        }

        _currentState.value = targetState
        _transitionCount.update { it + 1 }
        return@withLock targetState
    }

    /**
     * Convenience helper for Scan -> Lock Monument -> Explore flow.
     */
    suspend fun completeScanAndExplore(monumentId: String): SystemState {
        return transitionTo(SystemState.EXPLORE, monumentId = monumentId)
    }

    /**
     * Reports Geo-RAG query latency (ms) directly into the live HUD telemetry stream.
     */
    fun reportGeoRagLatency(latencyMs: Double) {
        hardwarePipeline.reportGeoRagLatency(latencyMs)
    }

    /**
     * Reports offline Vision inference latency (ms).
     */
    fun reportVisionLatency(latencyMs: Double) {
        hardwarePipeline.reportVisionLatency(latencyMs)
    }

    private fun applyThermalBudgetForState(state: SystemState, thermal: ThermalState) {
        val policy: ThermalPolicy = thermal.policy
        hardwarePipeline.applyModelLod(policy.modelLod, policy.snapshotArMode)
        when (state) {
            SystemState.EXPLORE -> {
                hardwarePipeline.setArTargetFps(policy.targetArFps)
                hardwarePipeline.setDepthFps(policy.depthFps)
            }
            SystemState.INTERACT -> {
                val interactFps = thermalController.computeEffectiveArFps(isInteractMode = true)
                    .coerceIn(INTERACT_MIN_AR_FPS, INTERACT_MAX_AR_FPS)
                hardwarePipeline.setArTargetFps(interactFps)
                hardwarePipeline.setDepthFps(0)
            }
            SystemState.IDLE, SystemState.SCAN -> Unit
        }
    }

    companion object {
        const val INTERACT_MIN_AR_FPS = 15
        const val INTERACT_MAX_AR_FPS = 20
        const val DEFAULT_MONUMENT_ID = "kinh_thien"
    }
}
