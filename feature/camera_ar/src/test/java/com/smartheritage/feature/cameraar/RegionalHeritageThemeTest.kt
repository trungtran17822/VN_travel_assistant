package com.smartheritage.feature.cameraar

import com.smartheritage.feature.cameraar.ui.RegionalHeritageThemes
import com.smartheritage.feature.cameraar.ui.RegionalMotifStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RegionalHeritageThemeTest {

    @Test
    fun `resolves explicit regionId to distinct cultural palettes and motifs`() {
        val hanoi = RegionalHeritageThemes.resolve("hanoi_thang_long")
        val hue = RegionalHeritageThemes.resolve("hue_imperial")
        val hoiAn = RegionalHeritageThemes.resolve("hoi_an_quang_nam")
        val saigon = RegionalHeritageThemes.resolve("saigon_southern")
        val northwest = RegionalHeritageThemes.resolve("northwest_highlands")

        assertEquals(RegionalMotifStyle.HANOI_HOI_VAN, hanoi.motifStyle)
        assertEquals(RegionalMotifStyle.HUE_KY_HA, hue.motifStyle)
        assertEquals(RegionalMotifStyle.HOI_AN_LANTERN, hoiAn.motifStyle)
        assertEquals(RegionalMotifStyle.SAIGON_BONG_GIO, saigon.motifStyle)
        assertEquals(RegionalMotifStyle.NORTHWEST_BROCADE, northwest.motifStyle)
    }

    @Test
    fun `resolves region accurately from real-world Vietnam GPS coordinates`() {
        assertEquals(RegionalHeritageThemes.HUE, RegionalHeritageThemes.resolve(null, 16.4674, 107.5779).regionId)
        assertEquals(RegionalHeritageThemes.HOI_AN, RegionalHeritageThemes.resolve(null, 15.8771, 108.3261).regionId)
        assertEquals(RegionalHeritageThemes.SAIGON, RegionalHeritageThemes.resolve(null, 10.7798, 106.7000).regionId)
        assertEquals(RegionalHeritageThemes.HANOI, RegionalHeritageThemes.resolve(null, 21.0289, 105.8541).regionId)
    }

    @Test
    fun `Hue preview samples exist and clearly disclose preview status`() {
        val hueSamples = RegionalHeritageThemes.previewSamplesForRegion(RegionalHeritageThemes.HUE)
        assertTrue(hueSamples.size >= 3)
        assertTrue(hueSamples.all { it.merchant.helpfulWarningVi.contains("xem trước", ignoreCase = true) })
    }
}
