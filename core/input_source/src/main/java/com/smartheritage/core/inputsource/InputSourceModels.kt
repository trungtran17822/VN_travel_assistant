package com.smartheritage.core.inputsource

import android.graphics.Bitmap

data class InputFrame(
    val bitmap: Bitmap?,
    val width: Int,
    val height: Int,
    val timestampNs: Long,
    val luminanceHash: Int,
    val sourceTag: String,
    val feedName: String?,
)

/**
 * Fused 3-DoF / 6-DoF orientation pose from IMU Rotation Vector + Gyroscope
 * (or touch-orbit control on Qualcomm Device Cloud).
 */
data class SensorPose(
    val yawDeg: Float = 0f,
    val pitchDeg: Float = -6f,
    val rollDeg: Float = 0f,
    val qx: Float = 0f,
    val qy: Float = 0f,
    val qz: Float = 0f,
    val qw: Float = 1f,
    val gyroAngularVelocityRad: Float = 0f,
    val isTouchControlled: Boolean = false,
)

data class GpsFix(
    val latitude: Double = 21.0352,
    val longitude: Double = 105.8403,
    val accuracyMeters: Float = 5.0f,
    val locationLabel: String = "Hoàng Thành Thăng Long",
    val isSimulated: Boolean = false,
)

/**
 * Launch flags parsed from ADB Intent Extras in MainActivity:
 *   adb shell am start -n <package>/.MainActivity \
 *       --ez qdc_mode true --ez show_hud true --es feed_name "dien_kinh_thien"
 */
data class QdcLaunchConfig(
    val qdcMode: Boolean = false,
    val showHud: Boolean = false,
    val feedName: String = "dien_kinh_thien",
)
