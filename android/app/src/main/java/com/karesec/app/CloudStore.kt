package com.karesec.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.karesec.engine.MediaRef
import com.karesec.engine.ScreenRules
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/** Buluttan alınmış bir karenin uygulama içindeki kopyası. */
@Serializable
data class CloudPick(
    val id: Long, // negatif: MediaStore kimlikleriyle çakışmaz
    val takenMs: Long? = null,
    val addedMs: Long,
    val width: Int,
    val height: Int,
    val origWidth: Int,
    val origHeight: Int,
    val origin: String, // "picker" | "share" | "screen"
    val bytes: Long,
    /** "screen": Google Fotoğraflar'daki erişilebilirlik açıklaması (yeniden bulmak için). */
    val desc: String? = null,
    /** "screen": tarandığı derinlik (0 en yeni, 1 en eski) ve o derinlikteki sayfa. */
    val depth: Float? = null,
    val page: Int? = null,
    /** "screen": küçük resim yerine tam ekran görüntüsü alındı mı? */
    val upgraded: Boolean = false,
)

/**
 * Google Fotoğraflar bulutundaki kareler, Android'in kendi fotoğraf seçicisi (bulut medya
 * sağlayıcısı) veya Google Fotoğraflar uygulamasındaki "Paylaş" ile gelir. Uygulama bu kareleri
 * seçim anında bir kez okur ve yalnız kendi özel klasöründe, en uzun kenarı 2048 piksel olan
 * EXIF'siz bir kopya olarak tutar. Böylece sonraki aramalar izin süresine bağlı kalmaz.
 * Kaynak fotoğraflara dokunulmaz; ağ izni yoktur (indirmeyi sistem/Google Fotoğraflar yapar).
 */
class CloudStore(private val context: Context) {
    companion object {
        const val BUCKET = "Google Fotoğraflar seçimi"
        const val MAX_SIDE = 2048
        const val THUMB = 384
    }

    private val dir = File(context.filesDir, "cloud").apply { mkdirs() }
    private val imgDir = File(dir, "img").apply { mkdirs() }
    private val thumbDir = File(dir, "thumb").apply { mkdirs() }
    private val index = File(dir, "picks.json")
    private val ser = ListSerializer(CloudPick.serializer())
    private val lock = Any()
    private var picks: MutableList<CloudPick> = load()

    private fun load(): MutableList<CloudPick> =
        runCatching { KJson.decodeFromString(ser, index.readText()).toMutableList() }.getOrDefault(mutableListOf())

    /** Toplu kipte (tarama sırasında) her karede bütün dizin yeniden yazılmaz; sonda bir kez yazılır. */
    private var batchDepth = 0
    private var dirty = false

    private fun save() {
        if (batchDepth > 0) { dirty = true; return }
        val tmp = File(dir, "picks.json.tmp")
        tmp.writeText(KJson.encodeToString(ser, picks))
        tmp.renameTo(index)
        dirty = false
    }

    /** Tarama boyunca dizin yazmayı erteler (tarama yüzlerce kare ekler); her begin bir end ister. */
    fun beginBatch() = synchronized(lock) { batchDepth++ }

    fun endBatch() = synchronized(lock) { batchDepth = maxOf(0, batchDepth - 1); if (batchDepth == 0 && dirty) save() }

    /** Ekran karelerinin açıklama dizini: her eklemede listeyi baştan taramamak için. */
    private val byDesc = HashMap<String, Long>()

    fun count(): Int = synchronized(lock) { picks.size }

    fun screenCount(): Int = synchronized(lock) { picks.count { it.origin == "screen" } }

    fun pick(id: Long): CloudPick? = synchronized(lock) { picks.firstOrNull { it.id == id } }

    private var seq = 0

    /**
     * Ekran taramasından gelen küçük resim. Aynı açıklamalı kare zaten varsa eklenmez (önceki
     * taramalar yeniden kullanılır: ikinci taramada daha az kare işlenir). false: zaten vardı.
     */
    fun addScreen(bmp: Bitmap, desc: String, takenMs: Long?, depth: Float, page: Int): Boolean {
        synchronized(lock) {
            if (byDesc.isEmpty()) picks.forEach { p -> if (p.origin == "screen" && p.desc != null) byDesc[p.desc] = p.id }
            val known = byDesc[desc]
            val old = if (known == null) -1 else picks.indexOfFirst { it.id == known }
            if (old >= 0) {
                // Konum bilgisi tazelenir; görüntü (belki tam ekran) korunur.
                picks[old] = picks[old].copy(depth = depth, page = page); save()
                return false
            }
        }
        val id = -(System.currentTimeMillis() * 1000 + (seq++ % 1000))
        file(id).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        // Izgara kesiti zaten küçük resim boyutunda: ikinci kez sıkıştırmak yerine kopyalanır.
        file(id).copyTo(thumbFile(id), overwrite = true)
        synchronized(lock) {
            picks.add(CloudPick(id, takenMs, System.currentTimeMillis(), bmp.width, bmp.height, bmp.width, bmp.height,
                "screen", file(id).length(), desc, depth, page))
            byDesc[desc] = id
            // Havuz sınırsız büyümesin: en eski 2000'den fazlası bırakılır.
            val screens = picks.filter { it.origin == "screen" }
            if (screens.size > 2000) {
                screens.sortedBy { it.addedMs }.take(screens.size - 2000).forEach { o ->
                    picks.remove(o); file(o.id).delete(); thumbFile(o.id).delete(); o.desc?.let { d -> byDesc.remove(d) }
                }
            }
            save()
        }
        return true
    }

    /** Tam ekran görüntüsü küçük resmin yerini alır (küçük resim önizleme için kalır). */
    fun upgrade(id: Long, bmp: Bitmap) {
        val s = MAX_SIDE.toDouble() / max(bmp.width, bmp.height)
        val b = if (s < 1) Bitmap.createScaledBitmap(bmp, max(1, (bmp.width * s).roundToInt()), max(1, (bmp.height * s).roundToInt()), true) else bmp
        file(id).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        if (b !== bmp) b.recycle()
        synchronized(lock) {
            val i = picks.indexOfFirst { it.id == id }
            if (i >= 0) { picks[i] = picks[i].copy(width = b.width, height = b.height, origWidth = b.width, origHeight = b.height, upgraded = true, bytes = file(id).length()); save() }
        }
    }

    fun refs(): List<MediaRef> = synchronized(lock) {
        picks.map {
            // Açıklaması ekran görüntüsü diyen kare, galerideki Screenshots klasörü gibi işaretlenir.
            val path = if (ScreenRules.looksLikeScreenshot(it.desc)) "KareSec/cloud/Screenshots/" else "KareSec/cloud/"
            MediaRef(it.id, it.takenMs, it.addedMs, BUCKET, path, it.width, it.height,
                favorite = false, mime = "image/jpeg", sizeBytes = it.bytes, cloud = true)
        }
    }

    fun file(id: Long) = File(imgDir, "${-id}.jpg")
    private fun thumbFile(id: Long) = File(thumbDir, "${-id}.jpg")

    fun thumbnail(id: Long, size: Int): Bitmap {
        val t = thumbFile(id)
        if (size <= THUMB && t.isFile) return BitmapFactory.decodeFile(t.path) ?: decode(id, size)
        return decode(id, size)
    }

    fun decode(id: Long, maxSide: Int): Bitmap {
        val src = ImageDecoder.createSource(file(id))
        return ImageDecoder.decodeBitmap(src) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val s = maxSide.toDouble() / max(info.size.width, info.size.height)
            if (s < 1) d.setTargetSize(max(1, (info.size.width * s).roundToInt()), max(1, (info.size.height * s).roundToInt()))
        }
    }

    /** Sonuç: eklenen, zaten var olan, okunamayan sayıları. */
    data class ImportResult(val added: Int, val duplicate: Int, val failed: Int)

    /**
     * Seçiciden veya paylaşımdan gelen adresleri okur. Bulutta duran bir karede okuma,
     * dosyayı Google Fotoğraflar'ın (sistemin) indirmesini tetikler; bu nedenle yavaş olabilir.
     */
    fun import(uris: List<Uri>, origin: String, progress: (Int, Int) -> Unit = { _, _ -> }): ImportResult {
        var added = 0; var dup = 0; var failed = 0
        val resolver = context.contentResolver
        uris.forEachIndexed { i, uri ->
            progress(i, uris.size)
            try {
                val taken = takenMs(uri)
                var ow = 0; var oh = 0
                val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { d, info, _ ->
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    ow = info.size.width; oh = info.size.height
                    val s = MAX_SIDE.toDouble() / max(ow, oh)
                    if (s < 1) d.setTargetSize(max(1, (ow * s).roundToInt()), max(1, (oh * s).roundToInt()))
                }
                val known = synchronized(lock) {
                    picks.any { taken != null && it.takenMs == taken && it.origWidth == ow && it.origHeight == oh }
                }
                if (known) { dup++; return@forEachIndexed }
                // Kimlik hiç yeniden kullanılmaz (analiz önbelleği kimliğe bağlı): zaman + sıra.
                val id = -(System.currentTimeMillis() * 1000 + i % 1000)
                file(id).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                val ts = THUMB.toDouble() / max(bmp.width, bmp.height)
                val thumb = if (ts < 1) Bitmap.createScaledBitmap(bmp, max(1, (bmp.width * ts).roundToInt()), max(1, (bmp.height * ts).roundToInt()), true) else bmp
                thumbFile(id).outputStream().use { thumb.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                synchronized(lock) {
                    picks.add(CloudPick(id, taken, System.currentTimeMillis(), bmp.width, bmp.height, ow, oh, origin, file(id).length()))
                    save()
                }
                added++
            } catch (e: Exception) {
                failed++
            }
        }
        progress(uris.size, uris.size)
        return ImportResult(added, dup, failed)
    }

    /** Çekim zamanı: önce seçicinin sütunu ("datetaken"), yoksa EXIF. Bulunamazsa null. */
    private fun takenMs(uri: Uri): Long? {
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val i = c.getColumnIndex("datetaken")
                if (i >= 0 && c.moveToFirst() && !c.isNull(i)) c.getLong(i).takeIf { it > 0 }?.let { return it }
            }
        }
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { s ->
                val exif = ExifInterface(s)
                val raw = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
                raw?.let { SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(it)?.time }
            }
        }.getOrNull()
    }

    fun clear() = synchronized(lock) {
        picks.clear(); byDesc.clear(); save()
        imgDir.listFiles()?.forEach { it.delete() }
        thumbDir.listFiles()?.forEach { it.delete() }
    }
}
