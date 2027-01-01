package com.smartheritage.feature.georag

import com.smartheritage.core.citypack.model.AppLanguage
import com.smartheritage.core.citypack.model.GeoVectorTable
import com.smartheritage.core.citypack.model.MerchantCategory
import com.smartheritage.core.citypack.model.VerifiedMerchant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineGeoRagEngineTest {

    @Test
    fun `offline CPU Geo-RAG filters by Haversine and opening hours under 15ms and under 500 tokens`() {
        val merchants = listOf(
            VerifiedMerchant(
                id = "m1",
                name = "Cà Phê Đinh",
                category = MerchantCategory.COFFEE,
                signatureDishVi = "Cà phê trứng đánh tay",
                signatureDishEn = "Hand-whipped egg coffee",
                priceRangeVnd = "30.000 - 45.000 VND",
                openMinute = 7 * 60,
                closeMinute = 22 * 60,
                openingHoursLabel = "07:00 - 22:00",
                offPeakVi = "07:30 - 09:00",
                offPeakEn = "07:30 - 09:00",
                antiSeedingScore = 0.98,
                helpfulWarningVi = "Cầu thang nhỏ gác 2",
                helpfulWarningEn = "Narrow stairs to 2nd floor",
                latitude = 21.0310,
                longitude = 105.8529,
                address = "13 Đinh Tiên Hoàng",
                tags = "coffee egg ca phe trung hoan kiem",
                nearMonumentId = "thap_rua",
            ),
            VerifiedMerchant(
                id = "m2",
                name = "Kem Tràng Tiền",
                category = MerchantCategory.EXPERIENCE,
                signatureDishVi = "Kem cốm sữa dừa",
                signatureDishEn = "Young rice ice cream",
                priceRangeVnd = "15.000 - 30.000 VND",
                openMinute = 8 * 60,
                closeMinute = 22 * 60,
                openingHoursLabel = "08:00 - 22:00",
                offPeakVi = "09:00 - 11:30",
                offPeakEn = "09:00 - 11:30",
                antiSeedingScore = 0.95,
                helpfulWarningVi = "Mua đúng quầy trong sân số 35",
                helpfulWarningEn = "Buy at official courtyard counter",
                latitude = 21.0249,
                longitude = 105.8551,
                address = "35 Tràng Tiền",
                tags = "dessert kem ice cream hoan kiem",
                nearMonumentId = "bo_dong_ho_guom",
            ),
            VerifiedMerchant(
                id = "m3",
                name = "Phố Sách Đinh Lễ",
                category = MerchantCategory.EXPERIENCE,
                signatureDishVi = "Sách lịch sử & trà hoa cúc",
                signatureDishEn = "History books & chrysanthemum tea",
                priceRangeVnd = "35.000 - 65.000 VND",
                openMinute = 8 * 60 + 30,
                closeMinute = 21 * 60 + 30,
                openingHoursLabel = "08:30 - 21:30",
                offPeakVi = "09:00 - 11:30",
                offPeakEn = "09:00 - 11:30",
                antiSeedingScore = 0.97,
                helpfulWarningVi = "Cách Tháp Hòa Phong 200m",
                helpfulWarningEn = "200m from Hoa Phong Stupa",
                latitude = 21.0265,
                longitude = 105.8548,
                address = "5 Đinh Lễ",
                tags = "book sach quiet coffee tea hoan kiem",
                nearMonumentId = "bo_dong_ho_guom",
            ),
            VerifiedMerchant(
                id = "m4_closed",
                name = "Bún Thang Tối",
                category = MerchantCategory.FOOD,
                signatureDishVi = "Bún thang",
                signatureDishEn = "Bun thang",
                priceRangeVnd = "50.000 VND",
                openMinute = 18 * 60,
                closeMinute = 22 * 60,
                openingHoursLabel = "18:00 - 22:00",
                offPeakVi = "18:00 - 19:00",
                offPeakEn = "18:00 - 19:00",
                antiSeedingScore = 0.94,
                helpfulWarningVi = "Chỉ mở tối",
                helpfulWarningEn = "Dinner only",
                latitude = 21.0290,
                longitude = 105.8530,
                address = "48 Cầu Gỗ",
                tags = "bun noodle dinner",
                nearMonumentId = "thap_rua",
            ),
        )

        val dim = OfflineGeoRagEngine.DEFAULT_VECTOR_DIM
        val flat = FloatArray(merchants.size * dim)
        merchants.forEachIndexed { idx, m ->
            val vec = OfflineGeoRagEngine.encodeSemanticVector("${m.name} ${m.signatureDishVi} ${m.tags}", dim)
            System.arraycopy(vec, 0, flat, idx * dim, dim)
        }
        val table = GeoVectorTable(dim = dim, merchantIds = merchants.map { it.id }, vectors = flat)

        repeat(2) { OfflineGeoRagEngine.executeQuery(
            request = GeoRagQuery(
                userLatitude = 21.0278,
                userLongitude = 105.8523,
                queryText = "cà phê trứng",
                maxRadiusMeters = 800.0,
                currentMinuteOfDay = 10 * 60, // 10:00 AM -> m4_closed excluded
                onlyOpenNow = true,
                topK = 5,
                language = AppLanguage.VI,
            ),
            merchants = merchants,
            vectorTable = table,
        ) }
        val result = OfflineGeoRagEngine.executeQuery(
            request = GeoRagQuery(
                userLatitude = 21.0278,
                userLongitude = 105.8523,
                queryText = "cà phê trứng",
                maxRadiusMeters = 800.0,
                currentMinuteOfDay = 10 * 60, // 10:00 AM -> m4_closed excluded
                onlyOpenNow = true,
                topK = 5,
                language = AppLanguage.VI,
            ),
            merchants = merchants,
            vectorTable = table,
        )

        assertEquals(3, result.places.size)
        assertEquals("m1", result.places.first().merchant.id)
        assertTrue("Expected < 15 ms, got ${result.queryLatencyMs}", result.queryLatencyMs < 15.0)
        assertTrue("Expected < 500 tokens, got ${result.estimatedTokens}", result.estimatedTokens < 500)
    }

    @Test
    fun `merchant provenance badges report real sources instead of fabricated percentages`() {
        val michelinSpot = VerifiedMerchant(
            id = "m_bun_cha_ta",
            name = "Bún Chả Ta – Nguyễn Hữu Huân",
            category = MerchantCategory.FOOD,
            signatureDishVi = "Bún chả nướng than hoa",
            signatureDishEn = "Charcoal grilled bun cha",
            priceRangeVnd = "65.000 – 110.000 VND",
            openMinute = 480,
            closeMinute = 1320,
            openingHoursLabel = "08:00 – 22:00",
            offPeakVi = "09:30 – 11:15",
            offPeakEn = "09:30 – 11:15",
            antiSeedingScore = 0.96,
            helpfulWarningVi = "Michelin Bib Gourmand",
            helpfulWarningEn = "Michelin Bib Gourmand",
            latitude = 21.0317,
            longitude = 105.8544,
            address = "21 Nguyễn Hữu Huân",
            tags = "bun cha michelin",
            nearMonumentId = "bo_dong_ho_guom",
            reviewSources = listOf("Michelin Bib Gourmand", "Hanoi Local Guides"),
        )
        val multiSourceSpot = michelinSpot.copy(
            id = "m_nom_long_vi_dung",
            name = "Nộm Long Vi Dung",
            reviewSources = listOf("Hanoi Local Guides", "Wanderlog", "Community Verified"),
        )

        assertEquals("Michelin Bib Gourmand", michelinSpot.provenanceBadge(AppLanguage.VI))
        assertEquals("Đa nguồn · 3 kênh", multiSourceSpot.provenanceBadge(AppLanguage.VI))
        assertEquals("Multi-source · 3", multiSourceSpot.provenanceBadge(AppLanguage.EN))
        assertTrue("Must not emit fabricated percentage badge", !michelinSpot.provenanceBadge(AppLanguage.VI).contains("%"))
    }
}
