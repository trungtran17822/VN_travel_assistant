package com.smartheritage.core.airuntime

import com.smartheritage.core.citypack.model.VisionIndexTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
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

        // Build synthetic 3-monument index where monument #2 matches projected64 identically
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
}
