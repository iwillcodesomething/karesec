package com.karesec.engine.eval

import com.karesec.engine.*
import java.io.File
import kotlin.random.Random
import kotlin.test.Test

/**
 * Büyük kitaplık (KARESEC_EVAL=1): sahte ruloya on binlerce ek kare (beş yıla yayılmış tekil
 * çekimler) eklenir. Önizleme bütçesi sabit olduğu için okunan kare sayısı kitaplıkla büyümemeli;
 * büyüyen yalnız üst veri listesidir. Masaüstü JVM ölçümüdür, telefon değil.
 */
class LargeLibraryTest {
    private class Padded(val roll: Roll, extra: Int) : Library {
        val refs = ArrayList<MediaRef>(roll.refs)
        private val source = HashMap<Long, MediaRef>()
        var previews = 0
        init {
            val photos = roll.refs.filter { roll.truth.getValue(it.id).kind == "photo" }
            val rnd = Random(extra)
            val t0 = roll.refs.minOf { it.sortTime } - 5L * 365 * 86_400_000
            for (k in 0 until extra) {
                val id = 1_000_000L + k
                val ms = t0 + rnd.nextLong(5L * 365 * 86_400_000)
                val src = photos[rnd.nextInt(photos.size)]
                source[id] = src
                refs += MediaRef(id, ms, ms, "Camera", "DCIM/Camera/", src.width, src.height)
            }
        }
        override fun list(): List<MediaRef> = refs
        override fun preview(ref: MediaRef): Rgb { previews++; return roll.preview(source[ref.id] ?: ref) }
        override fun detail(ref: MediaRef): Rgb = roll.detail(source[ref.id] ?: ref)
    }

    @Test
    fun report() {
        if (System.getenv("KARESEC_EVAL") == null) return
        val lines = arrayListOf("| Kitaplık | Okunan önizleme | Arama süresi (sn) | Üst veri listesi (ms) | En çok bellek artışı (MB) |", "|---|---:|---:|---:|---:|")
        for (extra in listOf(0, 10_000, 50_000)) {
            val lib = Padded(Roll(2), extra)
            val rt = Runtime.getRuntime(); System.gc(); Thread.sleep(200)
            val m0 = rt.totalMemory() - rt.freeMemory()
            var peak = m0
            val t1 = System.nanoTime()
            val search = Search(lib, NoVision, MemoryCache(), now = System::currentTimeMillis)
            search.run(Request(style = Style.AUTO, seed = 2), listener = { peak = maxOf(peak, rt.totalMemory() - rt.freeMemory()) })
            val sec = (System.nanoTime() - t1) / 1e9
            val t2 = System.nanoTime(); lib.list().sortedByDescending { it.sortTime }; val listMs = (System.nanoTime() - t2) / 1e6
            lines += "| ${lib.refs.size} kare | ${lib.previews} | %.1f | %.0f | %.0f |".format(sec, listMs, (peak - m0) / 1e6)
        }
        val out = lines.joinToString("\n")
        val dir = File(System.getenv("KARESEC_EVAL_DIR") ?: "build/eval"); dir.mkdirs()
        File(dir, "large.md").writeText(out + "\n")
        println(out)
    }
}
