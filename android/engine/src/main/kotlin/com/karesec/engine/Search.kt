package com.karesec.engine

import kotlinx.serialization.Serializable
import kotlin.random.Random

/** Telefon galerisi (veya testte sahte kaynak). Yalnızca okuma yapar. */
interface Library {
    /** Tüm fotoğrafların üst verisi (piksel okunmaz). */
    fun list(): List<MediaRef>

    /** En uzun kenarı ~256 piksel önizleme. Okunamazsa istisna fırlatır. */
    fun preview(ref: MediaRef): Rgb

    /** En uzun kenarı ~1024 piksel ayrıntı görüntüsü. */
    fun detail(ref: MediaRef): Rgb

    /**
     * Ayrıntı okumanın maliyet yeri: yakın değerli kareler art arda okunursa ucuzdur (ör. Google
     * Fotoğraflar'da aynı dönem ve sayfa). null: sıra fark etmez. Yalnız aynı adım içindeki sırayı
     * değiştirir; hangi karelere bakılacağı değişmez.
     */
    fun locality(ref: MediaRef): Double? = null
}

/** Cihaz üstü modeller. Hiçbiri ağ kullanmaz. */
interface Vision {
    val version: String
    val hasEmbed: Boolean
    val hasFaces: Boolean
    val hasFaceId: Boolean
    fun embed(img: Rgb): FloatArray?
    fun faces(img: Rgb): List<Face>

    /** Yalnızca "Ben" eşleşmesi için; sonuç saklanmaz (kullanıcının kendi referansı hariç). */
    fun faceFeature(img: Rgb, face: Face): FloatArray?
}

object NoVision : Vision {
    override val version = "none"
    override val hasEmbed = false
    override val hasFaces = false
    override val hasFaceId = false
    override fun embed(img: Rgb): FloatArray? = null
    override fun faces(img: Rgb): List<Face> = emptyList()
    override fun faceFeature(img: Rgb, face: Face): FloatArray? = null
}

interface AnalysisCache {
    fun get(id: Long): Analysis?
    fun put(id: Long, analysis: Analysis)
}

class MemoryCache : AnalysisCache {
    val map = HashMap<Long, Analysis>()
    override fun get(id: Long) = map[id]
    override fun put(id: Long, analysis: Analysis) { map[id] = analysis }
}

/** Kalıcı tercihler (yalnızca bu cihazda). */
@Serializable
data class Prefs(
    val liked: Set<Long> = emptySet(),
    val disliked: Set<Long> = emptySet(),
    val likedEmbs: List<FloatArray> = emptyList(),
    /** Kullanıcının "Bu benim" dediği yüzlerin özellikleri (en çok 5). Başkalarınınki saklanmaz. */
    val meRefs: List<FloatArray> = emptyList(),
    /** Beğenilen ve değiştirilen karelerin ölçülen biçim özellikleri (Taste). */
    val feedback: Feedback = Feedback(),
) {
    val meKey: String? get() = if (meRefs.isEmpty()) null else meRefs.joinToString("|") { it.take(4).joinToString(",") { v -> "%.4f".format(v) } }.hashCode().toString(16)
}

@Serializable
data class Session(
    val request: Request,
    val items: MutableMap<Long, Item> = LinkedHashMap(),
    val previews: Int = 0,
    val details: Int = 0,
    val reused: Int = 0,
    val failed: Int = 0,
    val posts: List<Post> = emptyList(),
    val phase: String = "",
    val status: String = "new", // new, running, done, cancelled, error, empty
    val startedMs: Long = 0,
    val firstResultMs: Long? = null,
    val finishedMs: Long? = null,
    val rounds: Int = 1,
    val budgetPreviews: Int = request.previews,
    val budgetDetails: Int = request.details,
    val replaced: Set<Long> = emptySet(),
    val libraryCount: Int = 0,
    val eligibleCount: Int = 0,
)

/** Kaynak: sıralı bir fotoğraf listesi. Derinlik örneklemesi yalnız zaman akışında. */
data class Source(val name: String, val refs: List<MediaRef>, val depthSampling: Boolean)

/**
 * Bütçeli ve kademeli arama (Python engine.py'nin karşılığı).
 *
 * Akış: kaynaklar → küçük gruplar hâlinde aday (önizleme) → ucuz ön eleme ve
 * gruplama → seçilmiş adaylara ayrıntılı analiz → set düzeyinde öneri.
 * Her gruptan sonra öneriler güncellenir; ilk sonuç için bütün bütçe beklenmez.
 */
class Search(
    private val lib: Library,
    private val vision: Vision,
    private val cache: AnalysisCache,
    private val prefs: Prefs = Prefs(),
    private val now: () -> Long = System::currentTimeMillis,
) {
    val version: String get() = Analyzer.RULES_VERSION + "+" + vision.version

    companion object {
        /** Önizlemeye göre temsilci önceliği: aynı serinin karelerinde pozlaması aşırı olmayan ve en net olan. */
        private fun previewQuality(x: Item, mates: List<Item>): Double {
            val p = x.preview!!
            val best = mates.maxOf { it.preview!!.sharp }.coerceAtLeast(1e-9)
            var q = p.sharp / best
            if (p.brightness < 0.15 || p.brightness > 0.85) q -= 1.0
            q -= 2 * p.clipped
            return q
        }

        /**
         * Ayrıntı sırası. Her tekrar grubundan bir temsilci (önizlemede en iyi görünen); olaylar
         * gönderi çıkarma olasılığına göre sıralanır (farklı sahne sayısı). Bütçe önce en umutlu
         * birkaç olaya yoğunlaştırılır (olay başına ~10), çünkü ince dağılırsa hiçbir olayda 4 güçlü
         * ve farklı kare birikmez; sonra kalanlara.
         */
        fun detailOrderFor(items: List<Item>, request: Request): List<Item> {
            val dups = Grouping.duplicateGroups(items)
            val scenes = Grouping.sceneGroups(items)
            val byDup = items.groupBy { dups.getValue(it.id) }
            val pq = items.associate { it.id to previewQuality(it, byDup.getValue(dups.getValue(it.id))) }
            val ranked = items.sortedWith(
                compareByDescending<Item> { it.pinned }
                    .thenByDescending { it.liked }
                    .thenByDescending { it.detail != null }
                    .thenByDescending { if (request.style == Style.ME) (it.preview?.faces ?: 0) > 0 else false }
                    .thenByDescending { pq.getValue(it.id) }
                    .thenByDescending { it.scope == "favorites" }
                    .thenBy { it.preview!!.flat },
            )
            val reps = LinkedHashMap<Long, Item>()
            for (x in ranked) if (!x.disliked) reps.putIfAbsent(dups.getValue(x.id), x)
            val keys = Grouping.events(items, request.style)
            val events = LinkedHashMap<String, MutableList<Item>>()
            for (x in reps.values) {
                val p = x.preview!!
                if ((p.screenHint || p.docHint) && !request.wantsScreens) continue
                events.getOrPut(keys.getValue(x.id)) { ArrayList() }.add(x)
            }
            // Uyarlamalı odak: ayrıntısı alınmış karelerden olayın durumu. Yeterince güçlü ve farklı
            // sahnesi olan olay (DONE_SCENES) "tamam", birkaç ayrıntıya rağmen güçlü karesi çıkmayan olay
            // "umutsuz" sayılır; ikisi de odaktan çıkar ve bütçe sıradaki olaya geçer.
            val strongScenes = HashMap<String, MutableSet<Long>>()
            val detailedIn = HashMap<String, Int>()
            val detailedNow = items.filter { it.detail != null }
            if (detailedNow.size >= ADAPT_MIN) {
                for (x in Composer.scorePool(detailedNow, request)) {
                    val e = keys.getValue(x.id)
                    detailedIn[e] = (detailedIn[e] ?: 0) + 1
                    if (!x.weak) strongScenes.getOrPut(e) { HashSet() }.add(scenes.getValue(x.id))
                }
            }
            fun settled(e: String): Boolean {
                val st = strongScenes[e]?.size ?: 0
                return st >= DONE_SCENES || ((detailedIn[e] ?: 0) >= HOPELESS_AFTER && st < 2)
            }
            val lanes = events.entries.sortedWith(
                compareByDescending<Map.Entry<String, MutableList<Item>>> { m -> m.value.any { it.pinned || it.liked } }
                    .thenByDescending { m -> m.value.map { scenes.getValue(it.id) }.toSet().size.coerceAtMost(8) }
                    .thenByDescending { it.value.size },
            ).map { it.key to it.value }.sortedBy { if (request.style == Style.DUMP || request.style == Style.SINGLE) false else settled(it.first) }
                .map { it.second }.map { members ->
                // Önce her sahneden bir kare (önizleme kalitesine göre), sonra aynı sahnenin diğer kadrajları.
                val seen = HashSet<Long>()
                val first = ArrayList<Item>(); val later = ArrayList<Item>()
                for (x in members.sortedByDescending { pq.getValue(it.id) }) {
                    if (scenes.getValue(x.id) in seen) later.add(x) else first.add(x)
                    seen.add(scenes.getValue(x.id))
                }
                ArrayDeque(first + later)
            }
            val k = if (request.style == Style.DUMP || request.style == Style.SINGLE) lanes.size else maxOf(2, request.details / FOCUS_PER_EVENT)
            val order = ArrayList<Item>()
            val focus = lanes.take(k)
            while (focus.any { it.isNotEmpty() }) for (l in focus) l.removeFirstOrNull()?.let { order.add(it) }
            val rest = lanes.drop(k)
            while (rest.any { it.isNotEmpty() }) for (l in rest) l.removeFirstOrNull()?.let { order.add(it) }
            return order
        }

        const val PHASE_DISCOVER = "Adaylar bulunuyor"
        const val PHASE_DETAIL = "Seçilen kareler ayrıntılı inceleniyor"
        const val PHASE_COMPOSE = "Gönderi hazırlanıyor"
        const val DEPTH_STRATA = 8
        /** Odak olay başına hedeflenen ayrıntı sayısı (4 güçlü farklı kare + yedek). */
        const val FOCUS_PER_EVENT = 10
        /** İlk sonucu erken göstermek için yalnız ilk bu kadar dilimden sonra ara ayrıntı yapılır. */
        const val EARLY_SLOTS = 2
        /** Uyarlamalı odak: bu kadar ayrıntı olmadan olay durumu hesaplanmaz. */
        const val ADAPT_MIN = 8
        /** Olayda bu kadar farklı sahneden güçlü kare varsa olay "tamam" sayılır (4'lü set + yedek). */
        const val DONE_SCENES = 6
        /** Bu kadar ayrıntıdan sonra 2 farklı sahneden güçlü kare yoksa olay umutsuz sayılır. */
        const val HOPELESS_AFTER = 5
        /** Son ayrıntı turunda sıra her bu kadar ayrıntıda yeniden hesaplanır. */
        const val ADAPT_STEP = 6

        private val CAMERA = Regex("^(camera|kamera)$", RegexOption.IGNORE_CASE)

        fun isCameraBucket(r: MediaRef): Boolean =
            CAMERA.matches(r.bucket ?: "") || (r.relPath ?: "").startsWith("DCIM/Camera", ignoreCase = true)

        fun sources(all: List<MediaRef>, request: Request, rnd: Random): List<Source> {
            val ok = all.filter {
                request.allows(it.day()) && (request.wantsScreens || !it.screenFolder) && (!request.cloudOnly || it.cloud)
            }.sortedByDescending { it.sortTime }
            if (ok.isEmpty()) return emptyList()
            val out = arrayListOf(Source("timeline", ok, true))
            // Buluttan alınan kareler kullanıcının bilerek verdiği bir havuzdur: ayrı kaynak olarak hep örneklenir.
            val cloud = ok.filter { it.cloud }
            if (!request.cloudOnly && cloud.size >= 4) out.add(Source("cloud", cloud, cloud.size >= 64))
            val fav = ok.filter { it.favorite }
            if (fav.size >= 4) out.add(Source("favorites", fav, false))
            val albums = ok.filter { !isCameraBucket(it) && !it.cloud && it.bucket != null }.groupBy { it.bucket!! }
                .filter { it.value.size >= 8 }.keys.sorted().shuffled(rnd).take(4)
            for (a in albums) out.add(Source("album:$a", ok.filter { it.bucket == a }, false))
            return out
        }

        /** (kaynak sırası, derinlik, k) dilimleri; kaynaklar arasında dönüşümlü. */
        fun slots(sources: List<Source>, request: Request, rnd: Random): List<Triple<Int, Double?, Int>> {
            val per = sources.mapIndexed { i, src ->
                val depths: List<Double?> = if (src.depthSampling) {
                    val strata = (0 until DEPTH_STRATA).map { (it + rnd.nextDouble()) / DEPTH_STRATA }.shuffled(rnd)
                    if (request.older) strata.filter { it >= 0.35 } else listOf(0.0) + strata.take(DEPTH_STRATA - 1)
                } else listOf(null, null)
                ArrayDeque(depths.mapIndexed { k, d -> Triple(i, d, k) })
            }
            val out = ArrayList<Triple<Int, Double?, Int>>()
            while (per.any { it.isNotEmpty() }) for (lane in per) lane.removeFirstOrNull()?.let { out.add(it) }
            return out
        }
    }

    /**
     * Bir tur arama. [base] verilirse ("Aramaya devam et") önceki adaylar korunur,
     * yeniden indirilmez/analiz edilmez ve yeni bütçe eklenir.
     */
    fun run(request: Request, base: Session? = null, listener: (Session) -> Unit = {}, cancelled: () -> Boolean = { false }): Session {
        val items = LinkedHashMap<Long, Item>()
        base?.items?.let { items.putAll(it) }
        for (x in items.values) {
            x.liked = x.id in prefs.liked
            x.disliked = x.id in prefs.disliked
        }
        var s = Session(
            request = request,
            items = items,
            previews = base?.previews ?: 0,
            details = base?.details ?: 0,
            reused = base?.reused ?: 0,
            failed = base?.failed ?: 0,
            status = "running",
            phase = PHASE_DISCOVER,
            startedMs = base?.startedMs ?: now(),
            firstResultMs = base?.firstResultMs,
            rounds = (base?.rounds ?: 0) + 1,
            budgetPreviews = (base?.previews ?: 0) + request.previews,
            budgetDetails = (base?.details ?: 0) + request.details,
            replaced = base?.replaced ?: emptySet(),
            posts = base?.posts ?: emptyList(),
        )
        listener(s)
        val all = lib.list()
        val rnd = Random(request.seed * 7919 + s.rounds)
        val sources = sources(all, request, rnd)
        s = s.copy(libraryCount = all.size, eligibleCount = sources.firstOrNull()?.refs?.size ?: 0)
        if (sources.isEmpty()) {
            return s.copy(status = "empty", finishedMs = now(),
                phase = when {
                    all.isEmpty() -> "Erişilebilen fotoğraf bulunamadı."
                    request.cloudOnly && all.none { it.cloud } -> "Henüz Google Fotoğraflar'dan kare eklenmedi."
                    else -> "Seçilen ölçütlere uyan fotoğraf yok."
                })
                .also(listener)
        }
        val slots = slots(sources, request, rnd)
        val quota = maxOf(8, (request.previews + slots.size - 1) / slots.size)
        // Bütçenin çoğu bütün adaylar görüldükten sonra harcanır; yalnız ilk dilimlerde küçük bir pay
        // erken sonuç içindir (önceden her dilimde harcanıyordu ve bütçe ilk bulunan olaylara gidiyordu).
        val early = maxOf(2, request.details / 8)
        var slotNo = 0
        val done = HashSet<Triple<Int, Int, Int>>()
        try {
            outer@ for (pass in 0..1) { // ikinci tur yalnızca bütçe dolmadıysa
                for ((i, depth, k) in slots) {
                    if (cancelled()) return finish(s, "cancelled", listener)
                    if (s.previews >= s.budgetPreviews) break@outer
                    if (!done.add(Triple(i, k, pass))) continue
                    s = discover(s, sources[i], depth, quota, cancelled)
                    listener(s)
                    if (slotNo++ < EARLY_SLOTS) s = refine(s, early, cancelled, listener)
                }
            }
            if (cancelled()) return finish(s, "cancelled", listener)
            s = refine(s, request.details, cancelled, listener)
            if (cancelled()) return finish(s, "cancelled", listener)
            val phase = when {
                s.posts.isEmpty() -> "Bu turda uygun set bulunamadı. Tarih aralığını veya tarzı değiştir ya da aramaya devam et."
                s.previews >= s.budgetPreviews -> "Gönderiler hazır"
                else -> "Erişilebilen adaylar bitti; mevcut öneriler gösteriliyor"
            }
            return s.copy(status = "done", phase = phase, finishedMs = now()).also(listener)
        } catch (e: Exception) {
            return s.copy(status = "error", phase = "İşlem tamamlanamadı (${e.javaClass.simpleName}). Tekrar dene.", finishedMs = now()).also(listener)
        }
    }

    private fun finish(s: Session, status: String, listener: (Session) -> Unit) =
        s.copy(status = status, phase = "Durduruldu; tamamlanan öneriler korundu", finishedMs = now()).also(listener)

    private fun discover(s0: Session, source: Source, depth: Double?, quota: Int, cancelled: () -> Boolean): Session {
        var s = s0.copy(phase = PHASE_DISCOVER)
        val refs = source.refs
        val start = if (depth != null) (depth * refs.size).toInt().coerceIn(0, maxOf(0, refs.size - 1)) else 0
        val want = minOf(quota, s.budgetPreviews - s.previews)
        var taken = 0
        var idx = start
        while (idx < refs.size && taken < want) {
            if (cancelled()) break
            val ref = refs[idx++]
            if (ref.id in s.items) continue
            val cached = cache.get(ref.id)?.takeIf { it.version == version && it.preview != null }
            val item = Item(ref, source.name, liked = ref.id in prefs.liked, disliked = ref.id in prefs.disliked)
            if (cached != null) {
                item.preview = cached.preview; item.detail = cached.detail; item.emb = cached.emb
                s.items[ref.id] = item
                s = s.copy(previews = s.previews + 1, reused = s.reused + 1)
                taken++
                continue
            }
            try {
                val img = lib.preview(ref)
                val faces = if (vision.hasFaces) vision.faces(img).size else -1
                val p = Analyzer.preview(img, ref.width, ref.height, ref.screenFolder, faces)
                item.preview = p
                item.emb = if (vision.hasEmbed) vision.embed(img) else null
                cache.put(ref.id, Analysis(version, p, null, item.emb))
                s.items[ref.id] = item
                s = s.copy(previews = s.previews + 1)
                taken++
            } catch (e: Exception) {
                s = s.copy(failed = s.failed + 1) // okunamayan kare analiz edilmiş sayılmaz
            }
        }
        return s
    }

    fun detailOrder(items: List<Item>, request: Request): List<Item> = detailOrderFor(items, request)

    /**
     * [from]'dan başlayan, ayrıntısı alınacak sıradaki [k] kareyi kitaplığın maliyet yerine göre
     * kendi aralarında sıralar (küme aynı kalır; yalnız okuma sırası değişir). Pencerenin bittiği
     * sırayı döndürür.
     */
    private fun localize(order: MutableList<Item>, from: Int, k: Int): Int {
        if (k <= 0) return order.size
        val idx = ArrayList<Int>()
        var j = from
        while (j < order.size && idx.size < k) { if (needsDetail(order[j])) idx += j; j++ }
        if (idx.size > 1) {
            val keyed = idx.map { order[it] }
            val keys = keyed.map { lib.locality(it.ref) }
            if (keys.any { it != null }) {
                val sorted = keyed.indices.sortedWith(compareBy<Int> { keys[it] ?: Double.NEGATIVE_INFINITY }).map { keyed[it] }
                idx.forEachIndexed { p, at -> order[at] = sorted[p] }
            }
        }
        return j
    }

    private fun needsDetail(x: Item): Boolean {
        val d = x.detail ?: return true
        if (prefs.meRefs.isNotEmpty() && vision.hasFaceId && d.meRef != prefs.meKey) return true
        return false
    }

    private fun refine(s0: Session, batch: Int, cancelled: () -> Boolean, listener: (Session) -> Unit): Session {
        var s = s0
        val items = s.items.values.filter { it.preview != null }
        if (items.isEmpty()) return s
        s = s.copy(phase = PHASE_DETAIL)
        listener(s)
        var n = 0
        var step = 0
        var order = detailOrder(items, s.request).toMutableList()
        var i = 0
        var windowEnd = 0
        while (i < order.size) {
            if (i >= windowEnd) windowEnd = localize(order, i, minOf(ADAPT_STEP - step, s.budgetDetails - s.details, batch - n))
            val x = order[i++]
            if (cancelled()) return s
            if (!needsDetail(x)) continue
            if (s.details >= s.budgetDetails || n >= batch) break
            if (step >= ADAPT_STEP) {
                // Ara sonuçlarla sırayı yenile: tamamlanan olaylar odaktan çıkar.
                step = 0; order = detailOrder(items, s.request).toMutableList(); i = 0; windowEnd = 0; continue
            }
            try {
                val img = lib.detail(x.ref)
                val faces = if (vision.hasFaces) vision.faces(img) else emptyList()
                var me: Double? = null
                if (prefs.meRefs.isNotEmpty() && vision.hasFaceId) {
                    me = 0.0
                    for (f in faces) {
                        val feat = vision.faceFeature(img, f) ?: continue
                        for (r in prefs.meRefs) me = maxOf(me!!, Analyzer.cosine(feat, r))
                    }
                }
                x.detail = Analyzer.detail(img, faces, me, if (me != null) prefs.meKey else null)
                if (vision.hasEmbed) vision.embed(img)?.let { x.emb = it }
                cache.put(x.id, Analysis(version, x.preview, x.detail, x.emb))
                s = s.copy(details = s.details + 1)
                n++; step++
            } catch (e: Exception) {
                s = s.copy(failed = s.failed + 1)
            }
        }
        return compose(s, listener)
    }

    fun compose(s0: Session, listener: (Session) -> Unit = {}): Session {
        var s = s0.copy(phase = PHASE_COMPOSE)
        val meActive = prefs.meRefs.isNotEmpty() && vision.hasFaceId
        // Beğenilen veya paylaşılan öneriler korunur; yenileri onlarla çakışmaz.
        val kept = s.posts.filter { it.liked || it.shared }
        val exclude = s.replaced + kept.flatMap { it.ids }
        val fresh = Composer.buildPosts(s.items.values, s.request, Request.MAX_POSTS, prefs.likedEmbs,
            excludeIds = exclude, meActive = meActive, feedback = prefs.feedback)
        val posts = kept + fresh
        s = s.copy(posts = posts)
        if (posts.isNotEmpty() && s.firstResultMs == null) s = s.copy(firstResultMs = now())
        listener(s)
        return s
    }
}
