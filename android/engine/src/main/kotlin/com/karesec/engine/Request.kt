package com.karesec.engine

import kotlinx.serialization.Serializable
import java.time.LocalDate

@Serializable
enum class Style(val label: String) {
    AUTO("Bana gönderi bul"),
    DUMP("Karışık dump"),
    TRIP("Gezi / aynı olay"),
    SINGLE("Tek güçlü fotoğraf"),
    ME("Benim olduğum kareler"),
}

@Serializable
data class Request(
    val style: Style = Style.AUTO,
    val start: String? = null,
    val end: String? = null,
    val previews: Int = DEFAULT_PREVIEWS,
    val details: Int = DEFAULT_DETAILS,
    val older: Boolean = false,
    val seed: Int = 0,
    val wantsScreens: Boolean = false,
    /** Yalnız Google Fotoğraflar'dan alınmış (bulut) kareler arasında ara. */
    val cloudOnly: Boolean = false,
) {
    init {
        require(previews in 1..MAX_PREVIEWS && details in 1..MAX_DETAILS) {
            "Bütçe sınırı: $MAX_PREVIEWS önizleme / $MAX_DETAILS ayrıntı"
        }
        start?.let { LocalDate.parse(it) }
        end?.let { LocalDate.parse(it) }
        require(start == null || end == null || start <= end) { "Başlangıç tarihi bitişten sonra olamaz" }
    }

    val dated: Boolean get() = start != null || end != null

    /** Tarih sınırı varsa çekim tarihi bilinmeyen kare sessizce kabul edilmez. */
    fun allows(day: String?): Boolean {
        if (!dated) return true
        if (day == null) return false
        return (start == null || day >= start) && (end == null || day <= end)
    }

    companion object {
        // İlk deneysel bütçe (ölçülerek değiştirilecek başlangıç değerleri; garanti değil).
        const val DEFAULT_PREVIEWS = 400
        const val DEFAULT_DETAILS = 40
        const val MAX_PREVIEWS = 500
        const val MAX_DETAILS = 50
        const val MAX_POSTS = 3
    }
}
