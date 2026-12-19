package com.karesec.app

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import com.karesec.engine.Library
import com.karesec.engine.MediaRef
import com.karesec.engine.Rgb
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Telefondaki fotoğraflar (MediaStore). Yalnızca OKUR: silme, taşıma veya
 * değiştirme işlevi yoktur. Bulutta duran ve telefona inmemiş Google Fotoğraflar
 * kareleri MediaStore'da bulunmaz (docs/DECISIONS.md).
 */
class MediaLibrary(private val context: Context) : Library {
    private val resolver get() = context.contentResolver

    fun uri(id: Long): Uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)

    override fun list(): List<MediaRef> {
        val cols = arrayListOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Images.Media.RELATIVE_PATH,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.ORIENTATION,
            MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.SIZE,
        )
        val hasFav = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        if (hasFav) cols.add(MediaStore.MediaColumns.IS_FAVORITE)
        val out = ArrayList<MediaRef>()
        resolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cols.toTypedArray(), null, null,
            MediaStore.Images.Media.DATE_ADDED + " DESC",
        )?.use { c ->
            val iId = c.getColumnIndexOrThrow(cols[0])
            val iTaken = c.getColumnIndexOrThrow(cols[1])
            val iAdded = c.getColumnIndexOrThrow(cols[2])
            val iBucket = c.getColumnIndexOrThrow(cols[3])
            val iPath = c.getColumnIndexOrThrow(cols[4])
            val iW = c.getColumnIndexOrThrow(cols[5])
            val iH = c.getColumnIndexOrThrow(cols[6])
            val iO = c.getColumnIndexOrThrow(cols[7])
            val iMime = c.getColumnIndexOrThrow(cols[8])
            val iSize = c.getColumnIndexOrThrow(cols[9])
            val iFav = if (hasFav) c.getColumnIndexOrThrow(cols[10]) else -1
            while (c.moveToNext()) {
                val taken = if (c.isNull(iTaken)) null else c.getLong(iTaken).takeIf { it > 0 }
                val o = if (c.isNull(iO)) 0 else c.getInt(iO)
                var w = c.getInt(iW)
                var h = c.getInt(iH)
                if (o == 90 || o == 270) { val t = w; w = h; h = t }
                out.add(
                    MediaRef(
                        id = c.getLong(iId),
                        takenMs = taken,
                        addedMs = c.getLong(iAdded) * 1000,
                        bucket = c.getString(iBucket),
                        relPath = c.getString(iPath),
                        width = w,
                        height = h,
                        favorite = iFav >= 0 && c.getInt(iFav) == 1,
                        mime = c.getString(iMime),
                        sizeBytes = c.getLong(iSize),
                    ),
                )
            }
        }
        return out
    }

    override fun preview(ref: MediaRef): Rgb = toRgb(thumbnail(ref.id, 256), recycle = true)

    override fun detail(ref: MediaRef): Rgb = toRgb(decode(ref.id, 1024), recycle = true)

    fun thumbnail(id: Long, size: Int): Bitmap = resolver.loadThumbnail(uri(id), Size(size, size), null)

    /** En uzun kenarı en çok [maxSide] olacak şekilde çözer (EXIF yönü uygulanır). */
    fun decode(id: Long, maxSide: Int): Bitmap {
        val src = ImageDecoder.createSource(resolver, uri(id))
        return ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width
            val h = info.size.height
            val s = maxSide.toDouble() / max(w, h)
            if (s < 1) decoder.setTargetSize(max(1, (w * s).roundToInt()), max(1, (h * s).roundToInt()))
        }
    }

    companion object {
        /** [recycle]: görüntü yalnız bu çağrı için çözüldüyse piksel kopyasından sonra bırakılır. */
        fun toRgb(b0: Bitmap, recycle: Boolean = false): Rgb {
            val b = if (b0.config == Bitmap.Config.ARGB_8888) b0 else b0.copy(Bitmap.Config.ARGB_8888, false)
            val px = IntArray(b.width * b.height)
            b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
            val out = Rgb(b.width, b.height, px)
            if (b !== b0) b.recycle()
            if (recycle) b0.recycle()
            return out
        }
    }
}
