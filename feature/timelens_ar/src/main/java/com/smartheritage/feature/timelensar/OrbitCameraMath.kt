package com.smartheritage.feature.timelensar

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Axis-aligned bounding box of a loaded 3D architectural model.
 */
data class AabbBounds(
    val minX: Float,
    val maxX: Float,
    val minY: Float,
    val maxY: Float,
    val minZ: Float,
    val maxZ: Float,
) {
    val centerX: Float get() = (minX + maxX) * 0.5f
    val centerY: Float get() = (minY + maxY) * 0.5f
    val centerZ: Float get() = (minZ + maxZ) * 0.5f
    val sizeX: Float get() = (maxX - minX).coerceAtLeast(0.01f)
    val sizeY: Float get() = (maxY - minY).coerceAtLeast(0.01f)
    val sizeZ: Float get() = (maxZ - minZ).coerceAtLeast(0.01f)
    val maxHorizontalSpan: Float get() = max(sizeX, sizeZ)
    val maxExtent: Float get() = max(maxHorizontalSpan, sizeY)
}

/**
 * Normalized root transform centering the model's horizontal footprint at `(0, *, 0)`
 * and planting its base flush on the ground plane (`y = 0`).
 */
data class GroundedPivotTransform(
    val offsetX: Float,
    val offsetY: Float,
    val offsetZ: Float,
    val uniformScale: Float,
    val normalizedHeight: Float,
    val focusTargetY: Float,
)

/**
 * True fixed-pivot Orbit Camera state orbiting strictly around (0, focusTargetY, 0).
 * Pitch is clamped between MIN_PITCH_DEG and MAX_PITCH_DEG (12..68 deg) so the camera
 * never flips upside-down or peers underneath the ground plane.
 */
data class OrbitCameraState(
    val yawDeg: Float = DEFAULT_YAW_DEG,
    val pitchDeg: Float = DEFAULT_PITCH_DEG,
    val distance: Float = DEFAULT_DISTANCE,
) {
    fun withOrbitDelta(deltaYawDeg: Float, deltaPitchDeg: Float): OrbitCameraState = copy(
        yawDeg = normalizeYaw(yawDeg + deltaYawDeg),
        pitchDeg = (pitchDeg + deltaPitchDeg).coerceIn(MIN_PITCH_DEG, MAX_PITCH_DEG),
    )

    fun withZoomFactor(zoomScale: Float): OrbitCameraState {
        val next = (distance / zoomScale.coerceIn(0.6f, 1.6f)).coerceIn(MIN_DISTANCE, MAX_DISTANCE)
        return copy(distance = next)
    }

    companion object {
        const val DEFAULT_YAW_DEG = 24f
        const val DEFAULT_PITCH_DEG = 24f
        const val DEFAULT_DISTANCE = 17.5f
        const val MIN_PITCH_DEG = 12f
        const val MAX_PITCH_DEG = 68f
        const val MIN_DISTANCE = 11.5f
        const val MAX_DISTANCE = 28.0f

        fun normalizeYaw(deg: Float): Float {
            var y = deg % 360f
            if (y > 180f) y -= 360f
            if (y < -180f) y += 360f
            return y
        }
    }
}

data class Vec3(val x: Double, val y: Double, val z: Double)

object OrbitCameraMath {

    /**
     * Computes exact centering shift `(-centerX, -minY, -centerZ)` and uniform scale
     * so the loaded monument rests flush on `y = 0` at world origin `(0, 0, 0)` and
     * spans a consistent comfortable size (~55% of viewport width/height).
     */
    fun computeGroundedPivotTransform(
        aabb: AabbBounds,
        targetMaxSpan: Float = 10.6f,
    ): GroundedPivotTransform {
        val scale = (targetMaxSpan / aabb.maxExtent).coerceIn(0.15f, 4.0f)
        val normalizedH = aabb.sizeY * scale
        return GroundedPivotTransform(
            offsetX = -aabb.centerX,
            offsetY = -aabb.minY,
            offsetZ = -aabb.centerZ,
            uniformScale = scale,
            normalizedHeight = normalizedH,
            focusTargetY = normalizedH * 0.42f,
        )
    }

    /**
     * Computes true spherical orbit eye coordinates around fixed target `(0, focusTargetY, 0)`.
     * Rotating `yawDeg` changes only the camera azimuth at constant radius `distance`,
     * guaranteeing ZERO off-center drift during rotation.
     */
    fun computeOrbitEyePosition(
        focusTargetY: Float,
        yawDeg: Float,
        pitchDeg: Float,
        distance: Float,
    ): Vec3 {
        val clampedPitch = pitchDeg.coerceIn(OrbitCameraState.MIN_PITCH_DEG, OrbitCameraState.MAX_PITCH_DEG)
        val clampedDist = distance.coerceIn(OrbitCameraState.MIN_DISTANCE, OrbitCameraState.MAX_DISTANCE)
        val yawRad = yawDeg.toDouble() * PI / 180.0
        val pitchRad = clampedPitch.toDouble() * PI / 180.0

        val horizRadius = clampedDist.toDouble() * cos(pitchRad)
        val eyeX = horizRadius * sin(yawRad)
        val eyeY = focusTargetY.toDouble() + clampedDist.toDouble() * sin(pitchRad)
        val eyeZ = horizRadius * cos(yawRad)
        return Vec3(eyeX, eyeY, eyeZ)
    }
}
