package com.karesec.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.karesec.engine.Analysis
import com.karesec.engine.AnalysisCache
import com.karesec.engine.Metrics
import com.karesec.engine.Prefs
import com.karesec.engine.Session
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

val KJson = Json {
    ignoreUnknownKeys = true
    allowSpecialFloatingPointValues = true
    encodeDefaults = true
}

/**
 * Analiz önbelleği (uygulamanın özel klasöründe SQLite). Yalnızca ölçümler ve
 * sahne özelliği tutulur; fotoğrafın kendisi kopyalanmaz.
 */
class AnalysisDb(context: Context) : SQLiteOpenHelper(context, "analysis.db", null, 1), AnalysisCache {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE cache (id INTEGER PRIMARY KEY, version TEXT NOT NULL, json TEXT NOT NULL, emb BLOB, updated INTEGER NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS cache")
        onCreate(db)
    }

    override fun get(id: Long): Analysis? {
        readableDatabase.rawQuery("SELECT json, emb FROM cache WHERE id = ?", arrayOf(id.toString())).use { c ->
            if (!c.moveToFirst()) return null
            val a = runCatching { KJson.decodeFromString(Analysis.serializer(), c.getString(0)) }.getOrNull() ?: return null
            val blob = if (c.isNull(1)) null else c.getBlob(1)
            return a.copy(emb = blob?.let { toFloats(it) })
        }
    }

    override fun put(id: Long, analysis: Analysis) {
        val v = ContentValues()
        v.put("id", id)
        v.put("version", analysis.version)
        v.put("json", KJson.encodeToString(Analysis.serializer(), analysis.copy(emb = null)))
        analysis.emb?.let { v.put("emb", toBytes(it)) } ?: v.putNull("emb")
        v.put("updated", System.currentTimeMillis())
        writableDatabase.insertWithOnConflict("cache", null, v, SQLiteDatabase.CONFLICT_REPLACE)
        // Önbellek sınırsız büyümesin (kare başına ~5 KB): ara sıra en eski kayıtlar silinir.
        if (++puts % 200 == 0 && count() > MAX_ROWS) {
            writableDatabase.execSQL("DELETE FROM cache WHERE id IN (SELECT id FROM cache ORDER BY updated ASC LIMIT ${count() - MAX_ROWS})")
        }
    }

    private var puts = 0

    companion object {
        /** ~100 MB üst sınır; 10.000+ fotoğraflı arşivde onlarca arama sığar. */
        const val MAX_ROWS = 20_000L
    }

    fun count(): Long = readableDatabase.rawQuery("SELECT COUNT(*) FROM cache", null).use { if (it.moveToFirst()) it.getLong(0) else 0 }

    fun clear() {
        writableDatabase.delete("cache", null, null)
    }

    private fun toBytes(f: FloatArray): ByteArray {
        val b = ByteBuffer.allocate(f.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (x in f) b.putFloat(x)
        return b.array()
    }

    private fun toFloats(b: ByteArray): FloatArray {
        val buf = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(b.size / 4) { buf.getFloat() }
    }
}

/** Küçük JSON dosyaları: tercihler, yerel ölçümler, son oturum. */
class JsonStore(private val dir: File) {
    private fun <T> read(name: String, ser: KSerializer<T>): T? {
        val f = File(dir, name)
        if (!f.isFile) return null
        return runCatching { KJson.decodeFromString(ser, f.readText()) }.getOrNull()
    }

    private fun <T> write(name: String, ser: KSerializer<T>, value: T) {
        val tmp = File(dir, "$name.tmp")
        tmp.writeText(KJson.encodeToString(ser, value))
        tmp.renameTo(File(dir, name))
    }

    fun prefs(): Prefs = read("prefs.json", Prefs.serializer()) ?: Prefs()
    fun savePrefs(p: Prefs) = write("prefs.json", Prefs.serializer(), p)
    fun metrics(): Metrics = read("metrics.json", Metrics.serializer()) ?: Metrics()
    fun saveMetrics(m: Metrics) = write("metrics.json", Metrics.serializer(), m)
    fun session(): Session? = read("session.json", Session.serializer())
    fun saveSession(s: Session) = write("session.json", Session.serializer(), s)
    fun clearSession() { File(dir, "session.json").delete() }
}
