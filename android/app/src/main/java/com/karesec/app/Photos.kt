package com.karesec.app

import android.graphics.Bitmap
import com.karesec.engine.Library
import com.karesec.engine.MediaRef
import com.karesec.engine.Rgb
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Motorun gördüğü tek kitaplık: telefondaki galeri (pozitif kimlik) + buluttan alınmış
 * kareler (negatif kimlik). Galeri izni yoksa yalnız bulut kareleri kullanılır.
 *
 * Ekran taramasıyla gelen bir kare için ayrıntı istendiğinde ve [screen] etkinse, sürücü kareyi
 * Google Fotoğraflar'da tam ekran açıp görüntüsünü alır (aşama 2). Olmazsa küçük resim kullanılır.
 */
class Photos(val gallery: MediaLibrary, val cloud: CloudStore, private val galleryAllowed: () -> Boolean) : Library {

    /** Aşama 2 denetimi: yalnız kullanıcı başlattığı bir aramada açılır. */
    class Screen {
        val active = AtomicBoolean(false)
        val cancel = AtomicBoolean(false)
        val captured = AtomicInteger(0)
        val missed = AtomicInteger(0)
        @Volatile var stopped: String? = null
        fun reset() { captured.set(0); missed.set(0); stopped = null; cancel.set(false) }
    }

    val screen = Screen()

    override fun list(): List<MediaRef> {
        val local = if (galleryAllowed()) runCatching { gallery.list() }.getOrDefault(emptyList()) else emptyList()
        return local + cloud.refs()
    }

    override fun preview(ref: MediaRef): Rgb = MediaLibrary.toRgb(thumbnail(ref.id, 256), recycle = true)

    override fun detail(ref: MediaRef): Rgb {
        if (ref.id < 0) captureIfNeeded(ref.id)
        return MediaLibrary.toRgb(decode(ref.id, 1024), recycle = true)
    }

    /**
     * Ekran taramasından gelen karenin Google Fotoğraflar'daki yeri (dönem ve sayfa). Motor yakın
     * ayrıntıları art arda ister; sürücü baştan atlamak yerine birkaç sayfa kaydırır.
     */
    override fun locality(ref: MediaRef): Double? {
        if (ref.id >= 0) return null
        val p = cloud.pick(ref.id) ?: return null
        if (p.origin != "screen" || p.upgraded) return null
        return (p.depth ?: 0f) * 10_000.0 + (p.page ?: 0)
    }

    private fun captureIfNeeded(id: Long) {
        if (!screen.active.get() || screen.stopped != null || screen.cancel.get()) return
        val p = cloud.pick(id) ?: return
        if (p.origin != "screen" || p.upgraded || p.desc == null) return
        val driver = PhotosDriver.instance ?: run { screen.stopped = "Erişilebilirlik hizmeti kapalı."; return }
        try {
            val bmp = runBlocking { withTimeoutOrNull(20_000) { driver.capture(p.desc, p.depth ?: 0f, p.page ?: 0) { screen.cancel.get() } } }
            if (bmp != null) { cloud.upgrade(id, bmp); bmp.recycle(); screen.captured.incrementAndGet() } else screen.missed.incrementAndGet()
        } catch (e: PhotosDriver.Stop) {
            screen.stopped = e.message
        } catch (e: Exception) {
            screen.missed.incrementAndGet()
        }
    }

    fun thumbnail(id: Long, size: Int): Bitmap = if (id < 0) cloud.thumbnail(id, size) else gallery.thumbnail(id, size)

    fun decode(id: Long, maxSide: Int): Bitmap = if (id < 0) cloud.decode(id, maxSide) else gallery.decode(id, maxSide)
}
