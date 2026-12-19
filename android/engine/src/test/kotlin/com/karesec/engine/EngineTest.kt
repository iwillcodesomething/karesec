package com.karesec.engine

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AnalysisTest {
    @Test
    fun phashStableUnderNoiseAndDifferentAcrossScenes() {
        val a = Synthetic.scene(1, 1, 200, 150)
        val a2 = Synthetic.scene(1, 1, 200, 150).let { img ->
            Rgb(img.w, img.h, IntArray(img.px.size) { i -> Rgb.argb(img.r(i) + 3, img.g(i) + 3, img.b(i) + 3) })
        }
        val b = Synthetic.scene(7, 3, 200, 150)
        val ha = Analyzer.phash(a.gray(), a.w, a.h)
        assertTrue(Analyzer.hamming(ha, Analyzer.phash(a2.gray(), a2.w, a2.h)) <= 4)
        assertTrue(Analyzer.hamming(ha, Analyzer.phash(b.gray(), b.w, b.h)) > 12)
    }

    @Test
    fun screenshotHintAndTallPhotoIsNotFlagged() {
        val shot = Synthetic.screenshot(3, 118, 256)
        assertTrue(Analyzer.preview(shot, 1080, 2340).screenHint)
        val tall = Synthetic.scene(5, 2, 118, 256)
        assertTrue(!Analyzer.preview(tall, 1080, 2340).screenHint)
        assertTrue(Analyzer.preview(tall, 1080, 2340, screenFolder = true).screenHint)
    }

    @Test
    fun blurLowersSharpness() {
        val sharp = Analyzer.detail(Synthetic.scene(2, 1, 320, 240), emptyList())
        val blur = Analyzer.detail(Synthetic.scene(2, 1, 320, 240, blur = true), emptyList())
        assertTrue(sharp.sharpness > blur.sharpness * 3, "${sharp.sharpness} vs ${blur.sharpness}")
        assertEquals("geniş", sharp.scale)
    }

    @Test
    fun cropBoxKeepsRatioAndBounds() {
        val b = Analyzer.cropBox(4000, 3000, 0.8, 0.9, 0.5)
        assertEquals(2400, b[2]); assertEquals(3000, b[3])
        assertEquals(1600, b[0]) // sağa yaslandı, dışarı taşmadı
        val s = Analyzer.cropBox(3000, 4000, 1.0, 0.5, 0.0)
        assertEquals(listOf(0, 0, 3000, 3000), s.toList())
    }

    @Test
    fun facesDecideScaleAndFocus() {
        val img = Synthetic.scene(3, 3, 400, 300)
        val d = Analyzer.detail(img, listOf(Face(250f, 50f, 80f, 90f, 0.9f)))
        assertEquals(1, d.faces)
        assertEquals("yakın", d.scale)
        assertEquals("yüz", d.focusKind)
        assertTrue(d.crops.getValue("4:5").facesInside)
    }

    @Test
    fun labMatchesKnownValues() {
        val white = ImageOps.lab255(255f, 255f, 255f)
        assertTrue(approx(white[0].toDouble(), 1.0, 0.01) && approx(white[1].toDouble(), 128 / 255.0, 0.01))
    }
}

class SearchTest {
    private fun request(previews: Int = 200, details: Int = 30, style: Style = Style.AUTO, older: Boolean = false, start: String? = null, end: String? = null) =
        Request(style = style, previews = previews, details = details, older = older, start = start, end = end, seed = 1)

    @Test
    fun budgetsAreNeverExceeded() {
        val lib = FakeLibrary()
        val s = Search(lib, NoVision, MemoryCache()).run(request(previews = 120, details = 20))
        assertEquals("done", s.status)
        assertTrue(s.previews <= 120, "previews ${s.previews}")
        assertTrue(s.details <= 20)
        assertEquals(s.previews, lib.previewCalls)
        assertTrue(lib.detailCalls <= 20)
    }

    @Test
    fun samplingSpreadsAcrossTheTimelineNotOnlyRecent() {
        val lib = FakeLibrary(days = 60)
        Search(lib, NoVision, MemoryCache()).run(request(previews = 100, details = 5))
        val idx = lib.previewIds.map { lib.indexOf(it) }
        val n = lib.refs.count { !it.screenFolder }
        assertTrue(idx.min() < n * 0.1 && idx.max() > n * 0.8, "aralık ${idx.min()}..${idx.max()} / $n")
    }

    @Test
    fun olderSkipsTheNewestThird() {
        val lib = FakeLibrary(days = 60)
        Search(lib, NoVision, MemoryCache()).run(request(previews = 80, details = 5, older = true))
        val n = lib.refs.count { !it.screenFolder }
        // Albüm/favori kaynakları baştan alınabilir; zaman akışı dilimleri %35'ten sonra başlar.
        val timeline = lib.previewIds.map { lib.indexOf(it) }.filter { it >= 0 }
        assertTrue(timeline.count { it < n * 0.3 } <= timeline.size / 4, "en yeni bölgeden çok kare: $timeline")
    }

    @Test
    fun dateRangeExcludesUndatedAndOutside() {
        val lib = FakeLibrary(days = 40, undated = 15)
        val s = Search(lib, NoVision, MemoryCache()).run(request(start = "2024-02-01", end = "2024-04-30"))
        assertTrue(s.items.isNotEmpty())
        for (x in s.items.values) {
            val day = x.ref.day()
            assertNotNull(day)
            assertTrue(day >= "2024-02-01" && day <= "2024-04-30", day)
        }
    }

    @Test
    fun cloudPicksAreAlwaysSampled() {
        // Büyük yerel galeri + küçük bulut seçimi: bulut kareleri ayrı kaynak olarak incelenir.
        val lib = FakeLibrary(days = 60, perDay = 12, cloud = 48)
        val s = Search(lib, NoVision, MemoryCache()).run(request(previews = 200, details = 30))
        val cloudSeen = s.items.values.count { it.ref.cloud }
        assertTrue(cloudSeen >= 16, "bulut kareleri az incelendi: $cloudSeen")
        assertTrue(s.items.values.any { !it.ref.cloud })
        assertTrue(s.previews <= 200)
    }

    @Test
    fun cloudOnlyUsesOnlyCloudPicks() {
        val lib = FakeLibrary(days = 20, cloud = 36)
        val s = Search(lib, NoVision, MemoryCache()).run(request().copy(cloudOnly = true))
        assertTrue(s.items.isNotEmpty())
        assertTrue(s.items.values.all { it.ref.cloud })
        assertTrue(s.posts.isNotEmpty())
        assertTrue(s.posts.flatMap { it.ids }.all { it < 0 })
    }

    @Test
    fun cloudOnlyWithoutPicksSaysSo() {
        val s = Search(FakeLibrary(days = 5), NoVision, MemoryCache()).run(request().copy(cloudOnly = true))
        assertEquals("empty", s.status)
        assertTrue("Google Fotoğraflar" in s.phase)
    }

    @Test
    fun screenshotsAreSkippedByDefault() {
        val lib = FakeLibrary(screenshots = 40)
        val s = Search(lib, NoVision, MemoryCache()).run(request())
        assertTrue(s.items.values.none { it.ref.screenFolder })
    }

    @Test
    fun postsAreDisjointCarouselSizedAndWithoutDuplicates() {
        val lib = FakeLibrary()
        val s = Search(lib, NoVision, MemoryCache()).run(request(previews = 250, details = 40))
        assertTrue(s.posts.isNotEmpty(), s.phase)
        assertTrue(s.posts.size <= 3)
        assertTrue(Composer.postsDisjoint(s.posts))
        for (p in s.posts) {
            assertTrue(p.ids.size == 1 || p.ids.size in 4..8, "boyut ${p.ids.size}")
            val items = p.ids.map { s.items.getValue(it) }
            for (i in items.indices) for (j in 0 until i) assertTrue(!Grouping.isDuplicate(items[i], items[j]))
            assertTrue(p.reasons.isNotEmpty())
        }
        assertNotNull(s.firstResultMs)
    }

    @Test
    fun autoModeMakesCarouselsFromOneDay() {
        val lib = FakeLibrary(perDay = 16)
        val s = Search(lib, NoVision, MemoryCache()).run(request(previews = 300, details = 50))
        val carousels = s.posts.filter { it.kind == "carousel" }
        assertTrue(carousels.isNotEmpty(), "öneriler: ${s.posts.map { it.ids.size }}")
        for (p in carousels) assertEquals(1, p.ids.map { s.items.getValue(it).ref.day() }.toSet().size)
    }

    @Test
    fun singleStyleGivesSinglePhotos() {
        val s = Search(FakeLibrary(), NoVision, MemoryCache()).run(request(style = Style.SINGLE))
        assertTrue(s.posts.isNotEmpty())
        assertTrue(s.posts.all { it.ids.size == 1 })
    }

    @Test
    fun continuingReusesEarlierCandidates() {
        val lib = FakeLibrary(days = 40)
        val search = Search(lib, NoVision, MemoryCache())
        val first = search.run(request(previews = 80, details = 10))
        val firstIds = first.items.keys.toSet()
        val calls = lib.previewCalls
        val second = search.run(request(previews = 80, details = 10).copy(seed = 2), base = first)
        assertEquals(first.previews + 80, second.budgetPreviews)
        assertTrue(second.previews > first.previews)
        // Önceki adaylar yeniden okunmadı.
        assertTrue(lib.previewIds.drop(calls).none { it in firstIds })
        assertEquals(2, second.rounds)
    }

    @Test
    fun cacheAvoidsReanalysisInANewSearch() {
        val lib = FakeLibrary()
        val cache = MemoryCache()
        Search(lib, NoVision, cache).run(request(previews = 60, details = 10))
        val calls = lib.previewCalls
        val s = Search(lib, NoVision, cache).run(request(previews = 60, details = 10))
        assertTrue(s.reused > 0)
        assertTrue(lib.previewCalls - calls < 60)
    }

    @Test
    fun cancelStopsAndKeepsResults() {
        var n = 0
        val s = Search(FakeLibrary(), NoVision, MemoryCache()).run(request(), cancelled = { ++n > 40 })
        assertEquals("cancelled", s.status)
    }

    @Test
    fun emptyLibraryIsReportedHonestly() {
        val lib = FakeLibrary(days = 0, perDay = 0, screenshots = 0)
        val s = Search(lib, NoVision, MemoryCache()).run(request())
        assertEquals("empty", s.status)
    }

    @Test
    fun replacementComesFromSameEventAndIsNew() {
        val lib = FakeLibrary(perDay = 16)
        val s = Search(lib, NoVision, MemoryCache()).run(request(previews = 300, details = 50))
        val idx = s.posts.indexOfFirst { it.kind == "carousel" }
        if (idx < 0) return
        val post = s.posts[idx]
        val r = Editor.replace(s, idx, 1, Prefs(), false) ?: return
        val np = r.posts[idx]
        assertEquals(post.ids.size, np.ids.size)
        val added = (np.ids - post.ids.toSet()).single()
        assertEquals(s.items.getValue(post.ids[0]).ref.day(), s.items.getValue(added).ref.day())
        assertTrue(post.ids[1] in r.replaced)
    }

    @Test
    fun editorMovesAndPins() {
        val s = Search(FakeLibrary(perDay = 16), NoVision, MemoryCache()).run(request(previews = 300, details = 50))
        val idx = s.posts.indexOfFirst { it.ids.size > 1 }
        if (idx < 0) return
        val ids = s.posts[idx].ids
        val moved = Editor.move(s, idx, 0, 1)
        assertEquals(listOf(ids[1], ids[0]) + ids.drop(2), moved.posts[idx].ids)
        Editor.togglePin(moved, ids[2])
        assertTrue(moved.items.getValue(ids[2]).pinned)
    }

    @Test
    fun likedPostsSurviveRecompose() {
        val search = Search(FakeLibrary(perDay = 16), NoVision, MemoryCache())
        val s = search.run(request(previews = 200, details = 40))
        assertTrue(s.posts.isNotEmpty())
        val liked = Editor.like(s, 0)
        val again = search.compose(liked)
        assertEquals(liked.posts[0].ids, again.posts[0].ids)
        assertTrue(Composer.postsDisjoint(again.posts))
    }

    @Test
    fun meStyleWithoutReferenceSaysSoHonestly() {
        val s = Search(FakeLibrary(), NoVision, MemoryCache()).run(request(style = Style.ME))
        for (p in s.posts) assertTrue(p.reasons.any { "Bu benim" in it })
    }

    @Test
    fun sessionSurvivesJsonRoundTrip() {
        val s = Search(FakeLibrary(), NoVision, MemoryCache()).run(request(previews = 60, details = 10))
        val json = Json { allowSpecialFloatingPointValues = true }
        val back = json.decodeFromString(Session.serializer(), json.encodeToString(Session.serializer(), s))
        assertEquals(s.posts, back.posts)
        assertEquals(s.items.keys, back.items.keys)
    }

    @Test
    fun requestValidation() {
        assertFailsWith<IllegalArgumentException> { Request(previews = 0) }
        assertFailsWith<IllegalArgumentException> { Request(details = 51) }
        assertFailsWith<IllegalArgumentException> { Request(start = "2024-05-01", end = "2024-01-01") }
        assertTrue(!Request(start = "2024-01-01").allows(null))
    }

    @Test
    fun metricsSayPendingWithoutData() {
        val text = Metrics().summary()
        assertTrue("bekliyor" in text)
    }
}
