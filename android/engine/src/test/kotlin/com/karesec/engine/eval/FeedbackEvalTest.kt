package com.karesec.engine.eval

import com.karesec.engine.*
import java.io.File
import kotlin.test.Test

/**
 * Geri bildirimden öğrenme ölçümü (benzetimli kullanıcı; gerçek kullanıcı değildir).
 *
 * Kullanıcı bir rulodaki önerilere tepki verir: tercihine uyan gönderiyi beğenir, uymayan
 * gönderide tercihine en az uyan kareyi "değiştir"ir. Öğrenilen tercih başka bir ruloda
 * (başka kareler) denenir; ölçülen, tercih edilen türün önerilerdeki payıdır. Aynı rulodaki
 * temiz gönderi oranı da raporlanır: tercih kaliteyi bozmamalı.
 *
 * KARESEC_EVAL=1 ile çalışır (yavaş).
 */
class FeedbackEvalTest {
    interface Persona {
        val name: String
        fun likes(p: Post, roll: Roll): Boolean
        /** Uymayan gönderide değiştirilecek kare. */
        fun worst(p: Post, roll: Roll, s: Session): Long?
        /** Öneri kümesinde tercih edilen türün payı (0..1). */
        fun share(posts: List<Post>, roll: Roll): Double
    }

    object Night : Persona {
        override val name = "Gece karelerini seven"
        fun night(p: Post, r: Roll) = p.ids.count { r.truth.getValue(it).storyKind == "night" } * 2 > p.ids.size
        override fun likes(p: Post, roll: Roll) = night(p, roll)
        override fun worst(p: Post, roll: Roll, s: Session) = p.ids.maxByOrNull { s.items.getValue(it).detail!!.brightness }
        override fun share(posts: List<Post>, roll: Roll) = if (posts.isEmpty()) 0.0 else posts.count { night(it, roll) }.toDouble() / posts.size
    }

    object Vertical : Persona {
        override val name = "Dikey kareleri seven"
        fun vertical(id: Long, r: Roll) = r.refs.first { it.id == id }.let { it.height > it.width }
        override fun likes(p: Post, roll: Roll) = p.ids.count { vertical(it, roll) } * 2 >= p.ids.size
        override fun worst(p: Post, roll: Roll, s: Session) = p.ids.firstOrNull { !vertical(it, roll) }
        override fun share(posts: List<Post>, roll: Roll): Double {
            val ids = posts.flatMap { it.ids }
            return if (ids.isEmpty()) 0.0 else ids.count { vertical(it, roll) }.toDouble() / ids.size
        }
    }

    private fun search(roll: Roll, prefs: Prefs, seed: Int, style: Style = Style.AUTO): Session =
        Search(roll, NoVision, MemoryCache(), prefs).run(Request(style = style, seed = seed))

    private fun clean(posts: List<Post>, roll: Roll): Double {
        if (posts.isEmpty()) return 0.0
        return posts.count { p ->
            val tr = p.ids.map { roll.truth.getValue(it) }
            p.ids.size >= 4 && tr.all { it.clean && it.kind == "photo" } && tr.map { it.burst }.toSet().size == tr.size &&
                tr.groupingBy { it.story }.eachCount().maxOf { it.value } == tr.size
        }.toDouble() / posts.size
    }

    @Test
    fun report() {
        if (System.getenv("KARESEC_EVAL") == null) return
        val n = (System.getenv("KARESEC_EVAL_ROLLS") ?: "6").toInt()
        val lines = ArrayList<String>()
        lines += "| Benzetimli kullanıcı | Tercih payı önce | Tercih payı sonra | Temiz gönderi önce | Temiz gönderi sonra | Öğrenilen örnek |"
        lines += "|---|---:|---:|---:|---:|---:|"
        for (persona in listOf(Night, Vertical)) {
            var b = 0.0; var a = 0.0; var cb = 0.0; var ca = 0.0; var ev = 0.0
            for (r in 1..n) {
                val train = Roll(r)
                var fb = Feedback()
                // İki eğitim turu: kullanıcı öneriler üzerinde gezinir.
                for (round in 1..2) {
                    val s = search(train, Prefs(feedback = fb), r * 10 + round)
                    val liked = ArrayList<DoubleArray>(); val dropped = ArrayList<DoubleArray>()
                    for (p in s.posts) {
                        if (persona.likes(p, train)) p.ids.forEach { liked.add(Taste.features(s.items.getValue(it).detail!!)) }
                        else persona.worst(p, train, s)?.let { dropped.add(Taste.features(s.items.getValue(it).detail!!)) }
                    }
                    fb = Feedback(fb.liked + liked, fb.dropped + dropped)
                }
                val test = Roll(r + 100)
                val before = search(test, Prefs(), r * 10 + 7)
                val after = search(test, Prefs(feedback = fb), r * 10 + 7)
                if (System.getenv("KARESEC_DBG") != null) {
                    val m = Taste.model(after.items.values.filter { it.detail != null }.map { it.detail!! }, fb)
                    println("DBG ${persona.name} r=$r liked=${fb.liked.size} dropped=${fb.dropped.size} dir=${m?.dir?.joinToString { "%.2f".format(it) }} " +
                        "b=${persona.share(before.posts, test)} a=${persona.share(after.posts, test)} ev0=${before.posts.map { it.event }} ev1=${after.posts.map { it.event }}")
                }
                b += persona.share(before.posts, test); a += persona.share(after.posts, test)
                cb += clean(before.posts, test); ca += clean(after.posts, test); ev += fb.evidence
            }
            lines += "| ${persona.name} | %.3f | %.3f | %.3f | %.3f | %.1f |".format(b / n, a / n, cb / n, ca / n, ev / n)
        }
        val out = lines.joinToString("\n")
        val dir = File(System.getenv("KARESEC_EVAL_DIR") ?: "build/eval")
        dir.mkdirs()
        File(dir, "feedback-${System.getenv("KARESEC_EVAL_LABEL") ?: "simdi"}.md").writeText(out + "\n")
        println(out)
    }
}
