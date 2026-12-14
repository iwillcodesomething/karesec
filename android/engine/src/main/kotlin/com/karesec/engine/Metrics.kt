package com.karesec.engine

import kotlinx.serialization.Serializable

/**
 * Yalnızca bu cihazda tutulan sayılar. Ağ yoktur; kullanıcı isterse metni kopyalayıp paylaşır.
 * Kullanıcı değerlendirmesi olmayan ölçümler "bekliyor" yazılır, uydurulmaz.
 */
@Serializable
data class Metrics(
    val searches: Int = 0,
    val rounds: Int = 0,
    val previews: Int = 0,
    val details: Int = 0,
    val postsShown: Int = 0,
    val liked: Int = 0,
    val replaced: Int = 0,
    val pinned: Int = 0,
    val shared: Int = 0,
    val saved: Int = 0,
    val firstResultMs: List<Long> = emptyList(),
    val actionsBeforeFirstLike: List<Int> = emptyList(),
    val pendingActions: Int = 0,
) {
    fun action() = copy(pendingActions = pendingActions + 1)

    fun summary(): String {
        fun med(xs: List<Long>) = if (xs.isEmpty()) "bekliyor" else "%.1f sn".format(xs.sorted()[xs.size / 2] / 1000.0)
        fun medI(xs: List<Int>) = if (xs.isEmpty()) "bekliyor" else xs.sorted()[xs.size / 2].toString()
        val rate = if (postsShown == 0) "bekliyor" else "%${(liked + shared) * 100 / postsShown}"
        return buildString {
            appendLine("KareSeç yerel ölçümler (bu telefonda)")
            appendLine("Arama: $searches, tur: $rounds")
            appendLine("İncelenen önizleme: $previews, ayrıntı: $details")
            appendLine("Gösterilen öneri: $postsShown")
            appendLine("Beğenilen: $liked, paylaşılan: $shared, galeriye kaydedilen: $saved")
            appendLine("Değiştirilen kare: $replaced, sabitlenen: $pinned")
            appendLine("İlk öneriye kadar süre (ortanca): ${med(firstResultMs)}")
            appendLine("İlk beğeniye kadar işlem (ortanca): ${medI(actionsBeforeFirstLike)}")
            appendLine("Beğenilen veya paylaşılan öneri oranı: $rate")
            append("Kullanıcı değerlendirmesi (paylaşmak ister miydin?): bekliyor")
        }
    }
}
