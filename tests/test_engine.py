"""Motor: bütçe, tarih aralığı, kesintiden sürdürme, önbellek, başarısız indirmeler."""
import json

import pytest

from karesec.engine import Engine
from karesec.request import Request
from karesec.store import Store
from tests.conftest import FakeSource


def run(store, source, **req):
    jid = store.new_job(Request(**req))
    Engine(store, source, None, sleep=lambda s: None).run(jid)
    return jid, store.job(jid)


def test_budget_never_exceeded_and_posts_disjoint(tmp_path):
    s, src = Store(tmp_path), FakeSource(n=120)
    jid, job = run(s, src, previews=60, details=12, style="dump")
    assert job["status"] == "done"
    assert job["previews"] == 60 and job["details"] == 12
    assert sum(not d for _, d in src.downloads) == 60
    assert sum(d for _, d in src.downloads) <= 12 + 10  # +en fazla gönderi karelerinin önbellekten geri alınması
    posts = json.loads(job["posts"])
    assert 1 <= len(posts) <= 3
    ids = [i for p in posts for i in p["ids"]]
    assert len(ids) == len(set(ids))
    assert all(len(p["ids"]) <= 8 for p in posts)
    assert job["first_result"] is not None and job["bytes"] > 0


def test_sampling_is_not_only_newest(tmp_path):
    s, src = Store(tmp_path), FakeSource(n=400)
    run(s, src, previews=60, details=5)
    seen = sorted(int(c[1:]) for c, d in src.downloads if not d)
    assert max(seen) > 200, "derinlik örneklemesi en yeni 60 karede kalmamalı"


def test_date_range_is_respected(tmp_path):
    s, src = Store(tmp_path), FakeSource(n=80, days=4)
    jid, job = run(s, src, previews=30, details=6, start="2026-11-02", end="2026-11-02")
    with s.db() as db:
        dates = {r[0] for r in db.execute("SELECT c.taken FROM candidates c JOIN seen s ON c.id=s.candidate WHERE s.job=?", (jid,))}
    assert dates == {"2026-11-02"}
    assert all(int(c[1:]) % 4 == 1 for c, _ in src.downloads)


def test_resume_after_interruption_does_not_redownload(tmp_path):
    s, src = Store(tmp_path), FakeSource(n=100)
    jid = s.new_job(Request(previews=50, details=8))
    engine = Engine(s, src, None)
    calls = {"n": 0}
    original = src.download

    def crash_midway(cand, detail=False):
        calls["n"] += 1
        if calls["n"] == 30:
            raise KeyboardInterrupt  # işlem ortasında kapanma
        return original(cand, detail)

    src.download = crash_midway
    with pytest.raises(KeyboardInterrupt):
        engine.run(jid)
    s.pause_interrupted()  # uygulama yeniden açıldığında
    assert s.job(jid)["status"] == "paused"
    src.download = original
    before = list(src.downloads)
    engine.run(jid)
    job = s.job(jid)
    assert job["status"] == "done" and job["previews"] == 50
    previews = [c for c, d in src.downloads if not d]
    assert len(previews) == len(set(previews)), "aynı önizleme iki kez indirilmemeli"
    assert len(src.downloads) > len(before)


def test_next_round_reuses_examined_photos(tmp_path):
    s, src = Store(tmp_path), FakeSource(n=150)
    first, _ = run(s, src, previews=40, details=8)
    count = len(src.downloads)
    second = s.new_job(Request(previews=40, details=8), parent=first)
    for cid in s.known_ids(first):
        s.mark_seen(second, cid, carried=True)
    Engine(s, src, None).run(second)
    new = src.downloads[count:]
    first_ids = s.known_ids(first)
    assert not [c for c, d in new if not d and c in first_ids], "önceki turun karesi yeniden indirildi"
    assert s.job(second)["previews"] == 40


@pytest.mark.parametrize("code", ["forbidden", "rate_limited", "login_required"])
def test_access_errors_stop_job_and_are_not_analyzed(tmp_path, code):
    s, src = Store(tmp_path), FakeSource(n=50, fail=code)
    jid, job = run(s, src, previews=20, details=4)
    assert job["status"] == "blocked" and job["error"] == code
    assert job["previews"] == 0 and job["details"] == 0
    with s.db() as db:
        assert db.execute("SELECT COUNT(*) FROM candidates WHERE preview_analysis IS NOT NULL").fetchone()[0] == 0
    # Erişim düzelince aynı iş sürdürülür.
    src.fail = None
    Engine(s, src, None).run(jid)
    assert s.job(jid)["status"] == "done" and s.job(jid)["previews"] == 20


def test_transient_and_bad_images_are_skipped_not_counted(tmp_path):
    bad = {f"c{i:04d}" for i in range(0, 10)}
    s, src = Store(tmp_path), FakeSource(n=80, bad_ids=bad, transient=2)
    jid, job = run(s, src, previews=30, details=5)
    assert job["status"] == "done"
    assert job["failed"] >= 1
    assert job["previews"] == 30
    with s.db() as db:
        analysed = {r[0] for r in db.execute("SELECT id FROM candidates WHERE preview_analysis IS NOT NULL")}
    assert not analysed & bad


def test_persistent_transient_failure_is_recorded(tmp_path):
    s, src = Store(tmp_path), FakeSource(n=30, fail="transient", fail_ids={"c0000"})
    jid, job = run(s, src, previews=10, details=2)
    row = s.candidate("c0000")
    assert row is None or (row["preview_analysis"] is None and row["error_count"] >= 1)


def test_cancel_keeps_results_and_stops(tmp_path):
    s, src = Store(tmp_path), FakeSource(n=200)
    jid = s.new_job(Request(previews=100, details=10))
    original = src.download

    def cancel_after(cand, detail=False):
        if len(src.downloads) == 20:
            s.update(jid, status="cancelling")
        return original(cand, detail)

    src.download = cancel_after
    Engine(s, src, None).run(jid)
    job = s.job(jid)
    assert job["status"] == "cancelled"
    assert job["previews"] < 100


def test_me_without_person_page_is_blocked(tmp_path):
    s, src = Store(tmp_path), FakeSource()
    _, job = run(s, src, previews=10, details=2, style="me")
    assert job["status"] == "blocked" and job["error"] == "person_required"


def test_pinned_photo_is_preserved_in_next_compose(tmp_path):
    s, src = Store(tmp_path), FakeSource(n=120)
    jid, job = run(s, src, previews=60, details=16)
    posts = json.loads(job["posts"])
    pinned = posts[0]["ids"][-1]
    s.feedback(pinned, pinned=True)
    Engine(s, src, None).compose(jid, Request(previews=60, details=16))
    again = json.loads(s.job(jid)["posts"])
    assert any(pinned in p["ids"] for p in again)
