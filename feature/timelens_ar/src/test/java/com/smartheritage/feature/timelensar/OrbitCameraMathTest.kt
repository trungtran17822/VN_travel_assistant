package com.smartheritage.feature.timelensar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class OrbitCameraMathTest {

    @Test
    fun `computeGroundedPivotTransform centers horizontal footprint at origin and plants base flush on y=0`() {
        val offCenterAabb = AabbBounds(
            minX = 2.0f,
            maxX = 14.0f,
            minY = -1.5f,
            maxY = 6.5f,
            minZ = -8.0f,
            maxZ = 0.0f,
        )
        val t = OrbitCameraMath.computeGroundedPivotTransform(offCenterAabb, targetMaxSpan = 10.0f)

        // Applying offset puts centerX == 0, centerZ == 0, minY == 0
        assertEquals(0f, offCenterAabb.centerX + t.offsetX, 1e-4f)
        assertEquals(0f, offCenterAabb.minY + t.offsetY, 1e-4f)
        assertEquals(0f, offCenterAabb.centerZ + t.offsetZ, 1e-4f)
        assertTrue(t.uniformScale > 0f)
        assertTrue(t.focusTargetY > 0f)
    }

    @Test
    fun `orbit camera maintains exact constant radius around center pivot across all yaw angles`() {
        val focusY = 2.2f
        val dist = 17.5f
        val pitch = 24f

        for (yaw in listOf(-180f, -90f, 0f, 37f, 125f, 270f)) {
            val eye = OrbitCameraMath.computeOrbitEyePosition(focusY, yaw, pitch, dist)
            val dx = eye.x
            val dy = eye.y - focusY
            val dz = eye.z
            val actualRadius = sqrt(dx * dx + dy * dy + dz * dz)
            assertEquals("Orbit radius must stay constant at yaw=$yaw", dist.toDouble(), actualRadius, 1e-3)
            assertTrue("Camera eye must stay strictly above ground plane", eye.y > focusY)
        }
    }

    @Test
    fun `orbit pitch and zoom distance strictly clamp within safe bounds`() {
        val clampedLow = OrbitCameraState().withOrbitDelta(0f, -200f)
        val clampedHigh = OrbitCameraState().withOrbitDelta(0f, 200f)
        assertEquals(OrbitCameraState.MIN_PITCH_DEG, clampedLow.pitchDeg, 1e-3f)
        assertEquals(OrbitCameraState.MAX_PITCH_DEG, clampedHigh.pitchDeg, 1e-3f)

        val zoomedIn = OrbitCameraState(distance = 12f).withZoomFactor(1.5f)
        val zoomedOut = OrbitCameraState(distance = 27f).withZoomFactor(0.6f)
        assertTrue(zoomedIn.distance >= OrbitCameraState.MIN_DISTANCE)
        assertTrue(zoomedOut.distance <= OrbitCameraState.MAX_DISTANCE)
    }
}
