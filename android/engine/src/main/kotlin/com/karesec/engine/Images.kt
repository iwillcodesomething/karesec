package com.karesec.engine

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** ARGB piksel dizisi. Android'den bağımsızdır; Bitmap.getPixels çıktısı doğrudan verilebilir. */
class Rgb(val w: Int, val h: Int, val px: IntArray) {
    init {
        require(w > 0 && h > 0 && px.size == w * h) { "Geçersiz görüntü boyutu" }
    }

    fun r(i: Int) = (px[i] shr 16) and 0xFF
    fun g(i: Int) = (px[i] shr 8) and 0xFF
    fun b(i: Int) = px[i] and 0xFF

    /** OpenCV RGB2GRAY ile aynı ağırlıklar; 8 bitlik değere yuvarlanır. */
    fun gray(): FloatArray = FloatArray(w * h) { i ->
        (0.299f * r(i) + 0.587f * g(i) + 0.114f * b(i)).roundToInt().toFloat()
    }

    fun channel(c: Int): FloatArray = FloatArray(w * h) { i -> ((px[i] shr (16 - 8 * c)) and 0xFF).toFloat() }

    companion object {
        fun of(w: Int, h: Int, f: (x: Int, y: Int) -> Int): Rgb {
            val px = IntArray(w * h)
            for (y in 0 until h) for (x in 0 until w) px[y * w + x] = f(x, y)
            return Rgb(w, h, px)
        }

        fun argb(r: Int, g: Int, b: Int): Int =
            (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
    }
}

object ImageOps {
    /** Alan ortalamalı küçültme (OpenCV INTER_AREA'ya yakın), tek kanal. */
    fun resizeArea(src: FloatArray, w: Int, h: Int, nw: Int, nh: Int): FloatArray {
        val tmp = FloatArray(nw * h)
        val wx = weights(w, nw)
        for (y in 0 until h) {
            val row = y * w
            for (ox in 0 until nw) {
                var s = 0.0
                for ((ix, wt) in wx[ox]) s += src[row + ix] * wt
                tmp[y * nw + ox] = s.toFloat()
            }
        }
        val out = FloatArray(nw * nh)
        val wy = weights(h, nh)
        for (oy in 0 until nh) for (ox in 0 until nw) {
            var s = 0.0
            for ((iy, wt) in wy[oy]) s += tmp[iy * nw + ox] * wt
            out[oy * nw + ox] = s.toFloat()
        }
        return out
    }

    private fun weights(n: Int, m: Int): Array<List<Pair<Int, Double>>> {
        val scale = n.toDouble() / m
        return Array(m) { o ->
            val a = o * scale
            val b = (o + 1) * scale
            val list = ArrayList<Pair<Int, Double>>()
            var i = a.toInt()
            while (i < b && i < n) {
                val lo = max(a, i.toDouble())
                val hi = min(b, (i + 1).toDouble())
                if (hi > lo) list.add(i to (hi - lo) / scale)
                i++
            }
            list
        }
    }

    /** 3x3 Laplace (OpenCV ksize=1 çekirdeği), kenarlar yansıtmalı (REFLECT_101). */
    fun laplacian(g: FloatArray, w: Int, h: Int): FloatArray {
        val out = FloatArray(w * h)
        fun at(x: Int, y: Int): Float {
            val xx = if (x < 0) -x else if (x >= w) 2 * w - 2 - x else x
            val yy = if (y < 0) -y else if (y >= h) 2 * h - 2 - y else y
            return g[yy.coerceIn(0, h - 1) * w + xx.coerceIn(0, w - 1)]
        }
        for (y in 0 until h) for (x in 0 until w) {
            out[y * w + x] = at(x - 1, y) + at(x + 1, y) + at(x, y - 1) + at(x, y + 1) - 4 * g[y * w + x]
        }
        return out
    }

    /** 5x5 Gauss bulanıklaştırma (sigma 1.1, OpenCV'nin 5x5 için seçtiği değer). */
    fun gaussian5(g: FloatArray, w: Int, h: Int): FloatArray {
        val sigma = 1.1
        val k = DoubleArray(5) { i -> kotlin.math.exp(-((i - 2) * (i - 2)) / (2 * sigma * sigma)) }
        val sum = k.sum()
        for (i in k.indices) k[i] /= sum
        fun idx(v: Int, n: Int) = if (v < 0) -v else if (v >= n) 2 * n - 2 - v else v
        val tmp = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0.0
            for (j in -2..2) s += g[y * w + idx(x + j, w).coerceIn(0, w - 1)] * k[j + 2]
            tmp[y * w + x] = s.toFloat()
        }
        val out = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0.0
            for (j in -2..2) s += tmp[idx(y + j, h).coerceIn(0, h - 1) * w + x] * k[j + 2]
            out[y * w + x] = s.toFloat()
        }
        return out
    }

    /** Ortonormal 2B DCT-II (OpenCV cv2.dct ile aynı ölçek). */
    fun dct2(src: FloatArray, n: Int): DoubleArray {
        val c = Array(n) { k -> DoubleArray(n) { i -> cos(Math.PI * (2 * i + 1) * k / (2.0 * n)) } }
        val alpha = DoubleArray(n) { if (it == 0) sqrt(1.0 / n) else sqrt(2.0 / n) }
        val tmp = DoubleArray(n * n)
        for (y in 0 until n) for (k in 0 until n) {
            var s = 0.0
            for (x in 0 until n) s += src[y * n + x] * c[k][x]
            tmp[y * n + k] = s * alpha[k]
        }
        val out = DoubleArray(n * n)
        for (k in 0 until n) for (x in 0 until n) {
            var s = 0.0
            for (y in 0 until n) s += tmp[y * n + x] * c[k][y]
            out[k * n + x] = s * alpha[k]
        }
        return out
    }

    /** numpy.percentile (doğrusal ara değer). */
    fun percentile(values: FloatArray, q: Double): Double {
        if (values.isEmpty()) return 0.0
        val s = values.copyOf().also { it.sort() }
        return percentileSorted(s, q)
    }

    fun percentile(values: List<Double>, q: Double): Double {
        if (values.isEmpty()) return 0.0
        val s = values.sorted()
        val pos = q / 100.0 * (s.size - 1)
        val lo = pos.toInt()
        val hi = min(lo + 1, s.size - 1)
        return s[lo] + (s[hi] - s[lo]) * (pos - lo)
    }

    fun percentileSorted(s: FloatArray, q: Double): Double {
        val pos = q / 100.0 * (s.size - 1)
        val lo = pos.toInt()
        val hi = min(lo + 1, s.size - 1)
        return s[lo] + (s[hi] - s[lo]) * (pos - lo)
    }

    fun mean(a: FloatArray): Double {
        var s = 0.0
        for (v in a) s += v
        return s / a.size
    }

    fun std(a: FloatArray): Double {
        val m = mean(a)
        var s = 0.0
        for (v in a) s += (v - m) * (v - m)
        return sqrt(s / a.size)
    }

    /** 8 bitlik sRGB → OpenCV ölçeğinde Lab (L 0..255, a/b +128), sonra /255. */
    fun lab255(r: Float, g: Float, b: Float): FloatArray {
        fun lin(c: Float): Double {
            val v = c / 255.0
            return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        }
        val rl = lin(r)
        val gl = lin(g)
        val bl = lin(b)
        val x = (0.412453 * rl + 0.357580 * gl + 0.180423 * bl) / 0.950456
        val y = 0.212671 * rl + 0.715160 * gl + 0.072169 * bl
        val z = (0.019334 * rl + 0.119193 * gl + 0.950227 * bl) / 1.088754
        fun f(t: Double) = if (t > 0.008856) t.pow(1.0 / 3) else 7.787 * t + 16.0 / 116
        val l = if (y > 0.008856) 116 * y.pow(1.0 / 3) - 16 else 903.3 * y
        val aa = 500 * (f(x) - f(y)) + 128
        val bb = 200 * (f(y) - f(z)) + 128
        return floatArrayOf((l * 255 / 100 / 255).toFloat(), (aa / 255).toFloat(), (bb / 255).toFloat())
    }

    fun dot(a: FloatArray, b: FloatArray): Double {
        var s = 0.0
        for (i in a.indices) s += a[i] * b[i]
        return s
    }

    fun l2normalize(v: FloatArray): FloatArray? {
        var n = 0.0
        for (x in v) n += x * x
        n = sqrt(n)
        if (n <= 0 || n.isNaN()) return null
        return FloatArray(v.size) { (v[it] / n).toFloat() }
    }

    fun absSum(a: FloatArray): Double {
        var s = 0.0
        for (v in a) s += abs(v)
        return s
    }
}
