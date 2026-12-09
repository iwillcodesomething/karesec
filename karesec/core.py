from __future__ import annotations

import hashlib
import io
import json
import sqlite3
import time
import zipfile
from dataclasses import dataclass, asdict
from datetime import date
from pathlib import Path

import cv2
import numpy as np
from PIL import Image, ImageOps

VERSION = "rules-0.1"

@dataclass
class Request:
    style: str = "auto"
    query: str = ""
    start: str | None = None
    end: str | None = None
    previews: int = 400
    details: int = 40
    older: bool = False

    def __post_init__(self):
        if self.style not in {"auto", "dump", "trip", "single", "me"}:
            raise ValueError("Geçersiz tarz")
        if not 1 <= self.previews <= 500 or not 1 <= self.details <= 50:
            raise ValueError("Bütçe sınırı: 500 önizleme / 50 ayrıntı")
        for value in (self.start, self.end):
            if value:
                date.fromisoformat(value)
        if self.start and self.end and self.start > self.end:
            raise ValueError("Başlangıç tarihi bitişten sonra olamaz")
        if len(self.query) > 200:
            raise ValueError("Arama metni en fazla 200 karakter")

    def allows(self, taken):
        if not self.start and not self.end:
            return True
        if not taken:
            return False  # Unknown capture dates never silently cross a boundary.
        return (not self.start or taken >= self.start) and (not self.end or taken <= self.end)


class Store:
    def __init__(self, root: Path, cache_limit=512 * 1024 * 1024):
        self.root = Path(root)
        self.root.mkdir(parents=True, exist_ok=True, mode=0o700)
        self.cache = self.root / "cache"
        self.cache.mkdir(exist_ok=True, mode=0o700)
        self.limit = cache_limit
        with self.db() as db:
            db.executescript('''
            CREATE TABLE IF NOT EXISTS candidates (
              id TEXT PRIMARY KEY, source TEXT NOT NULL, scope TEXT NOT NULL,
              taken TEXT, preview TEXT, detail TEXT, analysis TEXT, version TEXT,
              group_id TEXT, error TEXT);
            CREATE TABLE IF NOT EXISTS jobs (
              id INTEGER PRIMARY KEY, request TEXT, status TEXT, phase TEXT,
              previews INTEGER DEFAULT 0, details INTEGER DEFAULT 0,
              bytes INTEGER DEFAULT 0, started REAL, first_result REAL,
              posts TEXT DEFAULT '[]', error TEXT);
            CREATE TABLE IF NOT EXISTS seen (job INTEGER, candidate TEXT,
              PRIMARY KEY(job,candidate));
            CREATE TABLE IF NOT EXISTS feedback (
              candidate TEXT PRIMARY KEY, liked INTEGER DEFAULT 0, pinned INTEGER DEFAULT 0);
            CREATE TABLE IF NOT EXISTS events (job INTEGER, kind TEXT, count INTEGER, at REAL);
            ''')

    def db(self):
        db = sqlite3.connect(self.root / "state.sqlite", timeout=30)
        db.row_factory = sqlite3.Row
        return db

    def job(self, jid):
        with self.db() as db:
            row = db.execute("SELECT * FROM jobs WHERE id=?", (jid,)).fetchone()
        return dict(row) if row else None

    def update(self, jid, **values):
        allowed = {"status", "phase", "previews", "details", "bytes", "first_result", "posts", "error"}
        if not values.keys() <= allowed:
            raise ValueError("Unknown job field")
        with self.db() as db:
            db.execute("UPDATE jobs SET " + ",".join(f"{k}=?" for k in values) + " WHERE id=?", (*values.values(), jid))

    def new_job(self, request):
        with self.db() as db:
            return db.execute("INSERT INTO jobs(request,status,phase,started) VALUES(?,?,?,?)",
                              (json.dumps(asdict(request)), "queued", "Adaylar bulunuyor", time.time())).lastrowid

    def candidate(self, cid):
        with self.db() as db:
            row = db.execute("SELECT * FROM candidates WHERE id=?", (cid,)).fetchone()
        return dict(row) if row else None

    def register(self, item):
        # Identity is a verified DOM photo permalink, never the expiring image URL.
        with self.db() as db:
            db.execute("INSERT INTO candidates(id,source,scope,taken) VALUES(?,?,?,?) ON CONFLICT(id) DO UPDATE SET scope=excluded.scope,taken=COALESCE(excluded.taken,candidates.taken)",
                       (item["id"], item["source"], item["scope"], item.get("taken")))

    def cached(self, cid, kind):
        row = self.candidate(cid)
        path = self.cache / row[kind] if row and row[kind] else None
        if path and path.is_file():
            path.touch()
            return path
        return None

    def save_image(self, cid, kind, data):
        if kind not in {"preview", "detail"}:
            raise ValueError("Invalid image kind")
        # Decode before committing cache state. Never mark failed downloads analyzed.
        with Image.open(io.BytesIO(data)) as im:
            im.verify()
        if len(data) > self.limit:
            raise ValueError("Görüntü önbellek sınırından büyük")
        name = hashlib.sha256(f"{cid}:{kind}".encode()).hexdigest() + ".img"
        path = self.cache / name
        temp = path.with_suffix(".tmp")
        temp.write_bytes(data)
        temp.replace(path)
        with self.db() as db:
            db.execute(f"UPDATE candidates SET {kind}=?,error=NULL WHERE id=?", (name, cid))
        self.clean(exclude={name})
        return path

    def clean(self, exclude=frozenset()):
        files = sorted(self.cache.glob("*.img"), key=lambda p: p.stat().st_mtime)
        total = sum(p.stat().st_size for p in files)
        for path in files:
            if total <= self.limit:
                break
            if path.name not in exclude:
                total -= path.stat().st_size
                path.unlink(missing_ok=True)
                with self.db() as db:
                    db.execute("UPDATE candidates SET preview=NULL WHERE preview=?", (path.name,))
                    db.execute("UPDATE candidates SET detail=NULL WHERE detail=?", (path.name,))

    def feedback(self, cid, liked=None, pinned=None):
        if not self.candidate(cid):
            raise ValueError("Fotoğraf bulunamadı")
        with self.db() as db:
            db.execute("INSERT OR IGNORE INTO feedback(candidate) VALUES(?)", (cid,))
            for key, value in (("liked", liked), ("pinned", pinned)):
                if value is not None:
                    db.execute(f"UPDATE feedback SET {key}=? WHERE candidate=?", (int(bool(value)), cid))


def analyze(path, detailed=False):
    with Image.open(path) as src:
        im = ImageOps.exif_transpose(src).convert("RGB")
        width, height = im.size
        im.thumbnail((768, 768) if detailed else (128, 128))
        arr = np.array(im)
    gray = cv2.cvtColor(arr, cv2.COLOR_RGB2GRAY)
    small = cv2.resize(gray, (32, 32)).astype(np.float32)
    dct = cv2.dct(small)[:8, :8].flatten()[1:]
    bits = dct > np.median(dct)
    phash = sum(int(b) << i for i, b in enumerate(bits))
    color = arr.reshape(-1, 3).mean(axis=0) / 255
    result = {"hash": phash, "color": color.tolist(), "width": width, "height": height,
              "digest": hashlib.sha256(Path(path).read_bytes()).hexdigest(), "detailed": detailed,
              "clipping": float(((gray < 8) | (gray > 247)).mean()),
              "document_hint": bool((gray > 235).mean() > .70),
              "crop_retained": min(width / height / .8, .8 / (width / height))}
    if detailed:
        # Descriptive measurements, not calibrated shareability or attractiveness.
        result["edge_variance"] = float(cv2.Laplacian(gray, cv2.CV_64F).var())
        result["contrast"] = float(gray.std())
    return result


def group_duplicates(items):
    parents = list(range(len(items)))
    def root(i):
        while parents[i] != i:
            parents[i] = parents[parents[i]]
            i = parents[i]
        return i
    for i, a in enumerate(items):
        for j in range(i):
            b = items[j]
            aa, bb = a["a"], b["a"]
            same = aa["digest"] == bb["digest"]
            near = ((aa["hash"] ^ bb["hash"]).bit_count() <= 6 and
                    np.linalg.norm(np.array(aa["color"]) - bb["color"]) < .12)
            if same or near:
                parents[root(i)] = root(j)
    return {x["id"]: items[root(i)]["id"] for i, x in enumerate(items)}


def rank(item):
    a = item["a"]
    return (2 * item.get("liked", 0) + min(np.log1p(a.get("edge_variance", 0)) / 10, 1)
            + a["crop_retained"] + a.get("contrast", 0) / 128 - a["clipping"])


def build_posts(items, style="auto", max_posts=3):
    # Disjoint proposals. Trip/auto group strictly by capture day, otherwise by album.
    ordered = sorted(items, key=lambda x: (x.get("pinned", 0), rank(x)), reverse=True)
    groups = group_duplicates(ordered)
    unique, used_groups = [], set()
    for item in ordered:
        g = groups[item["id"]]
        if g not in used_groups or item.get("pinned"):
            unique.append(item)
            used_groups.add(g)
    buckets = {}
    for item in unique:
        event = item.get("taken") or (item["scope"] if item["scope"].startswith("album:") else item["id"])
        key = "dump" if style in {"dump", "single"} else event
        buckets.setdefault(key, []).append(item)
    posts = []
    for candidates in sorted(buckets.values(), key=lambda xs: (any(x.get("pinned") for x in xs), max(rank(x) for x in xs)), reverse=True):
        while candidates and len(posts) < max_posts:
            cover = candidates.pop(0)
            selected = [cover]
            if style != "single":
                while candidates and len(selected) < 8:
                    # Favor complementary framing with color continuity, penalize similarity.
                    best = max(candidates, key=lambda x: 100 * x.get("pinned", 0) + rank(x) + .3 * min(abs(x["a"]["width"] / x["a"]["height"] - y["a"]["width"] / y["a"]["height"]) for y in selected)
                               - .2 * np.linalg.norm(np.array(x["a"]["color"]) - cover["a"]["color"]))
                    selected.append(best)
                    candidates.remove(best)
                if len(selected) < 4:
                    # No padding of a short set. Remaining photos may become singles.
                    candidates = selected[1:] + candidates
                    selected = [cover]
            posts.append({"ids": [x["id"] for x in selected], "reason":
                          "Tekrar grupları azaltıldı; kapak kırpma payı ve görüntü ölçümleriyle seçildi.",
                          "crop": "original"})
        if len(posts) >= max_posts:
            break
    return posts


def export_post(store, post):
    output = io.BytesIO()
    with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED) as z:
        for index, cid in enumerate(post["ids"], 1):
            path = store.cached(cid, "detail")
            if not path:
                raise ValueError("Ayrıntılı görüntü önbellekte yok; aramayı sürdürün")
            with Image.open(path) as src:
                im = ImageOps.exif_transpose(src).convert("RGB")
                if post.get("crop") == "4:5":
                    w, h = im.size
                    size = (min(w, int(h * .8)), min(h, int(w / .8)))
                    im = ImageOps.fit(im, size)
                buf = io.BytesIO()
                im.save(buf, "JPEG", quality=95)  # strips EXIF/private source URLs
                z.writestr(f"{index:02d}.jpg", buf.getvalue())
        z.writestr("order.json", json.dumps({"files": [f"{i:02d}.jpg" for i in range(1, len(post["ids"]) + 1)],
                                            "crop": post.get("crop", "original"),
                                            "resolution": "observed browser image; not guaranteed original"}))
    return output.getvalue()
