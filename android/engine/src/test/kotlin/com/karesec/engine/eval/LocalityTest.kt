package com.karesec.engine.eval

import com.karesec.engine.*
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Ayrıntıların Google Fotoğraflar'daki yerine göre sıralanması (Library.locality).
 *
 * Telefonda her ayrıntı, karenin ızgaradaki yerine gitmeyi gerektirir. Sürücü aynı dönemde birkaç
 * sayfa ileri/geri kaydırabilir; başka döneme geçmek için başa dönüp kaydırma çubuğunu sürükler.
 * Bu test, kareleri 8 döneme ve 24'lük sayfalara yerleştiren bir kitaplıkla iki şeyi ölçer:
 * hangi karelere bakıldığı değişmemeli; dönem atlaması azalmalı. Süre, sürücünün beklemelerinden
 * türetilmiş kaba bir modeldir (atlama ~4 sn, sayfa ~0,35 sn); telefon ölçümü değildir.
 */
class LocalityTest {
    private class Placed(val roll: Roll, val on: Boolean) : Library {
        val place = HashMap<Long, Pair<Int, Int>>()
        val reads = ArrayList<Long>()
        init {
            val sorted = roll.refs.sortedByDescending { it.sortTime }
            val slice = (sorted.size + 7) / 8
            sorted.forEachIndexed { r, ref -> place[ref.id] = (r / slice) to ((r % slice) / 24) }
        }
        override fun list() = roll.list()
        override fun preview(ref: MediaRef) = roll.preview(ref)
        override fun detail(ref: MediaRef): Rgb { reads += ref.id; return roll.detail(ref) }
        override fun locality(ref: MediaRef): Double? = if (!on) null else place.getValue(ref.id).let { it.first * 10_000.0 + it.second }

        /** Sürücünün capture() kuralıyla kaba süre (sn) ve dönem atlaması sayısı. */
        fun cost(): Pair<Double, Int> {
            var sec = 0.0; var jumps = 0
            var at: Pair<Int, Int>? = null
            for (id in reads) {
                val p = place.getValue(id)
                val diff = if (at != null && at.first == p.first) p.second - at.second else Int.MAX_VALUE
                if (diff in -2..6) sec += 0.35 * abs(diff) else { jumps++; sec += 4.0 + 0.35 * p.second }
                sec += 2.5 // tam ekran açma, bekleme ve geri dönüş
                at = p
            }
            return sec to jumps
        }
    }

    private fun run(lib: Placed, seed: Int) = Search(lib, NoVision, MemoryCache(), now = System::currentTimeMillis).run(Request(style = Style.AUTO, seed = seed))

    @Test
    fun sameDecisionsFewerJumps() {
        val a = Placed(Roll(3), on = false); val b = Placed(Roll(3), on = true)
        val sa = run(a, 3); val sb = run(b, 3)
        assertEquals(a.reads.toSet(), b.reads.toSet(), "Ayrıntısı okunan kareler değişmemeli")
        assertEquals(sa.posts.map { it.ids }, sb.posts.map { it.ids }, "Öneriler değişmemeli")
        val (_, ja) = a.cost(); val (_, jb) = b.cost()
        assert(jb <= ja) { "Dönem atlaması artmamalı: $ja -> $jb" }
    }

    @Test
    fun report() {
        if (System.getenv("KARESEC_EVAL") == null) return
        val n = (System.getenv("KARESEC_EVAL_ROLLS") ?: "8").toInt()
        var ta = 0.0; var tb = 0.0; var ja = 0; var jb = 0; var reads = 0; var same = 0
        for (r in 1..n) {
            val a = Placed(Roll(r), false); val b = Placed(Roll(r), true)
            val sa = run(a, r); val sb = run(b, r)
            if (a.reads.toSet() == b.reads.toSet() && sa.posts.map { it.ids } == sb.posts.map { it.ids }) same++
            a.cost().let { ta += it.first; ja += it.second }; b.cost().let { tb += it.first; jb += it.second }
            reads += a.reads.size
        }
        val out = listOf(
            "| Ölçüm ($n rulo) | Önce | Sonra |", "|---|---:|---:|",
            "| Arama başına ayrıntı | %.1f | %.1f |".format(reads.toDouble() / n, reads.toDouble() / n),
            "| Arama başına dönem atlaması | %.1f | %.1f |".format(ja.toDouble() / n, jb.toDouble() / n),
            "| Aşama 2 kaba süresi (sn, model) | %.0f | %.0f |".format(ta / n, tb / n),
            "| Aynı kareler ve öneriler | - | $same/$n |",
        ).joinToString("\n")
        val dir = File(System.getenv("KARESEC_EVAL_DIR") ?: "build/eval"); dir.mkdirs()
        File(dir, "locality.md").writeText(out + "\n")
        println(out)
    }
}
