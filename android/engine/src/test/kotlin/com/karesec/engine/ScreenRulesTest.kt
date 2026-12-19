package com.karesec.engine

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScreenRulesTest {
    private val zone: ZoneId = ZoneOffset.ofHours(3)
    private val today = LocalDate.of(2026, 12, 14)
    private fun at(y: Int, m: Int, d: Int, h: Int = 12, min: Int = 0, s: Int = 0) =
        LocalDateTime.of(y, m, d, h, min, s).atZone(zone).toInstant().toEpochMilli()
    private fun p(s: String) = ScreenRules.parseDate(s, zone, today)

    @Test fun turkishDates() {
        assertEquals(at(2026, 12, 14, 10, 22, 31), p("Fotoğraf, 14 Ara 2026 10:22:31 tarihinde çekildi"))
        assertEquals(at(2024, 8, 3, 18, 5), p("Dikey fotoğraf - 3 Ağustos 2024 18:05"))
        assertEquals(at(2023, 5, 1), p("1 Mayıs 2023"))
        assertEquals(at(2022, 2, 9, 14, 0), p("9 ŞUBAT 2022 ÖS 2:00"))
    }

    @Test fun englishDates() {
        assertEquals(at(2026, 12, 14, 10, 22, 31), p("Photo taken on Dec 14, 2026 10:22:31 AM"))
        assertEquals(at(2021, 7, 4, 21, 15), p("Landscape photo, July 4, 2021, 9:15 PM"))
        assertEquals(at(2020, 9, 30, 0, 30), p("Photo - Sept 30, 2020 12:30 AM"))
    }

    @Test fun numericAndMissingYear() {
        assertEquals(at(2019, 3, 7), p("Fotoğraf 07.03.2019"))
        assertEquals(at(2018, 11, 2, 8, 1), p("2018-11-02 08:01"))
        assertEquals(at(2026, 12, 1), p("1 Ara"))
        assertEquals(at(2025, 12, 20), p("Dec 20")) // gelecekte olamaz: geçen yıl
    }

    @Test fun unreadableGivesNull() {
        assertNull(p("Fotoğraf"))
        assertNull(p(""))
        assertNull(p("Photo 31 Feb 2021"))
        assertNull(p("Albüm 2023"))
    }

    @Test fun denyList() {
        listOf("Sil", "Çöp kutusuna taşı", "Arşivle", "Düzenle", "Delete", "Move to trash", "Archive", "Edit",
            "Kilitli Klasöre taşı", "Favorilere ekle", "Paylaş", "Share", "Albüme ekle", "Cihazdan sil", "Yedekle")
            .forEach { assertTrue(ScreenRules.denied(it), it) }
        listOf("Fotoğraf, 14 Ara 2026", "Photo taken on Dec 14, 2026", "Geri", "Back", "Fotoğraflar", null)
            .forEach { assertFalse(ScreenRules.denied(it), it.toString()) }
    }

    @Test fun shareOnlyWhenExact() {
        assertTrue(ScreenRules.isShareButton("Paylaş"))
        assertTrue(ScreenRules.isShareButton("Share"))
        assertFalse(ScreenRules.isShareButton("Paylaşılan albüm"))
        assertTrue(ScreenRules.isKareSecTarget("KareSeç'e ekle"))
        assertFalse(ScreenRules.isKareSecTarget("Sil KareSeç"))
        assertTrue(ScreenRules.isPhotosTab("Fotoğraflar"))
        assertFalse(ScreenRules.isPhotosTab("Fotoğraflar'ı sil"))
    }

    @Test fun tiles() {
        val w = 1080
        assertTrue(ScreenRules.isTile(0, 300, 268, 568, w, "Fotoğraf, 14 Ara 2026"))
        assertFalse(ScreenRules.isTile(0, 300, 268, 568, w, "Video, 14 Ara 2026"))
        assertFalse(ScreenRules.isTile(0, 300, 268, 568, w, ""))
        assertFalse(ScreenRules.isTile(0, 300, 1080, 900, w, "Anı")) // geniş kart
        assertFalse(ScreenRules.isTile(0, 300, 100, 400, w, "Fotoğraf")) // çok küçük
    }

    @Test fun maskHidesNamesKeepsDates() {
        val m = ScreenRules.mask("Fotoğraf, 14 Ara 2026, İstanbul, Ayşe")
        assertTrue(m.contains("14 Ara 2026"))
        assertFalse(m.contains("İstanbul"))
        assertFalse(m.contains("Ayşe"))
    }

    @Test fun depthPlan() {
        val d = ScreenRules.depths(8, seed = 7)
        assertEquals(8, d.size)
        assertTrue(d.zipWithNext().all { (a, b) -> a < b })
        assertTrue(d.first() >= 0f && d.last() <= 0.97f)
        assertTrue(ScreenRules.depths(6, seed = 1, older = true).all { it >= 0.35f })
    }

    @Test fun screenshotDescriptions() {
        assertTrue(ScreenRules.looksLikeScreenshot("Ekran Görüntüsü, 14 Ara 2026 10:22"))
        assertTrue(ScreenRules.looksLikeScreenshot("Screenshot - Dec 14, 2026"))
        assertFalse(ScreenRules.looksLikeScreenshot("Fotoğraf, 14 Ara 2026 10:22"))
        assertFalse(ScreenRules.looksLikeScreenshot(null))
    }
}
