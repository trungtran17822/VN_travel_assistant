package com.smartheritage.core.inputsource

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Live hardware sensor & camera ingestion for on-site heritage exploration:
 *  - Camera2/CameraX frames pushed via [submitLiveCameraFrame]
 *  - Offline GNSS via [LocationManager.GPS_PROVIDER] (zero network dependency)
 *  - Complementary IMU fusion combining [Sensor.TYPE_ROTATION_VECTOR] + [Sensor.TYPE_GYROSCOPE]
 */
@Singleton
class LiveHardwareSource @Inject constructor(
    @ApplicationContext private val context: Context,
) : FrameAndSensorSource, SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    private val _frames = MutableSharedFlow<InputFrame>(
        replay = 1,
        extraBufferCapacity = 2,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val frames: SharedFlow<InputFrame> = _frames.asSharedFlow()

    private val _latestFrame = MutableStateFlow<InputFrame?>(null)
    override val latestFrame: StateFlow<InputFrame?> = _latestFrame.asStateFlow()

    private val _sensorPose = MutableStateFlow(SensorPose())
    override val sensorPose: StateFlow<SensorPose> = _sensorPose.asStateFlow()

    private val _gpsFix = MutableStateFlow(GpsFix())
    override val gpsFix: StateFlow<GpsFix> = _gpsFix.asStateFlow()

    override val isReplayMode: Boolean = false
    override var activeFeedName: String = "live_camera"
        private set

    private val running = AtomicBoolean(false)
    private val rotationMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)
    private var touchYawOffsetDeg = 0f
    private var touchPitchOffsetDeg = 0f
    private var lastGyroSpeedRad = 0f

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            _gpsFix.value = GpsFix(
                latitude = location.latitude,
                longitude = location.longitude,
                accuracyMeters = location.accuracy,
                locationLabel = "Live GNSS",
                isSimulated = false,
            )
        }

        @Deprecated("Deprecated in API 29")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    @SuppressLint("MissingPermission")
    override fun start(feedName: String) {
        if (!running.compareAndSet(false, true)) return
        activeFeedName = "live_camera"

        sensorManager?.let { sm ->
            sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let { rv ->
                sm.registerListener(this, rv, SensorManager.SENSOR_DELAY_GAME)
            }
            sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let { gyro ->
                sm.registerListener(this, gyro, SensorManager.SENSOR_DELAY_GAME)
            }
        }

        try {
            locationManager?.let { lm ->
                if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                    lm.requestLocationUpdates(
                        LocationManager.GPS_PROVIDER,
                        2_000L,
                        2.0f,
                        locationListener,
                    )
                    lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { loc ->
                        locationListener.onLocationChanged(loc)
                    }
                }
            }
        } catch (_: SecurityException) {
            // Permission not granted yet; keeps Hanoi pilot default GNSS coordinates
        }
    }

    override fun stop() {
        if (!running.compareAndSet(true, false)) return
        sensorManager?.unregisterListener(this)
        try {
            locationManager?.removeUpdates(locationListener)
        } catch (_: SecurityException) {
            // Safe ignore
        }
    }

    /**
     * Called by CameraX/Camera2 analyzer on every live frame so it enters the unified AI pipeline.
     */
    fun submitLiveCameraFrame(bitmap: Bitmap?, width: Int, height: Int, luminanceHash: Int) {
        val frame = InputFrame(
            bitmap = bitmap,
            width = width,
            height = height,
            timestampNs = System.nanoTime(),
            luminanceHash = luminanceHash,
            sourceTag = "LIVE_CAMERA2",
            feedName = null,
        )
        _latestFrame.value = frame
        _frames.tryEmit(frame)
    }

    override fun applyTouchOrbitDelta(deltaYawDeg: Float, deltaPitchDeg: Float) {
        touchYawOffsetDeg = (touchYawOffsetDeg + deltaYawDeg) % 360f
        touchPitchOffsetDeg = (touchPitchOffsetDeg + deltaPitchDeg).coerceIn(-45f, 45f)
        val cur = _sensorPose.value
        val yaw = (cur.yawDeg + deltaYawDeg) % 360f
        val pitch = (cur.pitchDeg + deltaPitchDeg).coerceIn(-60f, 60f)
        _sensorPose.value = cur.copy(
            yawDeg = yaw,
            pitchDeg = pitch,
            isTouchControlled = true,
        )
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_GYROSCOPE -> {
                val gx = event.values[0]
                val gy = event.values[1]
                val gz = event.values[2]
                lastGyroSpeedRad = sqrt(gx * gx + gy * gy + gz * gz)
            }

            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                SensorManager.getOrientation(rotationMatrix, orientationAngles)
                val rawYaw = Math.toDegrees(orientationAngles[0].toDouble()).toFloat() + touchYawOffsetDeg
                val rawPitch = Math.toDegrees(orientationAngles[1].toDouble()).toFloat() + touchPitchOffsetDeg
                val rawRoll = Math.toDegrees(orientationAngles[2].toDouble()).toFloat()

                // Complementary low-pass smoothing (tighter alpha when gyroscope is steady)
                val alpha = if (lastGyroSpeedRad > 0.35f) 0.45f else 0.18f
                val prev = _sensorPose.value
                val smoothYaw = prev.yawDeg + alpha * normalizeAngleDelta(rawYaw - prev.yawDeg)
                val smoothPitch = (prev.pitchDeg + alpha * (rawPitch - prev.pitchDeg)).coerceIn(-75f, 75f)
                val smoothRoll = prev.rollDeg + alpha * (rawRoll - prev.rollDeg)

                val quat = eulerToQuaternion(smoothYaw, smoothPitch, smoothRoll)
                _sensorPose.value = SensorPose(
                    yawDeg = smoothYaw,
                    pitchDeg = smoothPitch,
                    rollDeg = smoothRoll,
                    qx = quat[0],
                    qy = quat[1],
                    qz = quat[2],
                    qw = quat[3],
                    gyroAngularVelocityRad = lastGyroSpeedRad,
                    isTouchControlled = false,
                )
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun normalizeAngleDelta(delta: Float): Float {
        var d = delta % 360f
        if (d > 180f) d -= 360f
        if (d < -180f) d += 360f
        return d
    }

    companion object {
        fun eulerToQuaternion(yawDeg: Float, pitchDeg: Float, rollDeg: Float): FloatArray {
            val yaw = Math.toRadians(yawDeg.toDouble()) * 0.5
            val pitch = Math.toRadians(pitchDeg.toDouble()) * 0.5
            val roll = Math.toRadians(rollDeg.toDouble()) * 0.5

            val cy = cos(yaw); val sy = sin(yaw)
            val cp = cos(pitch); val sp = sin(pitch)
            val cr = cos(roll); val sr = sin(roll)

            val qw = (cr * cp * cy + sr * sp * sy).toFloat()
            val qx = (sr * cp * cy - cr * sp * sy).toFloat()
            val qy = (cr * sp * cy + sr * cp * sy).toFloat()
            val qz = (cr * cp * sy - sr * sp * cy).toFloat()
            return floatArrayOf(qx, qy, qz, qw)
        }
    }
}
