package com.karesec.engine.eval

import com.karesec.engine.Analyzer
import com.karesec.engine.Grouping
import com.karesec.engine.Item
import com.karesec.engine.MemoryCache
import com.karesec.engine.NoVision
import com.karesec.engine.Request
import com.karesec.engine.Search
import com.karesec.engine.Session
import com.karesec.engine.Style
import java.io.File
import kotlin.math.max

/**
 * Değerlendirme düzeneği: sahte rulolarda tam aramayı çalıştırır ve doğruluk etiketleriyle ölçer.
 *
 * Bu sayılar motorun YAPISAL davranışını ölçer (tekrar, olay, kapak, set, bütçe). Gerçek
 * fotoğraflarda beğeni veya paylaşılabilirlik değildir; o ölçümler kullanıcı denemesinde "bekliyor".
 */
object Eval {
    data class Pr(var tp: Long = 0, var fp: Long = 0, var fn: Long = 0) {
        val precision get() = if (tp + fp == 0L) 1.0 else tp.toDouble() / (tp + fp)
        val recall get() = if (tp + fn == 0L) 1.0 else tp.toDouble() / (tp + fn)
        val f1 get() = if (precision + recall == 0.0) 0.0 else 2 * precision * recall / (precision + recall)
        operator fun plusAssign(o: Pr) { tp += o.tp; fp += o.fp; fn += o.fn }
    }

    /** Çift tabanlı kesinlik/duyarlılık: tahmin grubu ↔ doğru grup. */
    fun pairPr(ids: List<Long>, pred: Map<Long, Any>, gold: Map<Long, Any?>): Pr {
        val pr = Pr()
        for (i in ids.indices) for (j in 0 until i) {
            val a = ids[i]; val b = ids[j]
            val p = pred[a] == pred[b]
            val ga = gold[a]; val g = ga != null && ga == gold[b]
            if (p && g) pr.tp++ else if (p) pr.fp++ else if (g) pr.fn++
        }
        return pr
    }

    class Acc {
        val v = LinkedHashMap<String, MutableList<Double>>()
        fun add(k: String, x: Double) { v.getOrPut(k) { ArrayList() }.add(x) }
        fun mean(k: String) = v[k]?.takeIf { it.isNotEmpty() }?.average() ?: Double.NaN
        fun max(k: String) = v[k]?.maxOrNull() ?: Double.NaN
    }

    data class Report(val label: String, val rows: LinkedHashMap<String, Double>)

    /** Görsel gruplama: rulonun tüm fotoğraflarının önizleme analiziyle (arama bütçesinden bağımsız). */
    fun grouping(roll: Roll, sample: Int = 600): Triple<Pr, Pr, Pr> {
        val photos = roll.refs.filter { roll.truth.getValue(it.id).kind == "photo" }.sortedBy { it.sortTime }
        // Bitişik dilim: tekrarlar ve sahneler birlikte kalsın.
        val from = (photos.size - sample).coerceAtLeast(0) / 2
        val part = photos.subList(from, minOf(photos.size, from + sample))
        val items = part.map { r ->
            Item(r, "timeline").also { it.preview = Analyzer.preview(roll.render(r, 256), r.width, r.height, r.screenFolder) }
        }
        val ids = items.map { it.id }
        val dup = pairPr(ids, Grouping.duplicateGroups(items), roll.truth.mapValues { it.value.burst.takeIf { b -> b > 0 } })
        val scene = pairPr(ids, Grouping.sceneGroups(items), roll.truth.mapValues { it.value.scene.takeIf { s -> s > 0 } })
        // Olay: AUTO anahtarı ↔ an (moment); gezide gün birimi doğru kabul edilir.
        val keys = items.associate { it.id to Grouping.eventKey(it, Style.AUTO) as Any }
        val event = pairPr(ids, keys, roll.truth.mapValues { it.value.moment.takeIf { m -> m > 0 && it.value.storyKind != "filler" } })
        return Triple(dup, scene, event)
    }

    /** Gezi modu olay birleştirme: TRIP anahtarı ↔ hikâye. */
    fun tripEvents(roll: Roll): Pr {
        val photos = roll.refs.filter { roll.truth.getValue(it.id).kind == "photo" }
        val items = photos.map { Item(it, "timeline") }
        val keys0 = items.associate { it.id to Grouping.eventKey(it, Style.TRIP) }
        val merge = Grouping.mergeTripDays(keys0.values)
        val keys = keys0.mapValues { merge.getValue(it.value) as Any }
        // Çift sayısı çok büyük olmasın: hikâyesi olan kareler + 400 tekil.
        val storied = items.filter { roll.truth.getValue(it.id).storyKind != "filler" }
        val filler = items.filter { roll.truth.getValue(it.id).storyKind == "filler" }.take(300)
        val ids = (storied + filler).map { it.id }
        return pairPr(ids, keys, roll.truth.mapValues { if (it.value.storyKind == "filler") null else it.value.story })
    }

    fun search(roll: Roll, style: Style, seed: Int): Pair<Session, Long> {
        val s = Search(roll, NoVision, MemoryCache(), now = System::currentTimeMillis)
        val t0 = System.nanoTime()
        val out = s.run(Request(style = style, seed = seed))
        return out to (System.nanoTime() - t0) / 1_000_000
    }

    fun postMetrics(roll: Roll, session: Session, style: Style, acc: Acc) {
        val t = roll.truth
        val posts = session.posts
        acc.add("posts", posts.size.toDouble())
        acc.add("budgetOk", if (session.previews <= session.budgetPreviews && session.details <= session.budgetDetails) 1.0 else 0.0)
        val ids = posts.flatMap { it.ids }
        acc.add("overlapFree", if (ids.size == ids.toSet().size) 1.0 else 0.0)
        val stories = posts.map { p -> p.ids.groupingBy { t.getValue(it).story }.eachCount().maxByOrNull { it.value }!!.key }
        if (posts.size >= 2) acc.add("distinctStories", stories.toSet().size.toDouble() / posts.size)
        for (p in posts) {
            val tr = p.ids.map { t.getValue(it) }
            val n = tr.size.toDouble()
            acc.add("carousel", if (p.ids.size >= 4) 1.0 else 0.0)
            acc.add("size", n)
            acc.add("junk", tr.count { it.kind != "photo" } / n)
            acc.add("weak", tr.count { !it.clean } / n)
            for (d in Roll.DEFECTS) acc.add("leak.$d", tr.count { it.defect == d } / n)
            acc.add("coverClean", if (tr[0].clean) 1.0 else 0.0)
            // Aynı seriden ikinci kare = tekrar sızması.
            acc.add("dupLeak", (tr.size - tr.map { it.burst }.toSet().size) / n)
            acc.add("sceneVariety", tr.map { it.scene }.toSet().size / n)
            if (style != Style.DUMP && style != Style.SINGLE && p.ids.size > 1) {
                val dom = tr.groupingBy { it.story }.eachCount().maxOf { it.value }
                acc.add("coherence", dom / n)
            }
            if (style == Style.DUMP && p.ids.size > 1) acc.add("dumpSpread", tr.map { it.story }.toSet().size / n)
            // Temiz gönderi: 4+ kare (tek kare tarzı hariç), tutarlı, zayıf/tekrar/ekran yok.
            val coherent = style == Style.DUMP || style == Style.SINGLE || p.ids.size == 1 ||
                tr.groupingBy { it.story }.eachCount().maxOf { it.value } / n >= 0.99
            val ok = (style == Style.SINGLE || p.ids.size >= 4) && coherent && tr.all { it.clean && it.kind == "photo" } &&
                tr.map { it.burst }.toSet().size == tr.size
            acc.add("cleanPost", if (ok) 1.0 else 0.0)
        }
        // Temsilci doğruluğu: setteki bir karenin serisinin temiz karesi ayrıntılı incelendiyse seçilen o mu?
        val detailed = session.items.values.filter { it.detail != null }.map { it.id }.toSet()
        for (id in ids) {
            val tr = t.getValue(id)
            if (tr.kind != "photo" || tr.burst <= 0) continue
            val mates = roll.truth.filter { it.value.burst == tr.burst }.keys
            if (mates.size < 2) continue
            val cleanMate = mates.firstOrNull { t.getValue(it).clean } ?: continue
            if (cleanMate !in detailed) continue
            acc.add("burstBest", if (id == cleanMate) 1.0 else 0.0)
        }
    }

    val DEFECT_TR = mapOf("blur" to "odak bulanık", "motion" to "hareket bulanık", "dark" to "karanlık", "bright" to "patlamış", "noise" to "gürültülü")

    val STYLES = listOf(Style.AUTO, Style.TRIP, Style.DUMP, Style.SINGLE)

    fun run(label: String, rolls: IntRange, searchesPerRoll: Int = 1): Report {
        val acc = Acc()
        val dupPr = Pr(); val scenePr = Pr(); val eventPr = Pr(); val tripPr = Pr()
        var maxHeap = 0L
        val rt = Runtime.getRuntime()
        for (seed in rolls) {
            val roll = Roll(seed)
            val (d, sc, ev) = grouping(roll)
            dupPr += d; scenePr += sc; eventPr += ev
            tripPr += tripEvents(roll)
            for (style in STYLES) for (k in 0 until searchesPerRoll) {
                System.gc()
                val before = rt.totalMemory() - rt.freeMemory()
                val (session, ms) = search(roll, style, seed * 10 + k)
                maxHeap = max(maxHeap, rt.totalMemory() - rt.freeMemory() - before)
                acc.add("ms", ms.toDouble())
                acc.add("${style.name}.ms", ms.toDouble())
                val sub = Acc()
                postMetrics(roll, session, style, sub)
                postMetrics(roll, session, style, acc)
                for ((key, xs) in sub.v) for (x in xs) acc.add("${style.name}.$key", x)
            }
        }
        val rows = LinkedHashMap<String, Double>()
        rows["Tekrar gruplama kesinlik"] = dupPr.precision
        rows["Tekrar gruplama duyarlılık"] = dupPr.recall
        rows["Sahne gruplama kesinlik"] = scenePr.precision
        rows["Sahne gruplama duyarlılık"] = scenePr.recall
        rows["Olay ayırma kesinlik (an)"] = eventPr.precision
        rows["Olay ayırma duyarlılık (an)"] = eventPr.recall
        rows["Gezi birleştirme kesinlik"] = tripPr.precision
        rows["Gezi birleştirme duyarlılık"] = tripPr.recall
        rows["Temiz gönderi oranı"] = acc.mean("cleanPost")
        for (st in STYLES) rows["  ${st.label}"] = acc.mean("${st.name}.cleanPost")
        rows["Karusel oranı (4+ kare, tek kare tarzı hariç)"] = listOf(Style.AUTO, Style.TRIP, Style.DUMP).flatMap { acc.v["${it.name}.carousel"] ?: emptyList() }.average()
        rows["Ortalama kare sayısı"] = acc.mean("size")
        rows["Zayıf kare sızması"] = acc.mean("weak")
        for (d in Roll.DEFECTS) rows["  sızan: ${DEFECT_TR.getValue(d)}"] = acc.mean("leak.$d")
        rows["Kapak temiz"] = acc.mean("coverClean")
        rows["Seriden doğru kare (temsilci)"] = acc.mean("burstBest")
        rows["Tekrar sızması"] = acc.mean("dupLeak")
        rows["Ekran görüntüsü/belge sızması"] = acc.mean("junk")
        rows["Olay tutarlılığı (Otomatik+Gezi)"] = acc.mean("coherence")
        rows["Sahne çeşitliliği (farklı sahne/kare)"] = acc.mean("sceneVariety")
        rows["Dump dağılımı (farklı hikâye/kare)"] = acc.mean("dumpSpread")
        rows["Önerilerin farklı hikâyeden olması"] = acc.mean("distinctStories")
        rows["Ortalama öneri sayısı"] = acc.mean("posts")
        rows["Bütçeye uyum"] = acc.mean("budgetOk")
        rows["Öneriler arası ortak kare yok"] = acc.mean("overlapFree")
        rows["Arama süresi ort. (ms, JVM, küçük görüntü)"] = acc.mean("ms")
        rows["Arama süresi en çok (ms)"] = acc.max("ms")
        rows["Bellek artışı en çok (MB, JVM)"] = maxHeap / 1048576.0
        return Report(label, rows)
    }

    fun table(vararg reports: Report): String = buildString {
        append("| Ölçüm |"); for (r in reports) append(" ${r.label} |"); appendLine()
        append("|---|"); repeat(reports.size) { append("---:|") }; appendLine()
        for (k in reports[0].rows.keys) {
            append("| $k |")
            for (r in reports) append(" ${fmt(k, r.rows[k] ?: Double.NaN)} |")
            appendLine()
        }
    }

    fun fmt(k: String, v: Double): String = when {
        v.isNaN() -> "–"
        k.contains("(ms") || k.contains("MB") || k.contains("sayı") -> "%.1f".format(v)
        else -> "%.3f".format(v)
    }

    fun save(r: Report, dir: File) {
        dir.mkdirs()
        File(dir, "${r.label}.tsv").writeText(r.rows.entries.joinToString("\n") { "${it.key}\t${it.value}" } + "\n")
    }

    fun load(file: File, label: String): Report {
        val rows = LinkedHashMap<String, Double>()
        for (line in file.readLines()) if (line.isNotBlank()) { val (k, v) = line.split("\t"); rows[k] = v.toDouble() }
        return Report(label, rows)
    }
}
