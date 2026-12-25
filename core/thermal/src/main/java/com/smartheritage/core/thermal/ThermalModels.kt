package com.smartheritage.core.thermal

/**
 * 3-tier Snapdragon thermal budget governing 3D LOD, AR frame rate,
 * Depth occlusion cadence, and Snapshot AR fallback.
 */
enum class ThermalTier {
    /** Battery temp < 38.0°C & PowerManager NONE/LIGHT */
    COOL,
    /** Battery temp 38.0°C .. 42.0°C or PowerManager MODERATE */
    WARM,
    /** Battery temp > 42.0°C or PowerManager SEVERE+ */
    HOT,
}

enum class ModelLod(val suffix: String, val label: String) {
    HIGH("_high.glb", "HIGH"),
    MEDIUM("_med.glb", "MED"),
    LOW("_low.glb", "LOW"),
}

data class ThermalPolicy(
    val tier: ThermalTier,
    val modelLod: ModelLod,
    val targetArFps: Int,
    val depthFps: Int,
    val snapshotArMode: Boolean,
) {
    companion object {
        fun forTier(tier: ThermalTier): ThermalPolicy = when (tier) {
            ThermalTier.COOL -> ThermalPolicy(
                tier = ThermalTier.COOL,
                modelLod = ModelLod.HIGH,
                targetArFps = 60,
                depthFps = 8,
                snapshotArMode = false,
            )
            ThermalTier.WARM -> ThermalPolicy(
                tier = ThermalTier.WARM,
                modelLod = ModelLod.MEDIUM,
                targetArFps = 30,
                depthFps = 3,
                snapshotArMode = false,
            )
            ThermalTier.HOT -> ThermalPolicy(
                tier = ThermalTier.HOT,
                modelLod = ModelLod.LOW,
                targetArFps = 20,
                depthFps = 0,
                snapshotArMode = true,
            )
        }

        fun tierFromTemperature(tempCelsius: Float): ThermalTier = when {
            tempCelsius < 38.0f -> ThermalTier.COOL
            tempCelsius <= 42.0f -> ThermalTier.WARM
            else -> ThermalTier.HOT
        }
    }
}

data class ThermalState(
    val tier: ThermalTier = ThermalTier.COOL,
    val temperatureCelsius: Float = 34.5f,
    val policy: ThermalPolicy = ThermalPolicy.forTier(ThermalTier.COOL),
    val isSimulated: Boolean = false,
    val powerManagerStatus: Int = 0,
)
