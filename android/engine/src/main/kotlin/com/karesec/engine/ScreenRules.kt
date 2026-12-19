package com.karesec.engine

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.random.Random

/**
 * Google Fotoğraflar ekranını okuyan sürücünün saf (Android'e bağlı olmayan) kuralları.
 * Hepsi birim testlidir; sürücü bunların dışına çıkamaz.
 *
 * Not: Google Fotoğraflar'ın erişilebilirlik açıklamalarının biçimi belgelenmemiştir.
 * Tarih okuyucu bilerek hoşgörülüdür ve okuyamadığında null döner; tahmin uydurmaz.
 */
object ScreenRules {
    const val PHOTOS_PACKAGE = "com.google.android.apps.photos"

    // ---------- Güvenlik: dokunulmayacak öğeler ----------

    private val DENY = Regex(
        "(?<![\\p{L}])(" +
            // Türkçe kökler (ekli biçimleri de yakalar; fazla engellemek güvenlidir)
            "sil\\p{L}*|çöp\\p{L}*|arşiv\\p{L}*|düzenle\\p{L}*|taşı\\p{L}*|gizle\\p{L}*|kaldır\\p{L}*|" +
            "kilitli|yazdır\\p{L}*|sipariş\\p{L}*|satın|yedekle\\p{L}*|favori\\p{L}*|ekle\\p{L}*|kopyala\\p{L}*|" +
            "döndür\\p{L}*|kırp\\p{L}*|filtre\\p{L}*|bağlantı\\p{L}*|paylaş\\p{L}*|" +
            // İngilizce
            "delete\\p{L}*|trash|bin|remove\\p{L}*|archive\\p{L}*|edit\\p{L}*|move\\p{L}*|hide|locked|print\\p{L}*|" +
            "order\\p{L}*|buy|backup|back up|favou?rite\\p{L}*|add\\p{L}*|copy|rotate|crop|filter\\p{L}*|link|share\\p{L}*" +
            ")(?![\\p{L}])",
        setOf(RegexOption.IGNORE_CASE),
    )

    /** Bu yazı bir düğmede/öğede geçiyorsa sürücü ona asla dokunmaz. */
    fun denied(text: String?): Boolean = !text.isNullOrBlank() && DENY.containsMatchIn(text)

    /** Paylaş yalnız 3. aşamada ve yalnız bu iki öğe için açılır; burada ayrıca sınanır. */
    fun isShareButton(text: String?): Boolean =
        text != null && Regex("^\\s*(paylaş|share)\\s*$", RegexOption.IGNORE_CASE).matches(text)

    fun isKareSecTarget(text: String?): Boolean =
        text != null && text.contains("KareSeç", ignoreCase = true) && !denied(text.replace("KareSeç'e ekle", "").replace("KareSeç", ""))

    /** Alt sekmedeki "Fotoğraflar" düğmesi: dokunulursa ızgaranın başına döner. */
    fun isPhotosTab(text: String?): Boolean =
        text != null && Regex("^\\s*(fotoğraflar|photos)\\s*$", RegexOption.IGNORE_CASE).matches(text)

    // ---------- Izgara karesi tanıma ----------

    private val VIDEO = Regex("(?<![\\p{L}])(video\\p{L}*|animasyon\\p{L}*|animation)(?![\\p{L}])", RegexOption.IGNORE_CASE)

    fun isVideo(desc: String?): Boolean = desc != null && VIDEO.containsMatchIn(desc)

    private val SHOT = Regex("ekran görüntüsü|ekran kaydı|screenshot|screen recording", RegexOption.IGNORE_CASE)

    /**
     * Kare açıklaması ekran görüntüsü olduğunu söylüyor mu? Google Fotoğraflar'ın açıklama biçimi
     * telefonda doğrulanmadı (M0 tanı raporu gösterecek); eşleşmezse yalnız piksel ipucu kalır.
     */
    fun looksLikeScreenshot(desc: String?): Boolean = desc != null && SHOT.containsMatchIn(lower(desc))

    /**
     * Ekranda görünen bir düğümün fotoğraf karesi olup olmadığı: kareye yakın en-boy, makul
     * genişlik, açıklaması dolu ve video değil. Anı kartları ve başlıklar bu sınamadan geçmez.
     */
    fun isTile(left: Int, top: Int, right: Int, bottom: Int, screenW: Int, desc: String?): Boolean {
        val w = right - left
        val h = bottom - top
        if (w <= 0 || h <= 0 || screenW <= 0) return false
        val aspect = w.toDouble() / h
        if (aspect < 0.85 || aspect > 1.18) return false
        if (w < screenW / 7 || w > screenW / 2.2) return false
        if (desc.isNullOrBlank() || isVideo(desc) || denied(desc)) return false
        return true
    }

    // ---------- Tarih okuma ----------

    private val MONTHS: Map<String, Int> = buildMap {
        val tr = listOf("ocak", "şubat", "mart", "nisan", "mayıs", "haziran", "temmuz", "ağustos", "eylül", "ekim", "kasım", "aralık")
        val trShort = listOf("oca", "şub", "mar", "nis", "may", "haz", "tem", "ağu", "eyl", "eki", "kas", "ara")
        val en = listOf("january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december")
        val enShort = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
        for (i in 0 until 12) { put(tr[i], i + 1); put(trShort[i], i + 1); put(en[i], i + 1); put(enShort[i], i + 1) }
        put("sept", 9); put("subat", 2); put("mayis", 5); put("agustos", 8); put("eylul", 9); put("kasim", 11); put("aralik", 12)
    }

    private fun lower(s: String) = s.replace('I', 'ı').replace('İ', 'i').lowercase()

    private val TOKEN = Regex("[\\p{L}]+\\.?|\\d+")
    private val NUMERIC_DMY = Regex("(?<!\\d)(\\d{1,2})[./](\\d{1,2})[./](\\d{4})(?!\\d)")
    private val NUMERIC_YMD = Regex("(?<!\\d)(\\d{4})-(\\d{1,2})-(\\d{1,2})(?!\\d)")
    private val TIME = Regex("(?<!\\d)(\\d{1,2})[:.](\\d{2})(?:[:.](\\d{2}))?(?!\\d)\\s*(öö|ös|am|pm|a\\.m\\.|p\\.m\\.)?", RegexOption.IGNORE_CASE)

    /**
     * Açıklamadan çekim tarihini okur (Türkçe ve İngilizce ay adları, sayısal biçimler, isteğe bağlı saat).
     * Yıl yoksa [today]'e göre en yakın geçmiş tarih kabul edilir. Okuyamazsa null.
     */
    fun parseDate(text: String?, zone: ZoneId, today: LocalDate = LocalDate.now(zone)): Long? {
        if (text.isNullOrBlank()) return null
        val t = lower(text)
        val date = numericDate(t) ?: namedDate(t, today) ?: return null
        val time = parseTime(t, date.second) ?: LocalTime.NOON
        return runCatching { LocalDateTime.of(date.first, time).atZone(zone).toInstant().toEpochMilli() }.getOrNull()
    }

    /** İkinci değer: tarih eşleşmesinin bittiği konum (saat bu konumdan sonra aranır). */
    private fun numericDate(t: String): Pair<LocalDate, Int>? {
        NUMERIC_YMD.find(t)?.let { m ->
            val (y, mo, d) = m.destructured
            safeDate(y.toInt(), mo.toInt(), d.toInt())?.let { return it to m.range.last + 1 }
        }
        NUMERIC_DMY.find(t)?.let { m ->
            val (d, mo, y) = m.destructured
            safeDate(y.toInt(), mo.toInt(), d.toInt())?.let { return it to m.range.last + 1 }
        }
        return null
    }

    private fun namedDate(t: String, today: LocalDate): Pair<LocalDate, Int>? {
        val toks = TOKEN.findAll(t).toList()
        for ((i, tok) in toks.withIndex()) {
            val month = MONTHS[tok.value.trimEnd('.')] ?: continue
            fun num(j: Int): Int? = toks.getOrNull(j)?.value?.toIntOrNull()
            // "14 Ara 2026" veya "Dec 14, 2026" veya "14 Aralık" / "Dec 14"
            val dayBefore = num(i - 1)?.takeIf { it in 1..31 && toks[i - 1].value.length <= 2 }
            val dayAfter = num(i + 1)?.takeIf { it in 1..31 && toks[i + 1].value.length <= 2 }
            val day = dayBefore ?: dayAfter ?: continue
            val yearIdx = if (dayBefore != null) i + 1 else i + 2
            val year = num(yearIdx)?.takeIf { it in 1990..2100 && toks[yearIdx].value.length == 4 }
            val end = toks[if (year != null) yearIdx else if (dayBefore != null) i else i + 1].range.last + 1
            val d = if (year != null) safeDate(year, month, day) else {
                val guess = safeDate(today.year, month, day) ?: continue
                if (guess.isAfter(today)) safeDate(today.year - 1, month, day) else guess
            }
            if (d != null) return d to end
        }
        return null
    }

    private fun parseTime(t: String, from: Int): LocalTime? {
        val m = TIME.find(t, from.coerceIn(0, t.length)) ?: return null
        var h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        val sec = m.groupValues[3].toIntOrNull() ?: 0
        // Türkçede belirteç saatten önce de gelebilir: "ÖS 2:00".
        val before = t.substring((m.range.first - 4).coerceAtLeast(0), m.range.first).trim().split(' ').lastOrNull().orEmpty()
        val mer = m.groupValues[4].ifEmpty { before.takeIf { it == "öö" || it == "ös" }.orEmpty() }
        when (mer.lowercase().replace(".", "")) {
            "pm", "ös" -> if (h < 12) h += 12
            "am", "öö" -> if (h == 12) h = 0
        }
        if (h !in 0..23 || min !in 0..59 || sec !in 0..59) return null
        return LocalTime.of(h, min, sec)
    }

    private fun safeDate(y: Int, m: Int, d: Int): LocalDate? = runCatching { LocalDate.of(y, m, d) }.getOrNull()

    // ---------- Tanı raporu için maskeleme ----------

    private val KNOWN_WORDS: Set<String> = buildSet {
        addAll(MONTHS.keys)
        addAll(listOf("fotoğraf", "fotoğrafı", "photo", "taken", "on", "at", "video", "çekildi", "çekilen", "tarihinde", "tarih",
            "dikey", "yatay", "kare", "portrait", "landscape", "square", "am", "pm", "öö", "ös", "ekran", "görüntüsü", "screenshot",
            "seçildi", "selected", "seçilmedi", "not", "hareketli", "motion", "panorama", "of", "the", "and", "ve", "ile", "by"))
    }

    /**
     * Tanı raporunda kişisel bilgi taşımamak için: rakamlar ve bilinen tarih/arayüz sözcükleri kalır,
     * diğer her sözcük (yer, kişi, albüm adı) aynı uzunlukta "▢" ile değiştirilir.
     */
    fun mask(text: String?): String {
        if (text == null) return "∅"
        return Regex("\\p{L}+").replace(text.take(160)) { m ->
            if (lower(m.value) in KNOWN_WORDS) m.value else "▢".repeat(m.value.length.coerceAtMost(12))
        }
    }

    // ---------- Tarama planı ----------

    /**
     * Arşivde hangi derinliklere (0 = en yeni, 1 = en eski) atlanacağı. Eşit aralıklı, aramaya göre
     * küçük kaydırmalı; "daha eskiler" isteğinde ilk %35 atlanır.
     */
    fun depths(count: Int, seed: Int, older: Boolean = false): List<Float> {
        require(count in 1..20)
        val lo = if (older) 0.35f else 0f
        val hi = 0.97f
        val step = (hi - lo) / count
        val rnd = Random(seed)
        return List(count) { i -> (lo + step * i + rnd.nextFloat() * step * 0.8f).coerceIn(lo, hi) }
    }
}
