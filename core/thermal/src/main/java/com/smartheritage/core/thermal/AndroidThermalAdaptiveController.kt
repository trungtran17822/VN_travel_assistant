package com.smartheritage.core.thermal

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Production thermal controller fusing:
 *  1) PowerManager.OnThermalStatusChangedListener (API 29+)
 *  2) BatteryManager.EXTRA_TEMPERATURE (tenths of °C)
 *
 * Tier mapping:
 *  - COOL (< 38°C)        : _high.glb, 60 fps, Depth 8 fps
 *  - WARM (38°C .. 42°C)  : _med.glb,  30 fps, Depth 3 fps
 *  - HOT  (> 42°C)        : SnapshotARMode (frozen frame + manual _low.glb orbit)
 */
@Singleton
class AndroidThermalAdaptiveController @Inject constructor(
    @ApplicationContext private val context: Context,
) : ThermalAdaptiveController {

    private val powerManager: PowerManager? =
        context.getSystemService(Context.POWER_SERVICE) as? PowerManager

    private val _thermalState = MutableStateFlow(ThermalState())
    override val thermalState: StateFlow<ThermalState> = _thermalState.asStateFlow()

    private val _thermalTier = MutableStateFlow(ThermalTier.COOL)
    override val thermalTier: StateFlow<ThermalTier> = _thermalTier.asStateFlow()

    private val _currentPolicy = MutableStateFlow(ThermalPolicy.forTier(ThermalTier.COOL))
    override val currentPolicy: StateFlow<ThermalPolicy> = _currentPolicy.asStateFlow()

    private val isMonitoring = AtomicBoolean(false)

    @Volatile
    private var lastRealBatteryTempC: Float = 34.5f

    @Volatile
    private var lastPowerThermalStatus: Int = PowerManager.THERMAL_STATUS_NONE

    @Volatile
    private var simulatedTempC: Float? = null

    private val thermalListener = PowerManager.OnThermalStatusChangedListener { status ->
        lastPowerThermalStatus = status
        recomputeState()
    }

    private val batteryTempReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != Intent.ACTION_BATTERY_CHANGED) return
            val rawTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            if (rawTenths != Int.MIN_VALUE) {
                lastRealBatteryTempC = rawTenths / 10.0f
                recomputeState()
            }
        }
    }

    override fun startMonitoring() {
        if (!isMonitoring.compareAndSet(false, true)) return
        try {
            powerManager?.let { pm ->
                lastPowerThermalStatus = pm.currentThermalStatus
                pm.addThermalStatusListener(thermalListener)
            }
            val stickyBattery = context.registerReceiver(
                batteryTempReceiver,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            )
            val initialTenths = stickyBattery?.getIntExtra(
                BatteryManager.EXTRA_TEMPERATURE,
                Int.MIN_VALUE,
            ) ?: Int.MIN_VALUE
            if (initialTenths != Int.MIN_VALUE) {
                lastRealBatteryTempC = initialTenths / 10.0f
            }
        } catch (_: SecurityException) {
            // Safe fallback on restricted test harnesses
        }
        recomputeState()
    }

    override fun stopMonitoring() {
        if (!isMonitoring.compareAndSet(true, false)) return
        try {
            powerManager?.removeThermalStatusListener(thermalListener)
            context.unregisterReceiver(batteryTempReceiver)
        } catch (_: IllegalArgumentException) {
            // Receiver was already unregistered
        }
    }

    override fun setSimulatedTemperature(tempCelsius: Float?) {
        simulatedTempC = tempCelsius?.coerceIn(32.0f, 46.0f)
        recomputeState()
    }

    private fun recomputeState() {
        val sim = simulatedTempC
        val effectiveTemp = sim ?: lastRealBatteryTempC
        val tempTier = ThermalPolicy.tierFromTemperature(effectiveTemp)

        val effectiveTier = if (sim != null) {
            // In demo simulation mode, slider deterministically drives the tier
            tempTier
        } else {
            val pmTier = mapPowerManagerStatus(lastPowerThermalStatus)
            if (pmTier.ordinal > tempTier.ordinal) pmTier else tempTier
        }

        val policy = ThermalPolicy.forTier(effectiveTier)
        _thermalTier.value = effectiveTier
        _currentPolicy.value = policy
        _thermalState.value = ThermalState(
            tier = effectiveTier,
            temperatureCelsius = effectiveTemp,
            policy = policy,
            isSimulated = sim != null,
            powerManagerStatus = lastPowerThermalStatus,
        )
    }

    private fun mapPowerManagerStatus(status: Int): ThermalTier = when {
        status >= PowerManager.THERMAL_STATUS_SEVERE -> ThermalTier.HOT
        status == PowerManager.THERMAL_STATUS_MODERATE -> ThermalTier.WARM
        else -> ThermalTier.COOL
    }
}
