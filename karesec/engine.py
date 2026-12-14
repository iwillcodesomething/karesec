"""Bütçeli ve kademeli arama motoru.

Akış: kaynaklar → küçük gruplar hâlinde aday (önizleme) → ucuz ön eleme ve
gruplama → seçilmiş adaylara ayrıntılı analiz → set düzeyinde öneri.
Her gruptan sonra öneriler güncellenir; ilk sonuç için bütün bütçe beklenmez.

Motor Google'ı tanımaz; yalnızca adapters.base.PhotoSource protokolünü kullanır.
"""
from __future__ import annotations

import json
import random
import time

from .adapters.base import AccessBlocked, BadImage, Candidate, TransientError
from .analysis import analyze_detail, analyze_preview
from .composer import build_posts
from .grouping import duplicate_groups, event_key, scene_groups
from .request import BATCH, MAX_POSTS, Request

PHASE_DISCOVER = "Adaylar bulunuyor"
PHASE_GROUP = "Benzerler gruplanıyor"
PHASE_DETAIL = "Seçilen kareler ayrıntılı inceleniyor"
PHASE_COMPOSE = "Gönderi hazırlanıyor"
DEPTH_STRATA = 8
RETRIES = 2
NETWORK_STOP = 6  # art arda bu kadar aday ağ hatasıyla düşerse iş durur (bağlantı yok sayılır)


def as_candidate(row) -> Candidate:
    """Kayıtlı satırdan aday. Geçici önizleme adresi saklanmadığı için yoktur."""
    return Candidate(id=row["id"], source=row["source"], scope=row["scope"], taken=row.get("taken"))


class Engine:
    def __init__(self, store, adapter, vision=None, sleep=time.sleep):
        self.store, self.adapter, self.vision = store, adapter, vision
        self.sleep = sleep

    @property
    def version(self):
        return self.vision.version if self.vision else "rules-0.2+none"

    # -- yardımcılar ------------------------------------------------------
    def slots(self, jid, request, sources):
        """(kaynak sırası, derinlik) dilimleri; kaynaklar arasında dönüşümlü.

        Derinlik örneklemesi yalnızca en yeni kareleri almamak içindir: kaynağın
        kaydırılabilir yüksekliği 8 dilime bölünür, her dilimden rastgele bir
        konum seçilir. “Daha eski” isteğinde ilk %35 atlanır.
        """
        rnd = random.Random(jid * 7919 + request.seed)
        per_source = []
        for i, src in enumerate(sources):
            if src.depth_sampling:
                strata = [(k + rnd.random()) / DEPTH_STRATA for k in range(DEPTH_STRATA)]
                rnd.shuffle(strata)
                if request.older:
                    depths = [d for d in strata if d >= 0.35]
                else:
                    depths = [0.0] + strata[:DEPTH_STRATA - 1]
            else:
                depths = [None, None]
            per_source.append([(i, round(d, 4) if d is not None else None, k) for k, d in enumerate(depths)])
        out = []
        while any(per_source):
            for lane in per_source:
                if lane:
                    out.append(lane.pop(0))
        return out

    def _fetch(self, cand, detail):
        last = None
        for attempt in range(RETRIES + 1):
            try:
                data = self.adapter.download(cand, detail=detail)
                self._net_fail = 0
                return data
            except TransientError as exc:
                last = exc
                self.sleep(1.0 * (attempt + 1))
        self._net_fail = getattr(self, "_net_fail", 0) + 1
        if self._net_fail >= NETWORK_STOP:
            self._net_fail = 0
            raise AccessBlocked("network", "Ağ bağlantısı kurulamıyor; işlem durdu. Bağlantı gelince “Kesilen işlemi sürdür”.")
        raise last

    def _image(self, jid, cand, kind):
        """Önbellekte varsa kullanır; yoksa indirir. (yol, indirildi mi) döner."""
        path = self.store.cached(cand.id, kind)
        if path:
            return path, False
        data = self._fetch(cand, detail=(kind == "detail"))
        path = self.store.save_image(cand.id, kind, data)
        self.store.bump(jid, "bytes", len(data))
        return path, True

    # -- ana döngü --------------------------------------------------------
    def run(self, jid):
        s = self.store
        job = s.job(jid)
        request = Request(**json.loads(job["request"]))
        cursor = json.loads(job["cursor"] or "{}")
        started = time.monotonic()

        def stop():
            return s.job(jid)["status"] in {"cancelled", "cancelling"}

        s.update(jid, status="running", error=None, phase=PHASE_DISCOVER)
        try:
            sources = self.adapter.sources(request)
            done = {tuple(x) for x in cursor.get("done", [])}
            slots = self.slots(jid, request, sources)
            # Her dilime eşit pay: küçük bütçede de arşivin farklı derinliklerine bakılır.
            quota = max(8, -(-request.previews // max(1, len(slots))))
            early = max(2, request.details // (len(slots) + 2))
            for rnd in (0, 1):  # ikinci tur yalnızca bütçe dolmadıysa (yeni adaylar, tekrar yok)
                for slot in slots:
                    key = (*slot, rnd)
                    if stop():
                        return
                    if s.job(jid)["previews"] >= request.previews:
                        break
                    if key in done:
                        continue
                    self._discover_slot(jid, request, sources[slot[0]], slot[1], stop, quota)
                    if stop():
                        return
                    done.add(key)
                    s.update(jid, cursor=json.dumps({"done": [list(x) for x in done]}))
                    self.refine(jid, request, stop, batch=early)
            if stop():
                return
            self.refine(jid, request, stop, batch=request.details)
            if stop():
                return
            j = s.job(jid)
            if json.loads(j["posts"]):
                phase = ("Gönderiler hazır" if j["previews"] >= request.previews
                         else "Erişilebilen adaylar bitti; mevcut öneriler gösteriliyor")
            else:
                phase = "Bu turda uygun set bulunamadı. Tarih/konu değiştirin veya aramaya devam edin."
            s.update(jid, status="done", phase=phase, finished=time.time())
        except AccessBlocked as exc:
            s.update(jid, status="blocked", error=exc.code, phase=str(exc))
            s.event(jid, "blocked", exc.code)
        except Exception as exc:
            # Tarayıcı hata metinleri özel URL içerebilir; kullanıcıya gösterilmez.
            s.update(jid, status="error", error="processing",
                     phase="İşlem tamamlanamadı. Bağlantıyı kontrol edip “Kesilen işlemi sürdür” deneyin.")
            s.event(jid, "error", type(exc).__name__)
        finally:
            j = s.job(jid)
            s.update(jid, active_seconds=(j["active_seconds"] or 0) + time.monotonic() - started)
            if j["status"] == "cancelling":
                s.update(jid, status="cancelled", phase="Durduruldu; tamamlanan sonuçlar korundu")

    def _discover_slot(self, jid, request, source, depth, stop, quota=BATCH):
        s = self.store
        s.update(jid, phase=PHASE_DISCOVER)
        remaining = request.previews - s.job(jid)["previews"]
        exclude = s.known_ids(jid)
        for cand in self.adapter.discover(request, source, stop, exclude, min(quota, remaining), depth):
            if stop() or s.job(jid)["previews"] >= request.previews:
                return
            if not request.allows(cand.taken):
                s.event(jid, "outside_date")
                continue
            s.register(cand)
            row = s.candidate(cand.id)
            if row["preview_analysis"] and row["analysis_version"] == self.version:
                # Daha önce incelendi: yeniden indirme/analiz yok.
                s.mark_seen(jid, cand.id)
                s.bump(jid, "previews")
                s.bump(jid, "reused")
                continue
            try:
                path, downloaded = self._image(jid, cand, "preview")
                analysis, emb = analyze_preview(path, self.vision)
            except (TransientError, BadImage) as exc:
                s.fail(cand.id, type(exc).__name__)
                s.bump(jid, "failed")
                continue  # başarısız indirme analiz edilmiş sayılmaz
            s.set_analysis(cand.id, "preview", analysis, self.version, emb)
            s.mark_seen(jid, cand.id)
            s.bump(jid, "previews")
            if not downloaded:
                s.bump(jid, "reused")

    def detail_order(self, items, request):
        """Ayrıntı bütçesini olaylara ve sahnelere yayar; her tekrar grubundan biri."""
        dups = duplicate_groups(items)
        scenes = scene_groups(items)
        self.store.set_groups(dups, "group_id")
        self.store.set_groups(scenes, "scene_id")
        screens_ok = request.wants_screens()
        reps = {}
        ranked = sorted(items, key=lambda x: (x.get("pinned", 0), x.get("liked", 0), bool(x.get("d")),
                                              x["scope"] == "favorites", -x["p"]["flat"]), reverse=True)
        for x in ranked:
            if x.get("disliked"):
                continue
            reps.setdefault(dups[x["id"]], x)
        events = {}
        for x in reps.values():
            if (x["p"]["screen_hint"] or x["p"]["doc_hint"]) and not screens_ok:
                continue  # işaretli; niyet bunu istemiyorsa ayrıntı bütçesi harcanmaz
            events.setdefault(event_key(x, request.style), []).append(x)
        lanes = []
        for members in sorted(events.values(), key=len, reverse=True):
            seen_scene, first, later = set(), [], []
            for x in members:
                (later if scenes[x["id"]] in seen_scene else first).append(x)
                seen_scene.add(scenes[x["id"]])
            lanes.append(first + later)
        order = []
        while any(lanes):
            for lane in lanes:
                if lane:
                    order.append(lane.pop(0))
        return order

    def refine(self, jid, request, stop, batch):
        s = self.store
        items = s.job_items(jid)
        if not items:
            return
        s.update(jid, phase=PHASE_GROUP)
        order = self.detail_order(items, request)
        s.update(jid, phase=PHASE_DETAIL)
        n = 0
        for x in order:
            if stop():
                return
            if x.get("d") and x.get("analysis_version") == self.version:
                continue  # önceki turdan yeniden kullanılır
            if s.job(jid)["details"] >= request.details or n >= batch:
                break
            try:
                path, _ = self._image(jid, as_candidate(x), "detail")
                analysis, emb = analyze_detail(path, self.vision)
            except (TransientError, BadImage) as exc:
                s.fail(x["id"], type(exc).__name__)
                s.bump(jid, "failed")
                continue
            s.set_analysis(x["id"], "detail", analysis, self.version, emb)
            s.bump(jid, "details")
            n += 1
        self.compose(jid, request)

    def compose(self, jid, request):
        s = self.store
        s.update(jid, phase=PHASE_COMPOSE)
        items = s.job_items(jid)
        posts = build_posts(items, request, MAX_POSTS, s.liked_embeddings())
        by_id = {x["id"]: x for x in items}
        for post in posts:
            for cid in post["ids"]:
                if not s.cached(cid, "detail", touch=False):
                    # Önbellek sınırı nedeniyle silinmişse geri getir (ayrıntı sayılmaz).
                    try:
                        self._image(jid, as_candidate(by_id[cid]), "detail")
                    except (TransientError, BadImage):
                        pass
        s.update(jid, posts=json.dumps(posts, ensure_ascii=False))
        if posts and not s.job(jid)["first_result"]:
            s.update(jid, first_result=time.time())
            s.event(jid, "first_result", str(s.job(jid)["previews"]))
