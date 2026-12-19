package com.karesec.engine.eval

import com.karesec.engine.*
import java.io.File
import kotlin.math.min
import kotlin.test.Test

/**
 * Eleme kapısının ölçümü (KARESEC_EVAL=1 ile çalışır; rapor quality.md).
 *
 * A. Ekran görüntüsü ve belge ipucu, önizlemede iki biçimde: galerideki gerçek en-boy oranıyla ve
 *    Google Fotoğraflar ızgarasındaki gibi ortadan kare kesilmiş küçük resimle. Klasör ipucu
 *    kapalıdır; yalnız piksel kuralı ölçülür.
 * B. Ayrıntı aşamasında kusur türüne göre işaretlenme oranı ve temiz karelerde yanlış işaret.
 */
class QualityGateTest {
    private fun square(img: Rgb): Rgb {
        val s = min(img.w, img.h); val x0 = (img.w - s) / 2; val y0 = (img.h - s) / 2
        return Rgb(s, s, IntArray(s * s) { i -> img.px[(y0 + i / s) * img.w + x0 + i % s] })
    }

    @Test
    fun report() {
        if (System.getenv("KARESEC_EVAL") == null) return
        val rolls = (System.getenv("KARESEC_EVAL_ROLLS") ?: "4").toInt()
        val lines = arrayListOf<String>()
        // A
        val hit = HashMap<String, IntArray>() // anahtar: biçim/tür -> [işaretli, toplam]
        for (r in 1..rolls) {
            val roll = Roll(r)
            for (ref in roll.refs) {
                val kind = roll.truth.getValue(ref.id).kind
                val img = roll.render(ref, 256)
                val g = Analyzer.preview(img, ref.width, ref.height, false)
                val sq = square(roll.render(ref, 360))
                val c = Analyzer.preview(sq, sq.w, sq.h, false)
                fun add(k: String, p: Preview) { val a = hit.getOrPut(k) { IntArray(2) }; if (p.screenHint || p.docHint) a[0]++; a[1]++ }
                add("galeri/$kind", g); add("ızgara/$kind", c)
            }
        }
        lines += "| Biçim | Ekran görüntüsü yakalanan | Belge yakalanan | Fotoğrafta yanlış işaret |"
        lines += "|---|---:|---:|---:|"
        for (f in listOf("galeri", "ızgara")) {
            fun rate(k: String) = hit["$f/$k"]?.let { "%.3f (%d)".format(it[0].toDouble() / it[1], it[1]) } ?: "-"
            lines += "| ${if (f == "galeri") "Galeri (gerçek en-boy)" else "Bulut ızgarası (kare kesit)"} | ${rate("screen")} | ${rate("doc")} | ${rate("photo")} |"
        }
        // B
        val flagged = HashMap<String, IntArray>()
        for (r in 1..rolls) {
            val roll = Roll(r)
            val (s, _) = Eval.search(roll, Style.AUTO, r)
            val scored = Composer.scorePool(s.items.values, s.request)
            for (x in scored) {
                val t = roll.truth.getValue(x.item.id)
                if (t.kind != "photo") continue
                val k = t.defect ?: "temiz"
                val a = flagged.getOrPut(k) { IntArray(3) }
                if (x.flaws.isNotEmpty()) a[0]++
                if (x.weak) a[1]++
                a[2]++
            }
        }
        lines += ""
        lines += "| Ayrıntısı alınan kare | Sayı | Kusur işareti | Zayıf sayılan (sete girmez) |"
        lines += "|---|---:|---:|---:|"
        for (k in Roll.DEFECTS + "temiz") {
            val a = flagged[k] ?: continue
            lines += "| $k | ${a[2]} | %.3f | %.3f |".format(a[0].toDouble() / a[2], a[1].toDouble() / a[2])
        }
        val out = lines.joinToString("\n")
        val dir = File(System.getenv("KARESEC_EVAL_DIR") ?: "build/eval"); dir.mkdirs()
        File(dir, "quality-${System.getenv("KARESEC_EVAL_LABEL") ?: "x"}.md").writeText(out + "\n")
        println(out)
    }
}
