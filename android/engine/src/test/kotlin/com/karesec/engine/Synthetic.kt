package com.karesec.engine

import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.random.Random

/** Sentetik sahneler: gerçek fotoğraf yerine test için üretilir. */
object Synthetic {
    fun scene(sceneSeed: Int, variant: Int, w: Int, h: Int, blur: Boolean = false): Rgb {
        val pr = Random(sceneSeed)
        val palette = List(5) { intArrayOf(pr.nextInt(256), pr.nextInt(256), pr.nextInt(256)) }
        val vr = Random(sceneSeed * 1000 + variant)
        val px = IntArray(w * h)
        val bg0 = palette[0]; val bg1 = palette[1]
        for (y in 0 until h) for (x in 0 until w) {
            val t = y.toDouble() / h
            px[y * w + x] = Rgb.argb(
                (bg0[0] * (1 - t) + bg1[0] * t).toInt(), (bg0[1] * (1 - t) + bg1[1] * t).toInt(), (bg0[2] * (1 - t) + bg1[2] * t).toInt(),
            )
        }
        repeat(7) { k ->
            val c = palette[2 + k % 3]
            val cx = vr.nextInt(w); val cy = vr.nextInt(h)
            val rw = w / 10 + vr.nextInt(w / 4); val rh = h / 10 + vr.nextInt(h / 4)
            val stripes = 2 + vr.nextInt(5)
            for (y in maxOf(0, cy - rh) until minOf(h, cy + rh)) for (x in maxOf(0, cx - rw) until minOf(w, cx + rw)) {
                val shade = if (((x + y) / stripes) % 2 == 0) 0 else 40
                px[y * w + x] = Rgb.argb(c[0] - shade, c[1] - shade, c[2] - shade)
            }
        }
        val nr = Random(variant * 31 + sceneSeed)
        for (i in px.indices) {
            val n = nr.nextInt(-6, 7)
            val p = px[i]
            px[i] = Rgb.argb(((p shr 16) and 255) + n, ((p shr 8) and 255) + n, (p and 255) + n)
        }
        val img = Rgb(w, h, px)
        return if (blur) boxBlur(boxBlur(img, 4), 4) else img
    }

    fun boxBlur(img: Rgb, r: Int): Rgb {
        val w = img.w; val h = img.h
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var sr = 0; var sg = 0; var sb = 0; var n = 0
            for (dy in -r..r) for (dx in -r..r) {
                val xx = (x + dx).coerceIn(0, w - 1); val yy = (y + dy).coerceIn(0, h - 1)
                val i = yy * w + xx
                sr += img.r(i); sg += img.g(i); sb += img.b(i); n++
            }
            out[y * w + x] = Rgb.argb(sr / n, sg / n, sb / n)
        }
        return Rgb(w, h, out)
    }

    fun screenshot(variant: Int, w: Int, h: Int): Rgb {
        val r = Random(variant)
        val px = IntArray(w * h) { Rgb.argb(250, 250, 250) }
        var y = h / 20
        while (y < h - 10) {
            val lh = 3 + r.nextInt(4)
            val lw = w / 3 + r.nextInt(w / 2)
            for (yy in y until minOf(h, y + lh)) for (x in w / 12 until minOf(w, w / 12 + lw)) px[yy * w + x] = Rgb.argb(40, 40, 40)
            y += lh + 8 + r.nextInt(10)
        }
        return Rgb(w, h, px)
    }

    fun shrink(img: Rgb, maxSide: Int): Rgb {
        val s = maxSide.toDouble() / maxOf(img.w, img.h)
        if (s >= 1) return img
        val nw = maxOf(1, (img.w * s).toInt()); val nh = maxOf(1, (img.h * s).toInt())
        val ch = (0..2).map { ImageOps.resizeArea(img.channel(it), img.w, img.h, nw, nh) }
        return Rgb(nw, nh, IntArray(nw * nh) { Rgb.argb(ch[0][it].toInt(), ch[1][it].toInt(), ch[2][it].toInt()) })
    }
}

/** Sahte galeri: günler × sahneler; bazı kareler bulanık, bazıları ekran görüntüsü. */
class FakeLibrary(
    val days: Int = 30,
    val perDay: Int = 12,
    val screenshots: Int = 20,
    val undated: Int = 0,
    val detailSize: Int = 320,
    /** Buluttan alınmış (2019) kare sayısı; negatif kimlikli, 12'lik günler hâlinde. */
    val cloud: Int = 0,
    start: LocalDate = LocalDate.of(2024, 1, 1),
) : Library {
    val refs = ArrayList<MediaRef>()
    private val spec = HashMap<Long, Triple<Int, Int, Boolean>>() // scene, variant, blur
    private val shots = HashSet<Long>()
    var previewCalls = 0
    var detailCalls = 0
    val previewIds = ArrayList<Long>()
    private val zone = ZoneId.systemDefault()

    init {
        var id = 1L
        for (d in 0 until days) {
            val date = start.plusDays((d * 9).toLong()) // günler arası boşluk
            for (k in 0 until perDay) {
                val ms = date.atTime(10 + k % 10, k).atZone(zone).toInstant().toEpochMilli()
                val scene = d * 10 + (k % 4)
                spec[id] = Triple(scene, k, k % 5 == 4)
                refs.add(MediaRef(id, ms, ms, "Camera", "DCIM/Camera/", 4000, 3000, favorite = k == 0 && d % 3 == 0))
                id++
            }
        }
        for (k in 0 until screenshots) {
            val ms = start.plusDays(k.toLong()).atTime(20, 0).atZone(zone).toInstant().toEpochMilli()
            shots.add(id)
            refs.add(MediaRef(id, ms, ms, "Screenshots", "Pictures/Screenshots/", 1080, 2340))
            id++
        }
        for (k in 0 until cloud) {
            val cid = -(k + 1L)
            val ms = LocalDate.of(2019, 6, 1).plusDays((k / 12 * 5).toLong()).atTime(9 + k % 12, 0).atZone(zone).toInstant().toEpochMilli()
            spec[cid] = Triple(5000 + (k / 12) * 10 + k % 4, k % 12, k % 5 == 4)
            refs.add(MediaRef(cid, ms, ms, "Google Fotoğraflar seçimi", "KareSec/cloud/", 2048, 1536, cloud = true))
        }
        for (k in 0 until undated) {
            spec[id] = Triple(9000 + k, k, false)
            refs.add(MediaRef(id, null, 0, "WhatsApp Images", "Pictures/WhatsApp/", 1600, 1200))
            id++
        }
    }

    private fun render(ref: MediaRef, size: Int): Rgb {
        if (ref.id in shots) return Synthetic.screenshot(ref.id.toInt(), size * 1080 / 2340, size)
        val (scene, variant, blur) = spec.getValue(ref.id)
        return Synthetic.scene(scene, variant, size, size * 3 / 4, blur)
    }

    override fun list() = refs.toList()
    override fun preview(ref: MediaRef): Rgb { previewCalls++; previewIds.add(ref.id); return render(ref, 160) }
    override fun detail(ref: MediaRef): Rgb { detailCalls++; return render(ref, detailSize) }

    fun indexOf(id: Long) = refs.sortedByDescending { it.sortTime }.indexOfFirst { it.id == id }
}

fun approx(a: Double, b: Double, eps: Double = 1e-6) = abs(a - b) <= eps
