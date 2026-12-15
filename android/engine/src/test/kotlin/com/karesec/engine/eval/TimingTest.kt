package com.karesec.engine.eval

import com.karesec.engine.*
import java.io.File
import kotlin.test.Test

/**
 * Telefondaki boyutta (ayrıntı uzun kenarı 1024 px) süre ve bellek. Masaüstü JVM'de, tek iş
 * parçacığında, modelsiz ölçülür: telefon ölçümü değildir, yalnız iki boyut arasındaki farkı gösterir.
 * KARESEC_EVAL=1 ile çalışır.
 */
class TimingTest {
    @Test
    fun fullSize() {
        if (System.getenv("KARESEC_EVAL") == null) return
        val lines = arrayListOf("| Ayrıntı boyutu | Arama süresi ort. (sn) | Ayrıntı başına (ms) | Önizleme başına (ms) | En çok bellek artışı (MB) |", "|---|---:|---:|---:|---:|")
        val old = Roll.DETAIL
        try {
            for (size in listOf(384, 1024)) {
                Roll.DETAIL = size
                var ms = 0.0; var perD = 0.0; var perP = 0.0; var mem = 0.0
                val n = 3
                for (r in 1..n) {
                    val roll = Roll(r)
                    // Önizleme ve ayrıntı sürelerini ayrı ölçmek için iki ayrı arama: biri tek ayrıntılı.
                    val rt = Runtime.getRuntime(); System.gc(); val m0 = rt.totalMemory() - rt.freeMemory()
                    val (s, t) = Eval.search(roll, Style.AUTO, r)
                    val m1 = rt.totalMemory() - rt.freeMemory()
                    val t0 = System.nanoTime()
                    Search(Roll(r), NoVision, MemoryCache()).run(Request(style = Style.AUTO, seed = r, details = 1))
                    val previewOnly = (System.nanoTime() - t0) / 1e6
                    ms += t; perP += previewOnly / s.previews; perD += (t - previewOnly) / maxOf(1, s.details - 1)
                    mem = maxOf(mem, (m1 - m0) / 1e6)
                }
                lines += "| $size px | %.1f | %.0f | %.1f | %.0f |".format(ms / n / 1000, perD / n, perP / n, mem)
            }
        } finally { Roll.DETAIL = old }
        val out = lines.joinToString("\n")
        val dir = File(System.getenv("KARESEC_EVAL_DIR") ?: "build/eval"); dir.mkdirs()
        File(dir, "timing.md").writeText(out + "\n")
        println(out)
    }
}
