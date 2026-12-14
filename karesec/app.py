"""Yerel web arayüzü ve API. Yalnızca loopback (127.0.0.1) üzerinde dinler."""
from __future__ import annotations

import io
import json
import os
import queue
import secrets
import threading
import time
from pathlib import Path

from fastapi import FastAPI, HTTPException
from fastapi import Request as HTTPRequest
from fastapi.responses import FileResponse, HTMLResponse, Response
from PIL import Image, ImageOps

from . import __version__
from .adapters.base import AccessBlocked
from .composer import replacement
from .engine import Engine
from .export import export_post, render
from .request import STYLE_LABELS, Request
from .store import ACTIVE, Store
from .vision import Vision

STATIC = Path(__file__).parent / "static"
LOCAL_HOSTS = {"127.0.0.1", "localhost", "testserver"}


def default_root() -> Path:
    return Path(os.environ.get("KARESEC_HOME", Path.home() / ".karesec"))


def make_adapter(root, store, demo_dir=None):
    if demo_dir:
        from .adapters.folder import FolderSource
        return FolderSource(demo_dir)
    from .adapters.google_photos import GooglePhotos
    return GooglePhotos(root, person_url_getter=lambda: store.setting("person_url"))


def create_app(root=None, adapter_factory=None, start_worker=True, demo_dir=None):
    root = Path(root or default_root())
    root.mkdir(parents=True, exist_ok=True, mode=0o700)
    store = Store(root)
    vision = Vision(root)
    token = secrets.token_urlsafe(32)
    work: queue.Queue = queue.Queue()
    demo_dir = demo_dir or os.environ.get("KARESEC_DEMO_DIR")
    factory = adapter_factory or (lambda r: make_adapter(r, store, demo_dir))
    state = {"connection": {"state": "disconnected", "message": "Google hesabınızı bağlayın."},
             "models": {"state": "idle", "message": ""}, "probe": None,
             "adapter": {"demo": bool(demo_dir), "live_verified": False}}
    store.pause_interrupted()
    app = FastAPI(docs_url=None, redoc_url=None, openapi_url=None)
    app.state.store, app.state.token, app.state.work, app.state.vision = store, token, work, vision

    def worker():
        # Playwright senkron API'si tek iş parçacığında kullanılmalı; tarayıcı işleri bu kuyruktan geçer.
        adapter = factory(root)
        state["adapter"].update(demo=getattr(adapter, "name", "") == "folder_demo",
                                live_verified=getattr(adapter, "live_verified", False))
        engine = Engine(store, adapter, vision)
        while True:
            action, arg = work.get()
            try:
                if action == "connect":
                    adapter.connect()
                    state["connection"] = {"state": "connected", "message": (
                        "Deneme klasörü bağlı (Google Fotoğraflar değil)." if state["adapter"]["demo"] else
                        "KareSeç tarayıcısı Google Fotoğraflar'da açık. Erişim ilk aramada sınanacak.")}
                elif action == "job":
                    if store.job(arg)["status"] != "cancelled":
                        engine.run(arg)
                        found = store.job(arg)
                        if found["status"] == "blocked":
                            state["connection"] = {"state": found["error"], "message": found["phase"]}
                        elif found["status"] == "done" and state["connection"]["state"] != "connected":
                            state["connection"] = {"state": "connected", "message": "Bağlı."}
                elif action == "person":
                    url = adapter.current_page_url()
                    if not url:
                        state["connection"] = {"state": "person_required", "message": "KareSeç tarayıcısında önce kendi kişi sayfanızı açın, sonra tekrar deneyin."}
                    else:
                        store.set_setting("person_url", url)
                        state["connection"] = {"state": "connected", "message": "“Ben” kaynağı kaydedildi (yalnızca bu bilgisayarda)."}
                elif action == "probe":
                    from .adapters.probe import run_probe
                    report = run_probe(adapter)
                    report["karesec"] = __version__
                    path = root / f"probe-{time.strftime('%Y%m%d-%H%M%S')}.json"
                    path.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
                    state["probe"] = {"file": str(path), "report": report}
            except AccessBlocked as exc:
                state["connection"] = {"state": exc.code, "message": str(exc)}
            except Exception:
                state["connection"] = {"state": "error", "message": "Tarayıcı işlemi tamamlanamadı. Chromium kurulumunu ve masaüstü oturumunu kontrol edin."}
            finally:
                work.task_done()

    if start_worker:
        threading.Thread(target=worker, daemon=True, name="karesec-worker").start()

    @app.middleware("http")
    async def local_only(req, call_next):
        if req.url.hostname not in LOCAL_HOSTS:
            return Response(status_code=403)
        origin = req.headers.get("origin")
        if origin and origin != f"{req.url.scheme}://{req.headers.get('host')}":
            return Response(status_code=403)
        if req.method != "GET" and not secrets.compare_digest(req.headers.get("x-karesec-token", ""), token):
            return Response(status_code=403)
        response = await call_next(req)
        response.headers["Cache-Control"] = "no-store"
        response.headers["X-Content-Type-Options"] = "nosniff"
        response.headers["Referrer-Policy"] = "no-referrer"
        response.headers["Content-Security-Policy"] = (
            "default-src 'self'; img-src 'self'; style-src 'self'; script-src 'self'; connect-src 'self'; "
            "frame-ancestors 'none'; base-uri 'none'; form-action 'self'")
        return response

    # -- yardımcılar ------------------------------------------------------
    def get_job(jid):
        found = store.job(jid)
        if not found:
            raise HTTPException(404, "İşlem bulunamadı")
        return found

    def idle(jid):
        found = get_job(jid)
        if found["status"] in ACTIVE:
            raise HTTPException(409, "Düzenlemek için aramayı durdurun veya tamamlanmasını bekleyin")
        return found

    def post_at(found, index):
        posts = json.loads(found["posts"])
        if not 0 <= index < len(posts):
            raise HTTPException(404, "Öneri bulunamadı")
        return posts, posts[index]

    def detailed(jid):
        return {x["id"]: x for x in store.job_items(jid) if x.get("d") and x["d_cached"]}

    def save_posts(jid, posts):
        store.update(jid, posts=json.dumps(posts, ensure_ascii=False))

    def jpeg(im, quality=86):
        buf = io.BytesIO()
        im.save(buf, "JPEG", quality=quality)
        return Response(buf.getvalue(), media_type="image/jpeg")

    def chain_depth(jid):
        depth, cur = 1, store.job(jid)
        while cur and cur["parent"]:
            depth += 1
            cur = store.job(cur["parent"])
        return depth

    # -- sayfalar ---------------------------------------------------------
    @app.get("/", response_class=HTMLResponse)
    def index():
        return (STATIC / "index.html").read_text(encoding="utf-8").replace("__TOKEN__", token)

    @app.get("/static/{name}")
    def static(name: str):
        if name not in {"app.js", "style.css"}:
            raise HTTPException(404)
        return FileResponse(STATIC / name)

    # -- durum ------------------------------------------------------------
    @app.get("/api/status")
    def status():
        with store.db() as db:
            jobs = [dict(x) for x in db.execute("SELECT * FROM jobs ORDER BY id DESC LIMIT 10")]
        for row in jobs:
            row["posts"] = json.loads(row["posts"])
            row["request"] = json.loads(row["request"])
            row.pop("cursor", None)
            row["first_result_seconds"] = round(row["first_result"] - row["started"], 1) if row["first_result"] else None
            row["round"] = chain_depth(row["id"])
        return {
            "version": __version__,
            "connection": state["connection"],
            "adapter": state["adapter"],
            "person_set": bool(store.setting("person_url")),
            "pinned": sorted(store.pinned_ids()),
            "models": {"state": state["models"], "items": vision.status(), "version": vision.version},
            "cache": store.cache_usage(),
            "probe": {"file": Path(state["probe"]["file"]).name} if state["probe"] else None,
            "styles": STYLE_LABELS,
            "jobs": jobs,
        }

    @app.post("/api/connect")
    def connect():
        work.put(("connect", None))
        return {"ok": True}

    @app.post("/api/person/from-current-page")
    def person_set():
        work.put(("person", None))
        return {"ok": True}

    @app.post("/api/person/clear")
    def person_clear():
        store.set_setting("person_url", None)
        return {"ok": True}

    @app.post("/api/probe")
    def probe():
        work.put(("probe", None))
        return {"ok": True}

    @app.get("/api/probe/latest")
    def probe_latest():
        if not state["probe"]:
            raise HTTPException(404)
        return state["probe"]["report"]

    @app.post("/api/models/install")
    def models_install():
        if state["models"]["state"] == "running":
            raise HTTPException(409, "Kurulum sürüyor")

        def run():
            state["models"] = {"state": "running", "message": "Yerel modeller indiriliyor (yaklaşık 14 MB)…"}
            try:
                report = vision.install()
                total = sum(v["bytes"] for v in report.values())
                state["models"] = {"state": "done", "message": f"Yerel modeller kuruldu ve doğrulandı ({total / 1048576:.1f} MB indirildi)."}
            except Exception:
                state["models"] = {"state": "error", "message": "Model indirilemedi veya doğrulanamadı; kural tabanlı ölçümlerle devam ediliyor."}
        threading.Thread(target=run, daemon=True).start()
        return {"ok": True}

    # -- işler ------------------------------------------------------------
    @app.post("/api/jobs")
    async def new_job(req: HTTPRequest):
        data = await req.json()
        if not isinstance(data, dict):
            raise HTTPException(400)
        parent = data.pop("continue_from", None)
        if store.active_job():
            raise HTTPException(409, "Önce etkin aramayı durdurun")
        allowed = {"style", "query", "start", "end", "previews", "details", "older"}
        try:
            request = Request(**{k: v for k, v in data.items() if k in allowed})
        except (ValueError, TypeError) as exc:
            raise HTTPException(400, str(exc)) from None
        if parent is not None:
            if not isinstance(parent, int):
                raise HTTPException(400)
            get_job(parent)
        jid = store.new_job(request, parent)
        if parent is not None:
            # Önceki turda incelenen kareler yeniden indirilmeden taşınır; bütçeden düşmez.
            with store.db() as db:
                rows = db.execute("SELECT c.id, c.taken FROM candidates c JOIN seen s ON c.id=s.candidate WHERE s.job=?", (parent,)).fetchall()
            for row in rows:
                if request.allows(row["taken"]):
                    store.mark_seen(jid, row["id"], carried=True)
        work.put(("job", jid))
        return {"id": jid}

    @app.post("/api/jobs/{jid}/cancel")
    def cancel(jid: int):
        found = get_job(jid)
        if found["status"] not in ACTIVE:
            return {"ok": True}
        store.update(jid, status="cancelling" if found["status"] == "running" else "cancelled",
                     phase="Durduruluyor; devam eden istek tamamlanınca duracak")
        return {"ok": True}

    @app.post("/api/jobs/{jid}/resume")
    def resume(jid: int):
        found = get_job(jid)
        if store.active_job() or found["status"] in {*ACTIVE, "done"}:
            raise HTTPException(409, "Bu işlem şu anda sürdürülemez")
        store.update(jid, status="queued", phase="Sırada")
        work.put(("job", jid))
        return {"ok": True}

    @app.get("/api/jobs/{jid}/candidates")
    def candidates(jid: int):
        get_job(jid)
        out = []
        for x in detailed(jid).values():
            out.append({"id": x["id"], "taken": x["taken"], "width": x["d"]["width"], "height": x["d"]["height"],
                        "scale": x["d"]["scale"], "pinned": bool(x["pinned"]), "liked": bool(x["liked"]),
                        "source": x["source"] if x["source"].startswith("https://photos.google.com/") else None})
        return out

    @app.get("/api/image/{cid}")
    def image(cid: str, size: int = 900):
        if not 64 <= size <= 1600:
            raise HTTPException(400)
        path = store.cached(cid, "detail") or store.cached(cid, "preview")
        if not path:
            raise HTTPException(404)
        with Image.open(path) as src:
            im = ImageOps.exif_transpose(src).convert("RGB")
        im.thumbnail((size, size))
        return jpeg(im)

    @app.get("/api/jobs/{jid}/posts/{index}/crop/{position}")
    def crop_preview(jid: int, index: int, position: int):
        found = get_job(jid)
        _, post = post_at(found, index)
        if not 0 <= position < len(post["ids"]):
            raise HTTPException(404)
        cid = post["ids"][position]
        path = store.cached(cid, "detail")
        if not path:
            raise HTTPException(404)
        row = store.candidate(cid)
        focus = post.get("focus", {}).get(cid) or json.loads(row["detail_analysis"] or "{}").get("focus")
        return jpeg(render(path, post.get("crop", "4:5"), focus, 720))

    @app.post("/api/feedback/{cid}")
    async def feedback(cid: str, req: HTTPRequest):
        data = await req.json()
        if (not isinstance(data, dict) or not set(data) <= {"liked", "pinned", "disliked"}
                or any(type(v) is not bool for v in data.values())):
            raise HTTPException(400)
        try:
            store.feedback(cid, **data)
        except ValueError as exc:
            raise HTTPException(404, str(exc)) from None
        return {"ok": True}

    @app.post("/api/preferences/reset")
    def reset():
        store.reset_preferences()
        return {"ok": True}

    @app.post("/api/cache/clear")
    def cache_clear():
        if store.active_job():
            raise HTTPException(409, "Önce etkin aramayı durdurun")
        return {"ok": True, "removed": store.clean(limit=0)}

    @app.post("/api/jobs/{jid}/posts/{index}")
    async def edit(jid: int, index: int, req: HTTPRequest):
        found = idle(jid)
        posts, post = post_at(found, index)
        data = await req.json()
        if not isinstance(data, dict):
            raise HTTPException(400)
        ids = data.get("ids", post["ids"])
        crop = data.get("crop", post.get("crop", "4:5"))
        focus = data.get("focus", post.get("focus", {}))
        if (not isinstance(ids, list) or not all(isinstance(x, str) for x in ids) or not 1 <= len(ids) <= 10
                or len(set(ids)) != len(ids)):
            raise HTTPException(400, "1–10 farklı fotoğraf seçin")
        if crop not in {"original", "4:5", "1:1"} or not isinstance(focus, dict):
            raise HTTPException(400, "Geçersiz kırpma")
        for k, v in focus.items():
            if k not in ids or not (isinstance(v, list) and len(v) == 2
                                    and all(isinstance(t, (int, float)) and 0 <= t <= 1 for t in v)):
                raise HTTPException(400, "Geçersiz odak")
        valid = detailed(jid)
        others = {i for n, p in enumerate(posts) if n != index for i in p["ids"]}
        if not set(ids) <= set(valid) or set(ids) & others:
            raise HTTPException(400, "Fotoğraf bu turda yok veya başka öneride kullanılıyor")
        if not (set(post["ids"]) & store.pinned_ids()) <= set(ids):
            raise HTTPException(409, "Sabitlenen fotoğraf çıkarılamaz; önce sabiti kaldırın")
        changed = len(set(post["ids"]) - set(ids))
        post.update(ids=ids, crop=crop, focus=focus, kind="carousel" if len(ids) > 1 else "single",
                    changes=post.get("changes", 0) + changed, edited=True)
        save_posts(jid, posts)
        if changed:
            store.event(jid, "photo_changed", f"{index}:{changed}")
        return {"ok": True}

    @app.post("/api/jobs/{jid}/posts/{index}/replace")
    async def replace(jid: int, index: int, req: HTTPRequest):
        found = idle(jid)
        posts, post = post_at(found, index)
        data = await req.json()
        position = data.get("position") if isinstance(data, dict) else None
        if not isinstance(position, int) or not 0 <= position < len(post["ids"]):
            raise HTTPException(400)
        old = post["ids"][position]
        if old in store.pinned_ids():
            raise HTTPException(409, "Sabitlenen fotoğraf değiştirilemez")
        request = Request(**json.loads(found["request"]))
        used = {i for p in posts for i in p["ids"]} | set(post.get("replaced", []))
        valid = detailed(jid)
        items = [x for x in store.job_items(jid) if x["id"] in valid]
        new = replacement(items, request, post, position, banned=used, liked_embs=store.liked_embeddings())
        if not new:
            raise HTTPException(409, "Bu turda uygun başka kare yok. “Aramaya devam et” yeni adaylar bulabilir.")
        post["ids"][position] = new
        post.setdefault("replaced", []).append(old)
        post["changes"] = post.get("changes", 0) + 1
        post["edited"] = True
        post.get("focus", {}).pop(old, None)
        save_posts(jid, posts)
        store.event(jid, "photo_changed", f"{index}:1")
        return {"ok": True, "id": new}

    @app.post("/api/jobs/{jid}/posts/{index}/accept")
    def accept(jid: int, index: int):
        """“Bunu sevdim”: yerel tercih ve değerlendirme kaydı (paylaşmaz)."""
        found = idle(jid)
        posts, post = post_at(found, index)
        for cid in post["ids"]:
            store.feedback(cid, liked=True)
        post["accepted"] = True
        save_posts(jid, posts)
        store.event(jid, "accepted", json.dumps({"post": index, "round": chain_depth(jid),
                                                 "changes": post.get("changes", 0), "photos": len(post["ids"])}))
        return {"ok": True}

    @app.get("/api/jobs/{jid}/posts/{index}/export")
    def export(jid: int, index: int, size: str = "full"):
        found = idle(jid)
        _, post = post_at(found, index)
        analyses = {cid: json.loads((store.candidate(cid) or {}).get("detail_analysis") or "{}") for cid in post["ids"]}
        try:
            data = export_post(store, post, analyses, size)
        except (ValueError, FileNotFoundError) as exc:
            raise HTTPException(409, str(exc)) from None
        store.event(jid, "exported", f"{index}:{size}")
        return Response(data, media_type="application/zip",
                        headers={"Content-Disposition": f'attachment; filename="karesec-oneri-{jid}-{index + 1}.zip"'})

    @app.get("/api/evaluation")
    def evaluation():
        from .report import evaluation_summary
        return evaluation_summary(store)

    return app


def main(argv=None):
    from .cli import main as cli_main
    cli_main(argv)


if __name__ == "__main__":
    main()
