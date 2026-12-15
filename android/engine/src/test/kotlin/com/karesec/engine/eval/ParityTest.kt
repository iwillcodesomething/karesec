package com.karesec.engine.eval

import com.karesec.engine.Analyzer
import com.karesec.engine.Composer
import com.karesec.engine.CropFit
import com.karesec.engine.Detail
import com.karesec.engine.Feedback
import com.karesec.engine.Grouping
import com.karesec.engine.Item
import com.karesec.engine.MediaRef
import com.karesec.engine.Preview
import com.karesec.engine.Request
import com.karesec.engine.Rgb
import com.karesec.engine.Search
import com.karesec.engine.Style
import com.karesec.engine.Taste
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.time.ZoneId
import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Python ↔ Kotlin eşliği. Ortak dosyalar `tests/fixtures/parity/` altındadır:
 *  - `case-(tarz).json`: bir aramanın ölçülmüş adayları ve Kotlin motorunun kararları (gruplar, olaylar,
 *    ayrıntı sırası, kusurlar, gönderiler, yerine kare). Python testi aynı girdilerle aynı kararları bekler.
 *  - `measure.json`: [SharedImages] ile iki dilde aynı tamsayı formülüyle çizilen görüntülerde
 *    netlik/gürültü/pozlama ölçüleri (toleranslı). Repoya görüntü dosyası girmez.
 * Kotlin motoru değişince bu test kırılır; `KARESEC_PARITY_WRITE=1` ile dosyalar yeniden yazılır ve
 * Python motoru da aynı değişikliği almadan Python testi geçmez.
 */
class ParityTest {
    private val dir = File("../../tests/fixtures/parity")
    private val json = Json { prettyPrint = false }

    private data class Case(val name: String, val seed: Int, val style: Style, val taste: Boolean = false)

    private val cases = listOf(
        Case("auto", 1, Style.AUTO), Case("trip", 2, Style.TRIP),
        Case("dump", 3, Style.DUMP), Case("single", 4, Style.SINGLE), Case("taste", 5, Style.AUTO, taste = true),
    )

    private fun styleName(s: Style) = s.name.lowercase()

    // ---------- dışa aktarma ----------

    private fun hex(v: Long) = java.lang.Long.toHexString(v).padStart(16, '0')
    private fun floats(a: FloatArray) = JsonArray(a.map { JsonPrimitive(it) })

    private fun itemJson(x: Item): JsonObject = buildJsonObject {
        put("id", x.id.toString())
        put("taken_ms", x.ref.takenMs?.let { JsonPrimitive(it) } ?: JsonNull)
        put("bucket", x.ref.bucket?.let { JsonPrimitive(it) } ?: JsonNull)
        put("scope", x.scope)
        put("pinned", x.pinned); put("liked", x.liked); put("disliked", x.disliked)
        val p = x.preview!!
        putJsonObject("p") {
            put("phash", hex(p.phash)); put("layout", floats(p.layout)); put("flat", p.flat)
            put("screen_hint", p.screenHint); put("doc_hint", p.docHint); put("faces", p.faces)
            put("brightness", p.brightness); put("clipped", p.clipped); put("sharp", p.sharp)
        }
        x.detail?.let { d ->
            putJsonObject("d") {
                put("phash", hex(d.phash)); put("layout", floats(d.layout))
                put("sharpness", d.sharpness); put("sharp_smooth", d.sharpSmooth); put("sharp_min", d.sharpMin)
                put("noise", d.noise); put("brightness", d.brightness); put("highlights", d.highlights)
                put("shadows", d.shadows); put("contrast", d.contrast); put("range", d.range)
                put("colorfulness", d.colorfulness); put("faces", d.faces); put("face_ratio", d.faceRatio)
                put("aspect", d.aspect)
                put("scale", d.scale)
                putJsonObject("crops") {
                    for ((k, c) in d.crops) putJsonObject(k) { put("detail_kept", c.detailKept); put("faces_inside", c.facesInside) }
                }
            }
        }
    }

    private fun decide(items: List<Item>, request: Request, fb: Feedback = Feedback()): JsonObject {
        val style = request.style
        val scored = Composer.scorePool(items, request, feedback = fb)
        val posts = Composer.buildPosts(items, request, feedback = fb)
        return buildJsonObject {
            putJsonObject("dup") { for ((k, v) in Grouping.duplicateGroups(items)) put(k.toString(), v.toString()) }
            putJsonObject("scene") { for ((k, v) in Grouping.sceneGroups(items)) put(k.toString(), v.toString()) }
            putJsonObject("events") { for ((k, v) in Grouping.events(items, style)) put(k.toString(), v) }
            putJsonArray("detail_order") { for (x in Search.detailOrderFor(items, request)) add(JsonPrimitive(x.id.toString())) }
            putJsonObject("weak") { for (s in scored) put(s.id.toString(), s.weak) }
            putJsonObject("flaws") { for (s in scored) put(s.id.toString(), JsonArray(s.flaws.map { JsonPrimitive(it) })) }
            putJsonArray("posts") {
                for (p in posts) add(buildJsonObject {
                    put("id", p.id); put("ids", JsonArray(p.ids.map { JsonPrimitive(it.toString()) }))
                    put("kind", p.kind); put("event", p.event); put("event_label", p.eventLabel)
                    put("reasons", JsonArray(p.reasons.map { JsonPrimitive(it) }))
                })
            }
            putJsonArray("replacement") {
                for ((i, p) in posts.withIndex()) for (pos in listOf(0, p.ids.size - 1).distinct()) {
                    val r = Composer.replacement(items, request, p, pos, feedback = fb)
                    add(buildJsonObject { put("post", i); put("position", pos); put("id", r?.toString()?.let { JsonPrimitive(it) } ?: JsonNull) })
                }
            }
        }
    }

    private fun sampleItems(c: Case): List<Item> {
        val roll = Roll(c.seed, ZoneId.of("UTC"))
        val (session, _) = Eval.search(roll, c.style, c.seed * 10)
        val all = session.items.values.filter { it.preview != null }
        val detailed = all.filter { it.detail != null }
        val rest = all.filter { it.detail == null }
        val step = maxOf(1, rest.size / 110)
        val picked = (detailed + rest.filterIndexed { i, _ -> i % step == 0 }.take(110)).sortedBy { it.id }
        // Tercih yollarını da sına: bir sabitlenen, bir beğenilen, bir beğenilmeyen kare.
        val det = picked.filter { it.detail != null }
        if (det.size >= 6) { det[1].pinned = true; det[3].liked = true; det[5].disliked = true }
        return picked
    }

    /** Benzetimli geri bildirim: dikey karelerin beğenildiği, yataylardan birkaçının değiştirildiği bir kullanıcı. */
    private fun feedbackFor(c: Case, items: List<Item>): Feedback {
        if (!c.taste) return Feedback()
        val det = items.filter { it.detail != null }
        val liked = det.filter { it.detail!!.aspect < 0.9 }.take(6).map { Taste.features(it.detail!!) }
        val dropped = det.filter { it.detail!!.aspect >= 0.9 }.take(3).map { Taste.features(it.detail!!) }
        return Feedback(liked, dropped)
    }

    private fun fbJson(fb: Feedback) = buildJsonObject {
        put("liked", JsonArray(fb.liked.map { f -> JsonArray(f.map { JsonPrimitive(it) }) }))
        put("dropped", JsonArray(fb.dropped.map { f -> JsonArray(f.map { JsonPrimitive(it) }) }))
    }

    private fun fbOf(o: JsonObject?) = if (o == null) Feedback() else Feedback(
        o.getValue("liked").jsonArray.map { f -> f.jsonArray.map { it.jsonPrimitive.double }.toDoubleArray() },
        o.getValue("dropped").jsonArray.map { f -> f.jsonArray.map { it.jsonPrimitive.double }.toDoubleArray() },
    )

    private fun measureImages(): List<Pair<String, Rgb>> = SharedImages.NAMES.map { it to SharedImages.render(it) }

    private fun measureJson(img: Rgb): JsonObject {
        val p = Analyzer.preview(img, img.w, img.h)
        val d = Analyzer.detail(img, emptyList())
        return buildJsonObject {
            put("sharp_smooth", d.sharpSmooth); put("sharp_min", d.sharpMin); put("noise", d.noise)
            put("p_brightness", p.brightness); put("p_clipped", p.clipped); put("p_sharp", p.sharp)
            put("doc_hint", p.docHint)
        }
    }

    @Test
    fun writeFixtures() {
        if (System.getenv("KARESEC_PARITY_WRITE") == null) return
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        dir.mkdirs()
        for (c in cases) {
            val items = sampleItems(c)
            val request = Request(style = c.style)
            val fb = feedbackFor(c, items)
            val obj = buildJsonObject {
                put("style", styleName(c.style)); put("details", request.details)
                put("items", JsonArray(items.map { itemJson(it) }))
                put("feedback", fbJson(fb))
                put("expect", decide(items, request, fb))
            }
            File(dir, "case-${c.name}.json").writeText(json.encodeToString(JsonElement.serializer(), obj) + "\n")
        }
        val m = buildJsonObject { for ((name, rgb) in measureImages()) put(name, measureJson(rgb)) }
        File(dir, "measure.json").writeText(Json { prettyPrint = true }.encodeToString(JsonElement.serializer(), m) + "\n")
    }

    // ---------- doğrulama: Kotlin motoru ortak dosyalardaki kararları hâlâ veriyor mu ----------

    private fun floatsOf(e: JsonElement) = e.jsonArray.map { it.jsonPrimitive.double.toFloat() }.toFloatArray()
    private fun unhex(s: String) = java.lang.Long.parseUnsignedLong(s, 16)

    private fun itemOf(o: JsonObject): Item {
        val p = o.getValue("p").jsonObject
        val ref = MediaRef(
            id = o.getValue("id").jsonPrimitive.long,
            takenMs = (o["taken_ms"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.long,
            bucket = (o["bucket"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content,
        )
        val item = Item(ref, o.getValue("scope").jsonPrimitive.content)
        item.pinned = o.getValue("pinned").jsonPrimitive.boolean
        item.liked = o.getValue("liked").jsonPrimitive.boolean
        item.disliked = o.getValue("disliked").jsonPrimitive.boolean
        item.preview = Preview(
            width = 0, height = 0, aspect = 1.0, phash = unhex(p.getValue("phash").jsonPrimitive.content),
            layout = floatsOf(p.getValue("layout")), flat = p.getValue("flat").jsonPrimitive.double, topColor = 0.0,
            screenHint = p.getValue("screen_hint").jsonPrimitive.boolean, docHint = p.getValue("doc_hint").jsonPrimitive.boolean,
            faces = p.getValue("faces").jsonPrimitive.int, brightness = p.getValue("brightness").jsonPrimitive.double,
            clipped = p.getValue("clipped").jsonPrimitive.double, sharp = p.getValue("sharp").jsonPrimitive.double,
        )
        (o["d"] as? JsonObject)?.let { d ->
            fun n(k: String) = d.getValue(k).jsonPrimitive.double
            item.detail = Detail(
                width = 0, height = 0, aspect = n("aspect"), sharpness = n("sharpness"), sharpSmooth = n("sharp_smooth"),
                sharpMin = n("sharp_min"), noise = n("noise"), brightness = n("brightness"), highlights = n("highlights"),
                shadows = n("shadows"), contrast = n("contrast"), range = n("range"), colorfulness = n("colorfulness"),
                faces = d.getValue("faces").jsonPrimitive.int, faceRatio = n("face_ratio"),
                scale = d.getValue("scale").jsonPrimitive.content, focus = floatArrayOf(0.5f, 0.5f), focusKind = "ayrıntı",
                thirdsDist = 0.0,
                crops = d.getValue("crops").jsonObject.mapValues { (_, c) ->
                    val co = c.jsonObject
                    CropFit(FloatArray(4), 0.0, co.getValue("detail_kept").jsonPrimitive.double, co.getValue("faces_inside").jsonPrimitive.boolean)
                },
                phash = unhex(d.getValue("phash").jsonPrimitive.content), layout = floatsOf(d.getValue("layout")),
            )
        }
        return item
    }

    @Test
    fun kotlinMatchesSharedFixtures() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        for (c in cases) {
            val f = File(dir, "case-${c.name}.json")
            val obj = Json.parseToJsonElement(f.readText()).jsonObject
            val items = obj.getValue("items").jsonArray.map { itemOf(it.jsonObject) }
            val request = Request(style = Style.valueOf(obj.getValue("style").jsonPrimitive.content.uppercase()),
                details = obj.getValue("details").jsonPrimitive.int)
            val expect = obj.getValue("expect").jsonObject
            val got = decide(items, request, fbOf(obj["feedback"] as? JsonObject))
            for (k in expect.keys) assertEquals(expect.getValue(k), got.getValue(k), "${c.name}: $k farklı (KARESEC_PARITY_WRITE=1 ile yeniden yaz, Python'u da güncelle)")
        }
    }
}

/**
 * Eşlik testi görüntüleri: tamsayı karması ve tamsayı işlemleriyle çizilir; Python testinde
 * (`tests/test_parity.py`) birebir aynı formül vardır. Böylece repoya görüntü dosyası girmez.
 */
object SharedImages {
    val NAMES = listOf("clean", "blur", "motion", "dark", "bright", "noise", "doc")
    const val W = 128
    const val H = 96

    fun h(x: Int, y: Int, s: Int): Int {
        val m = 0xFFFFFFFFL
        var n = (x.toLong() * 374761393L + y.toLong() * 668265263L + s.toLong() * 1274126177L) and m
        n = ((n xor (n ushr 13)) * 1274126177L) and m
        n = n xor (n ushr 16)
        return (n and 0xFF).toInt()
    }

    private fun boxH(src: Array<IntArray>, r: Int): Array<IntArray> = Array(3) { c ->
        IntArray(W * H) { i ->
            val x = i % W; val y = i / W
            var s = 0
            for (k in -r..r) s += src[c][y * W + (x + k).coerceIn(0, W - 1)]
            s / (2 * r + 1)
        }
    }

    private fun boxV(src: Array<IntArray>, r: Int): Array<IntArray> = Array(3) { c ->
        IntArray(W * H) { i ->
            val x = i % W; val y = i / W
            var s = 0
            for (k in -r..r) s += src[c][(y + k).coerceIn(0, H - 1) * W + x]
            s / (2 * r + 1)
        }
    }

    fun render(name: String): Rgb {
        var ch: Array<IntArray>
        if (name == "doc") {
            val v = IntArray(W * H) { i ->
                val x = i % W; val y = i / W
                val text = x in 16 until W - 16 && y in 12 until H - 12 && (y / 6) % 2 == 0 && (x / 4) % 3 != 0
                if (text) 40 else 240
            }
            ch = arrayOf(v, v.copyOf(), v.copyOf())
        } else {
            ch = Array(3) { IntArray(W * H) }
            for (i in 0 until W * H) {
                val x = i % W; val y = i / W
                val t = h(x / 3, y / 3, 7)
                ch[0][i] = t
                ch[1][i] = t * 3 / 4 + h(x / 7, y / 7, 8) / 4
                ch[2][i] = 255 - t
            }
            when (name) {
                "blur" -> ch = boxV(boxH(ch, 2), 2)
                "motion" -> ch = boxH(ch, 3)
                "dark" -> ch = Array(3) { c -> IntArray(W * H) { ch[c][it] * 30 / 100 } }
                "bright" -> ch = Array(3) { c -> IntArray(W * H) { minOf(255, ch[c][it] * 230 / 100) } }
            }
            val amp = if (name == "noise") 34 else 4
            ch = Array(3) { c -> IntArray(W * H) { i -> (ch[c][i] + h(i % W, i / W, 9 + c) % (2 * amp + 1) - amp).coerceIn(0, 255) } }
        }
        return Rgb.of(W, H) { x, y -> Rgb.argb(ch[0][y * W + x], ch[1][y * W + x], ch[2][y * W + x]) }
    }
}
