package com.karesec.engine

import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Bir adayın bu turdaki göreli ölçümleri. */
data class Scored(
    val item: Item,
    val sharpPct: Double,
    val quality: Double,
    val fit: Double,
    val hint: Boolean,
    val score: Double,
    var weak: Boolean = false,
    val flaws: List<String> = emptyList(),
    var dup: Long = 0,
    var scene: Long = 0,
) {
    val id get() = item.id
    val d get() = item.detail!!
}

/**
 * Set düzeyinde gönderi oluşturma (Python composer.py'nin karşılığı).
 *
 * Tek tek en yüksek ölçümlü kareleri sıralamak yerine: güçlü kapak, tekrarların
 * azaltılması, olay bütünlüğü, yakın/geniş plan çeşitliliği, renk uyumu ve
 * anlamlı sıra hedeflenir. Ölçümler bu turdaki aday havuzuna GÖRELİdir.
 */
object Composer {
    const val MIN_CAROUSEL = 4
    const val MAX_CAROUSEL = 8

    /** Her değerin havuzdaki yüzdelik sırası (0..1). Eşitlikte sıra korunur (numpy argsort gibi). */
    fun pct(values: List<Double>): DoubleArray {
        val n = values.size
        if (n <= 1) return DoubleArray(n) { 0.5 }
        val order = values.indices.sortedWith(compareBy({ values[it] }, { it }))
        val out = DoubleArray(n)
        for ((rank, idx) in order.withIndex()) out[idx] = rank.toDouble() / (n - 1)
        return out
    }

    /** Gürültü bu turdaki ortanca değerin bu katını ve mutlak alt sınırı aşarsa kusur sayılır. */
    const val NOISE_REL = 2.0
    const val NOISE_ABS = 5.0
    /** Aynı seriden daha net bir kare varsa ve bu kare onun bu oranının altındaysa bulanık sayılır. */
    const val BLUR_REL = 0.45
    /** Yönlü netlik turun ortancasının bu oranının altındaysa (seri eşi olmasa da) bulanık sayılır. */
    const val BLUR_POOL = 0.30

    /**
     * Ölçülebilir kusurlar (ayrıntı görüntüsünden). Bunlar teknik ölçümdür; "kötü fotoğraf" hükmü değildir.
     * Gece karesi gibi bilerek karanlık çekimler yalnız aşırı uçta işaretlenir; seri içinde ise
     * aynı karenin daha iyi pozlanmış eşi varken işaretlenir.
     */
    fun defects(x: Item, mates: List<Item>, poolNoise: Double, poolSharpMin: Double = 0.0): List<String> {
        val d = x.detail ?: return emptyList()
        val out = ArrayList<String>()
        if (d.noise > maxOf(NOISE_ABS, NOISE_REL * poolNoise)) out.add("gürültülü")
        val others = mates.filter { it.id != x.id && it.detail != null }.map { it.detail!! }
        val bestSharp = others.maxOfOrNull { it.sharpSmooth } ?: 0.0
        if ((bestSharp > 0 && d.sharpSmooth < BLUR_REL * bestSharp) || d.sharpMin < BLUR_POOL * poolSharpMin) out.add("bulanık")
        val brighter = others.maxOfOrNull { it.brightness } ?: 0.0
        if (d.brightness < 0.12 || (d.brightness < 0.55 * brighter && d.shadows > 0.15)) out.add("karanlık")
        val clipped = others.minOfOrNull { it.highlights } ?: 1.0
        if (d.highlights > 0.25 || (d.highlights > 0.08 && d.highlights > 4 * clipped + 0.02)) out.add("patlamış")
        return out
    }

    fun scorePool(items: Collection<Item>, request: Request, likedEmbs: List<FloatArray> = emptyList(), meActive: Boolean = false,
                  feedback: Feedback = Feedback()): List<Scored> {
        val pool = items.filter { it.detail != null && it.preview != null }
        if (pool.isEmpty()) return emptyList()
        val d = pool.map { it.detail!! }
        val habit = Taste.model(d, feedback)
        val sharp = pct(d.map { kotlin.math.sqrt(it.sharpSmooth * it.sharpMin) })
        val exposure = pct(d.map { 1 - min(1.0, it.highlights * 4 + it.shadows * 3) - abs(it.brightness - 0.5) * 0.6 })
        val rng = pct(d.map { it.range })
        val color = pct(d.map { it.colorfulness })
        val fit = d.map { v -> val c = v.crops.getValue("4:5"); c.detailKept * (if (c.facesInside) 1.0 else 0.6) }
        val poolNoise = ImageOps.percentile(d.map { it.noise }, 50.0)
        val poolSharpMin = ImageOps.percentile(d.map { it.sharpMin }, 50.0)
        val dups = Grouping.duplicateGroups(pool)
        val byDup = pool.groupBy { dups.getValue(it.id) }
        var taste: FloatArray? = null
        if (likedEmbs.isNotEmpty()) {
            val sum = FloatArray(likedEmbs[0].size)
            for (e in likedEmbs) for (i in sum.indices) sum[i] += e[i]
            taste = ImageOps.l2normalize(sum)
        }
        val out = pool.mapIndexed { i, x ->
            val flaws = defects(x, byDup.getValue(dups.getValue(x.id)), poolNoise, poolSharpMin)
            val q = 0.40 * sharp[i] + 0.25 * exposure[i] + 0.10 * rng[i] + 0.10 * color[i] + 0.15 * fit[i] - 0.35 * flaws.size
            val hint = x.preview!!.screenHint || x.preview!!.docHint
            var pref = 0.0
            if (x.liked) pref += 0.25
            if (x.disliked) pref -= 0.5
            val e = x.emb
            if (taste != null && e != null && e.size == taste.size) pref += 0.15 * ImageOps.dot(taste, e)
            if (habit != null) pref += habit.score(Taste.features(x.detail!!))
            if (request.style == Style.ME) {
                val me = x.detail!!.meScore
                if (meActive && me != null) {
                    if (me >= Analyzer.ME_COSINE) pref += 0.35 else pref -= 0.1
                } else if (x.detail!!.faces > 0) pref += 0.15
            }
            if (hint && !request.wantsScreens) pref -= 0.4
            Scored(x, sharp[i], q, fit[i], hint, q + pref, flaws = flaws)
        }
        val cut = ImageOps.percentile(out.map { it.quality }, 25.0)
        for (s in out) {
            // Ölçülen kusur, ya da bu turun alt çeyreğinde VE netlikte de alt çeyrekte olmak.
            s.weak = s.flaws.isNotEmpty() || (s.quality <= cut && s.sharpPct < 0.25) || (s.hint && !request.wantsScreens)
        }
        return out
    }

    private fun postId(ids: List<Long>): String {
        val md = MessageDigest.getInstance("SHA-256").digest(ids.joinToString("|").toByteArray())
        return md.joinToString("") { "%02x".format(it) }.substring(0, 12)
    }

    /** Kapak → plan ölçeği dönüşümlü orta bölüm → güçlü kapanış. */
    private fun order(cover: Scored, rest0: List<Scored>): List<Scored> {
        if (rest0.isEmpty()) return listOf(cover)
        val rest = rest0.sortedByDescending { it.score }
        val closer = if (rest.size >= 3) rest[0] else null
        val middle = rest.filter { it !== closer }
        val lanes = LinkedHashMap<String, ArrayDeque<Scored>>()
        for (x in middle) lanes.getOrPut(x.d.scale) { ArrayDeque() }.addLast(x)
        val pattern = listOf("geniş", "yakın", "orta").filter { it != cover.d.scale } + cover.d.scale
        val ordered = ArrayList<Scored>()
        while (lanes.values.any { it.isNotEmpty() }) {
            for (s in pattern) lanes[s]?.removeFirstOrNull()?.let { ordered.add(it) }
            // Beklenmeyen bir ölçek adı varsa da sonsuz döngü olmasın.
            for ((k, v) in lanes) if (k !in pattern) v.removeFirstOrNull()?.let { ordered.add(it) }
        }
        return listOf(cover) + ordered + listOfNotNull(closer)
    }

    private fun reasons(cover: Scored, members: List<Scored>, eventLabel: String, dupRemoved: Int, poolSize: Int, meActive: Boolean, style: Style): List<String> {
        val out = ArrayList<String>()
        out.add(if (members.size > 1) "$eventLabel · ${members.size} kare" else eventLabel)
        if (dupRemoved > 0) out.add("Birbirine çok benzeyen $dupRemoved kare elendi; her gruptan en net ölçülen kaldı.")
        if (cover.sharpPct >= 0.75) {
            out.add("Kapak, bu turda ayrıntılı incelenen $poolSize karenin netlik ölçümünde üst %${max(1, ((1 - cover.sharpPct) * 100).roundToInt())} içinde.")
        }
        val kept = cover.d.crops.getValue("4:5")
        out.add("Kapak 4:5 kırpmada ayrıntının %${(kept.detailKept * 100).roundToInt()}'ini koruyor" +
            if (cover.d.faces > 0 && kept.facesInside) "; yüzler kadrajda kalıyor." else ".")
        if (members.size > 1) {
            val scales = LinkedHashMap<String, Int>()
            for (m in members) scales[m.d.scale] = (scales[m.d.scale] ?: 0) + 1
            if (scales.size > 1) out.add("Plan çeşitliliği (yüz boyutuna göre): " + scales.entries.joinToString(", ") { "${it.value} ${it.key}" } + ".")
            val hints = members.count { it.hint }
            if (hints > 0) out.add("$hints kare ekran görüntüsü/belge olabilir diye işaretlendi.")
        }
        if (style == Style.ME) {
            if (meActive) {
                val me = members.count { (it.d.meScore ?: 0.0) >= Analyzer.ME_COSINE }
                out.add("$me karede işaretlediğin yüze benzeyen bir yüz bulundu (yerel yüz eşleşmesi; hatalı olabilir).")
            } else {
                out.add("Henüz \"Bu benim\" işareti yok; yalnızca yüz bulunan kareler öne alındı, kimin olduğu bilinmiyor.")
            }
        }
        return out
    }

    fun buildPosts(
        items: Collection<Item>,
        request: Request,
        maxPosts: Int = Request.MAX_POSTS,
        likedEmbs: List<FloatArray> = emptyList(),
        excludeIds: Set<Long> = emptySet(),
        meActive: Boolean = false,
        feedback: Feedback = Feedback(),
    ): List<Post> {
        val pool = scorePool(items, request, likedEmbs, meActive, feedback).filter { it.id !in excludeIds }
        if (pool.isEmpty()) return emptyList()
        val habit = Taste.model(items.filter { it.detail != null && it.preview != null }.map { it.detail!! }, feedback)
        val style = request.style
        val its = pool.map { it.item }
        val dups = Grouping.duplicateGroups(its)
        val scenes = Grouping.sceneGroups(its)
        for (x in pool) { x.dup = dups.getValue(x.id); x.scene = scenes.getValue(x.id) }

        // Her tekrar grubundan bir temsilci (sabitlenen öncelikli).
        val reps = LinkedHashMap<String, Scored>()
        val removed = HashMap<Long, Int>()
        for (x in pool.sortedWith(compareByDescending<Scored> { it.item.pinned }.thenByDescending { it.score })) {
            val key = x.dup.toString()
            if (key !in reps) reps[key] = x
            else if (x.item.pinned) reps.putIfAbsent("pin:${x.id}", x)
            else removed[x.dup] = (removed[x.dup] ?: 0) + 1
        }
        // Olaylar bütün havuz üzerinden (tekrarlar dahil) hesaplanır; boşluklar tekrar elenince yapay olarak büyümesin.
        val keys = Grouping.events(its, style)
        val buckets = LinkedHashMap<String, MutableList<Scored>>()
        for (x in reps.values) buckets.getOrPut(keys.getValue(x.id)) { ArrayList() }.add(x)

        fun bucketRank(xs: List<Scored>): Triple<Boolean, Int, Double> {
            val strong = xs.filter { !it.weak }.map { it.score }.sortedDescending()
            return Triple(xs.any { it.item.pinned }, min(strong.size, MIN_CAROUSEL), strong.take(MIN_CAROUSEL).sum())
        }

        val posts = ArrayList<Post>()
        val pinnedPosts = HashSet<String>()
        val usedScenes = HashSet<Long>()
        val sortedBuckets = buckets.entries.sortedWith(
            compareByDescending<Map.Entry<String, MutableList<Scored>>> { bucketRank(it.value).first }
                .thenByDescending { bucketRank(it.value).second }
                .thenByDescending { bucketRank(it.value).third },
        )
        val oneEach = style != Style.DUMP && style != Style.SINGLE
        for ((key, members) in sortedBuckets) {
            var avail = members.sortedWith(compareByDescending<Scored> { it.item.pinned }.thenByDescending { it.score })
            while (avail.isNotEmpty() && (oneEach || posts.size < maxPosts)) {
                if (style == Style.DUMP) {
                    avail = avail.filter { it.scene !in usedScenes || it.item.pinned }
                    if (avail.isEmpty()) break
                }
                var toneOut = 0
                var strong = avail.filter { !it.weak || it.item.pinned }
                if (strong.isEmpty()) break
                // Renk/ışık ailesi: olayın ortanca tonundan çok uzak kare (aynı saatlerde çekilmiş ilgisiz
                // bir kare olabilir) sete alınmaz. Ölçü olayın kendi yayılımına göre; karışık ışıklı
                // olaylarda gevşer. Dump bilerek çeşitli olduğu için uygulanmaz.
                val center = toneCenter(strong)
                val spread = ImageOps.percentile(strong.map { toneDist(tone(it), center) }, 50.0)
                if (style != Style.DUMP && strong.size >= MIN_CAROUSEL) {
                    val limit = maxOf(TONE_OUTLIER * spread, TONE_FLOOR)
                    val kept = strong.filter { it.item.pinned || toneDist(tone(it), center) <= limit }
                    if (kept.isNotEmpty()) { toneOut = strong.size - kept.size; strong = kept }
                }
                val cover = strong.maxWith(compareBy<Scored> { it.item.pinned }.thenBy { it.score + 0.3 * it.fit })
                var chosen = arrayListOf(cover)
                if (style != Style.SINGLE) {
                    val sceneCount = hashMapOf(cover.scene to 1)
                    while (chosen.size < MAX_CAROUSEL) {
                        var best: Scored? = null
                        var bestGain = Double.NEGATIVE_INFINITY
                        for (x in strong) {
                            if (x in chosen) continue
                            // Aynı sahneden kare: önce ceza, sonra üst sınır (sahne grupları kalibre edilmedi).
                            val repeat = sceneCount[x.scene] ?: 0
                            if (repeat >= 4 && !x.item.pinned) continue
                            val sim = chosen.maxOf { Grouping.similarity(x.item, it.item) }
                            if (sim > 0.93 && !x.item.pinned) continue
                            val novelty = if (chosen.all { x.d.scale != it.d.scale }) 0.15 else 0.0
                            val harmony = if (style == Style.DUMP) 0.1 * max(0.0, 1 - Grouping.layoutDist(x.d.layout, cover.d.layout) * sqrt48 * 2)
                                else 0.15 * max(0.0, 1 - toneDist(tone(x), toneCenter(chosen)) / maxOf(3 * spread, TONE_FLOOR))
                            val gain = x.score - (if (style == Style.DUMP) 0.25 else 0.45) * sim + novelty + harmony -
                                (if (style == Style.DUMP) 0.25 else 0.12) * repeat + (if (x.item.pinned) 10.0 else 0.0)
                            if (gain > bestGain) { best = x; bestGain = gain }
                        }
                        if (best == null) break
                        chosen.add(best)
                        sceneCount[best.scene] = (sceneCount[best.scene] ?: 0) + 1
                    }
                    if (chosen.size < MIN_CAROUSEL) {
                        // Zayıf karelerle doldurma yok: kısa set tek kareye iner. Sabitlenenler korunur.
                        chosen = ArrayList(listOf(cover) + chosen.drop(1).filter { it.item.pinned })
                    }
                }
                val ordered = if (chosen.size > 1) order(chosen[0], chosen.drop(1)) else chosen
                val ids = ordered.map { it.id }
                val dupRemoved = ordered.sumOf { removed[it.dup] ?: 0 }
                val label = Grouping.describeEvent(key, ordered.map { it.item })
                val rs = reasons(ordered[0], ordered, label, dupRemoved, pool.size, meActive, style).toMutableList()
                if (style != Style.SINGLE && style != Style.DUMP) {
                    val flawCount = LinkedHashMap<String, Int>()
                    for (m in avail) if (!m.item.pinned) for (f in m.flaws) flawCount[f] = (flawCount[f] ?: 0) + 1
                    val flawed = avail.count { it.flaws.isNotEmpty() && !it.item.pinned }
                    if (flawed > 0) rs.add("Bu olaydan ayrıntılı incelenen $flawed kare ölçülen teknik kusur nedeniyle alınmadı (" +
                        flawCount.entries.joinToString(", ") { "${it.value} ${it.key}" } + ").")
                    if (toneOut > 0) rs.add("$toneOut kare, olayın diğer karelerinden ışık ve renk olarak çok farklı ölçüldüğü için alınmadı; aynı olaydan olmayabilir.")
                }
                if (habit != null) {
                    val (name, up) = habit.top()
                    rs.add("Beğendiğin ve değiştirdiğin karelerden öğrenilen tercih sıralamaya katıldı (en belirgin: " +
                        "$name ${if (up) "yüksek" else "düşük"}).")
                }
                if (ids.size == 1 && style != Style.SINGLE) {
                    rs.add("Tek kare öneriliyor: bu olayda 4 kareyi tamamlayacak kadar güçlü ve birbirinden farklı aday yoktu.")
                }
                val post = Post(postId(ids), ids, if (ids.size > 1) "carousel" else "single", key, label, rs)
                posts.add(post)
                if (ordered.any { it.item.pinned }) pinnedPosts.add(post.id)
                val orderedScenes = ordered.map { it.scene }.toSet()
                usedScenes.addAll(orderedScenes)
                avail = avail.filter { it !in ordered && it.scene !in orderedScenes }
                if (oneEach) break // aynı olaydan ikinci öneri yok
            }
            if (!oneEach && posts.size >= maxPosts) break
            // Yeterince set bulunduysa kalan olaylara bakmaya gerek yok.
            if (oneEach && posts.count { it.ids.size >= MIN_CAROUSEL || it.id in pinnedPosts } >= maxPosts) break
        }
        if (!oneEach) return posts
        // Her olaydan bir aday çıkarıldı: sabitlenen kare içeren öneriler, sonra 4+ karelik setler,
        // en son tek kareler (olay sırası korunur). Tek kare yalnız yeterince set yoksa önerilir.
        val ranked = posts.filter { it.id in pinnedPosts } +
            posts.filter { it.id !in pinnedPosts && it.ids.size >= MIN_CAROUSEL } +
            posts.filter { it.id !in pinnedPosts && it.ids.size < MIN_CAROUSEL }
        return ranked.take(maxPosts)
    }

    /** Ton aykırılığı: olayın ortanca uzaklığının bu katı (alt sınır TONE_FLOOR). */
    const val TONE_OUTLIER = 3.0
    const val TONE_FLOOR = 0.06

    /** Karenin genel tonu: 4x4 renk düzeninin ortalama L, a, b değeri (0..1). */
    fun tone(x: Scored): DoubleArray {
        val l = x.d.layout
        val out = DoubleArray(3)
        for (i in 0 until 16) for (c in 0 until 3) out[c] += l[i * 3 + c] / 16.0
        return out
    }

    fun toneCenter(xs: List<Scored>): DoubleArray {
        val ts = xs.map { tone(it) }
        return DoubleArray(3) { c -> ImageOps.percentile(ts.map { it[c] }, 50.0) }
    }

    fun toneDist(a: DoubleArray, b: DoubleArray): Double = sqrt((0 until 3).sumOf { (a[it] - b[it]) * (a[it] - b[it]) })

    // Python'da renk düzeni farkı norm olarak (kökten bölmeden) kullanılıyordu; layoutDist kökten bölüyor.
    private val sqrt48 = sqrt(48.0)

    /** Bir karenin yerine aynı olaydan, setteki diğer karelere benzemeyen en iyi adayı seçer. */
    fun replacement(
        items: Collection<Item>, request: Request, post: Post, position: Int,
        banned: Set<Long> = emptySet(), likedEmbs: List<FloatArray> = emptyList(), meActive: Boolean = false,
        feedback: Feedback = Feedback(),
    ): Long? {
        val pool = scorePool(items, request, likedEmbs, meActive, feedback)
        val byId = pool.associateBy { it.id }
        val target = post.ids[position]
        // Olay anahtarı yeni turlarda kayabilir: setin karelerinin bugünkü olayları kullanılır.
        val events = Grouping.events(pool.map { it.item }, request.style)
        val postEvents = post.ids.mapNotNull { events[it] }.toSet()
        val others = post.ids.filter { it != target }.mapNotNull { byId[it] }
        var best: Pair<Double, Long>? = null
        for (x in pool) {
            if (x.id in post.ids || x.id in banned || x.item.disliked || x.weak) continue
            if (request.style != Style.DUMP && request.style != Style.SINGLE && events[x.id] !in postEvents) continue
            val sim = others.maxOfOrNull { Grouping.similarity(x.item, it.item) } ?: 0.0
            if (sim > 0.93) continue
            val v = x.score - 0.45 * sim
            if (best == null || v > best.first) best = v to x.id
        }
        return best?.second
    }

    fun postsDisjoint(posts: List<Post>): Boolean {
        val seen = HashSet<Long>()
        for (p in posts) for (id in p.ids) if (!seen.add(id)) return false
        return true
    }
}
