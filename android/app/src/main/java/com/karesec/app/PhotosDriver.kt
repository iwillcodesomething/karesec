package com.karesec.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.annotation.RequiresApi
import com.karesec.engine.ScreenRules
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZoneId
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.min

/**
 * Google Fotoğraflar uygulamasını kullanıcının yerine kaydıran ve ekranda zaten görünen kareleri
 * okuyan erişilebilirlik hizmeti. Ağ isteği yapmaz, parola veya çerez görmez; Google sunucusuyla
 * konuşan yine Google Fotoğraflar'ın kendisidir.
 *
 * Güvenlik sınırı (bkz. ScreenRules): yalnız kareye dokunma, ızgarayı kaydırma, kaydırma çubuğunu
 * sürükleme, alt sekmedeki "Fotoğraflar" ve geri. Sil/arşiv/düzenle/taşı/paylaş vb. yazan hiçbir
 * öğeye dokunmaz. Beklenmeyen bir ekranda durur ve nedenini söyler.
 */
class PhotosDriver : AccessibilityService() {

    companion object {
        @Volatile var instance: PhotosDriver? = null
            private set

        fun enabled(ctx: Context): Boolean {
            val s = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            val me = ComponentName(ctx, PhotosDriver::class.java)
            return s.split(':').any { ComponentName.unflattenFromString(it) == me }
        }

        const val PREFS = "driver"
        private val SELECTION = Regex("(\\d+)\\s*(seçildi|öğe seçildi|selected)", RegexOption.IGNORE_CASE)
    }

    /** Sürücüyü durduran, kullanıcıya gösterilecek neden. */
    class Stop(message: String) : Exception(message)

    data class Tile(val desc: String, val rect: Rect, val node: AccessibilityNodeInfo)

    /** Bir tarama sayfasından kesilmiş kare. */
    class Crop(val bitmap: Bitmap, val desc: String, val takenMs: Long?, val depth: Float, val page: Int)

    private val mutex = Mutex()
    private var lastShot = 0L
    /** Sürücünün bildiği son konum: (derinlik, sayfa). Aynı yere tekrar atlamamak için. */
    private var position: Pair<Float, Int>? = null
    /** Kaydırma çubuğu çalıştı mı? null: henüz denenmedi. */
    var scrubberWorks: Boolean? = null
        private set

    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: Intent?): Boolean { instance = null; return super.onUnbind(intent) }
    override fun onDestroy() { instance = null; super.onDestroy() }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    // ---------- Ekran bilgisi ----------

    private fun metrics(): DisplayMetrics {
        val d = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        return DisplayMetrics().also { @Suppress("DEPRECATION") d.getRealMetrics(it) }
    }

    private fun fgPackage(): String? = rootInActiveWindow?.packageName?.toString()

    private fun requirePhotos() {
        val p = fgPackage()
        if (p != ScreenRules.PHOTOS_PACKAGE) {
            throw Stop(if (p == null) "Google Fotoğraflar ekranı okunamadı (başka bir pencere öne geçmiş olabilir)."
            else "Beklenmeyen ekran: $p. Güvenlik için durdum; Google Fotoğraflar'a dönüp tekrar dene.")
        }
    }

    private fun allNodes(limit: Int = 4000): List<AccessibilityNodeInfo> {
        val root = rootInActiveWindow ?: return emptyList()
        val out = ArrayList<AccessibilityNodeInfo>()
        val queue = ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
        while (queue.isNotEmpty() && out.size < limit) {
            val n = queue.removeFirst()
            out += n
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return out
    }

    private fun label(n: AccessibilityNodeInfo): String =
        listOfNotNull(n.text?.toString(), n.contentDescription?.toString()).joinToString(" ").trim()

    private fun rect(n: AccessibilityNodeInfo) = Rect().also { n.getBoundsInScreen(it) }

    private fun clickable(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = n
        repeat(3) {
            val c = cur ?: return null
            if (c.isClickable) return c
            cur = c.parent
        }
        return null
    }

    /** Ekranda tam görünen, önü bir düğmeyle kapanmamış fotoğraf kareleri. */
    fun tiles(): List<Tile> {
        val m = metrics()
        val nodes = allNodes()
        val found = ArrayList<Tile>()
        val obstacles = ArrayList<Rect>()
        val screenArea = m.widthPixels.toLong() * m.heightPixels
        for (n in nodes) {
            if (n.packageName?.toString() != ScreenRules.PHOTOS_PACKAGE || !n.isVisibleToUser) continue
            val r = rect(n)
            val desc = n.contentDescription?.toString()
            if (ScreenRules.isTile(r.left, r.top, r.right, r.bottom, m.widthPixels, desc)) {
                val c = clickable(n) ?: continue
                found += Tile(desc!!, r, c)
            } else if (n.isClickable && r.width().toLong() * r.height() < screenArea / 4) {
                obstacles += r
            }
        }
        val status = (24 * m.density).toInt()
        return found.filter { t ->
            val r = t.rect
            r.top >= status && r.bottom <= m.heightPixels && r.left >= 0 && r.right <= m.widthPixels &&
                obstacles.none { o -> overlap(o, r) > 0.03 * r.width() * r.height() && !o.contains(r) && !r.contains(o) }
        }.distinctBy { it.desc + it.rect.toShortString() }
    }

    private fun overlap(a: Rect, b: Rect): Long {
        val w = min(a.right, b.right) - max(a.left, b.left)
        val h = min(a.bottom, b.bottom) - max(a.top, b.top)
        return if (w > 0 && h > 0) w.toLong() * h else 0
    }

    private fun inSelection(): Boolean = allNodes().any { n -> n.text?.let { SELECTION.containsMatchIn(it) } == true }

    // ---------- İzin verilen eylemler ----------

    /** Tek dokunma kapısı: Google Fotoğraflar'a ait, yasaklı yazı taşımayan öğe. */
    private fun safeClick(n: AccessibilityNodeInfo, allowTile: Boolean = false): Boolean {
        if (n.packageName?.toString() != ScreenRules.PHOTOS_PACKAGE) throw Stop("Güvenlik: başka uygulamaya ait öğeye dokunulmadı.")
        var cur: AccessibilityNodeInfo? = n
        repeat(4) {
            val c = cur ?: return@repeat
            val l = label(c)
            val isTileLabel = allowTile && c == n && ScreenRules.parseDate(l, ZoneId.systemDefault()) != null
            if (!isTileLabel && ScreenRules.denied(l)) throw Stop("Güvenlik: \"${ScreenRules.mask(l)}\" yazan öğeye dokunulmadı.")
            cur = c.parent
        }
        return n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun back() {
        requirePhotos()
        performGlobalAction(GLOBAL_ACTION_BACK)
    }

    private fun gridScrollable(): AccessibilityNodeInfo? = allNodes()
        .filter { it.packageName?.toString() == ScreenRules.PHOTOS_PACKAGE && it.isScrollable && it.isVisibleToUser }
        .maxByOrNull { val r = rect(it); r.width().toLong() * r.height() }

    private fun scroll(forward: Boolean): Boolean {
        requirePhotos()
        val g = gridScrollable() ?: return false
        return g.performAction(if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
    }

    private suspend fun drag(x: Float, y0: Float, y1: Float, ms: Long): Boolean = suspendCancellableCoroutine { c ->
        val path = Path().apply { moveTo(x, y0); lineTo(x, y1) }
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build()
        val ok = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) { if (c.isActive) c.resume(true) }
            override fun onCancelled(d: GestureDescription?) { if (c.isActive) c.resume(false) }
        }, null)
        if (!ok && c.isActive) c.resume(false)
    }

    /** Izgara görünene ve kareler oturana kadar bekler; seçim kipine girildiyse çıkar. */
    private suspend fun settle(timeoutMs: Long = 3000): List<Tile> {
        val until = System.currentTimeMillis() + timeoutMs
        var prev: Set<String> = emptySet()
        var stable = 0
        var last: List<Tile> = emptyList()
        while (System.currentTimeMillis() < until) {
            requirePhotos()
            last = tiles()
            val now = last.map { it.desc }.toSet()
            if (now.isNotEmpty() && now == prev) { if (++stable >= 2) break } else stable = 0
            prev = now
            delay(180)
        }
        if (inSelection()) { back(); delay(400); throw Stop("Google Fotoğraflar seçim kipine geçmişti; hiçbir şey yapılmadan çıkıldı. Tekrar dene.") }
        return last
    }

    // ---------- Gezinme ----------

    suspend fun openPhotos() {
        if (fgPackage() == ScreenRules.PHOTOS_PACKAGE) return
        val i = packageManager.getLaunchIntentForPackage(ScreenRules.PHOTOS_PACKAGE)
            ?: throw Stop("Google Fotoğraflar uygulaması bu telefonda bulunamadı.")
        startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val until = System.currentTimeMillis() + 6000
        while (System.currentTimeMillis() < until) { if (fgPackage() == ScreenRules.PHOTOS_PACKAGE) { delay(800); position = null; return }; delay(200) }
        throw Stop("Google Fotoğraflar açılmadı.")
    }

    fun bringBack() {
        startActivity(Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }

    /** Izgaranın başına: alt sekmedeki "Fotoğraflar"a dokunmak, yoksa geri kaydırmak. */
    private suspend fun toTop() {
        requirePhotos()
        val tab = allNodes().firstOrNull { it.packageName?.toString() == ScreenRules.PHOTOS_PACKAGE && it.isVisibleToUser && ScreenRules.isPhotosTab(label(it)) }
        val c = tab?.let { clickable(it) }
        if (c != null) {
            safeClick(c); delay(500)
            if (!c.isSelected) { safeClick(c); delay(500) } // sekmeye ilk dokunuş sekmeyi açar, ikincisi başa döndürür
        } else {
            var n = 0
            while (n++ < 60 && scroll(false)) delay(120)
        }
        delay(400)
        if (settle().isEmpty()) throw Stop("Google Fotoğraflar'da fotoğraf ızgarası bulunamadı. Uygulamanın ana \"Fotoğraflar\" sekmesini açık bırakıp tekrar dene.")
    }

    private fun medianDate(t: List<Tile>): Long? =
        t.mapNotNull { ScreenRules.parseDate(it.desc, ZoneId.systemDefault()) }.sorted().let { if (it.isEmpty()) null else it[it.size / 2] }

    /**
     * Arşivde [fraction] derinliğine atlar. Kaydırma çubuğu sürüklenir; çalışmazsa sessizce veri
     * harcamamak için atlanmaz ve false döner (çağıran yalnız ardışık sayfaları tarar).
     */
    private suspend fun jump(fraction: Float): Boolean {
        toTop()
        if (fraction <= 0.01f) { position = 0f to 0; return true }
        if (scrubberWorks == false) return false
        scroll(true); delay(350)
        val before = settle()
        val beforeSet = before.map { it.desc }.toSet()
        val beforeDate = medianDate(before)
        val m = metrics()
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val starts = listOf(prefs.getFloat("scrubStart", 0.16f), 0.12f, 0.2f, 0.26f).distinct()
        val x = m.widthPixels - 14 * m.density
        for (s in starts) {
            val y0 = m.heightPixels * s
            val y1 = y0 + (m.heightPixels * 0.84f - y0) * fraction
            drag(x, y0, y1, 650)
            delay(900)
            val after = settle()
            val afterDate = medianDate(after)
            val moved = after.isNotEmpty() && after.none { it.desc in beforeSet } &&
                (beforeDate == null || afterDate == null || afterDate < beforeDate)
            if (moved) {
                scrubberWorks = true
                prefs.edit().putFloat("scrubStart", s).apply()
                position = fraction to 0
                return true
            }
            if (after.any { it.desc in beforeSet }) continue
        }
        scrubberWorks = false
        toTop()
        return false
    }

    // ---------- Ekran görüntüsü ----------

    @RequiresApi(30)
    private suspend fun shotOnce(): Bitmap = suspendCancellableCoroutine { c ->
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(r: ScreenshotResult) {
                val hb = r.hardwareBuffer
                val b = Bitmap.wrapHardwareBuffer(hb, r.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                hb.close()
                if (!c.isActive) return
                if (b != null) c.resume(b) else c.resumeWithException(Stop("Ekran görüntüsü okunamadı."))
            }
            override fun onFailure(code: Int) { if (c.isActive) c.resumeWithException(ShotFailed(code)) }
        })
    }

    private class ShotFailed(val code: Int) : Exception("ekran görüntüsü hatası $code")

    suspend fun screenshot(): Bitmap {
        if (Build.VERSION.SDK_INT < 30) throw Stop("Ekran okuma Android 11 ve üstünde çalışır.")
        repeat(4) { attempt ->
            val wait = 380 - (System.currentTimeMillis() - lastShot)
            if (wait > 0) delay(wait)
            try {
                return shotOnce().also { lastShot = System.currentTimeMillis() }
            } catch (e: ShotFailed) {
                lastShot = System.currentTimeMillis()
                if (e.code != ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT || attempt == 3) {
                    throw Stop("Ekran görüntüsü alınamadı (kod ${e.code}). Erişilebilirlik izni kapanmış olabilir.")
                }
            }
        }
        throw Stop("Ekran görüntüsü alınamadı.")
    }

    /** Kesit her zaman ayrı bir kopyadır (tam ekran görüntüsü ayrıca bırakılabilsin). */
    private fun crop(shot: Bitmap, r: Rect): Bitmap? {
        val x = r.left.coerceIn(0, shot.width - 1); val y = r.top.coerceIn(0, shot.height - 1)
        val w = min(r.width(), shot.width - x); val h = min(r.height(), shot.height - y)
        if (w < 32 || h < 32) return null
        val c = Bitmap.createBitmap(shot, x, y, w, h)
        return if (c === shot) shot.copy(Bitmap.Config.ARGB_8888, false) else c
    }

    /** Küçük resim henüz yüklenmemişse (düz gri/boş) true. */
    private fun placeholder(b: Bitmap): Boolean {
        val s = Bitmap.createScaledBitmap(b, 16, 16, true)
        var sum = 0.0; var sq = 0.0
        for (yy in 0 until 16) for (xx in 0 until 16) {
            val p = s.getPixel(xx, yy)
            val l = 0.299 * ((p shr 16) and 255) + 0.587 * ((p shr 8) and 255) + 0.114 * (p and 255)
            sum += l; sq += l * l
        }
        if (s !== b) s.recycle()
        val mean = sum / 256
        return sq / 256 - mean * mean < 16.0
    }

    // ---------- Aşama 1: önizleme taraması ----------

    /**
     * Her derinlikte [pages] sayfa tarar ve görünen kareleri keser. Kaydırma çubuğu çalışmazsa
     * yalnız en yeni ardışık sayfalar taranır (veri harcamamak için uzun kaydırma yapılmaz).
     */
    suspend fun scan(
        depths: List<Float>, pages: Int, cancelled: () -> Boolean,
        progress: (String) -> Unit, onCrop: (Crop) -> Unit,
    ): String = mutex.withLock {
        openPhotos()
        val seen = HashSet<String>()
        var crops = 0
        var contiguous = false
        for ((i, f) in depths.withIndex()) {
            if (cancelled()) throw Stop("Durduruldu.")
            progress("Derinlik ${i + 1}/${depths.size}")
            if (!contiguous) {
                if (!jump(f)) {
                    contiguous = true
                    toTop()
                }
            }
            for (p in 0 until pages) {
                if (cancelled()) throw Stop("Durduruldu.")
                var tiles = settle()
                var shot = screenshot()
                var cut = tiles.mapNotNull { t -> crop(shot, t.rect)?.let { t to it } }
                if (cut.count { placeholder(it.second) } > cut.size / 3) {
                    cut.forEach { it.second.recycle() }; shot.recycle()
                    delay(900); tiles = settle(); shot = screenshot()
                    cut = tiles.mapNotNull { t -> crop(shot, t.rect)?.let { t to it } }
                }
                // Tam ekran görüntüsü (~10 MB) kesitler alınınca bırakılır; büyük arşivde bellek birikmesin.
                shot.recycle()
                for ((t, b) in cut) {
                    try {
                        if (!seen.add(t.desc) || placeholder(b)) continue
                        val d = if (contiguous) 0f else f
                        val page = if (contiguous) i * pages + p else p
                        onCrop(Crop(b, t.desc, ScreenRules.parseDate(t.desc, ZoneId.systemDefault()), d, page))
                        crops++
                    } finally { b.recycle() } // onCrop kareyi diske yazıp hemen döner; kesit tutulmaz
                }
                progress("Derinlik ${i + 1}/${depths.size}: $crops kare okundu")
                if (!scroll(true)) break
                delay(450)
                position = position?.let { it.first to it.second + 1 }
            }
        }
        if (contiguous) "Kaydırma çubuğu kullanılamadı; veri harcamamak için yalnız en yeni ${depths.size * pages} sayfa tarandı ($crops kare)."
        else "$crops kare ${depths.size} farklı dönemden okundu."
    }

    // ---------- Aşama 2: tam ekran ayrıntı ----------

    /**
     * Aşama 1'de okunan bir kareyi yeniden bulur, tam ekran açar, görüntüyü alır ve geri döner.
     * Bulamazsa null (motor küçük kesiti kullanır).
     */
    suspend fun capture(desc: String, depth: Float, page: Int, cancelled: () -> Boolean): Bitmap? = mutex.withLock {
        if (cancelled()) return null
        openPhotos()
        val here = position
        if (here != depth to page) {
            val diff = if (here != null && here.first == depth) page - here.second else Int.MAX_VALUE
            if (diff in -2..6) {
                // Aynı dönemdeyiz: baştan atlamak (~4 sn) yerine birkaç sayfa kaydırmak yeter.
                repeat(kotlin.math.abs(diff)) { if (!scroll(diff > 0)) { position = null; return null }; delay(350) }
            } else {
                if (depth > 0.01f) { if (!jump(depth)) return null } else toTop()
                repeat(page) { if (!scroll(true)) return null; delay(350) }
            }
            position = depth to page
        }
        var tile = settle().firstOrNull { it.desc == desc }
        if (tile == null) {
            // Arşive yeni kare eklenmişse konum biraz kaymış olabilir: bir ileri, iki geri bak.
            for (fwd in listOf(true, false, false)) {
                if (!scroll(fwd)) continue
                delay(350)
                position = position?.let { it.first to it.second + if (fwd) 1 else -1 }
                tile = settle().firstOrNull { it.desc == desc }
                if (tile != null) break
            }
        }
        val t = tile ?: return null
        safeClick(t.node, allowTile = true)
        // Görüntüleyici açılınca ızgara kareleri kaybolur.
        val until = System.currentTimeMillis() + 3000
        while (System.currentTimeMillis() < until && tiles().isNotEmpty()) delay(150)
        requirePhotos()
        if (tiles().isNotEmpty()) return null
        delay(1300) // yüksek çözünürlüklü görüntünün yüklenmesi için
        val shot = screenshot()
        val out = viewerCrop(shot)
        if (out !== shot) shot.recycle()
        back()
        delay(500)
        if (settle(2500).isEmpty()) { back(); delay(500); position = null }
        out
    }

    /** Görüntüleyicideki üst/alt düğme şeritlerini ve siyah kenarları kırpar. */
    private fun viewerCrop(shot: Bitmap): Bitmap? {
        val h = shot.height
        var top = 0; var bottom = h
        for (n in allNodes()) {
            if (n.packageName?.toString() != ScreenRules.PHOTOS_PACKAGE || !n.isVisibleToUser || !n.isClickable) continue
            val r = rect(n)
            if (r.height() > h / 4) continue
            if (r.bottom < h * 0.25) top = max(top, r.bottom)
            if (r.top > h * 0.7) bottom = min(bottom, r.top)
        }
        if (bottom - top < h / 3) { top = 0; bottom = h }
        val band = Bitmap.createBitmap(shot, 0, top, shot.width, bottom - top)
        val out = trimDark(band)
        if (band !== shot && band !== out) band.recycle()
        return out
    }

    private fun trimDark(b: Bitmap): Bitmap? {
        val w = b.width; val h = b.height
        fun rowDark(y: Int): Boolean { var mx = 0; var x = 0; while (x < w) { mx = max(mx, lum(b.getPixel(x, y))); x += 8 }; return mx < 28 }
        fun colDark(x: Int, y0: Int, y1: Int): Boolean { var mx = 0; var y = y0; while (y < y1) { mx = max(mx, lum(b.getPixel(x, y))); y += 8 }; return mx < 28 }
        var y0 = 0; while (y0 < h - 1 && rowDark(y0)) y0 += 2
        var y1 = h - 1; while (y1 > y0 && rowDark(y1)) y1 -= 2
        var x0 = 0; while (x0 < w - 1 && colDark(x0, y0, y1)) x0 += 2
        var x1 = w - 1; while (x1 > x0 && colDark(x1, y0, y1)) x1 -= 2
        if (x1 - x0 < 64 || y1 - y0 < 64) return null
        return Bitmap.createBitmap(b, x0, y0, x1 - x0 + 1, y1 - y0 + 1)
    }

    private fun lum(p: Int) = (299 * ((p shr 16) and 255) + 587 * ((p shr 8) and 255) + 114 * (p and 255)) / 1000

    // ---------- M0: tanı ----------

    /**
     * Google Fotoğraflar ekranını okur ve kişisel bilgi taşımayan bir rapor üretir: kare sayısı,
     * maskelenmiş açıklama örnekleri, tarih okuma oranı, kaydırma çubuğu denemesi, düğme kimlikleri.
     */
    suspend fun probe(): String = mutex.withLock {
        val sb = StringBuilder()
        val m = metrics()
        sb.appendLine("KareSeç tanı raporu (kişisel adlar maskelendi)")
        sb.appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}")
        sb.appendLine("Ekran: ${m.widthPixels}x${m.heightPixels}, yoğunluk ${m.density}")
        val gp = runCatching { packageManager.getPackageInfo(ScreenRules.PHOTOS_PACKAGE, 0).versionName }.getOrNull()
        sb.appendLine("Google Fotoğraflar sürümü: ${gp ?: "bulunamadı"}")
        try {
            openPhotos()
            toTop()
            val tiles = settle()
            val nodes = allNodes()
            sb.appendLine("Düğüm sayısı: ${nodes.size}; görünen kare: ${tiles.size}")
            val zone = ZoneId.systemDefault()
            val parsed = tiles.count { ScreenRules.parseDate(it.desc, zone) != null }
            sb.appendLine("Tarihi okunan kare: $parsed/${tiles.size}")
            sb.appendLine("Kare örnekleri:")
            tiles.take(12).forEach { t ->
                sb.appendLine("  [${t.rect.width()}x${t.rect.height()}] ${ScreenRules.mask(t.desc)} -> ${if (ScreenRules.parseDate(t.desc, zone) != null) "tarih okundu" else "tarih okunamadı"}")
            }
            sb.appendLine("Kaydırılabilir alan: ${nodes.count { it.isScrollable }}")
            val ids = nodes.filter { it.isClickable && it.isVisibleToUser }
                .map { "${it.viewIdResourceName?.substringAfter(":id/") ?: "-"} \"${ScreenRules.mask(label(it))}\"" }
                .distinct().take(30)
            sb.appendLine("Dokunulabilir öğeler (kimlik + maskeli yazı):")
            ids.forEach { sb.appendLine("  $it") }
            val shotOk = runCatching { screenshot().let { "${it.width}x${it.height}" } }
            sb.appendLine("Ekran görüntüsü: ${shotOk.getOrElse { "alınamadı (${it.message})" }}")
            scrubberWorks = null
            val jumped = jump(0.5f)
            val deep = if (jumped) settle() else emptyList()
            sb.appendLine("Derine atlama (kaydırma çubuğu): ${if (jumped) "çalıştı" else "çalışmadı"}")
            if (jumped) deep.take(3).forEach { sb.appendLine("  derin örnek: ${ScreenRules.mask(it.desc)}") }
            toTop()
            sb.appendLine("Sonuç: ${if (tiles.size >= 12 && parsed * 2 >= tiles.size) "M0 çıkış testi geçti" else "M0 çıkış testi geçmedi"}")
        } catch (e: Stop) {
            sb.appendLine("Durdu: ${e.message}")
        }
        sb.toString()
    }
}
