package com.karesec.app

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.karesec.engine.Analyzer
import com.karesec.engine.Item
import com.karesec.engine.Post
import java.io.File
import kotlin.math.roundToInt

/**
 * Dışa aktarma: kırpılmış, en çok 1080 piksel genişlikte JPEG kopyaları üretir.
 * Kaynak fotoğraflar değiştirilmez. EXIF/konum bilgisi kopyalara yazılmaz.
 * Instagram'a otomatik paylaşım yapılmaz; Android paylaşım menüsü açılır, seçimi kullanıcı yapar.
 */
class Exporter(private val context: Context, private val lib: MediaLibrary) {
    companion object {
        val RATIOS = mapOf("4:5" to 0.8, "1:1" to 1.0)
        const val WIDTH = 1080
    }

    /** Kırpma kutusu (piksel): ayrıntı analizindeki odak noktasına göre. */
    fun cropRect(bw: Int, bh: Int, item: Item?, crop: String): IntArray {
        val ratio = RATIOS[crop] ?: return intArrayOf(0, 0, bw, bh)
        val f = item?.detail?.focus
        return Analyzer.cropBox(bw, bh, ratio, f?.get(0)?.toDouble() ?: 0.5, f?.get(1)?.toDouble() ?: 0.5)
    }

    fun render(item: Item, crop: String): Bitmap {
        val full = lib.decode(item.id, 2160)
        val r = cropRect(full.width, full.height, item, crop)
        val cut = Bitmap.createBitmap(full, r[0], r[1], r[2], r[3])
        if (cut.width <= WIDTH) return cut // büyütme yok
        val h = (cut.height * WIDTH.toDouble() / cut.width).roundToInt()
        return Bitmap.createScaledBitmap(cut, WIDTH, h, true)
    }

    private fun files(post: Post, items: Map<Long, Item>): List<File> {
        val dir = File(context.cacheDir, "share/${post.id}")
        dir.deleteRecursively()
        dir.mkdirs()
        return post.ids.mapIndexed { i, id ->
            val f = File(dir, "%02d.jpg".format(i + 1))
            f.outputStream().use { render(items.getValue(id), post.crop).compress(Bitmap.CompressFormat.JPEG, 92, it) }
            f
        }
    }

    /** Paylaşım menüsü için Intent (sıra korunarak). */
    fun shareIntent(post: Post, items: Map<Long, Item>): Intent {
        val uris = ArrayList<Uri>(files(post, items).map { FileProvider.getUriForFile(context, "${context.packageName}.files", it) })
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/jpeg"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newUri(context.contentResolver, "KareSeç", uris[0]).also { c ->
                uris.drop(1).forEach { c.addItem(ClipData.Item(it)) }
            }
        }
        return Intent.createChooser(send, "Gönderiyi paylaş")
    }

    /** Kopyaları Resimler/KareSeç klasörüne yazar (yeni dosyalar; kaynaklara dokunulmaz). */
    fun saveToGallery(post: Post, items: Map<Long, Item>): Int {
        val resolver = context.contentResolver
        var n = 0
        post.ids.forEachIndexed { i, id ->
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "KareSec_${post.id}_%02d.jpg".format(i + 1))
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/KareSeç")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@forEachIndexed
            resolver.openOutputStream(uri)?.use { render(items.getValue(id), post.crop).compress(Bitmap.CompressFormat.JPEG, 92, it) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            n++
        }
        return n
    }
}
