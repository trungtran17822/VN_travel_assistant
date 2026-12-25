package com.smartheritage.core.thermal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalAdaptiveControllerTest {

    @Test
    fun `temperature thresholds map cleanly to COOL, WARM, HOT policies`() {
        val controller = FakeThermalAdaptiveController(initialTempCelsius = 35.0f)

        // COOL (< 38°C): _high.glb, 60 fps, Depth 8 fps
        assertEquals(ThermalTier.COOL, controller.thermalTier.value)
        assertEquals(ModelLod.HIGH, controller.currentPolicy.value.modelLod)
        assertEquals(60, controller.currentPolicy.value.targetArFps)
        assertEquals(8, controller.currentPolicy.value.depthFps)
        assertFalse(controller.currentPolicy.value.snapshotArMode)

        // WARM (38°C .. 42°C): _med.glb, 30 fps, Depth 3 fps
        controller.setSimulatedTemperature(39.5f)
        assertEquals(ThermalTier.WARM, controller.thermalTier.value)
        assertEquals(ModelLod.MEDIUM, controller.currentPolicy.value.modelLod)
        assertEquals(30, controller.currentPolicy.value.targetArFps)
        assertEquals(3, controller.currentPolicy.value.depthFps)
        assertFalse(controller.currentPolicy.value.snapshotArMode)

        // HOT (> 42°C): _low.glb, SnapshotARMode active, Depth paused (0 fps)
        controller.setSimulatedTemperature(43.2f)
        assertEquals(ThermalTier.HOT, controller.thermalTier.value)
        assertEquals(ModelLod.LOW, controller.currentPolicy.value.modelLod)
        assertEquals(0, controller.currentPolicy.value.depthFps)
        assertTrue(controller.currentPolicy.value.snapshotArMode)
    }
}
