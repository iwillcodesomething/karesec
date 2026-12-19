package com.karesec.engine.eval

import com.karesec.engine.Library
import com.karesec.engine.MediaRef
import com.karesec.engine.Rgb
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Doğruluk etiketli sahte film rulosu (değerlendirme düzeneği).
 *
 * Gerçek fotoğraf değildir. Telefon rulosunun YAPISINI taklit eder: aynı anda çekilmiş seri
 * kareler (tekrar), aynı yerde farklı kadrajlar (sahne), bir gün süren olaylar, gece yarısını
 * geçen akşamlar, aynı günde iki ayrı olay, birkaç günlük geziler, günlük tekil kareler,
 * ekran görüntüleri ve fotoğrafı çekilmiş belgeler. Her serinin tam olarak bir temiz karesi
 * vardır; diğerleri bulanık, hareketli, karanlık, patlamış veya gürültülüdür.
 *
 * Etiketler motorun göremediği doğruluk bilgisidir; yalnızca ölçümde kullanılır.
 */
data class Truth(
    val kind: String, // photo, screen, doc
    val story: Int, // aynı hikâye (gezi, olay); tekil karelerde benzersiz
    val moment: Int, // gezi içindeki gün veya olayın kendisi
    val scene: Int,
    val burst: Int, // aynı seri = tekrar
    val clean: Boolean,
    val best: Boolean, // serinin temiz karesi
    val defect: String?,
    val storyKind: String, // day, night, twin, trip, filler, screen, doc
)

class Roll(
    val seed: Int,
    val zone: ZoneId = ZoneId.systemDefault(),
    /** false: olay içindeki her sahne kendi ışığında (renk ailesi paylaşılmaz); daha zor durum. */
    val sharedLight: Boolean = true,
) : Library {
    val refs = ArrayList<MediaRef>()
    val truth = HashMap<Long, Truth>()
    private val shots = HashMap<Long, Shot>()
    var previewCalls = 0
    var detailCalls = 0
    private val rnd = Random(seed * 104729 + 17)
    private var nextId = 1L
    private var nextStory = 1
    private var nextScene = 1
    private var nextBurst = 1

    /** Bir karenin nasıl çizileceği. */
    private data class Shot(
        val scene: SceneSpec?, val dx: Double, val dy: Double, val zoom: Double,
        val portrait: Boolean, val defect: String?, val noiseSeed: Int, val screen: Int? = null, val doc: Int? = null,
    )

    val start: LocalDate = LocalDate.of(2025, 3, 1)

    init {
        val usedDays = HashSet<Int>()
        fun freeDay(span: Int = 1): Int {
            while (true) {
                val d = rnd.nextInt(0, 270 - span)
                if ((d - 1 until d + span + 1).none { it in usedDays }) {
                    for (k in d until d + span) usedDays.add(k)
                    return d
                }
            }
        }
        repeat(9) { event("day", freeDay(), 10.0 + rnd.nextDouble() * 4, 2.0 + rnd.nextDouble() * 3, 3 + rnd.nextInt(5)) }
        repeat(3) { event("night", freeDay(2), 21.0 + rnd.nextDouble(), 3.5 + rnd.nextDouble(), 3 + rnd.nextInt(4)) }
        repeat(3) {
            val d = freeDay()
            event("twin", d, 9.0 + rnd.nextDouble(), 1.5, 3 + rnd.nextInt(3))
            event("twin", d, 19.0 + rnd.nextDouble(), 2.0, 3 + rnd.nextInt(3))
        }
        repeat(2) { trip(freeDay(6), 4 + rnd.nextInt(3)) }
        // Günlük tekil kareler (yemek, kahve, sokak...): her biri ayrı hikâye.
        repeat(260) {
            val day = rnd.nextInt(0, 270)
            val story = nextStory++
            val spec = SceneSpec.random(rnd, Random(rnd.nextInt()).nextDouble(), nextScene++)
            val frames = if (rnd.nextDouble() < 0.3) 2 else 1
            burst(story, story, spec, timeAt(day, 8.0 + rnd.nextDouble() * 14), frames, 0.0, 0.0, 1.0, "filler",
                degradeSingles = 0.30)
        }
        repeat(110) {
            val id = nextId++
            val ms = timeAt(rnd.nextInt(0, 270), 7.0 + rnd.nextDouble() * 17)
            shots[id] = Shot(null, 0.0, 0.0, 1.0, true, null, rnd.nextInt(), screen = rnd.nextInt())
            refs.add(MediaRef(id, ms, ms, "Screenshots", "Pictures/Screenshots/", 1080, 2340))
            truth[id] = Truth("screen", nextStory++, -1, -1, -1, false, false, "screen", "screen")
        }
        repeat(25) {
            val id = nextId++
            val ms = timeAt(rnd.nextInt(0, 270), 9.0 + rnd.nextDouble() * 9)
            shots[id] = Shot(null, 0.0, 0.0, 1.0, rnd.nextBoolean(), null, rnd.nextInt(), doc = rnd.nextInt())
            refs.add(MediaRef(id, ms, ms, "Camera", "DCIM/Camera/", 4000, 3000))
            truth[id] = Truth("doc", nextStory++, -1, -1, -1, false, false, "doc", "doc")
        }
    }

    private fun timeAt(day: Int, hour: Double): Long {
        val base = start.plusDays(day.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
        return base + (hour * 3600_000).toLong()
    }

    /** Bir olay: aynı ışık/renk ailesi, birkaç sahne, her sahnede 1–2 seri. */
    private fun event(kind: String, day: Int, startHour: Double, hours: Double, scenes: Int, story0: Int? = null, moment0: Int? = null) {
        val story = story0 ?: nextStory++
        val moment = moment0 ?: story
        val hue = rnd.nextDouble()
        var t = startHour
        val step = hours / scenes
        repeat(scenes) {
            val spec = SceneSpec.random(rnd, if (sharedLight) hue else rnd.nextDouble(), nextScene++)
            val bursts = if (rnd.nextDouble() < 0.45) 2 else 1
            repeat(bursts) { b ->
                // İkinci seri aynı sahnede belirgin kadraj farkıyla (yakın/uzak).
                val dx = if (b == 0) 0.0 else (rnd.nextDouble() - 0.5) * 0.3
                val dy = if (b == 0) 0.0 else (rnd.nextDouble() - 0.5) * 0.15
                val zoom = if (b == 0) 1.0 else listOf(0.75, 1.35, 1.6)[rnd.nextInt(3)]
                val frames = 1 + min(5, (-kotlin.math.ln(1 - rnd.nextDouble()) * 1.6).toInt())
                burst(story, moment, spec, timeAt(day, t + b * 0.03), frames, dx, dy, zoom, kind, degradeSingles = 0.15)
            }
            t += step * (0.6 + rnd.nextDouble() * 0.8)
        }
    }

    private fun trip(day: Int, days: Int) {
        val story = nextStory++
        repeat(days) { k ->
            event("trip", day + k, 9.0 + rnd.nextDouble() * 2, 9.0, 2 + rnd.nextInt(3), story, nextStory++)
        }
    }

    private fun burst(story: Int, moment: Int, spec: SceneSpec, t0: Long, frames: Int, dx: Double, dy: Double, zoom: Double,
                      kind: String, degradeSingles: Double) {
        val burstId = nextBurst++
        val portrait = rnd.nextDouble() < 0.25
        val bestIdx = rnd.nextInt(frames)
        for (f in 0 until frames) {
            val id = nextId++
            val defect: String? = if (frames > 1) {
                if (f == bestIdx) null else DEFECTS[rnd.nextInt(DEFECTS.size)]
            } else if (rnd.nextDouble() < degradeSingles) DEFECTS[rnd.nextInt(DEFECTS.size)] else null
            val jx = if (frames > 1) (rnd.nextDouble() - 0.5) * 0.03 else 0.0
            val jy = if (frames > 1) (rnd.nextDouble() - 0.5) * 0.03 else 0.0
            val jz = if (frames > 1) 1 + (rnd.nextDouble() - 0.5) * 0.04 else 1.0
            shots[id] = Shot(spec, dx + jx, dy + jy, zoom * jz, portrait, defect, rnd.nextInt())
            val ms = t0 + f * (400L + rnd.nextInt(1500))
            val (w, h) = if (portrait) 3000 to 4000 else 4000 to 3000
            refs.add(MediaRef(id, ms, ms, "Camera", "DCIM/Camera/", w, h, favorite = rnd.nextDouble() < 0.02))
            truth[id] = Truth("photo", story, moment, spec.id, burstId, defect == null, frames > 1 && f == bestIdx, defect, kind)
        }
    }

    override fun list(): List<MediaRef> = refs.toList()
    override fun preview(ref: MediaRef): Rgb { previewCalls++; return render(ref, 256) }
    override fun detail(ref: MediaRef): Rgb { detailCalls++; return render(ref, DETAIL) }

    fun render(ref: MediaRef, longSide: Int): Rgb {
        val s = shots.getValue(ref.id)
        // Çeşit numarası negatif olabilir (eskiden negatif olanlar yanlışlıkla fotoğraf sayılıp okunamıyordu).
        if (s.screen != null) return Paint.screenshot(s.screen, longSide * 1080 / 2340, longSide)
        if (s.doc != null) return if (s.portrait) Paint.document(s.doc, longSide * 3 / 4, longSide) else Paint.document(s.doc, longSide, longSide * 3 / 4)
        val (w, h) = if (s.portrait) longSide * 3 / 4 to longSide else longSide to longSide * 3 / 4
        var img = s.scene!!.render(w, h, s.dx, s.dy, s.zoom)
        img = when (s.defect) {
            "blur" -> Paint.boxBlur(img, max(1, (longSide * 0.010).roundToInt()), max(1, (longSide * 0.010).roundToInt()))
            "motion" -> Paint.boxBlur(img, max(2, (longSide * 0.018).roundToInt()), 0)
            "dark" -> Paint.expose(img, 0.30, 1.4)
            "bright" -> Paint.expose(img, 2.3, 0.8)
            else -> img
        }
        val amp = if (s.defect == "noise") 34 else 4
        return Paint.noise(img, s.noiseSeed, amp)
    }

    companion object {
        val DEFECTS = listOf("blur", "motion", "dark", "bright", "noise")
        /** Testte ayrıntı görüntüsünün uzun kenarı (telefonda 1024; burada hız için küçük). */
        var DETAIL = 384
    }
}

/** Bir sahne: gökyüzü/zemin, dokulu şekiller. Renkler olayın ışığından (ton) türetilir. */
class SceneSpec(
    val id: Int,
    private val sky: DoubleArray, private val sky2: DoubleArray, private val horizon: Double,
    private val ground: DoubleArray, private val ground2: DoubleArray,
    private val shapes: List<Shp>, private val tex: Int,
) {
    class Shp(val kind: Int, val cx: Double, val cy: Double, val rx: Double, val ry: Double, val col: DoubleArray,
              val texAmp: Double, val texFreq: Double, val stripes: Double)

    fun render(w: Int, h: Int, dx: Double, dy: Double, zoom: Double): Rgb {
        val px = IntArray(w * h)
        val asp = w.toDouble() / h
        for (y in 0 until h) {
            val v = ((y + 0.5) / h - 0.5) / zoom + 0.5 + dy
            for (x in 0 until w) {
                val u = (((x + 0.5) / w - 0.5) * asp / (4.0 / 3)) / zoom + 0.5 + dx
                var r: Double; var g: Double; var b: Double
                if (v < horizon) {
                    val t = (v / horizon).coerceIn(0.0, 1.0)
                    r = sky[0] * (1 - t) + sky2[0] * t; g = sky[1] * (1 - t) + sky2[1] * t; b = sky[2] * (1 - t) + sky2[2] * t
                    val c = Paint.vnoise(u * 3, v * 6, tex + 1) * 18 - 9
                    r += c; g += c; b += c
                } else {
                    val t = ((v - horizon) / (1 - horizon)).coerceIn(0.0, 1.0)
                    val n = Paint.fbm(u * 9, v * 9, tex) * 50 - 25
                    r = ground[0] * (1 - t) + ground2[0] * t + n; g = ground[1] * (1 - t) + ground2[1] * t + n; b = ground[2] * (1 - t) + ground2[2] * t + n
                }
                for (s in shapes) {
                    val qx = (u - s.cx) / s.rx; val qy = (v - s.cy) / s.ry
                    val inside = when (s.kind) {
                        0 -> qx * qx + qy * qy <= 1
                        1 -> abs(qx) <= 1 && abs(qy) <= 1
                        else -> qy in -1.0..1.0 && abs(qx) <= (qy + 1) / 2
                    }
                    if (!inside) continue
                    val n = (Paint.vnoise(u * s.texFreq, v * s.texFreq, tex + 7) - 0.5) * s.texAmp
                    val st = if (s.stripes > 0 && floor((u + v) * s.stripes).toInt() % 2 == 0) -22.0 else 0.0
                    val shade = 1 - 0.25 * (qy + 1) / 2
                    r = s.col[0] * shade + n + st; g = s.col[1] * shade + n + st; b = s.col[2] * shade + n + st
                }
                px[y * w + x] = Rgb.argb(r.roundToInt(), g.roundToInt(), b.roundToInt())
            }
        }
        return Rgb(w, h, px)
    }

    companion object {
        fun hsv(h: Double, s: Double, v: Double): DoubleArray {
            val hh = ((h % 1.0) + 1.0) % 1.0 * 6
            val i = floor(hh).toInt(); val f = hh - i
            val p = v * (1 - s); val q = v * (1 - s * f); val t = v * (1 - s * (1 - f))
            val (r, g, b) = when (i) { 0 -> Triple(v, t, p); 1 -> Triple(q, v, p); 2 -> Triple(p, v, t); 3 -> Triple(p, q, v); 4 -> Triple(t, p, v); else -> Triple(v, p, q) }
            return doubleArrayOf(r * 255, g * 255, b * 255)
        }

        fun random(rnd: Random, hue: Double, id: Int): SceneSpec {
            fun col(dh: Double, s: Double, v: Double) = hsv(hue + (rnd.nextDouble() - 0.5) * dh, s, v)
            val n = 3 + rnd.nextInt(5)
            val shapes = List(n) {
                val big = it == 0
                Shp(
                    rnd.nextInt(3), 0.15 + rnd.nextDouble() * 0.7, 0.3 + rnd.nextDouble() * 0.6,
                    if (big) 0.12 + rnd.nextDouble() * 0.15 else 0.03 + rnd.nextDouble() * 0.12,
                    if (big) 0.15 + rnd.nextDouble() * 0.2 else 0.03 + rnd.nextDouble() * 0.15,
                    col(0.6, 0.3 + rnd.nextDouble() * 0.6, 0.35 + rnd.nextDouble() * 0.6),
                    20 + rnd.nextDouble() * 60, 8 + rnd.nextDouble() * 40, if (rnd.nextDouble() < 0.35) 20 + rnd.nextDouble() * 60 else 0.0,
                )
            }
            return SceneSpec(
                id, col(0.15, 0.2 + rnd.nextDouble() * 0.5, 0.6 + rnd.nextDouble() * 0.4), col(0.15, 0.1 + rnd.nextDouble() * 0.3, 0.75 + rnd.nextDouble() * 0.25),
                0.25 + rnd.nextDouble() * 0.4, col(0.3, 0.3 + rnd.nextDouble() * 0.5, 0.25 + rnd.nextDouble() * 0.5), col(0.3, 0.3 + rnd.nextDouble() * 0.5, 0.2 + rnd.nextDouble() * 0.4),
                shapes, rnd.nextInt(1_000_000),
            )
        }
    }
}

object Paint {
    private fun hash(x: Int, y: Int, s: Int): Double {
        var h = x * 374761393 + y * 668265263 + s * 2147483647
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h and 0x7fffffff) / 2147483647.0
    }

    fun vnoise(x: Double, y: Double, s: Int): Double {
        val xi = floor(x).toInt(); val yi = floor(y).toInt()
        val fx = x - xi; val fy = y - yi
        val sx = fx * fx * (3 - 2 * fx); val sy = fy * fy * (3 - 2 * fy)
        val a = hash(xi, yi, s); val b = hash(xi + 1, yi, s); val c = hash(xi, yi + 1, s); val d = hash(xi + 1, yi + 1, s)
        return (a * (1 - sx) + b * sx) * (1 - sy) + (c * (1 - sx) + d * sx) * sy
    }

    fun fbm(x: Double, y: Double, s: Int): Double =
        0.5 * vnoise(x, y, s) + 0.3 * vnoise(x * 2.7, y * 2.7, s + 3) + 0.2 * vnoise(x * 7.1, y * 7.1, s + 5)

    fun boxBlur(img: Rgb, rx: Int, ry: Int): Rgb {
        val w = img.w; val h = img.h
        fun pass(src: IntArray, horizontal: Boolean, r: Int): IntArray {
            if (r <= 0) return src
            val out = IntArray(w * h)
            val n = 2 * r + 1
            for (o in 0 until (if (horizontal) h else w)) {
                var sr = 0; var sg = 0; var sb = 0
                val len = if (horizontal) w else h
                fun at(k: Int): Int { val kk = k.coerceIn(0, len - 1); return if (horizontal) src[o * w + kk] else src[kk * w + o] }
                for (k in -r..r) { val p = at(k); sr += (p shr 16) and 255; sg += (p shr 8) and 255; sb += p and 255 }
                for (k in 0 until len) {
                    val idx = if (horizontal) o * w + k else k * w + o
                    out[idx] = Rgb.argb(sr / n, sg / n, sb / n)
                    val a = at(k + r + 1); val d = at(k - r)
                    sr += ((a shr 16) and 255) - ((d shr 16) and 255)
                    sg += ((a shr 8) and 255) - ((d shr 8) and 255)
                    sb += (a and 255) - (d and 255)
                }
            }
            return out
        }
        var p = pass(img.px, true, rx); p = pass(p, false, ry)
        p = pass(p, true, rx); p = pass(p, false, ry)
        return Rgb(w, h, p)
    }

    fun expose(img: Rgb, gain: Double, gamma: Double): Rgb = Rgb(img.w, img.h, IntArray(img.px.size) { i ->
        fun f(c: Int) = (255 * ((c / 255.0 * gain).coerceIn(0.0, 1.0)).pow(gamma)).roundToInt()
        Rgb.argb(f(img.r(i)), f(img.g(i)), f(img.b(i)))
    })

    fun noise(img: Rgb, seed: Int, amp: Int): Rgb {
        val r = Random(seed)
        return Rgb(img.w, img.h, IntArray(img.px.size) { i ->
            val n = r.nextInt(-amp, amp + 1)
            Rgb.argb(img.r(i) + n, img.g(i) + n, img.b(i) + n)
        })
    }

    fun screenshot(variant: Int, w: Int, h: Int): Rgb {
        val r = Random(variant)
        val dark = r.nextDouble() < 0.35
        val bg = if (dark) 18 else 248
        val fg = if (dark) 225 else 35
        val accent = SceneSpec.hsv(r.nextDouble(), 0.7, 0.85)
        val px = IntArray(w * h) { Rgb.argb(bg, bg, bg) }
        val bar = h / 12
        for (y in 0 until bar) for (x in 0 until w) px[y * w + x] = Rgb.argb(accent[0].toInt(), accent[1].toInt(), accent[2].toInt())
        var y = bar + h / 30
        while (y < h - 10) {
            if (r.nextDouble() < 0.15) { // küçük resim kutusu
                val bh = h / 8
                for (yy in y until minOf(h, y + bh)) for (x in w / 12 until w * 11 / 12) px[yy * w + x] = Rgb.argb(120 + (x % 40), 90, 140 - (yy % 30))
                y += bh + 10; continue
            }
            val lh = 3 + r.nextInt(4)
            val lw = w / 3 + r.nextInt(w / 2)
            for (yy in y until minOf(h, y + lh)) for (x in w / 12 until minOf(w, w / 12 + lw)) px[yy * w + x] = Rgb.argb(fg, fg, fg)
            y += lh + 8 + r.nextInt(10)
        }
        return Rgb(w, h, px)
    }

    /** Fotoğrafı çekilmiş belge: masada eğik duran beyaz sayfa ve metin satırları. */
    fun document(variant: Int, w: Int, h: Int): Rgb {
        val r = Random(variant)
        val table = SceneSpec.hsv(0.08 + r.nextDouble() * 0.05, 0.4, 0.35 + r.nextDouble() * 0.2)
        val px = IntArray(w * h)
        val x0 = w * (0.06 + r.nextDouble() * 0.06); val x1 = w * (0.88 + r.nextDouble() * 0.06)
        val y0 = h * (0.05 + r.nextDouble() * 0.05); val y1 = h * (0.9 + r.nextDouble() * 0.06)
        val skew = (r.nextDouble() - 0.5) * 0.08
        for (y in 0 until h) for (x in 0 until w) {
            val xs = x + (y - h / 2) * skew
            val inPage = xs in x0..x1 && y.toDouble() in y0..y1
            px[y * w + x] = if (!inPage) Rgb.argb(table[0].toInt() + (x % 7), table[1].toInt(), table[2].toInt()) else {
                val line = ((y - y0) / (h * 0.035)).toInt()
                val inText = (y - y0) % (h * 0.035) < h * 0.012 && xs < x1 - (line * 37 % 5) * w * 0.08 - w * 0.05 && xs > x0 + w * 0.05
                if (inText) Rgb.argb(50, 50, 55) else Rgb.argb(236, 234, 228)
            }
        }
        return Rgb(w, h, px)
    }
}
