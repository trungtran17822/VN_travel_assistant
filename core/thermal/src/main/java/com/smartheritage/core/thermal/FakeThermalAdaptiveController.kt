package com.smartheritage.core.thermal

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Deterministic ThermalAdaptiveController for JVM unit tests and headless verification.
 */
class FakeThermalAdaptiveController(
    initialTempCelsius: Float = 34.0f,
) : ThermalAdaptiveController {

    private val _thermalState = MutableStateFlow(buildState(initialTempCelsius, isSimulated = true))
    override val thermalState: StateFlow<ThermalState> = _thermalState.asStateFlow()

    private val _thermalTier = MutableStateFlow(_thermalState.value.tier)
    override val thermalTier: StateFlow<ThermalTier> = _thermalTier.asStateFlow()

    private val _currentPolicy = MutableStateFlow(_thermalState.value.policy)
    override val currentPolicy: StateFlow<ThermalPolicy> = _currentPolicy.asStateFlow()

    override fun startMonitoring() = Unit
    override fun stopMonitoring() = Unit

    override fun setSimulatedTemperature(tempCelsius: Float?) {
        val temp = (tempCelsius ?: 34.0f).coerceIn(32.0f, 46.0f)
        val state = buildState(temp, isSimulated = tempCelsius != null)
        _thermalState.value = state
        _thermalTier.value = state.tier
        _currentPolicy.value = state.policy
    }

    private fun buildState(temp: Float, isSimulated: Boolean): ThermalState {
        val tier = ThermalPolicy.tierFromTemperature(temp)
        return ThermalState(
            tier = tier,
            temperatureCelsius = temp,
            policy = ThermalPolicy.forTier(tier),
            isSimulated = isSimulated,
        )
    }
}
