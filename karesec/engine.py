import json
import time
from .core import Request, VERSION, analyze, group_duplicates, build_posts, rank
from .photos import AccessBlocked


class Engine:
    def __init__(self, store, adapter):
        self.store, self.adapter = store, adapter

    def items(self, jid):
        with self.store.db() as db:
            rows = db.execute('''SELECT c.*,COALESCE(f.liked,0) liked,COALESCE(f.pinned,0) pinned
                FROM candidates c JOIN seen s ON c.id=s.candidate
                LEFT JOIN feedback f ON c.id=f.candidate WHERE s.job=? AND c.analysis IS NOT NULL''', (jid,)).fetchall()
        return [dict(r, a=json.loads(r["analysis"])) for r in rows]

    def run(self, jid):
        s = self.store
        job = s.job(jid)
        request = Request(**json.loads(job["request"]))
        def stop():
            return s.job(jid)["status"] in {"cancelled", "cancelling"}
        s.update(jid, status="running", error=None)
        counters = {k: job[k] for k in ("previews", "details", "bytes")}
        try:
            # Resume reuses persisted seen candidates and counts; no budget reset.
            s.update(jid, phase="Adaylar bulunuyor")
            if counters["previews"] < request.previews:
                for item in self.adapter.discover(request, stop):
                    if stop():
                        return
                    if not request.allows(item.get("taken")):
                        continue
                    with s.db() as db:
                        exists = db.execute("SELECT 1 FROM seen WHERE job=? AND candidate=?", (jid, item["id"])).fetchone()
                    if exists:
                        continue
                    if counters["previews"] >= request.previews:
                        break
                    s.register(item)
                    path = s.cached(item["id"], "preview")
                    if not path:
                        data = self.adapter.download(item)
                        counters["bytes"] += len(data)
                        s.update(jid, bytes=counters["bytes"])
                        path = s.save_image(item["id"], "preview", data)
                    a = analyze(path)
                    with s.db() as db:
                        db.execute("INSERT INTO seen VALUES(?,?)", (jid, item["id"]))
                        # Do not replace a reusable high-resolution analysis with a preview.
                        row = s.candidate(item["id"])
                        if not row["analysis"] or row["version"] != VERSION:
                            db.execute("UPDATE candidates SET analysis=?,version=?,error=NULL WHERE id=?", (json.dumps(a), VERSION, item["id"]))
                        db.execute("UPDATE jobs SET previews=previews+1 WHERE id=?", (jid,))
                    counters["previews"] += 1
                    if counters["previews"] % 25 == 0:
                        self.refine(jid, request, counters, stop, batch=4)
                if stop():
                    return
            self.refine(jid, request, counters, stop, batch=request.details)
            if stop():
                return
            s.update(jid, status="done", phase="Gönderiler hazır" if json.loads(s.job(jid)["posts"]) else "Uygun aday bulunamadı; aramayı yönlendirin")
        except AccessBlocked as exc:
            s.update(jid, status="blocked", error=exc.code, phase=str(exc))
        except Exception:
            # Never expose browser errors containing private URLs or session data.
            s.update(jid, status="error", error="processing", phase="İşlem tamamlanamadı. Bağlantıyı kontrol edip devam edin.")

        finally:
            if s.job(jid)["status"] == "cancelling":
                s.update(jid, status="cancelled", phase="Durduruldu; tamamlanan sonuçlar korundu")

    def refine(self, jid, request, counters, stop, batch):
        s = self.store
        s.update(jid, phase="Benzerler gruplanıyor")
        items = self.items(jid)
        groups = group_duplicates(items)
        with s.db() as db:
            for cid, group in groups.items():
                db.execute("UPDATE candidates SET group_id=? WHERE id=?", (group, cid))
        chosen, seen_groups = [], set()
        # Spread detail allocation across capture days / source scopes.
        pools = {}
        for item in sorted(items, key=rank, reverse=True):
            if groups[item["id"]] in seen_groups:
                continue
            seen_groups.add(groups[item["id"]])
            pools.setdefault(item.get("taken") or item["scope"], []).append(item)
        while any(pools.values()):
            for pool in pools.values():
                if pool:
                    chosen.append(pool.pop(0))
        n = 0
        for item in chosen:
            if stop():
                return
            if item["a"].get("detailed") and s.cached(item["id"], "detail"):
                continue
            if counters["details"] >= request.details or n >= batch:
                break
            path = s.cached(item["id"], "detail")
            if not path:
                data = self.adapter.download(item, detail=True)
                counters["bytes"] += len(data)
                s.update(jid, bytes=counters["bytes"])
                path = s.save_image(item["id"], "detail", data)
            a = analyze(path, detailed=True)
            with s.db() as db:
                db.execute("UPDATE candidates SET analysis=?,version=? WHERE id=?", (json.dumps(a), VERSION, item["id"]))
                db.execute("UPDATE jobs SET details=details+1 WHERE id=?", (jid,))
            counters["details"] += 1
            n += 1
        detailed = [x for x in self.items(jid) if x["a"].get("detailed") and s.cached(x["id"], "detail")]
        posts = build_posts(detailed, request.style)
        s.update(jid, phase="Gönderi hazırlanıyor", posts=json.dumps(posts))
        if posts and not s.job(jid)["first_result"]:
            s.update(jid, first_result=time.time())
