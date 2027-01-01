package com.smartheritage.core.airuntime

import com.smartheritage.core.citypack.model.VisionIndexTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.sqrt

class VisionProjectionTest {

    @Test
    fun `1000-dim MobileNetV3 embedding projects cleanly to 64-dim L2 unit vector and matches vision index`() {
        val raw1000 = FloatArray(1000) { i -> ((i % 17) - 8) * 0.25f }
        val normalized = VisionLandmarkRecognizer.l2Normalize(raw1000)
        val projected64 = VisionLandmarkRecognizer.projectToTargetDimension(normalized, 64)

        assertEquals(64, projected64.size)
        val norm = sqrt(projected64.sumOf { (it * it).toDouble() })
        assertTrue("Expected unit L2 norm, got $norm", abs(norm - 1.0) < 1e-4)

        val tableVectors = FloatArray(3 * 64)
        for (c in 0 until 64) {
            tableVectors[c] = -projected64[c]
            tableVectors[64 + c] = projected64[c]
            tableVectors[128 + c] = projected64[(c + 7) % 64] * 0.5f
        }
        val table = VisionIndexTable(
            dim = 64,
            monumentIds = listOf("kinh_thien", "thap_rua", "bo_dong_ho_guom"),
            descriptors = tableVectors,
        )

        val (matchedId, confidence) = VisionLandmarkRecognizer.matchAgainstVisionIndex(
            l2Embedding = normalized,
            indexTable = table,
            feedHint = null,
        )
        assertEquals("thap_rua", matchedId)
        assertTrue("Expected high confidence, got $confidence", confidence > 0.90f)
    }

    @Test
    fun `UINT8 NCHW vision preprocessing and UINT8 output extraction handle AI Hub quantize_io contract`() {
        val pixels = IntArray(VisionLandmarkRecognizer.INPUT_WIDTH * VisionLandmarkRecognizer.INPUT_HEIGHT) {
            // ARGB: R=200, G=120, B=40
            (0xFF shl 24) or (200 shl 16) or (120 shl 8) or 40
        }
        val dst = ByteBuffer.allocateDirect(VisionLandmarkRecognizer.INPUT_ELEMENT_COUNT)
        VisionLandmarkRecognizer.fillUint8NchwBuffer(
            pixels = pixels,
            hasRealPixels = true,
            fallbackHash = 0,
            dst = dst,
        )
        val planeSize = VisionLandmarkRecognizer.INPUT_WIDTH * VisionLandmarkRecognizer.INPUT_HEIGHT
        assertEquals(0, dst.position())
        assertEquals(VisionLandmarkRecognizer.INPUT_ELEMENT_COUNT, dst.limit())
        assertEquals(200, dst.get(0).toInt() and 0xFF)
        assertEquals(120, dst.get(planeSize).toInt() and 0xFF)
        assertEquals(40, dst.get(2 * planeSize).toInt() and 0xFF)

        // Verify UINT8 [1, 1000] output extraction produces finite normalized vector
        val rawUint8Batch = arrayOf(ByteArray(1000) { i -> ((i * 7) and 0xFF).toByte() })
        val extracted = VisionLandmarkRecognizer.extractOutputVector(rawUint8Batch)
        assertEquals(1000, extracted.size)
        assertTrue(extracted.all { it.isFinite() })
    }

    @Test
    fun `UINT8 depth output tensor normalizes cleanly to metric meters without NaN or Inf`() {
        val srcH = 16
        val srcW = 16
        val gridBytes = Array(srcH) { y ->
            ByteArray(srcW) { x -> ((y * 15 + x) and 0xFF).toByte() }
        }
        val batch4d = arrayOf(arrayOf(gridBytes))

        val metric = DepthEstimator.downsampleAndNormalizeOutput(
            outputValue = batch4d,
            targetW = 8,
            targetH = 8,
        )
        assertEquals(64, metric.size)
        assertTrue(metric.all { it.isFinite() && it in 1.0f..36.0f })
        // Higher relative inverse depth (larger byte values at bottom rows) maps to closer metric distance
        assertTrue("Expected closer foreground at bottom than sky at top", metric.last() < metric.first())
    }
}
