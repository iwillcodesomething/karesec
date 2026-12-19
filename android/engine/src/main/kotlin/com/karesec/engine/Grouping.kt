package com.karesec.engine

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.max
import kotlin.math.sqrt

/** Tekrar, sahne ve olay gruplama. Eşikler kalibre edilmedi (docs/DECISIONS.md). */
object Grouping {
    const val DUP_HAMMING = 6
    const val DUP_LAYOUT = 0.10
    const val SCENE_COS = 0.86
    const val DUP_COS = 0.96

    fun layoutDist(a: FloatArray, b: FloatArray): Double {
        var s = 0.0
        for (i in a.indices) { val d = a[i] - b[i]; s += d * d }
        return sqrt(s) / sqrt(a.size.toDouble())
    }

    private fun cos(a: Item, b: Item): Double? {
        val ea = a.emb ?: return null
        val eb = b.emb ?: return null
        return ImageOps.dot(ea, eb)
    }

    private fun featHash(x: Item) = x.detail?.phash ?: x.preview!!.phash
    private fun featLayout(x: Item) = x.detail?.layout ?: x.preview!!.layout

    /** 0..1 görsel benzerlik (özellik vektörü varsa o, yoksa hash + renk düzeni). */
    fun similarity(a: Item, b: Item): Double {
        val c = cos(a, b)
        val hs = 1 - Analyzer.hamming(featHash(a), featHash(b)) / 64.0
        val ls = max(0.0, 1 - layoutDist(featLayout(a), featLayout(b)) * 4)
        val base = 0.5 * hs + 0.5 * ls
        return if (c == null) base else max(0.0, 0.7 * c + 0.3 * base)
    }

    /** Seri çekim penceresi: telefonlar seri kareleri saniyeler içinde kaydeder. */
    const val BURST_SECONDS = 30L
    const val SCENE_SECONDS = 180L

    private fun dtSeconds(a: Item, b: Item): Long? {
        val ta = a.ref.takenMs ?: return null
        val tb = b.ref.takenMs ?: return null
        return kotlin.math.abs(ta - tb) / 1000
    }

    /**
     * Pozlamadan bağımsız renk düzeni farkı: parlaklık (L) her görüntüde ortalaması ve sapmasıyla
     * normalleştirilir, renk (a, b) olduğu gibi karşılaştırılır. Karanlık/patlamış seri karesi
     * temiz eşiyle eşleşebilsin diye.
     */
    fun layoutDistNorm(a: FloatArray, b: FloatArray): Double {
        fun norm(v: FloatArray): DoubleArray {
            val ls = DoubleArray(v.size / 3) { v[it * 3].toDouble() }
            val m = ls.average()
            val sd = sqrt(ls.sumOf { (it - m) * (it - m) } / ls.size).coerceAtLeast(0.02)
            return DoubleArray(v.size) { i -> if (i % 3 == 0) (v[i] - m) / sd * 0.1 else v[i].toDouble() }
        }
        val na = norm(a); val nb = norm(b)
        var s = 0.0
        for (i in na.indices) { val d = na[i] - nb[i]; s += d * d }
        return sqrt(s) / sqrt(na.size.toDouble())
    }

    fun isDuplicate(a: Item, b: Item): Boolean {
        val pa = a.preview!!
        val pb = b.preview!!
        val ham = Analyzer.hamming(pa.phash, pb.phash)
        if (ham <= DUP_HAMMING && layoutDist(pa.layout, pb.layout) < DUP_LAYOUT) return true
        val dt = dtSeconds(a, b)
        if (dt != null && dt <= BURST_SECONDS && ham <= 20 &&
            (ham <= 12 || layoutDistNorm(pa.layout, pb.layout) < 0.12)) return true
        val c = cos(a, b)
        return c != null && c >= DUP_COS && ham <= 16
    }

    fun isSameScene(a: Item, b: Item): Boolean {
        if (isDuplicate(a, b)) return true
        val pa = a.preview!!
        val pb = b.preview!!
        val ham = Analyzer.hamming(pa.phash, pb.phash)
        val lay = layoutDist(pa.layout, pb.layout)
        val c = cos(a, b)
        // Gruplar geçişli birleştiği için yalnız özellik benzerliği zincirleme birleşmeye yol açar;
        // renk düzeni veya yapı da bir ölçüde uyuşmalı.
        if (c != null) return c >= SCENE_COS && (lay < 0.15 || ham <= 22)
        if (ham <= 14 && lay < 0.06) return true
        // Aynı yerde birkaç dakika içinde farklı kadraj (yakın/uzak): renk düzeni yakın olmalı.
        val dt = dtSeconds(a, b)
        return dt != null && dt <= SCENE_SECONDS && lay < 0.09 && ham <= 32
    }

    private fun groups(items: List<Item>, pred: (Item, Item) -> Boolean): Map<Long, Long> {
        val p = IntArray(items.size) { it }
        fun find(i0: Int): Int {
            var i = i0
            while (p[i] != i) { p[i] = p[p[i]]; i = p[i] }
            return i
        }
        for (i in items.indices) for (j in 0 until i) {
            if (pred(items[i], items[j])) {
                val ra = find(i); val rb = find(j)
                if (ra != rb) p[max(ra, rb)] = minOf(ra, rb)
            }
        }
        return items.indices.associate { items[it].id to items[find(it)].id }
    }

    fun duplicateGroups(items: List<Item>) = groups(items, ::isDuplicate)
    fun sceneGroups(items: List<Item>) = groups(items, ::isSameScene)

    /** Aynı olay sayılmak için ardışık iki kare arasındaki en uzun boşluk. */
    const val EVENT_GAP_MS = 3 * 3600_000L
    /** Gezi zinciri: zengin olaylar arasında en çok bu kadar boşluk (bir gece + bir boş gün). */
    const val TRIP_GAP_MS = 36 * 3600_000L
    /** Gezi zincirine halka olabilmek için olayın havuzdaki kare sayısı. */
    const val TRIP_MIN = 4

    /**
     * Olay anahtarları (tek tek kare değil, havuzun tamamı üzerinden).
     *
     * Takvim günü yerine zaman boşluğu: kareler saat sırasına dizilir, aralarında 3 saatten uzun
     * boşluk olan yerde yeni olay başlar. Böylece gece yarısını geçen bir akşam bölünmez, aynı
     * gündeki sabah ve akşam olayları ayrılır. Gezi tarzında, en az 4 karelik olaylar aralarında
     * 36 saatten az boşluk varsa zincirlenir; zincirin içine düşen küçük olaylar da katılır.
     * Tarihi bilinmeyen kareler başka karelerle karıştırılmaz (albüm veya tek kare).
     */
    fun events(items: Collection<Item>, style: Style): Map<Long, String> {
        val out = HashMap<Long, String>()
        if (style == Style.DUMP || style == Style.SINGLE) { for (x in items) out[x.id] = "dump"; return out }
        val dated = items.filter { it.ref.takenMs != null }.sortedWith(compareBy({ it.ref.takenMs }, { it.id }))
        for (x in items) if (x.ref.takenMs == null) out[x.id] = x.ref.bucket?.let { "album:$it" } ?: "solo:${x.id}"
        val runs = ArrayList<MutableList<Item>>()
        for (x in dated) {
            val last = runs.lastOrNull()
            if (last != null && x.ref.takenMs!! - last.last().ref.takenMs!! <= EVENT_GAP_MS) last.add(x) else runs.add(arrayListOf(x))
        }
        if (style == Style.TRIP) {
            // Zengin olayları zincirle; zincirin zaman aralığındaki küçük olaylar da katılsın.
            val chains = ArrayList<Pair<Long, Long>>()
            for (r in runs.filter { it.size >= TRIP_MIN }) {
                val s0 = r.first().ref.takenMs!!; val e0 = r.last().ref.takenMs!!
                val c = chains.lastOrNull()
                if (c != null && s0 - c.second <= TRIP_GAP_MS) chains[chains.size - 1] = c.first to e0 else chains.add(s0 to e0)
            }
            for (r in runs) {
                val t = r.first().ref.takenMs!!
                val c = chains.firstOrNull { t >= it.first && t <= it.second }
                val key = if (c != null) "trip:${c.first}" else "ev:$t"
                for (x in r) out[x.id] = key
            }
        } else {
            for (r in runs) { val key = "ev:${r.first().ref.takenMs}"; for (x in r) out[x.id] = key }
        }
        return out
    }

    /** Olay anahtarı. Tarih yoksa albüm; tarihi bilinmeyen kareler başka günlerle karıştırılmaz. */
    fun eventKey(x: Item, style: Style): String {
        if (style == Style.DUMP || style == Style.SINGLE) return "dump"
        x.ref.day()?.let { return "day:$it" }
        x.ref.bucket?.let { return "album:$it" }
        return "solo:${x.id}"
    }

    /** Gezi modu: aralarında en fazla 1 gün boşluk olan günleri tek olayda birleştirir. */
    fun mergeTripDays(keys: Collection<String>, maxGapDays: Int = 1): Map<String, String> {
        val days = keys.filter { it.startsWith("day:") }.map { it.substring(4) }.toSortedSet()
        val mapping = HashMap<String, String>()
        var start: String? = null
        var prev: LocalDate? = null
        for (d in days) {
            val cur = LocalDate.parse(d)
            if (prev == null || ChronoUnit.DAYS.between(prev, cur) - 1 > maxGapDays) start = d
            mapping["day:$d"] = "trip:$start"
            prev = cur
        }
        for (k in keys) mapping.putIfAbsent(k, k)
        return mapping
    }

    fun describeEvent(key: String, members: List<Item>): String {
        val days = members.mapNotNull { it.ref.day() }.toSortedSet()
        return when {
            key == "dump" -> "Farklı anlardan karışık seçki" +
                if (days.size > 1) " (${Dates.fmt(days.first())} – ${Dates.fmt(days.last())})" else ""
            key.startsWith("day:") -> "Aynı gün: ${Dates.fmt(key.substring(4))}"
            key.startsWith("ev:") -> when {
                days.size > 1 -> "Aynı olay: ${Dates.fmt(days.first())} – ${Dates.fmt(days.last())}"
                days.isNotEmpty() -> "Aynı gün: ${Dates.fmt(days.first())}"
                else -> "Aynı olay"
            }
            key.startsWith("trip:") -> when {
                days.size > 1 -> "Ardışık günler: ${Dates.fmt(days.first())} – ${Dates.fmt(days.last())}"
                days.isNotEmpty() -> "Aynı gün: ${Dates.fmt(days.first())}"
                else -> "Aynı olay"
            }
            key.startsWith("album:") -> "Aynı albüm: ${key.substring(6)} (çekim tarihi yok)"
            else -> "Tek kare (tarih ve albüm bilgisi yok)"
        }
    }
}
