package com.karesec.engine

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

/**
 * Geri bildirimden öğrenilen biçim tercihi (model gerektirmez).
 *
 * Kullanıcının beğendiği/paylaştığı gönderilerdeki kareler ile "değiştir" dediği kareler, ölçülen
 * birkaç özellikle tutulur (parlaklık, kontrast, renk doygunluğu, ton aralığı, yüz oranı, dikey çekim,
 * sıcak/soğuk renk). Her aramada bu özellikler o turun havuzuna göre ölçeklenir ve beğenilenlerle
 * değiştirilenler arasındaki fark yönünde küçük bir puan eklenir. Bu bir "güzellik" hükmü değildir;
 * yalnız bu kullanıcının seçimlerinin ölçülebilir yönüdür. Kimseyi veya bedeni puanlamaz.
 */
@Serializable
data class Feedback(
    val liked: List<DoubleArray> = emptyList(),
    val dropped: List<DoubleArray> = emptyList(),
) {
    val evidence: Int get() = liked.size + dropped.size
}

object Taste {
    const val DIM = 8
    /** Bu kadar kare görülmeden tercih uygulanmaz. */
    const val MIN_EVIDENCE = 4
    /** En büyük etki (puan birimi); bir kusurun cezasından (0.35) küçük tutulur. */
    const val WEIGHT = 0.35
    /** Saklanan en çok örnek (her tür için). */
    const val KEEP = 48

    val NAMES = listOf("parlaklık", "kontrast", "renk doygunluğu", "ton aralığı", "yüz oranı", "dikey kadraj", "kırmızı-yeşil tonu", "sarı-mavi tonu")

    fun features(d: Detail): DoubleArray {
        var a = 0.0; var b = 0.0
        for (i in 0 until 16) { a += d.layout[i * 3 + 1] / 16.0; b += d.layout[i * 3 + 2] / 16.0 }
        return doubleArrayOf(d.brightness, d.contrast, d.colorfulness, d.range, d.faceRatio,
            if (d.aspect < 0.9) 1.0 else 0.0, a, b)
    }

    class Model(val names: List<String>, val mean: DoubleArray, val std: DoubleArray, val dir: DoubleArray) {
        /** -WEIGHT..WEIGHT */
        fun score(f: DoubleArray): Double {
            var s = 0.0
            for (i in dir.indices) s += (f[i] - mean[i]) / std[i] * dir[i]
            return WEIGHT * s.coerceIn(-2.0, 2.0) / 2.0
        }
        /** En belirgin tercih yönü (ad, artı mı eksi mi). */
        fun top(): Pair<String, Boolean> {
            var k = 0
            for (i in 1 until dir.size) if (kotlin.math.abs(dir[i]) > kotlin.math.abs(dir[k])) k = i
            return names[k] to (dir[k] > 0)
        }
    }

    fun model(pool: List<Detail>, fb: Feedback): Model? = fit(NAMES, pool.map { features(it) }, fb.liked, fb.dropped, fb.evidence)

    private fun fit(names: List<String>, fs: List<DoubleArray>, liked: List<DoubleArray>, dropped: List<DoubleArray>, evidence: Int): Model? {
        if (evidence < MIN_EVIDENCE || fs.size < 2) return null
        val dim = names.size
        val mean = DoubleArray(dim)
        for (f in fs) for (i in 0 until dim) mean[i] += f[i]
        for (i in 0 until dim) mean[i] /= fs.size
        val std = DoubleArray(dim)
        for (f in fs) for (i in 0 until dim) std[i] += (f[i] - mean[i]) * (f[i] - mean[i])
        for (i in 0 until dim) std[i] = maxOf(sqrt(std[i] / fs.size), 1e-6)
        val dir = DoubleArray(dim)
        fun add(xs: List<DoubleArray>, sign: Double) {
            if (xs.isEmpty()) return
            for (f in xs) for (i in 0 until dim) dir[i] += sign * ((f[i] - mean[i]) / std[i]) / xs.size
        }
        add(liked, 1.0)
        add(dropped, -1.0)
        var norm = 0.0
        for (i in 0 until dim) norm += dir[i] * dir[i]
        norm = sqrt(norm)
        if (norm < 1e-9) return null
        val cap = maxOf(norm, 1.0)
        for (i in 0 until dim) dir[i] /= cap
        return Model(names, mean, std, dir)
    }
}
