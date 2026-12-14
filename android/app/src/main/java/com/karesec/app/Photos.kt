package com.karesec.app

import android.graphics.Bitmap
import com.karesec.engine.Library
import com.karesec.engine.MediaRef
import com.karesec.engine.Rgb

/**
 * Motorun gördüğü tek kitaplık: telefondaki galeri (pozitif kimlik) + buluttan alınmış
 * kareler (negatif kimlik). Galeri izni yoksa yalnız bulut kareleri kullanılır.
 */
class Photos(val gallery: MediaLibrary, val cloud: CloudStore, private val galleryAllowed: () -> Boolean) : Library {
    override fun list(): List<MediaRef> {
        val local = if (galleryAllowed()) runCatching { gallery.list() }.getOrDefault(emptyList()) else emptyList()
        return local + cloud.refs()
    }

    override fun preview(ref: MediaRef): Rgb = MediaLibrary.toRgb(thumbnail(ref.id, 256))

    override fun detail(ref: MediaRef): Rgb = MediaLibrary.toRgb(decode(ref.id, 1024))

    fun thumbnail(id: Long, size: Int): Bitmap = if (id < 0) cloud.thumbnail(id, size) else gallery.thumbnail(id, size)

    fun decode(id: Long, maxSide: Int): Bitmap = if (id < 0) cloud.decode(id, maxSide) else gallery.decode(id, maxSide)
}
