package com.karesec.app

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.karesec.engine.Editor
import com.karesec.engine.Feedback
import com.karesec.engine.Item
import com.karesec.engine.Metrics
import com.karesec.engine.NoVision
import com.karesec.engine.Post
import com.karesec.engine.Prefs
import com.karesec.engine.Request
import com.karesec.engine.Search
import com.karesec.engine.Session
import com.karesec.engine.Style
import com.karesec.engine.Taste
import com.karesec.engine.Vision
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean

enum class Access { FULL, PARTIAL, NONE }

/** Arayüze verilen değişmez görüntü: yalnız önerilerdeki kareler kopyalanır. */
data class Snapshot(
    val posts: List<Post> = emptyList(),
    val items: Map<Long, Item> = emptyMap(),
    val status: String = "new",
    val phase: String = "",
    val previews: Int = 0,
    val details: Int = 0,
    val budgetPreviews: Int = 0,
    val budgetDetails: Int = 0,
    val reused: Int = 0,
    val libraryCount: Int = 0,
    val eligibleCount: Int = 0,
    val request: Request = Request(),
) {
    val running get() = status == "running"

    companion object {
        fun of(s: Session): Snapshot {
            val ids = s.posts.flatMap { it.ids }.toSet()
            val items = ids.mapNotNull { id -> s.items[id]?.let { id to it.copy() } }.toMap()
            return Snapshot(s.posts, items, s.status, s.phase, s.previews, s.details, s.budgetPreviews, s.budgetDetails,
                s.reused, s.libraryCount, s.eligibleCount, s.request)
        }
    }
}

class KareViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx = app.applicationContext
    private val store = JsonStore(ctx.filesDir)
    private val db = AnalysisDb(ctx)
    val cloud = CloudStore(ctx)
    val library = Photos(MediaLibrary(ctx), cloud) { access != Access.NONE }
    val exporter = Exporter(ctx, library)

    private var vision: Vision = NoVision
    private var session: Session? = null
    private val cancel = AtomicBoolean(false)
    private val shownPosts = HashSet<String>()

    var access by mutableStateOf(Access.NONE); private set
    var snap by mutableStateOf(Snapshot()); private set
    var prefs by mutableStateOf(store.prefs()); private set
    var metrics by mutableStateOf(store.metrics()); private set
    var modelInfo by mutableStateOf("Modeller yükleniyor…"); private set
    var ready by mutableStateOf(false); private set
    var message by mutableStateOf<String?>(null)
    var style by mutableStateOf(Style.AUTO)
    var range by mutableStateOf<Pair<String?, String?>>(null to null)
    var rangeLabel by mutableStateOf("Tümü")
    var cacheCount by mutableStateOf(0L); private set
    var cloudCount by mutableStateOf(cloud.count()); private set
    var cloudOnly by mutableStateOf(false)
    /** Buluttan kare alınırken "i/n" ilerlemesi; null ise iş yok. */
    var importing by mutableStateOf<Pair<Int, Int>?>(null); private set

    // ---------- Google Fotoğraflar ekran taraması (erişilebilirlik) ----------
    private val ui = ctx.getSharedPreferences("ui", android.content.Context.MODE_PRIVATE)
    var driverOn by mutableStateOf(false); private set
    var scanning by mutableStateOf(false); private set
    var scanText by mutableStateOf<String?>(null); private set
    var screenCount by mutableStateOf(cloud.screenCount()); private set
    var wifiOnly by mutableStateOf(ui.getBoolean("wifiOnly", true))
        private set
    /** Son taramanın veri ölçümü (cihazın tümü) ve özeti. */
    var dataLine by mutableStateOf(ui.getString("dataLine", null)); private set
    var probeReport by mutableStateOf<String?>(null)
    private val scanCancel = AtomicBoolean(false)

    init {
        refreshAccess()
        viewModelScope.launch(Dispatchers.IO) {
            vision = loadVision()
            val restored = store.session()?.let { s ->
                val st = if (s.status == "running") "cancelled" else s.status
                for (x in s.items.values) if (x.emb == null) x.emb = db.get(x.id)?.emb
                s.copy(status = st, phase = if (st == "cancelled") "Önceki arama yarıda kalmıştı; öneriler korundu" else s.phase)
            }
            val count = db.count()
            withContext(Dispatchers.Main) {
                session = restored
                restored?.let { snap = Snapshot.of(it); shownPosts += it.posts.map { p -> p.id } }
                cacheCount = count
                ready = true
            }
        }
    }

    private fun loadVision(): Vision {
        return try {
            val ok = runCatching { org.opencv.android.OpenCVLoader.initLocal() }.getOrDefault(false)
            if (!ok) System.loadLibrary("opencv_java4")
            val dir = File(ctx.filesDir, "models").apply { mkdirs() }
            fun model(name: String): File? {
                val out = File(dir, name)
                return try {
                    ctx.assets.openFd("models/$name").use { fd ->
                        if (!out.isFile || out.length() != fd.length) {
                            fd.createInputStream().use { inp -> out.outputStream().use { inp.copyTo(it) } }
                        }
                    }
                    out
                } catch (e: Exception) {
                    if (out.isFile) out else null
                }
            }
            val v = CvVision(model("mnv2.onnx"), model("yunet.onnx"), model("sface.onnx"))
            modelInfo = buildString {
                append("Görüntü benzerliği (MobileNetV2): ").append(if (v.hasEmbed) "çalışıyor" else "yok").append('\n')
                append("Yüz bulma (YuNet): ").append(if (v.hasFaces) "çalışıyor" else "yok").append('\n')
                append("Yüz eşleştirme (SFace, yalnız \"Bu benim\" için): ").append(if (v.hasFaceId) "çalışıyor" else "yok").append('\n')
                append("Hepsi bu telefonda çalışır; uygulamanın internet izni yoktur.")
            }
            v
        } catch (e: Throwable) {
            modelInfo = "Yerel modeller açılamadı (${e.javaClass.simpleName}). Öneriler yalnız kural tabanlı ölçümlerle yapılır; bu bir yapay zekâ sonucu değildir."
            NoVision
        }
    }

    fun refreshAccess() {
        fun granted(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
        access = when {
            Build.VERSION.SDK_INT >= 33 && granted(Manifest.permission.READ_MEDIA_IMAGES) -> Access.FULL
            Build.VERSION.SDK_INT < 33 && granted(Manifest.permission.READ_EXTERNAL_STORAGE) -> Access.FULL
            Build.VERSION.SDK_INT >= 34 && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> Access.PARTIAL
            else -> Access.NONE
        }
        driverOn = PhotosDriver.enabled(ctx)
    }

    fun changeWifiOnly(v: Boolean) { wifiOnly = v; ui.edit().putBoolean("wifiOnly", v).apply() }

    private fun metered(): Boolean =
        ctx.getSystemService(android.net.ConnectivityManager::class.java)?.isActiveNetworkMetered ?: true

    /** Cihazın toplam indirdiği bayt (yalnız KareSeç değil; başka uygulamalar da sayılır). */
    private fun rx(): Long = android.net.TrafficStats.getTotalRxBytes()

    private fun mb(b: Long) = if (b < 0) "ölçülemedi" else String.format(java.util.Locale.US, "%.1f MB", b / 1_048_576.0)

    private fun driverReady(): PhotosDriver? {
        if (Build.VERSION.SDK_INT < 30) { message = "Google Fotoğraflar taraması Android 11 ve üstünde çalışır."; return null }
        val d = PhotosDriver.instance
        if (!PhotosDriver.enabled(ctx) || d == null) { message = "Önce KareSeç'in erişilebilirlik iznini aç (adımlar kartta)."; return null }
        if (wifiOnly && metered()) { message = "Mobil veridesin ve \"Yalnız Wi-Fi\" açık; tarama başlamadı."; return null }
        return d
    }

    /** M0: Google Fotoğraflar ekranını okuyup maskeli tanı raporu üretir. */
    fun probe() {
        val d = driverReady() ?: return
        if (scanning || snap.running) return
        scanning = true; scanText = "Google Fotoğraflar ekranı tanınıyor…"
        viewModelScope.launch(Dispatchers.Default) {
            val r = runCatching { d.probe() }.getOrElse { "Tanı yapılamadı: ${it.message}" }
            File(ctx.filesDir, "tani.txt").writeText(r)
            d.bringBack()
            withContext(Dispatchers.Main) { scanning = false; scanText = null; probeReport = r }
        }
    }

    /**
     * Aşama 1 + 2: Google Fotoğraflar'ı farklı dönemlerde kaydırıp ekrandaki küçük resimleri okur,
     * sonra arama yapar; motorun ayrıntı istediği adaylar tam ekran açılıp yakalanır.
     */
    fun scanAndFind() {
        val d = driverReady() ?: return
        if (scanning || snap.running || importing != null) return
        scanning = true; scanCancel.set(false); scanText = "Google Fotoğraflar açılıyor…"
        val depths = com.karesec.engine.ScreenRules.depths(8, seed = (System.currentTimeMillis() % 100000).toInt(), older = false)
        viewModelScope.launch(Dispatchers.Default) {
            val rx0 = rx()
            var added = 0
            cloud.beginBatch()
            val summary = try {
                d.scan(depths, pages = 2, cancelled = { scanCancel.get() },
                    progress = { s -> viewModelScope.launch(Dispatchers.Main) { scanText = s } },
                    onCrop = { c -> if (cloud.addScreen(c.bitmap, c.desc, c.takenMs, c.depth, c.page)) added++ })
            } catch (e: PhotosDriver.Stop) {
                "Tarama durdu: ${e.message}"
            } catch (e: Exception) {
                "Tarama hata verdi (${e.javaClass.simpleName})."
            } finally {
                cloud.endBatch()
            }
            val rx1 = rx()
            val stage1 = if (rx0 < 0 || rx1 < 0) -1 else rx1 - rx0
            val total = cloud.screenCount()
            withContext(Dispatchers.Main) {
                screenCount = total; cloudCount = cloud.count()
                scanText = "$summary Yeni: $added. Aşama 1 indirmesi: ${mb(stage1)}."
                scanning = false
                if (total == 0 || scanCancel.get()) { d.bringBack(); return@withContext }
                cloudOnly = true
                val req = Request(style = style, start = range.first, end = range.second,
                    seed = (System.currentTimeMillis() % 100000).toInt(), cloudOnly = true)
                metrics = metrics.copy(searches = metrics.searches + 1).action()
                start(req, base = null, useScreen = true, onDone = { stage2 ->
                    val line = "Son tarama: $summary Aşama 1: ${mb(stage1)}, aşama 2: ${mb(stage2)} " +
                        "(cihazın tamamının indirdiği; başka uygulamalar da dahil). Tam ekran alınan: ${library.screen.captured.get()}, bulunamayan: ${library.screen.missed.get()}." +
                        (library.screen.stopped?.let { " Aşama 2 durdu: $it" } ?: "")
                    dataLine = line; ui.edit().putString("dataLine", line).apply()
                    scanText = null
                })
            }
        }
    }


    // ---------- Arama ----------

    fun setRange(label: String, start: String?, end: String?) {
        rangeLabel = label; range = start to end
    }

    fun rangeOptions(): List<Triple<String, String?, String?>> {
        val today = LocalDate.now()
        val list = mutableListOf<Triple<String, String?, String?>>(
            Triple("Tümü", null, null),
            Triple("Son 12 ay", today.minusYears(1).toString(), today.toString()),
        )
        for (y in today.year downTo today.year - 5) list += Triple(y.toString(), "$y-01-01", "$y-12-31")
        return list
    }

    /** "Bana gönderi bul": yeni arama. */
    fun find() {
        val req = Request(style = style, start = range.first, end = range.second, seed = (System.currentTimeMillis() % 100000).toInt(),
            cloudOnly = cloudOnly && cloudCount > 0)
        metrics = metrics.copy(searches = metrics.searches + 1).action()
        start(req, base = null)
    }

    /** Yönlendirme düğmeleri: mevcut adaylar korunur, ek bütçe ile devam edilir. */
    fun steer(kind: String) {
        val s = session ?: return find()
        val r = s.request
        val req = when (kind) {
            "older" -> r.copy(older = true, seed = r.seed + 1)
            "me" -> r.copy(style = Style.ME, seed = r.seed + 1).also { style = Style.ME }
            "style" -> {
                val order = listOf(Style.AUTO, Style.DUMP, Style.TRIP, Style.SINGLE)
                val next = order[(order.indexOf(r.style).coerceAtLeast(0) + 1) % order.size]
                style = next
                r.copy(style = next, older = false, seed = r.seed + 1, previews = 200, details = 20)
            }
            else -> r.copy(seed = r.seed + 1) // "Aramaya devam et"
        }
        if (kind == "me" && prefs.meRefs.isEmpty()) {
            message = "Henüz \"Bu benim\" işareti yok; şimdilik yüz içeren kareler öne alınır. Bir karede kendini işaretlersen bu kişiyi arar."
        }
        metrics = metrics.action()
        val screen = r.cloudOnly && driverOn && screenCount > 0 && PhotosDriver.instance != null && !(wifiOnly && metered())
        start(req, base = s, useScreen = screen)
    }

    private fun start(req: Request, base: Session?, useScreen: Boolean = false, onDone: ((Long) -> Unit)? = null) {
        if (snap.running) return
        if (access == Access.NONE && cloudCount == 0) {
            message = "Önce galeri izni ver ya da Google Fotoğraflar'dan kare ekle."; return
        }
        if (importing != null) { message = "Google Fotoğraflar'dan kareler alınıyor; bitince ara."; return }
        cancel.set(false)
        val p = prefs
        val engine = Search(library, vision, db, p)
        val beforeP = base?.previews ?: 0
        val beforeD = base?.details ?: 0
        snap = snap.copy(status = "running", phase = Search.PHASE_DISCOVER)
        library.screen.reset()
        library.screen.active.set(useScreen)
        viewModelScope.launch(Dispatchers.Default) {
            val rxStart = rx()
            val result = engine.run(req, base, listener = { s ->
                val sn = Snapshot.of(s) // arama iş parçacığında kopyalanır; eşzamanlı değişiklik olmaz
                viewModelScope.launch(Dispatchers.Main) { if (sn.running || snap.running) snap = sn }
            }, cancelled = { cancel.get() })
            val count = db.count()
            val rxEnd = rx()
            if (useScreen) { library.screen.active.set(false); PhotosDriver.instance?.bringBack() }
            withContext(Dispatchers.Main) {
                onDone?.invoke(if (rxStart < 0 || rxEnd < 0) -1 else rxEnd - rxStart)
                session = result
                snap = Snapshot.of(result)
                val newShown = result.posts.count { shownPosts.add(it.id) }
                metrics = metrics.copy(
                    rounds = metrics.rounds + 1,
                    previews = metrics.previews + (result.previews - beforeP),
                    details = metrics.details + (result.details - beforeD),
                    postsShown = metrics.postsShown + newShown,
                    firstResultMs = if (base == null && result.firstResultMs != null)
                        metrics.firstResultMs + (result.firstResultMs!! - result.startedMs) else metrics.firstResultMs,
                )
                cacheCount = count
                persist()
            }
        }
    }

    fun stop() { cancel.set(true); scanCancel.set(true); library.screen.cancel.set(true) }

    private fun persist() {
        val s = session
        val m = metrics
        val p = prefs
        viewModelScope.launch(Dispatchers.IO) {
            s?.let { store.saveSession(it) }
            store.saveMetrics(m)
            store.savePrefs(p)
        }
    }

    // ---------- Düzenleme ----------

    private fun edit(f: (Session) -> Session?) {
        if (snap.running) { message = "Arama sürerken düzenleme yapılamaz; önce Durdur."; return }
        val s = session ?: return
        val n = f(s) ?: return
        session = n
        snap = Snapshot.of(n)
        persist()
    }

    fun move(post: Int, pos: Int, delta: Int) { metrics = metrics.action(); edit { Editor.move(it, post, pos, delta) } }

    fun setCrop(post: Int, crop: String) { metrics = metrics.action(); edit { Editor.setCrop(it, post, crop) } }

    fun pin(id: Long) {
        val wasPinned = session?.items?.get(id)?.pinned == true
        metrics = metrics.copy(pinned = metrics.pinned + if (wasPinned) 0 else 1).action()
        edit { Editor.togglePin(it, id) }
    }

    /** Biçim tercihi için örnek ekler (yalnız ölçülen sayılar; görüntü saklanmaz). */
    private fun learn(liked: List<Item> = emptyList(), dropped: List<Item> = emptyList()) {
        val fb = prefs.feedback
        val l = liked.mapNotNull { it.detail?.let(Taste::features) }
        val d = dropped.mapNotNull { it.detail?.let(Taste::features) }
        if (l.isEmpty() && d.isEmpty()) return
        prefs = prefs.copy(feedback = Feedback((fb.liked + l).takeLast(Taste.KEEP), (fb.dropped + d).takeLast(Taste.KEEP)))
    }

    fun replace(post: Int, pos: Int) {
        metrics = metrics.action()
        val old = session?.posts?.getOrNull(post)?.ids?.getOrNull(pos)?.let { session?.items?.get(it) }
        edit { s ->
            val meActive = prefs.meRefs.isNotEmpty() && vision.hasFaceId
            Editor.replace(s, post, pos, prefs, meActive).also { r ->
                if (r != null && old != null) learn(dropped = listOf(old))
                if (r == null) message = "Bu olaydan uygun başka kare kalmadı. \"Aramaya devam et\" ile daha çok aday incelenir."
                else metrics = metrics.copy(replaced = metrics.replaced + 1)
            }
        }
    }

    fun like(post: Int) {
        val s = session ?: return
        val p = s.posts.getOrNull(post) ?: return
        if (p.liked) return
        val embs = p.ids.mapNotNull { s.items[it]?.emb }
        prefs = prefs.copy(liked = prefs.liked + p.ids, likedEmbs = (prefs.likedEmbs + embs).takeLast(24))
        learn(liked = p.ids.mapNotNull { s.items[it] })
        var m = metrics.copy(liked = metrics.liked + 1)
        if (metrics.liked == 0) m = m.copy(actionsBeforeFirstLike = m.actionsBeforeFirstLike + m.pendingActions, pendingActions = 0)
        metrics = m
        edit { Editor.like(it, post) }
        message = "Bu gönderi korunacak; sonraki öneriler benzer kareleri öne alır."
    }

    fun share(post: Int, launch: (Intent) -> Unit) = export(post) { p, items ->
        val i = exporter.shareIntent(p, items)
        withContext(Dispatchers.Main) {
            launch(i)
            metrics = metrics.copy(shared = metrics.shared + 1).action()
            if (!p.liked && !p.shared) learn(liked = items.values.toList())
            edit { Editor.markShared(it, post) }
        }
    }

    fun save(post: Int) = export(post) { p, items ->
        val n = exporter.saveToGallery(p, items)
        withContext(Dispatchers.Main) {
            metrics = metrics.copy(saved = metrics.saved + 1).action()
            message = "$n kare Resimler/KareSeç klasörüne kopyalandı. Asıl fotoğraflara dokunulmadı."
            persist()
        }
    }

    private fun export(post: Int, block: suspend (Post, Map<Long, Item>) -> Unit) {
        val s = session ?: return
        val p = s.posts.getOrNull(post) ?: return
        val items = p.ids.associateWith { s.items.getValue(it) }
        message = "Kareler hazırlanıyor…"
        viewModelScope.launch(Dispatchers.IO) {
            try { block(p, items) } catch (e: Exception) {
                withContext(Dispatchers.Main) { message = "Dışa aktarılamadı (${e.javaClass.simpleName})." }
            }
        }
    }

    /** "Bu benim": karedeki en büyük yüzün özelliği yalnız bu telefonda saklanır (en çok 5). */
    fun markMe(id: Long) {
        val v = vision
        if (!v.hasFaceId) { message = "Yüz eşleştirme modeli açılamadı; bu özellik kullanılamıyor."; return }
        val ref = session?.items?.get(id)?.ref ?: return
        metrics = metrics.action()
        viewModelScope.launch(Dispatchers.Default) {
            val msg = try {
                val img = library.detail(ref)
                val face = v.faces(img).maxByOrNull { it.w * it.h }
                val feat = face?.let { v.faceFeature(img, it) }
                if (feat == null) "Bu karede net bir yüz bulunamadı. Yüzünün büyük göründüğü bir kare dene."
                else {
                    withContext(Dispatchers.Main) { prefs = prefs.copy(meRefs = (prefs.meRefs + listOf(feat)).takeLast(5)); persist() }
                    "Kaydedildi (${minOf(prefs.meRefs.size, 5)}/5). Yüz bilgisi yalnız bu telefonda tutulur. \"Daha çok benim olduğum kareler\" bu kişiyi arar."
                }
            } catch (e: Exception) { "Yüz okunamadı (${e.javaClass.simpleName})." }
            withContext(Dispatchers.Main) { message = msg }
        }
    }

    fun clearMe() { prefs = prefs.copy(meRefs = emptyList()); persist(); message = "\"Bu benim\" bilgileri silindi." }

    fun resetPrefs() { prefs = Prefs(); persist(); message = "Beğeniler ve \"Bu benim\" bilgileri sıfırlandı." }

    // ---------- Google Fotoğraflar (bulut) ----------

    /** Sistem seçicisinin bu cihazda izin verdiği en çok kare sayısı. */
    fun pickLimit(): Int = if (Build.VERSION.SDK_INT >= 33) android.provider.MediaStore.getPickImagesMaxLimit() else 100

    /** Sistem fotoğraf seçicisinden ya da "Paylaş > KareSeç" ile gelen kareleri alır. */
    fun importCloud(uris: List<android.net.Uri>, origin: String) {
        if (uris.isEmpty()) return
        if (importing != null) { message = "Önceki kareler hâlâ alınıyor."; return }
        importing = 0 to uris.size
        viewModelScope.launch(Dispatchers.IO) {
            val r = cloud.import(uris, origin) { i, n -> viewModelScope.launch(Dispatchers.Main) { importing = i to n } }
            val count = cloud.count()
            withContext(Dispatchers.Main) {
                importing = null
                cloudCount = count
                if (r.added > 0) cloudOnly = true
                message = buildString {
                    append("${r.added} kare Google Fotoğraflar'dan eklendi")
                    if (r.duplicate > 0) append(", ${r.duplicate} tanesi zaten vardı")
                    if (r.failed > 0) append(", ${r.failed} tanesi okunamadı")
                    append(". Toplam bulut havuzu: $count kare.")
                }
            }
        }
    }

    fun clearCloud() {
        if (snap.running || importing != null) return
        if (session?.items?.keys?.any { it < 0 } == true) clearSession()
        viewModelScope.launch(Dispatchers.IO) {
            cloud.clear()
            withContext(Dispatchers.Main) {
                cloudCount = 0; cloudOnly = false
                message = "Buluttan alınan kopyalar silindi. Google Fotoğraflar'daki asıl kareler duruyor."
            }
        }
    }

    fun clearCache() {
        viewModelScope.launch(Dispatchers.IO) {
            db.clear()
            withContext(Dispatchers.Main) { cacheCount = 0; message = "Analiz önbelleği temizlendi." }
        }
    }

    fun clearSession() {
        if (snap.running) return
        session = null; snap = Snapshot(); shownPosts.clear()
        viewModelScope.launch(Dispatchers.IO) { store.clearSession() }
    }

    fun resetMetrics() { metrics = Metrics(); persist() }
}
