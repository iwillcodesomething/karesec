import json
import os
import queue
import secrets
import threading
from pathlib import Path

from fastapi import FastAPI, Request as HTTPRequest, HTTPException
from fastapi.responses import HTMLResponse, FileResponse, Response
from .core import Store, Request, export_post
from .engine import Engine
from .photos import GooglePhotos, AccessBlocked


def create_app(root=None, adapter_factory=GooglePhotos, start_worker=True):
    root = Path(root or os.environ.get("KARESEC_HOME", Path.home() / ".karesec"))
    root.mkdir(parents=True, exist_ok=True, mode=0o700)
    store = Store(root)
    token = secrets.token_urlsafe(32)
    work = queue.Queue()
    connection = {"state": "disconnected", "message": "Google hesabınızı bağlayın"}
    with store.db() as db:
        db.execute("UPDATE jobs SET status='paused',phase='Kesilen işlem devam ettirilebilir' WHERE status IN ('running','queued','cancelling')")
    app = FastAPI(docs_url=None, redoc_url=None, openapi_url=None)
    app.state.store = store
    app.state.token = token

    def worker():
        adapter = adapter_factory(root)
        engine = Engine(store, adapter)
        while True:
            action, jid = work.get()
            try:
                if action == "connect":
                    adapter.connect()
                    connection.update(state="connected", message="Tarayıcı bağlantısı açık; aday keşfiyle erişim sınanacak")
                elif action == "job":
                    if store.job(jid)["status"] != "cancelled":
                        engine.run(jid)
            except AccessBlocked as exc:
                connection.update(state=exc.code, message=str(exc))
            except Exception:
                connection.update(state="error", message="Tarayıcı açılamadı; Chromium kurulumu ve masaüstü erişimini kontrol edin")
            finally:
                work.task_done()
    if start_worker:
        threading.Thread(target=worker, daemon=True).start()

    @app.middleware("http")
    async def local_only(req, call_next):
        if req.url.hostname not in {"127.0.0.1", "localhost", "testserver"}:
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
        response.headers["Content-Security-Policy"] = "default-src 'self'; img-src 'self'; style-src 'self'; script-src 'self'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'"
        return response

    def job(jid):
        found = store.job(jid)
        if not found:
            raise HTTPException(404, "İşlem bulunamadı")
        return found

    def idle_edit(jid):
        found = job(jid)
        if found["status"] in {"queued", "running", "cancelling"}:
            raise HTTPException(409, "Düzenlemek için işlemi durdurun veya tamamlanmasını bekleyin")
        return found

    @app.get("/", response_class=HTMLResponse)
    def index():
        return (Path(__file__).parent / "static/index.html").read_text().replace("__TOKEN__", token)

    @app.get("/static/{name}")
    def static(name: str):
        if name not in {"app.js", "style.css"}:
            raise HTTPException(404)
        return FileResponse(Path(__file__).parent / "static" / name)

    @app.get("/api/status")
    def status():
        with store.db() as db:
            jobs = [dict(x) for x in db.execute("SELECT * FROM jobs ORDER BY id DESC LIMIT 20")]
        for row in jobs:
            row["posts"] = json.loads(row["posts"])
            row["request"] = json.loads(row["request"])
            row["first_result_seconds"] = row["first_result"] - row["started"] if row["first_result"] else None
        return {"connection": connection, "jobs": jobs}

    @app.post("/api/connect")
    def connect():
        work.put(("connect", None))
        return {"ok": True}

    @app.post("/api/jobs")
    async def new(req: HTTPRequest):
        data = await req.json()
        previous = data.pop("continue_from", None)
        with store.db() as db:
            if db.execute("SELECT 1 FROM jobs WHERE status IN ('queued','running','cancelling')").fetchone():
                raise HTTPException(409, "Önce etkin işlemi durdurun")
        try:
            request = Request(**data)
        except (ValueError, TypeError) as exc:
            raise HTTPException(400, str(exc)) from None
        if previous is not None:
            job(previous)
        jid = store.new_job(request)
        if previous is not None:
            with store.db() as db:
                rows = db.execute("SELECT c.id,c.taken FROM candidates c JOIN seen s ON c.id=s.candidate WHERE s.job=?", (previous,)).fetchall()
                for row in rows:
                    if request.allows(row["taken"]):
                        db.execute("INSERT OR IGNORE INTO seen VALUES(?,?)", (jid, row["id"]))
        work.put(("job", jid))
        return {"id": jid}

    @app.post("/api/jobs/{jid}/cancel")
    def cancel(jid: int):
        found = job(jid)
        store.update(jid, status="cancelling" if found["status"] == "running" else "cancelled", phase="Durduruluyor; mevcut ağ isteği tamamlanacak")
        return {"ok": True}

    @app.post("/api/jobs/{jid}/resume")
    def resume(jid: int):
        found = job(jid)
        with store.db() as db:
            busy = db.execute("SELECT 1 FROM jobs WHERE status IN ('running','queued','cancelling')").fetchone()
        if busy or found["status"] in {"running", "queued", "cancelling", "done"}:
            raise HTTPException(409, "Bu işlem şu anda sürdürülemez")
        store.update(jid, status="queued")
        work.put(("job", jid))
        return {"ok": True}

    @app.get("/api/jobs/{jid}/candidates")
    def candidates(jid: int):
        job(jid)
        result = []
        for x in Engine(store, None).items(jid):
            if x["a"].get("detailed") and store.cached(x["id"], "detail"):
                result.append({k: x[k] for k in ("id", "source", "taken", "liked", "pinned")} | {"width": x["a"]["width"], "height": x["a"]["height"]})
        return result

    @app.get("/api/image/{cid}")
    def image(cid: str):
        path = store.cached(cid, "detail") or store.cached(cid, "preview")
        if not path:
            raise HTTPException(404)
        # Re-encode to a known image type and strip metadata.
        from PIL import Image, ImageOps
        import io
        with Image.open(path) as im:
            im = ImageOps.exif_transpose(im).convert("RGB")
            im.thumbnail((1200, 1200))
            buf = io.BytesIO()
            im.save(buf, "JPEG", quality=88)
        return Response(buf.getvalue(), media_type="image/jpeg")

    @app.post("/api/feedback/{cid}")
    async def feedback(cid: str, req: HTTPRequest):
        data = await req.json()
        if not set(data) <= {"liked", "pinned"} or any(type(v) is not bool for v in data.values()):
            raise HTTPException(400)
        try:
            store.feedback(cid, **data)
        except ValueError as exc:
            raise HTTPException(404, str(exc)) from None
        return {"ok": True}

    @app.post("/api/preferences/reset")
    def reset():
        with store.db() as db:
            db.execute("DELETE FROM feedback")
        return {"ok": True}

    @app.post("/api/jobs/{jid}/posts/{index}")
    async def edit(jid: int, index: int, req: HTTPRequest):
        found = idle_edit(jid)
        posts = json.loads(found["posts"])
        if not 0 <= index < len(posts):
            raise HTTPException(404)
        data = await req.json()
        ids = data.get("ids", [])
        if not isinstance(ids, list) or not all(isinstance(x, str) for x in ids) or not 1 <= len(ids) <= 8 or len(set(ids)) != len(ids):
            raise HTTPException(400, "1–8 farklı fotoğraf seçin")
        valid = {x["id"] for x in candidates(jid)}
        if not set(ids) <= valid or data.get("crop") not in {"original", "4:5"}:
            raise HTTPException(400)
        with store.db() as db:
            pinned = {x[0] for x in db.execute("SELECT candidate FROM feedback WHERE pinned=1")}
        if not (set(posts[index]["ids"]) & pinned) <= set(ids):
            raise HTTPException(409, "Sabitlenmiş fotoğraf çıkarılamaz")
        posts[index].update(ids=ids, crop=data["crop"])
        store.update(jid, posts=json.dumps(posts))
        return {"ok": True}

    @app.get("/api/jobs/{jid}/posts/{index}/export")
    def export(jid: int, index: int):
        found = idle_edit(jid)
        posts = json.loads(found["posts"])
        if not 0 <= index < len(posts):
            raise HTTPException(404)
        try:
            data = export_post(store, posts[index])
        except ValueError as exc:
            raise HTTPException(409, str(exc)) from None
        return Response(data, media_type="application/zip", headers={"Content-Disposition": 'attachment; filename="karesec-post.zip"'})
    return app


def main():
    import uvicorn
    uvicorn.run(create_app(), host="127.0.0.1", port=8765, access_log=False)

if __name__ == "__main__":
    main()
