package com.smartheritage.core.citypack

import com.smartheritage.core.citypack.model.AppLanguage
import com.smartheritage.core.citypack.model.EraDisplayMode
import com.smartheritage.core.citypack.model.EraVisualState
import com.smartheritage.core.citypack.model.HeritageViewMode
import com.smartheritage.core.citypack.model.HistoricalConfidenceLevel
import com.smartheritage.core.citypack.model.HistoricalEpoch
import com.smartheritage.core.citypack.model.HistoricalTimeline
import com.smartheritage.core.citypack.model.Monument
import com.smartheritage.core.citypack.model.PreservationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class HistoricalTimelineAndMonumentTest {

    @Test
    fun `BCE and CE year formatting works cleanly in VI and EN`() {
        assertEquals("258 TCN", HistoricalTimeline.formatYear(-258, AppLanguage.VI))
        assertEquals("258 BCE", HistoricalTimeline.formatYear(-258, AppLanguage.EN))
        assertEquals("1010", HistoricalTimeline.formatYear(1010, AppLanguage.VI))
        assertEquals("1880", HistoricalTimeline.formatYear(1880, AppLanguage.EN))
        assertEquals("Hiện tại", HistoricalTimeline.formatYear(HistoricalTimeline.CURRENT_YEAR, AppLanguage.VI))
        assertEquals("Present", HistoricalTimeline.formatYear(HistoricalTimeline.CURRENT_YEAR, AppLanguage.EN))
    }

    @Test
    fun `non-linear BCE to Present mapping is strictly monotonic and round-trips accurately`() {
        val sampleYears = listOf(-1000, -258, 938, 1010, 1428, 1842, 1880, 1925, 1975, 2026)
        var prevFraction = -1f
        for (yr in sampleYears) {
            val frac = HistoricalTimeline.yearToFraction(yr)
            assertTrue("Expected strictly monotonic fraction at $yr ($frac > $prevFraction)", frac > prevFraction)
            val roundTrip = HistoricalTimeline.fractionToYear(frac)
            assertTrue("Round-trip error too large for $yr -> $roundTrip", abs(roundTrip - yr) <= 2)
            prevFraction = frac
        }
        assertEquals(HistoricalEpoch.VAN_LANG_AU_LAC, HistoricalTimeline.epochForYear(-258))
        assertEquals(HistoricalEpoch.DAI_VIET_LY_TRAN_LE, HistoricalTimeline.epochForYear(1428))
        assertEquals(HistoricalEpoch.NGUYEN_DYNASTY, HistoricalTimeline.epochForYear(1880))
        assertEquals(HistoricalEpoch.CONTEMPORARY, HistoricalTimeline.epochForYear(2026))
    }

    @Test
    fun `Thap Hoa Phong and Thap Rua have distinct locations and preserve real photo mode by default`() {
        val thapHoaPhong = Monument(
            id = "bo_dong_ho_guom",
            code = "bo_dong_ho_guom",
            nameVi = "Tháp Hòa Phong – Bờ Đông Hồ Gươm",
            nameEn = "Hoa Phong Stupa – East Bank of Hoan Kiem Lake",
            shortNameVi = "Tháp Hòa Phong",
            shortNameEn = "Hoa Phong Stupa",
            isDemolished = false,
            latitude = 21.0289,
            longitude = 105.8541,
            modelPrefix = "bo_dong",
            defaultHeadingDeg = 270f,
            distanceHintMeters = 22f,
            summaryVi = "Tháp Hòa Phong",
            summaryEn = "Hoa Phong Stupa",
            timelines = emptyList(),
            preservationStatus = PreservationStatus.STILL_EXISTS,
            regionId = "hanoi_thang_long",
            foundingYear = 1842,
            demolishedYear = 1888,
            has3DReconstruction = true,
            reconstructionTargetNameVi = "Chùa Báo Ân (1842)",
            reconstructionTargetNameEn = "Bao An Pagoda Complex (1842)",
        )
        val thapRua = Monument(
            id = "thap_rua",
            code = "thap_rua",
            nameVi = "Tháp Rùa – Hồ Hoàn Kiếm",
            nameEn = "Turtle Tower – Hoan Kiem Lake",
            shortNameVi = "Tháp Rùa",
            shortNameEn = "Turtle Tower",
            isDemolished = false,
            latitude = 21.0278,
            longitude = 105.8523,
            modelPrefix = "thap_rua",
            defaultHeadingDeg = 90f,
            distanceHintMeters = 65f,
            summaryVi = "Tháp Rùa",
            summaryEn = "Turtle Tower",
            timelines = emptyList(),
            preservationStatus = PreservationStatus.STILL_EXISTS,
            regionId = "hanoi_thang_long",
            foundingYear = 1886,
            demolishedYear = null,
            has3DReconstruction = true,
        )

        assertEquals(HeritageViewMode.PHOTO_TIME_TRAVEL, thapHoaPhong.defaultViewMode())
        assertEquals(HeritageViewMode.PHOTO_TIME_TRAVEL, thapRua.defaultViewMode())
        assertNotEquals(thapHoaPhong.latitude, thapRua.latitude, 0.0005)
        assertNotEquals(thapHoaPhong.longitude, thapRua.longitude, 0.0005)
        assertFalse("Hoa Phong Stupa did not exist in 258 BCE", thapHoaPhong.existedByYear(-258))
        assertTrue("Hoa Phong Stupa existed in 1880", thapHoaPhong.existedByYear(1880))
        assertFalse("Turtle Tower did not exist in 1880", thapRua.existedByYear(1880))
        assertTrue("Turtle Tower existed in 1925", thapRua.existedByYear(1925))
    }

    @Test
    fun `Phuc dung 3D auto-resolves valid reconstruction year when triggered from 258 TCN`() {
        val baoAn = Monument(
            id = "bo_dong_ho_guom",
            code = "bo_dong_ho_guom",
            nameVi = "Tháp Hòa Phong – Bờ Đông Hồ Gươm",
            nameEn = "Hoa Phong Stupa",
            shortNameVi = "Tháp Hòa Phong",
            shortNameEn = "Hoa Phong Stupa",
            isDemolished = false,
            latitude = 21.0289,
            longitude = 105.8541,
            modelPrefix = "bo_dong",
            defaultHeadingDeg = 270f,
            distanceHintMeters = 22f,
            summaryVi = "",
            summaryEn = "",
            timelines = emptyList(),
            preservationStatus = PreservationStatus.STILL_EXISTS,
            foundingYear = 1842,
            demolishedYear = 1888,
            has3DReconstruction = true,
        )
        val kinhThien = baoAn.copy(
            id = "kinh_thien",
            code = "dien_kinh_thien",
            foundingYear = 1428,
            demolishedYear = 1886,
            preservationStatus = PreservationStatus.PARTIAL_RUINS,
        )
        val thapRua = baoAn.copy(
            id = "thap_rua",
            code = "thap_rua",
            foundingYear = 1886,
            demolishedYear = null,
            preservationStatus = PreservationStatus.STILL_EXISTS,
        )

        assertFalse("Bao An did not exist in 258 TCN", baoAn.existedByYear(-258))
        val baoAnTarget = baoAn.primaryReconstructionYear()
        assertEquals(1880, baoAnTarget)
        assertTrue("Resolved year $baoAnTarget must fall inside Bao An's lifespan", baoAn.existedByYear(baoAnTarget))

        val kinhThienTarget = kinhThien.primaryReconstructionYear()
        assertEquals(1880, kinhThienTarget)
        assertTrue(kinhThien.existedByYear(kinhThienTarget))

        val thapRuaTarget = thapRua.primaryReconstructionYear()
        assertEquals(1886, thapRuaTarget)
        assertTrue(thapRua.existedByYear(thapRuaTarget))
    }

    @Test
    fun `milestone pins align strictly with yearToFraction and snap accurately`() {
        val samplePins = HistoricalTimeline.milestonePinsFor(null)
        assertTrue("Expected 6 compact milestone pins", samplePins.size == 6)
        for (pin in samplePins) {
            val expectedFrac = HistoricalTimeline.yearToFraction(pin.year)
            assertEquals("Pin ${pin.year} fraction desync!", expectedFrac, pin.fraction, 0.001f)
            val snapped = HistoricalTimeline.snapYear(pin.fraction, null)
            assertEquals("Snap failed at pin ${pin.year}", pin.year, snapped)
        }
    }

    @Test
    fun `era visual states enforce strict provenance and never label sepia tint as ARCHIVAL_ORIGINAL`() {
        val realArchivalPhoto = EraVisualState(
            monumentId = "bo_dong_ho_guom",
            eraId = "1880",
            startYear = 1842,
            endYear = 1895,
            displayMode = EraDisplayMode.ARCHIVAL_PHOTO,
            assetPath = "archival/bo_dong_ho_guom/bao_an_pagoda_1880s.webp",
            structuralChangeNoteVi = "Chùa Báo Ân 180 gian trước khi bị phá bỏ 1888.",
            structuralChangeNoteEn = "180-bay Bao An Pagoda before 1888 demolition.",
            confidenceLevel = HistoricalConfidenceLevel.ARCHIVAL_ORIGINAL,
            sourceOrg = "Wikimedia Commons",
            sourceUrl = "https://commons.wikimedia.org/wiki/File:Tong-King_-_Ha-no%C3%AF_-_Pagode_des_supplices.jpg",
            license = "Public domain",
            captureYearLabel = "~1884–1888",
        )
        val efeoDrawing = realArchivalPhoto.copy(
            eraId = "1920_plan",
            startYear = 1896,
            endYear = 1965,
            displayMode = EraDisplayMode.HISTORICAL_DRAWING,
            confidenceLevel = HistoricalConfidenceLevel.DOCUMENTED_DRAWING,
        )
        val sepiaFallback = EraVisualState(
            monumentId = "bo_dong_ho_guom",
            eraId = "pre_founding",
            startYear = -1000,
            endYear = 1841,
            displayMode = EraDisplayMode.CONTEXTUAL_TERRAIN,
            assetPath = null,
            structuralChangeNoteVi = "Minh họa địa hình cổ đại",
            structuralChangeNoteEn = "Ancient terrain illustration",
            confidenceLevel = HistoricalConfidenceLevel.CONTEXTUAL_ILLUSTRATION,
            sourceOrg = "SmartHeritageKit",
            sourceUrl = "",
            license = "Informational",
            captureYearLabel = "Trước 1842",
        )
        val missingAssetFakeArchival = realArchivalPhoto.copy(assetPath = "")

        assertTrue(realArchivalPhoto.isAuthenticArchivalPlate)
        assertTrue(efeoDrawing.isAuthenticArchivalPlate)
        assertFalse("Contextual terrain must NEVER claim authentic archival plate", sepiaFallback.isAuthenticArchivalPlate)
        assertFalse("Empty assetPath must NEVER pass as authentic archival plate", missingAssetFakeArchival.isAuthenticArchivalPlate)

        val monument = Monument(
            id = "bo_dong_ho_guom",
            code = "bo_dong_ho_guom",
            nameVi = "Tháp Hòa Phong",
            nameEn = "Hoa Phong Stupa",
            shortNameVi = "Tháp Hòa Phong",
            shortNameEn = "Hoa Phong Stupa",
            isDemolished = false,
            latitude = 21.0289,
            longitude = 105.8541,
            modelPrefix = "bo_dong",
            defaultHeadingDeg = 270f,
            distanceHintMeters = 22f,
            summaryVi = "",
            summaryEn = "",
            timelines = emptyList(),
            eraVisualStates = listOf(sepiaFallback, realArchivalPhoto, efeoDrawing),
        )

        val state1880 = monument.visualStateForYear(1880)
        assertNotNull(state1880)
        assertTrue(state1880!!.isAuthenticArchivalPlate)
        assertEquals("1880", state1880.eraId)

        val state258Bce = monument.visualStateForYear(-258)
        assertNotNull(state258Bce)
        assertFalse(state258Bce!!.isAuthenticArchivalPlate)
    }
}
