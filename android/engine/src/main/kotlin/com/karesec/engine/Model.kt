package com.karesec.engine

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Telefondaki bir fotoğrafın üst verisi (piksel yok). MediaStore satırından gelir.
 * Kaynak dosya hiçbir zaman değiştirilmez, taşınmaz veya silinmez.
 */
@Serializable
data class MediaRef(
    val id: Long,
    /** Çekim zamanı (ms). Bilinmiyorsa null; tarih süzgecinde sessizce kabul edilmez. */
    val takenMs: Long? = null,
    val addedMs: Long = 0,
    val bucket: String? = null,
    val relPath: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val favorite: Boolean = false,
    val mime: String? = null,
    val sizeBytes: Long = 0,
    /** Google Fotoğraflar bulutundan (sistem fotoğraf seçicisi veya paylaşım) alınmış kopya. */
    val cloud: Boolean = false,
) {
    fun day(zone: ZoneId = ZoneId.systemDefault()): String? =
        takenMs?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toString() }

    /** Klasör adına göre ekran görüntüsü/kayıt olasılığı (üst veri ipucu, sınıflandırıcı değil). */
    val screenFolder: Boolean
        get() {
            val s = ((bucket ?: "") + "/" + (relPath ?: "")).lowercase()
            return "screenshot" in s || "screen record" in s || "screenrecord" in s || "ekran görünt" in s
        }

    val sortTime: Long get() = takenMs ?: addedMs
}

@Serializable
data class Face(
    val x: Float, val y: Float, val w: Float, val h: Float, val score: Float,
    /** YuNet'in 5 noktası (göz, burun, ağız köşeleri) — yalnızca "Ben" eşleşmesinde hizalama için. */
    val landmarks: FloatArray = FloatArray(0),
)

@Serializable
data class Preview(
    val width: Int,
    val height: Int,
    val aspect: Double,
    val phash: Long,
    val layout: FloatArray,
    val flat: Double,
    val topColor: Double,
    val screenHint: Boolean,
    val docHint: Boolean,
    /** Küçük önizlemede bulunan yüz sayısı (model yoksa -1). Kimlik değil, varlık. */
    val faces: Int = -1,
    /** Önizlemede kaba teknik ölçüler: yalnız aynı serinin kareleri arasında temsilci seçmek için. */
    val brightness: Double = 0.5,
    val clipped: Double = 0.0,
    val sharp: Double = 0.0,
)

@Serializable
data class CropFit(
    val box: FloatArray, // x, y, w, h (0..1)
    val area: Double,
    val detailKept: Double,
    val facesInside: Boolean,
)

@Serializable
data class Detail(
    val width: Int,
    val height: Int,
    val aspect: Double,
    val sharpness: Double,
    /** Hafif yumuşatılmış görüntüde netlik (gürültüden az etkilenir). */
    val sharpSmooth: Double = 0.0,
    /** En zayıf yöndeki netlik (hareket bulanıklığını yakalar). */
    val sharpMin: Double = 0.0,
    /** Gürültü tahmini (gri seviye standart sapması, analiz boyutunda). */
    val noise: Double = 0.0,
    val brightness: Double,
    val highlights: Double,
    val shadows: Double,
    val contrast: Double,
    val range: Double,
    val colorfulness: Double,
    val faces: Int,
    val faceRatio: Double,
    val scale: String,
    val focus: FloatArray,
    val focusKind: String,
    val thirdsDist: Double,
    val crops: Map<String, CropFit>,
    val phash: Long,
    val layout: FloatArray,
    /** "Ben" referansıyla en yüksek benzerlik (yalnızca referans varken); null = bakılmadı. */
    val meScore: Double? = null,
    /** meScore hangi referans kümesiyle hesaplandı (değişirse yeniden hesaplanır). */
    val meRef: String? = null,
)

/** Önbellekte saklanan analiz. Başka insanların yüz özellikleri saklanmaz. */
@Serializable
data class Analysis(
    val version: String,
    val preview: Preview? = null,
    val detail: Detail? = null,
    val emb: FloatArray? = null,
)

/** Bir arama turundaki aday. */
@Serializable
data class Item(
    val ref: MediaRef,
    val scope: String,
    var preview: Preview? = null,
    var detail: Detail? = null,
    /** Oturum dosyasına yazılmaz (büyük); yeniden açılışta analiz önbelleğinden doldurulur. */
    @kotlinx.serialization.Transient var emb: FloatArray? = null,
    var liked: Boolean = false,
    var disliked: Boolean = false,
    var pinned: Boolean = false,
) {
    val id: Long get() = ref.id
}

/** Bir öneri: kapak + sıralı kareler. */
@Serializable
data class Post(
    val id: String,
    val ids: List<Long>,
    val kind: String,
    val event: String,
    val eventLabel: String,
    val reasons: List<String>,
    val crop: String = "4:5",
    val liked: Boolean = false,
    val shared: Boolean = false,
)

object Dates {
    private val AYLAR = listOf("Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran", "Temmuz", "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık")

    fun fmt(iso: String): String {
        val d = LocalDate.parse(iso)
        return "${d.dayOfMonth} ${AYLAR[d.monthValue - 1]} ${d.year}"
    }
}
