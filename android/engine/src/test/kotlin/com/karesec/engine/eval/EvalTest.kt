package com.karesec.engine.eval

import com.karesec.engine.Style
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EvalTest {
    @Test
    fun rollHasTruthForEveryRef() {
        val roll = Roll(1)
        assertEquals(roll.refs.size, roll.truth.size)
        // Her serinin tam bir temiz karesi var.
        val bursts = roll.truth.values.filter { it.kind == "photo" }.groupBy { it.burst }.filter { it.value.size > 1 }
        assertTrue(bursts.isNotEmpty())
        for ((_, frames) in bursts) assertEquals(1, frames.count { it.clean })
    }

    /** Hızlı alt sınırlar (her commit). Tam ölçüm KARESEC_EVAL=1 ile. */
    @Test
    fun floorsOnTwoRolls() {
        val r = Eval.run("hızlı", 1..2)
        val rows = r.rows
        assertEquals(1.0, rows.getValue("Bütçeye uyum"))
        assertEquals(1.0, rows.getValue("Öneriler arası ortak kare yok"))
        assertTrue(rows.getValue("Ekran görüntüsü/belge sızması") <= 0.0 + 1e-9, "ekran görüntüsü sızdı")
        for ((k, floor) in Floors.MIN) assertTrue(rows.getValue(k) >= floor, "$k = ${rows[k]} < $floor")
        for ((k, ceil) in Floors.MAX) assertTrue(rows.getValue(k) <= ceil, "$k = ${rows[k]} > $ceil")
    }

    /** Örnek kareleri PNG olarak yazar (yalnız göz kontrolü; repoya girmez). */
    @Test
    @EnabledIfEnvironmentVariable(named = "KARESEC_SAMPLES", matches = ".+")
    fun samples() {
        val roll = Roll(1)
        val dir = File(System.getenv("KARESEC_SAMPLES")).also { it.mkdirs() }
        val pick = roll.refs.filter { roll.truth.getValue(it.id).storyKind in setOf("day", "trip") }.take(14) +
            roll.refs.filter { roll.truth.getValue(it.id).kind != "photo" }.take(3)
        for (r in pick) {
            val img = roll.render(r, 384)
            val bi = java.awt.image.BufferedImage(img.w, img.h, java.awt.image.BufferedImage.TYPE_INT_RGB)
            bi.setRGB(0, 0, img.w, img.h, img.px, 0, img.w)
            val t = roll.truth.getValue(r.id)
            javax.imageio.ImageIO.write(bi, "png", File(dir, "${r.id}_s${t.scene}_b${t.burst}_${t.defect ?: "temiz"}.png"))
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "KARESEC_EVAL", matches = ".+")
    fun fullReport() {
        val label = System.getenv("KARESEC_EVAL_LABEL") ?: "simdi"
        val n = (System.getenv("KARESEC_EVAL_ROLLS") ?: "8").toInt()
        val r0 = Eval.run(label, 1..n)
        // Zor durum: olay içindeki sahneler ortak ışık/renk paylaşmıyor (ton uyumuna yaslanmayı ölçer).
        val hard = Eval.run(label, 1..n, sharedLight = false)
        val r = Eval.Report(label, LinkedHashMap(r0.rows).also { rows ->
            for (k in HARD_ROWS) rows["Zor (ortak ışık yok): $k"] = hard.rows.getValue(k)
        })
        val dir = File(System.getenv("KARESEC_EVAL_DIR") ?: "build/eval")
        Eval.save(r, dir)
        val base = System.getenv("KARESEC_EVAL_BASE")?.let { File(dir, "$it.tsv") }?.takeIf { it.exists() }
        val table = if (base != null) Eval.table(Eval.load(base, base.nameWithoutExtension), r) else Eval.table(r)
        File(dir, "$label.md").writeText(table)
        println(table)
    }
}

val HARD_ROWS = listOf("Temiz gönderi oranı", "Karusel oranı (4+ kare, tek kare tarzı hariç)", "Olay tutarlılığı (Otomatik+Gezi)", "Zayıf kare sızması", "Sahne gruplama kesinlik", "Tekrar gruplama kesinlik")

/** Gerilemeyi önleyen alt/üst sınırlar; iyileştirmelerle birlikte yükseltilir. */
object Floors {
    val MIN = mapOf(
        "Tekrar gruplama kesinlik" to 0.97,
        "Tekrar gruplama duyarlılık" to 0.90,
        "Olay ayırma kesinlik (an)" to 0.75,
        "Temiz gönderi oranı" to 0.60,
        "Kapak temiz" to 0.95,
        "Karusel oranı (4+ kare, tek kare tarzı hariç)" to 0.70,
    )
    val MAX = mapOf(
        "Zayıf kare sızması" to 0.03,
        "Tekrar sızması" to 0.0,
    )
    @Suppress("unused") private val styles = Style.entries
}
