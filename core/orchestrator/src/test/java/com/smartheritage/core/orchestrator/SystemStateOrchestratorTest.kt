package com.smartheritage.core.orchestrator

import com.smartheritage.core.orchestrator.pipeline.FakeHardwarePipeline
import com.smartheritage.core.thermal.FakeThermalAdaptiveController
import com.smartheritage.core.thermal.ModelLod
import com.smartheritage.core.thermal.ThermalTier
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemStateOrchestratorTest {

    @Test
    fun `transition SCAN to EXPLORE immediately calls releaseVisionBuffer and drops RAM`() = runTest {
        val pipeline = FakeHardwarePipeline()
        val thermal = FakeThermalAdaptiveController(initialTempCelsius = 35.0f)
        val orchestrator = SystemStateOrchestrator(pipeline, thermal)

        orchestrator.transitionTo(SystemState.SCAN)
        assertTrue(pipeline.metrics.value.visionBufferAllocated)
        val ramInScan = pipeline.metrics.value.ramMb

        orchestrator.transitionTo(SystemState.EXPLORE, monumentId = "kinh_thien")

        assertEquals(SystemState.EXPLORE, orchestrator.currentState.value)
        assertFalse(pipeline.metrics.value.visionBufferAllocated)
        assertEquals(1, pipeline.metrics.value.visionBufferReleaseCount)
        assertTrue(pipeline.metrics.value.ramMb < ramInScan)
        assertTrue(
            "releaseVisionBuffer must occur BEFORE activating ADRENO_VULKAN_GPU",
            pipeline.eventTrace.indexOf("releaseVisionBuffer") <
                pipeline.eventTrace.indexOf("setActiveBackend:ADRENO_VULKAN_GPU"),
        )
    }

    @Test
    fun `transition to INTERACT strictly clamps AR target FPS to 15__20 across all thermal tiers`() = runTest {
        val pipeline = FakeHardwarePipeline()
        val thermal = FakeThermalAdaptiveController(initialTempCelsius = 34.0f)
        val orchestrator = SystemStateOrchestrator(pipeline, thermal)

        // COOL (< 38°C): EXPLORE runs at 60 fps, INTERACT must drop to 15..20 fps
        orchestrator.transitionTo(SystemState.EXPLORE, monumentId = "kinh_thien")
        assertEquals(60, pipeline.metrics.value.targetArFps)

        orchestrator.transitionTo(SystemState.INTERACT)
        assertEquals(SystemState.INTERACT, orchestrator.currentState.value)
        assertTrue(
            "Expected INTERACT FPS in 15..20, got ${pipeline.metrics.value.targetArFps}",
            pipeline.metrics.value.targetArFps in 15..20,
        )

        // WARM (40°C) & HOT (44°C) must also remain in 15..20 fps
        thermal.setSimulatedTemperature(40.0f)
        assertEquals(ThermalTier.WARM, thermal.thermalTier.value)
        assertTrue(thermal.computeEffectiveArFps(isInteractMode = true) in 15..20)

        thermal.setSimulatedTemperature(44.5f)
        assertEquals(ThermalTier.HOT, thermal.thermalTier.value)
        assertEquals(ModelLod.LOW, thermal.currentPolicy.value.modelLod)
        assertTrue(thermal.currentPolicy.value.snapshotArMode)
        assertTrue(thermal.computeEffectiveArFps(isInteractMode = true) in 15..20)
    }

    @Test
    fun `switching monument or returning to IDLE releases GPU VRAM`() = runTest {
        val pipeline = FakeHardwarePipeline()
        val thermal = FakeThermalAdaptiveController(initialTempCelsius = 35.0f)
        val orchestrator = SystemStateOrchestrator(pipeline, thermal)

        orchestrator.transitionTo(SystemState.EXPLORE, monumentId = "kinh_thien")
        assertTrue(pipeline.metrics.value.vramMb > 0)

        orchestrator.transitionTo(SystemState.EXPLORE, monumentId = "bo_dong_ho_guom")
        assertEquals(1, pipeline.metrics.value.gpuVramReleaseCount)

        orchestrator.transitionTo(SystemState.IDLE)
        assertEquals(0, pipeline.metrics.value.vramMb)
        assertEquals(2, pipeline.metrics.value.gpuVramReleaseCount)
    }
}
