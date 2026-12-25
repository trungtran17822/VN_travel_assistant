package com.smartheritage.core.thermal

import kotlinx.coroutines.flow.StateFlow

/**
 * Contract for thermal monitoring & dynamic workload throttling on Snapdragon SoCs.
 * Listens to Android PowerManager thermal status + BatteryManager temperature sensor,
 * with a debug/demo simulation hook (32°C - 46°C) for live LOD demonstrations.
 */
interface ThermalAdaptiveController {
    val thermalState: StateFlow<ThermalState>
    val thermalTier: StateFlow<ThermalTier>
    val currentPolicy: StateFlow<ThermalPolicy>

    fun startMonitoring()
    fun stopMonitoring()

    /**
     * Debug/demo hook: pass a value in 32f..46f to simulate device temperature
     * and verify COOL / WARM / HOT transitions + SnapshotARMode live.
     * Pass null to resume reading real hardware sensors.
     */
    fun setSimulatedTemperature(tempCelsius: Float?)

    /**
     * Computes effective AR target FPS.
     * Enforces the hard orchestrator invariant: INTERACT mode must stay within 15..20 fps.
     */
    fun computeEffectiveArFps(isInteractMode: Boolean): Int {
        val policy = currentPolicy.value
        if (isInteractMode) {
            return when (policy.tier) {
                ThermalTier.COOL -> 18
                ThermalTier.WARM -> 16
                ThermalTier.HOT -> 15
            }
        }
        return policy.targetArFps
    }
}
