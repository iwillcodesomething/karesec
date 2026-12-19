package com.karesec.engine

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Yerel görüntü ölçümleri (Python prototipindeki analysis.py'nin karşılığı).
 *
 * Önizleme (ucuz): tekrar/benzerlik için hash ve renk düzeni, en-boy oranı,
 * ekran görüntüsü/belge İPUCU. Önizlemeden kalite hükmü verilmez.
 * Ayrıntı (pahalı): netlik, pozlama, kontrast, renk canlılığı, yüz varlığı ve
 * boyutu (plan ölçeği), odak noktası, 4:5 ve 1:1 kırpma uygunluğu.
 *
 * Bunlar ölçümdür; paylaşılabilirlik kanıtı değildir. İnsanların çekiciliği veya
 * bedeni puanlanmaz.
 */
object Analyzer {
    const val RULES_VERSION = "rules-a0.4"
    val CROPS = linkedMapOf("4:5" to 4.0 / 5.0, "1:1" to 1.0)

    fun phash(gray: FloatArray, w: Int, h: Int): Long {
        val small = ImageOps.resizeArea(gray, w, h, 32, 32)
        val d = ImageOps.dct2(small, 32)
        val vals = DoubleArray(63)
        var k = 0
        for (y in 0 until 8) for (x in 0 until 8) {
            if (y == 0 && x == 0) continue
            vals[k++] = d[y * 32 + x]
        }
        val median = vals.sorted()[31]
        var bits = 0L
        for (i in 0 until 63) if (vals[i] > median) bits = bits or (1L shl i)
        return bits
    }

    fun hamming(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    /** 4x4 Lab ortalaması: renk dağılımının kaba düzeni (sahne tekrarı için). 48 değer. */
    fun colorLayout(img: Rgb): FloatArray {
        val ch = (0..2).map { ImageOps.resizeArea(img.channel(it), img.w, img.h, 4, 4) }
        val out = FloatArray(48)
        for (i in 0 until 16) {
            val lab = ImageOps.lab255(ch[0][i].roundToInt().toFloat(), ch[1][i].roundToInt().toFloat(), ch[2][i].roundToInt().toFloat())
            out[i * 3] = lab[0]; out[i * 3 + 1] = lab[1]; out[i * 3 + 2] = lab[2]
        }
        return out
    }

    fun colorfulness(img: Rgb): Double {
        val n = img.w * img.h
        val rg = FloatArray(n)
        val yb = FloatArray(n)
        for (i in 0 until n) {
            val r = img.r(i).toFloat(); val g = img.g(i).toFloat(); val b = img.b(i).toFloat()
            rg[i] = r - g
            yb[i] = 0.5f * (r + g) - b
        }
        return hypot(ImageOps.std(rg), ImageOps.std(yb)) + 0.3 * hypot(ImageOps.mean(rg), ImageOps.mean(yb))
    }

    fun flatFraction(gray: FloatArray, w: Int, h: Int, block: Int = 8): Double {
        val bw = w / block
        val bh = h / block
        if (bw == 0 || bh == 0) return 0.0
        var flat = 0
        val tile = FloatArray(block * block)
        for (by in 0 until bh) for (bx in 0 until bw) {
            var k = 0
            for (y in 0 until block) for (x in 0 until block) tile[k++] = gray[(by * block + y) * w + bx * block + x]
            if (ImageOps.std(tile) < 1.5) flat++
        }
        return flat.toDouble() / (bw * bh)
    }

    /**
     * Önizleme ölçümü. [img] en uzun kenarı ~256 piksel olan küçük görüntüdür;
     * [width]/[height] özgün boyutlardır (döndürme uygulanmış).
     */
    /** Bütün genişliği boyunca gri değeri en çok 3 seviye değişen satırların payı. */
    fun uniformRows(gray: FloatArray, w: Int, h: Int): Double {
        if (w < 8 || h < 8) return 0.0
        var n = 0
        for (y in 0 until h) {
            var mn = Float.MAX_VALUE; var mx = -Float.MAX_VALUE
            val o = y * w
            for (x in 0 until w) { val v = gray[o + x]; if (v < mn) mn = v; if (v > mx) mx = v }
            if (mx - mn <= 3f) n++
        }
        return n.toDouble() / h
    }

    fun preview(img: Rgb, width: Int, height: Int, screenFolder: Boolean = false, faces: Int = -1): Preview {
        val gray = img.gray()
        val ww = if (width > 0) width else img.w
        val hh = if (height > 0) height else img.h
        val aspect = ww.toDouble() / hh
        val flat = flatFraction(gray, img.w, img.h)
        val n = img.w * img.h
        val bins = IntArray(512)
        var satSum = 0.0
        var bright = 0
        for (i in 0 until n) {
            val r = img.r(i); val g = img.g(i); val b = img.b(i)
            bins[(r / 32) * 64 + (g / 32) * 8 + (b / 32)]++
            val mx = max(r, max(g, b)); val mn = min(r, min(g, b))
            satSum += if (mx == 0) 0.0 else (mx - mn).toDouble() / mx
            if (gray[i] > 200) bright++
        }
        val topColor = bins.max().toDouble() / n
        val longRatio = max(aspect, 1 / aspect)
        // İpuçları: sınıflandırıcı değildir; tek başına eleme nedeni değildir.
        // Google Fotoğraflar ızgarasındaki küçük resim kare kesittir; en-boy oranı orada işe yaramaz.
        // Arayüz arka planı satır boyunca tek renktir: tümüyle düz satırların payı en-boydan bağımsız ipucudur.
        val screen = screenFolder || (longRatio >= 1.95 && topColor >= 0.45 && flat >= 0.2) ||
            (uniformRows(gray, img.w, img.h) >= 0.30 && topColor >= 0.40 && flat >= 0.35)
        // Belge: ya bütün kare, ya da orta bölge (masada çekilmiş sayfa) parlak, renksiz ve düz.
        var cb = 0; var cs = 0.0; var cn = 0
        for (y in img.h * 15 / 100 until img.h * 85 / 100) for (x in img.w * 15 / 100 until img.w * 85 / 100) {
            val i = y * img.w + x
            val r = img.r(i); val g = img.g(i); val b = img.b(i)
            val mx = max(r, max(g, b)); val mn = min(r, min(g, b))
            cs += if (mx == 0) 0.0 else (mx - mn).toDouble() / mx
            if (gray[i] > 200) cb++
            cn++
        }
        val doc = (bright.toDouble() / n > 0.6 && satSum / n < 0.12 && flat >= 0.35) ||
            (cn > 0 && cb.toDouble() / cn > 0.6 && cs / cn < 0.10 && flat >= 0.3)
        var lo = 0; var sum = 0.0
        for (v in gray) { sum += v; if (v <= 8) lo++ }
        val clippedHi = gray.count { it >= 247 }
        return Preview(
            width = ww, height = hh, aspect = aspect,
            phash = phash(gray, img.w, img.h), layout = colorLayout(img),
            flat = flat, topColor = topColor, screenHint = screen, docHint = doc, faces = faces,
            brightness = sum / n / 255, clipped = (lo + clippedHi).toDouble() / n,
            sharp = directionalSharpness(ImageOps.gaussian5(gray, img.w, img.h), img.w, img.h),
        )
    }

    fun cropBox(width: Int, height: Int, ratio: Double, fx: Double, fy: Double): IntArray {
        val cw: Int
        val ch: Int
        if (width.toDouble() / height > ratio) {
            cw = (height * ratio).roundToInt(); ch = height
        } else {
            cw = width; ch = (width / ratio).roundToInt()
        }
        val x = min(max(fx * width - cw / 2.0, 0.0), (width - cw).toDouble()).toInt()
        val y = min(max(fy * height - ch / 2.0, 0.0), (height - ch).toDouble()).toInt()
        return intArrayOf(x, y, cw, ch)
    }

    fun tileVariances(v: FloatArray, w: Int, h: Int, n: Int): List<Double> {
        val out = ArrayList<Double>(n * n)
        for (i in 0 until n) for (j in 0 until n) {
            val y0 = i * h / n; val y1 = (i + 1) * h / n; val x0 = j * w / n; val x1 = (j + 1) * w / n
            var s = 0.0; var s2 = 0.0; var c = 0
            for (y in y0 until y1) for (x in x0 until x1) { val t = v[y * w + x].toDouble(); s += t; s2 += t * t; c++ }
            out.add(if (c == 0) 0.0 else s2 / c - (s / c) * (s / c))
        }
        return out
    }

    /**
     * Yönlü netlik: her karoda yatay, dikey ve iki çapraz ikinci türevin enerjisinden EN KÜÇÜĞÜ,
     * sonra karoların 85. yüzdeliği. Hareket bulanıklığı tek yöndeki ayrıntıyı bütün karede
     * siler; doğal sahnede dokulu karolar her yönde ayrıntı taşır.
     */
    fun directionalSharpness(g: FloatArray, w: Int, h: Int, n: Int = 4): Double {
        val tiles = ArrayList<Double>(n * n)
        val acc = DoubleArray(4)
        for (i in 0 until n) for (j in 0 until n) {
            val y0 = max(1, i * h / n); val y1 = min(h - 1, (i + 1) * h / n)
            val x0 = max(1, j * w / n); val x1 = min(w - 1, (j + 1) * w / n)
            if (y1 <= y0 || x1 <= x0) continue
            acc.fill(0.0)
            for (y in y0 until y1) for (x in x0 until x1) {
                val o = y * w + x
                val c = 2 * g[o]
                val a = g[o - 1] - c + g[o + 1]
                val b = g[o - w] - c + g[o + w]
                val d1 = g[o - w - 1] - c + g[o + w + 1]
                val d2 = g[o - w + 1] - c + g[o + w - 1]
                acc[0] += (a * a).toDouble(); acc[1] += (b * b).toDouble()
                acc[2] += (d1 * d1) / 4.0; acc[3] += (d2 * d2) / 4.0
            }
            tiles.add(acc.min() / ((y1 - y0) * (x1 - x0)))
        }
        return ImageOps.percentile(tiles, 85.0)
    }

    /**
     * Gürültü (8 bitlik gri seviyede standart sapma). Immerkær (1996) hızlı tahmini: Laplace
     * farkı çekirdeği karo başına; kenarlar sapma yaratmasın diye karoların alt %20'si alınır.
     */
    fun noiseSigma(g: FloatArray, w: Int, h: Int, n: Int = 8): Double {
        if (w < 3 * n || h < 3 * n) return 0.0
        val est = ArrayList<Double>(n * n)
        val k = sqrt(Math.PI / 2) / 6
        for (i in 0 until n) for (j in 0 until n) {
            val y0 = max(1, i * h / n); val y1 = min(h - 1, (i + 1) * h / n)
            val x0 = max(1, j * w / n); val x1 = min(w - 1, (j + 1) * w / n)
            var s = 0.0; var c = 0
            for (y in y0 until y1) for (x in x0 until x1) {
                val o = y * w + x
                val v = g[o - w - 1] - 2 * g[o - w] + g[o - w + 1] - 2 * g[o - 1] + 4 * g[o] - 2 * g[o + 1] +
                    g[o + w - 1] - 2 * g[o + w] + g[o + w + 1]
                s += abs(v); c++
            }
            if (c > 0) est.add(k * s / c)
        }
        return ImageOps.percentile(est, 20.0)
    }

    /** Ayrıntı ölçümü. [img] en uzun kenarı ~1024 piksel; [faces] bu görüntünün koordinatlarında. */
    fun detail(img: Rgb, faces: List<Face>, meScore: Double? = null, meRef: String? = null): Detail {
        val w = img.w
        val h = img.h
        val gray = img.gray()
        val lap = ImageOps.laplacian(gray, w, h)
        // 4x4 karo; en net karoların ölçüsü (arka planı bulanık portreleri cezalandırmamak için).
        val tiles = ArrayList<Double>(16)
        for (i in 0 until 4) for (j in 0 until 4) {
            val y0 = i * h / 4; val y1 = (i + 1) * h / 4; val x0 = j * w / 4; val x1 = (j + 1) * w / 4
            var s = 0.0; var s2 = 0.0; var c = 0
            for (y in y0 until y1) for (x in x0 until x1) {
                val v = lap[y * w + x].toDouble(); s += v; s2 += v * v; c++
            }
            tiles.add(if (c == 0) 0.0 else s2 / c - (s / c) * (s / c))
        }
        val sharp = ImageOps.percentile(tiles, 85.0)
        // Gürültü Laplace varyansını yükseltir; netlik hafif yumuşatılmış görüntüden de ölçülür ve
        // ikisinin küçüğü kullanılır (gürültülü kare "net" görünmesin).
        val smooth = ImageOps.laplacian(ImageOps.gaussian5(gray, w, h), w, h)
        val sTiles = tileVariances(smooth, w, h, 4)
        val sharpSmooth = ImageOps.percentile(sTiles, 85.0)
        val noise = noiseSigma(gray, w, h)
        val sharpMin = directionalSharpness(ImageOps.gaussian5(gray, w, h), w, h)
        val kept = faces.filter { it.w * it.h >= 0.0015 * w * h }
        val faceRatio = kept.maxOfOrNull { it.w * it.h / (w.toDouble() * h) } ?: 0.0
        val scale = if (faceRatio >= 0.05) "yakın" else if (faceRatio >= 0.008) "orta" else "geniş"

        val fx: Double
        val fy: Double
        val focusKind: String
        if (kept.isNotEmpty()) {
            val areas = kept.map { (it.w * it.h).toDouble() }
            val tot = areas.sum()
            fx = kept.indices.sumOf { (kept[it].x + kept[it].w / 2) * areas[it] } / tot / w
            fy = kept.indices.sumOf { (kept[it].y + kept[it].h / 2) * areas[it] } / tot / h
            focusKind = "yüz"
        } else {
            // Ayrıntı enerjisinin ağırlık merkezi (bulanıklaştırma ağırlık merkezini değiştirmez).
            val e = ImageOps.laplacian(ImageOps.gaussian5(gray, w, h), w, h)
            var tot = 0.0; var sx = 0.0; var sy = 0.0
            for (y in 0 until h) for (x in 0 until w) {
                val v = abs(e[y * w + x]).toDouble(); tot += v; sx += v * x; sy += v * y
            }
            if (tot <= 0) {
                fx = 0.5; fy = 0.5; focusKind = "merkez"
            } else {
                fx = sx / tot / w; fy = sy / tot / h; focusKind = "ayrıntı"
            }
        }
        val energy = FloatArray(w * h) { abs(lap[it]) }
        val totalEnergy = ImageOps.absSum(lap).takeIf { it > 0 } ?: 1.0
        val crops = LinkedHashMap<String, CropFit>()
        for ((name, ratio) in CROPS) {
            val (x, y, cw, ch) = cropBox(w, h, ratio, fx, fy).let { listOf(it[0], it[1], it[2], it[3]) }
            val inside = kept.all { it.x >= x && it.y >= y && it.x + it.w <= x + cw && it.y + it.h <= y + ch }
            var s = 0.0
            for (yy in y until y + ch) for (xx in x until x + cw) s += energy[yy * w + xx]
            crops[name] = CropFit(
                box = floatArrayOf(x.toFloat() / w, y.toFloat() / h, cw.toFloat() / w, ch.toFloat() / h),
                area = cw.toDouble() * ch / (w.toDouble() * h),
                detailKept = s / totalEnergy,
                facesInside = inside,
            )
        }
        var thirds = Double.MAX_VALUE
        for (a in listOf(1.0 / 3, 2.0 / 3)) for (b in listOf(1.0 / 3, 2.0 / 3)) thirds = min(thirds, hypot(fx - a, fy - b))
        val sortedGray = gray.copyOf().also { it.sort() }
        val p5 = ImageOps.percentileSorted(sortedGray, 5.0)
        val p95 = ImageOps.percentileSorted(sortedGray, 95.0)
        var hi = 0; var lo = 0
        for (v in gray) { if (v >= 250) hi++; if (v <= 5) lo++ }
        val n = gray.size.toDouble()
        return Detail(
            width = w, height = h, aspect = w.toDouble() / h,
            sharpness = sharp,
            sharpSmooth = sharpSmooth,
            sharpMin = sharpMin,
            noise = noise,
            brightness = ImageOps.mean(gray) / 255,
            highlights = hi / n,
            shadows = lo / n,
            contrast = ImageOps.std(gray) / 255,
            range = (p95 - p5) / 255,
            colorfulness = colorfulness(img),
            faces = kept.size,
            faceRatio = faceRatio,
            scale = scale,
            focus = floatArrayOf(fx.toFloat(), fy.toFloat()),
            focusKind = focusKind,
            thirdsDist = thirds,
            crops = crops,
            phash = phash(gray, w, h),
            layout = colorLayout(img),
            meScore = meScore,
            meRef = meRef,
        )
    }

    /** Yüz kutusu için "Ben" benzerliği eşiği (SFace kosinüs, OpenCV Model Zoo önerisi). */
    const val ME_COSINE = 0.363

    fun cosine(a: FloatArray, b: FloatArray): Double {
        var d = 0.0; var na = 0.0; var nb = 0.0
        for (i in a.indices) { d += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i] }
        return if (na <= 0 || nb <= 0) 0.0 else d / (sqrt(na) * sqrt(nb))
    }
}
