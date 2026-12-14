"""SQLite durum deposu ve disk sınırlı görüntü önbelleği.

Saklanan: kaynak kimliği ve bağlantısı, kaynak kapsamı, çekim tarihi (varsa ve
kaynağı), boyutlar, önbellek durumu, analiz + model sürümü, benzerlik grubu,
kullanıcı geri bildirimi, işler ve ölçümler.
Saklanmayan: geçici görüntü URL'leri, parola, çerez.
"""
from __future__ import annotations

import io
import json
import os
import sqlite3
import time
import contextlib
import hashlib
from pathlib import Path

import numpy as np
from PIL import Image

SCHEMA_VERSION = 2

SCHEMA = """
CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT);
CREATE TABLE IF NOT EXISTS candidates (
  id TEXT PRIMARY KEY,
  source TEXT NOT NULL,
  scope TEXT NOT NULL,
  taken TEXT,
  taken_origin TEXT,
  first_seen REAL,
  position REAL,
  preview_file TEXT,
  detail_file TEXT,
  width INTEGER,
  height INTEGER,
  preview_analysis TEXT,
  detail_analysis TEXT,
  analysis_version TEXT,
  embedding BLOB,
  group_id TEXT,
  scene_id TEXT,
  error TEXT,
  error_count INTEGER DEFAULT 0
);
CREATE TABLE IF NOT EXISTS jobs (
  id INTEGER PRIMARY KEY,
  request TEXT NOT NULL,
  parent INTEGER,
  status TEXT NOT NULL,
  phase TEXT,
  previews INTEGER DEFAULT 0,
  details INTEGER DEFAULT 0,
  reused INTEGER DEFAULT 0,
  failed INTEGER DEFAULT 0,
  bytes INTEGER DEFAULT 0,
  started REAL,
  first_result REAL,
  finished REAL,
  active_seconds REAL DEFAULT 0,
  cursor TEXT DEFAULT '{}',
  posts TEXT DEFAULT '[]',
  error TEXT
);
CREATE TABLE IF NOT EXISTS seen (job INTEGER, candidate TEXT, carried INTEGER DEFAULT 0,
  PRIMARY KEY(job, candidate));
CREATE TABLE IF NOT EXISTS feedback (
  candidate TEXT PRIMARY KEY,
  liked INTEGER DEFAULT 0,
  pinned INTEGER DEFAULT 0,
  disliked INTEGER DEFAULT 0,
  updated REAL
);
CREATE TABLE IF NOT EXISTS events (job INTEGER, kind TEXT, detail TEXT, at REAL);
"""

JOB_FIELDS = {"status", "phase", "previews", "details", "reused", "failed", "bytes", "first_result",
              "finished", "active_seconds", "cursor", "posts", "error"}
ACTIVE = ("queued", "running", "cancelling")


def emb_to_blob(vec) -> bytes:
    return np.asarray(vec, dtype=np.float16).tobytes()


def blob_to_emb(blob):
    if not blob:
        return None
    return np.frombuffer(blob, dtype=np.float16).astype(np.float32)


class Store:
    def __init__(self, root: Path, cache_limit: int | None = None):
        self.root = Path(root)
        self.root.mkdir(parents=True, exist_ok=True, mode=0o700)
        self.cache = self.root / "cache"
        self.cache.mkdir(exist_ok=True, mode=0o700)
        mb = int(os.environ.get("KARESEC_CACHE_MB", "512"))
        self.limit = cache_limit if cache_limit is not None else mb * 1024 * 1024
        self.path = self.root / "state.sqlite"
        self._migrate_legacy()
        with self.db() as db:
            db.executescript(SCHEMA)
            db.execute("INSERT OR IGNORE INTO meta VALUES('schema', ?)", (str(SCHEMA_VERSION),))

    def _migrate_legacy(self):
        """0.1 prototipinin şeması uyumsuz; dosyayı yedekleyip yeni başlar."""
        if not self.path.exists():
            return
        con = sqlite3.connect(self.path)
        try:
            tables = {r[0] for r in con.execute("SELECT name FROM sqlite_master WHERE type='table'")}
        finally:
            con.close()
        if tables and "meta" not in tables:
            self.path.rename(self.root / f"state.v1-{int(time.time())}.sqlite.bak")

    @contextlib.contextmanager
    def db(self):
        """Bağlantı açar, başarıda commit eder ve her durumda kapatır."""
        db = sqlite3.connect(self.path, timeout=30)
        db.row_factory = sqlite3.Row
        try:
            db.execute("PRAGMA journal_mode=WAL")
            with db:
                yield db
        finally:
            db.close()

    # -- ayarlar ------------------------------------------------------------
    def setting(self, key, default=None):
        with self.db() as db:
            row = db.execute("SELECT value FROM meta WHERE key=?", ("setting:" + key,)).fetchone()
        return json.loads(row[0]) if row else default

    def set_setting(self, key, value):
        with self.db() as db:
            if value is None:
                db.execute("DELETE FROM meta WHERE key=?", ("setting:" + key,))
            else:
                db.execute("INSERT INTO meta VALUES(?,?) ON CONFLICT(key) DO UPDATE SET value=excluded.value",
                           ("setting:" + key, json.dumps(value)))

    # -- işler --------------------------------------------------------------
    def new_job(self, request, parent=None):
        with self.db() as db:
            return db.execute(
                "INSERT INTO jobs(request,parent,status,phase,started) VALUES(?,?,?,?,?)",
                (json.dumps(request.to_dict()), parent, "queued", "Sırada", time.time())).lastrowid

    def job(self, jid):
        with self.db() as db:
            row = db.execute("SELECT * FROM jobs WHERE id=?", (jid,)).fetchone()
        return dict(row) if row else None

    def update(self, jid, **values):
        if not values.keys() <= JOB_FIELDS:
            raise ValueError("Bilinmeyen iş alanı")
        with self.db() as db:
            db.execute("UPDATE jobs SET " + ",".join(f"{k}=?" for k in values) + " WHERE id=?",
                       (*values.values(), jid))

    def bump(self, jid, field, amount=1):
        if field not in {"previews", "details", "reused", "failed", "bytes"}:
            raise ValueError("Bilinmeyen sayaç")
        with self.db() as db:
            db.execute(f"UPDATE jobs SET {field}={field}+? WHERE id=?", (amount, jid))

    def event(self, jid, kind, detail=""):
        with self.db() as db:
            db.execute("INSERT INTO events VALUES(?,?,?,?)", (jid, kind, detail, time.time()))

    def active_job(self):
        with self.db() as db:
            row = db.execute(f"SELECT id FROM jobs WHERE status IN {ACTIVE} ORDER BY id DESC LIMIT 1").fetchone()
        return row[0] if row else None

    def pause_interrupted(self):
        with self.db() as db:
            db.execute(f"UPDATE jobs SET status='paused', phase='Kesilen işlem kaldığı yerden sürdürülebilir' WHERE status IN {ACTIVE}")

    # -- adaylar ------------------------------------------------------------
    def candidate(self, cid):
        with self.db() as db:
            row = db.execute("SELECT * FROM candidates WHERE id=?", (cid,)).fetchone()
        return dict(row) if row else None

    def register(self, cand):
        with self.db() as db:
            db.execute(
                """INSERT INTO candidates(id,source,scope,taken,taken_origin,first_seen,position)
                   VALUES(?,?,?,?,?,?,?)
                   ON CONFLICT(id) DO UPDATE SET
                     taken=COALESCE(candidates.taken, excluded.taken),
                     taken_origin=COALESCE(candidates.taken_origin, excluded.taken_origin)""",
                (cand.id, cand.source, cand.scope, cand.taken, cand.taken_origin, time.time(), cand.position))

    def known_ids(self, jid=None):
        with self.db() as db:
            if jid is None:
                return {r[0] for r in db.execute("SELECT id FROM candidates")}
            return {r[0] for r in db.execute("SELECT candidate FROM seen WHERE job=?", (jid,))}

    def mark_seen(self, jid, cid, carried=False):
        with self.db() as db:
            db.execute("INSERT OR IGNORE INTO seen VALUES(?,?,?)", (jid, cid, int(carried)))

    def set_analysis(self, cid, kind, analysis, version, embedding=None):
        col = {"preview": "preview_analysis", "detail": "detail_analysis"}[kind]
        with self.db() as db:
            db.execute(f"UPDATE candidates SET {col}=?, analysis_version=?, error=NULL, width=COALESCE(?, width), height=COALESCE(?, height) WHERE id=?",
                       (json.dumps(analysis), version,
                        analysis.get("width") if kind == "detail" else None,
                        analysis.get("height") if kind == "detail" else None, cid))
            if embedding is not None and (kind == "detail" or not db.execute("SELECT embedding FROM candidates WHERE id=?", (cid,)).fetchone()[0]):
                db.execute("UPDATE candidates SET embedding=? WHERE id=?", (emb_to_blob(embedding), cid))

    def set_groups(self, mapping: dict, column="group_id"):
        if column not in {"group_id", "scene_id"}:
            raise ValueError
        with self.db() as db:
            db.executemany(f"UPDATE candidates SET {column}=? WHERE id=?", [(g, c) for c, g in mapping.items()])

    def fail(self, cid, reason):
        with self.db() as db:
            db.execute("UPDATE candidates SET error=?, error_count=error_count+1 WHERE id=?", (reason[:120], cid))

    def job_items(self, jid):
        """Bu işte görülen ve en az önizleme analizi olan adaylar + geri bildirim."""
        with self.db() as db:
            rows = db.execute(
                """SELECT c.*, COALESCE(f.liked,0) liked, COALESCE(f.pinned,0) pinned, COALESCE(f.disliked,0) disliked
                   FROM candidates c JOIN seen s ON c.id=s.candidate
                   LEFT JOIN feedback f ON c.id=f.candidate
                   WHERE s.job=? AND c.preview_analysis IS NOT NULL""", (jid,)).fetchall()
        items = []
        for r in rows:
            d = dict(r)
            d["p"] = json.loads(d.pop("preview_analysis"))
            raw = d.pop("detail_analysis")
            d["d"] = json.loads(raw) if raw else None
            d["emb"] = blob_to_emb(d.pop("embedding"))
            d["d_cached"] = bool(d["d"]) and self.cached(d["id"], "detail", touch=False) is not None
            items.append(d)
        return items

    # -- önbellek -----------------------------------------------------------
    def _name(self, cid, kind):
        return hashlib.sha256(f"{cid}:{kind}".encode()).hexdigest() + ".jpg"

    def cached(self, cid, kind, touch=True):
        if kind not in {"preview", "detail"}:
            raise ValueError
        path = self.cache / self._name(cid, kind)
        if path.is_file():
            if touch:
                os.utime(path)
            return path
        return None

    def save_image(self, cid, kind, data: bytes) -> Path:
        """Görüntüyü doğrular (bozuksa kaydetmez) ve önbelleğe yazar."""
        if kind not in {"preview", "detail"}:
            raise ValueError
        try:
            with Image.open(io.BytesIO(data)) as im:
                im.verify()
        except Exception:
            from .adapters.base import BadImage
            raise BadImage("İndirilen veri geçerli bir görüntü değil") from None
        if len(data) > self.limit:
            from .adapters.base import BadImage
            raise BadImage("Görüntü önbellek sınırından büyük")
        name = self._name(cid, kind)
        path = self.cache / name
        tmp = path.with_suffix(".tmp")
        tmp.write_bytes(data)
        tmp.replace(path)
        col = "preview_file" if kind == "preview" else "detail_file"
        with self.db() as db:
            db.execute(f"UPDATE candidates SET {col}=? WHERE id=?", (name, cid))
        self.clean(keep={name})
        return path

    def cache_usage(self):
        files = list(self.cache.glob("*.jpg"))
        return {"files": len(files), "bytes": sum(p.stat().st_size for p in files), "limit": self.limit}

    def clean(self, keep=frozenset(), limit=None):
        """En eski erişilenden başlayarak disk sınırının altına iner."""
        limit = self.limit if limit is None else limit
        files = sorted(self.cache.glob("*.jpg"), key=lambda p: p.stat().st_mtime)
        total = sum(p.stat().st_size for p in files)
        removed = 0
        for path in files:
            if total <= limit:
                break
            if path.name in keep:
                continue
            total -= path.stat().st_size
            path.unlink(missing_ok=True)
            removed += 1
            with self.db() as db:
                db.execute("UPDATE candidates SET preview_file=NULL WHERE preview_file=?", (path.name,))
                db.execute("UPDATE candidates SET detail_file=NULL WHERE detail_file=?", (path.name,))
        for tmp in self.cache.glob("*.tmp"):
            tmp.unlink(missing_ok=True)
        return removed

    # -- geri bildirim ------------------------------------------------------
    def feedback(self, cid, **values):
        if not self.candidate(cid):
            raise ValueError("Fotoğraf bulunamadı")
        allowed = {"liked", "pinned", "disliked"}
        if not values.keys() <= allowed:
            raise ValueError("Geçersiz geri bildirim")
        with self.db() as db:
            db.execute("INSERT OR IGNORE INTO feedback(candidate) VALUES(?)", (cid,))
            for key, value in values.items():
                if value is not None:
                    db.execute(f"UPDATE feedback SET {key}=?, updated=? WHERE candidate=?", (int(bool(value)), time.time(), cid))

    def pinned_ids(self):
        with self.db() as db:
            return {r[0] for r in db.execute("SELECT candidate FROM feedback WHERE pinned=1")}

    def reset_preferences(self):
        with self.db() as db:
            db.execute("DELETE FROM feedback")
        self.set_setting("person_url", None)

    def liked_embeddings(self):
        with self.db() as db:
            rows = db.execute("SELECT c.embedding FROM candidates c JOIN feedback f ON c.id=f.candidate WHERE f.liked=1 AND c.embedding IS NOT NULL").fetchall()
        return [blob_to_emb(r[0]) for r in rows]
