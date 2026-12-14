"""Yerel API: güvenlik, uçtan uca akış (deneme klasörüyle), düzenleme ve dışa aktarma."""
import io
import json
import time
import zipfile

import pytest
from fastapi.testclient import TestClient

from karesec.app import create_app
from karesec.cli import _loopback


@pytest.fixture
def client(tmp_path, library):
    app = create_app(tmp_path / "home", demo_dir=str(library))
    c = TestClient(app)
    c.headers["X-Karesec-Token"] = app.state.token
    yield c
    c.close()


def wait(c, jid, timeout=90):
    end = time.time() + timeout
    while time.time() < end:
        job = next(j for j in c.get("/api/status").json()["jobs"] if j["id"] == jid)
        if job["status"] not in {"queued", "running", "cancelling"}:
            return job
        time.sleep(0.2)
    raise AssertionError("iş bitmedi")


def test_security_host_origin_token(tmp_path):
    app = create_app(tmp_path, start_worker=False)
    c = TestClient(app)
    assert c.post("/api/connect").status_code == 403  # token yok
    assert c.post("/api/connect", headers={"X-Karesec-Token": "yanlis"}).status_code == 403
    assert c.get("/api/status", headers={"Host": "evil.example"}).status_code == 403
    ok = {"X-Karesec-Token": app.state.token}
    assert c.post("/api/connect", headers={**ok, "Origin": "http://evil.example"}).status_code == 403
    assert c.post("/api/connect", headers=ok).status_code == 200
    page = c.get("/")
    assert "default-src 'self'" in page.headers["content-security-policy"]
    assert app.state.token in page.text
    assert c.get("/static/../app.py").status_code == 404


def test_cli_refuses_non_loopback():
    assert _loopback("127.0.0.1") and _loopback("localhost") and _loopback("::1")
    assert not _loopback("0.0.0.0") and not _loopback("192.168.1.5")


def test_bad_requests_rejected(client):
    assert client.post("/api/jobs", json={"previews": 9999}).status_code == 400
    assert client.post("/api/jobs", json={"start": "2026-12-01", "end": "2026-01-01"}).status_code == 400
    assert client.post("/api/feedback/nope", json={"liked": True}).status_code == 404
    assert client.post("/api/feedback/nope", json={"liked": "evet"}).status_code == 400
    assert client.get("/api/image/nope?size=5000").status_code == 400


def test_end_to_end_demo_flow(client):
    s = client.get("/api/status").json()
    assert s["adapter"]["demo"] is True and s["adapter"]["live_verified"] is False
    jid = client.post("/api/jobs", json={"previews": 50, "details": 24}).json()["id"]
    job = wait(client, jid)
    assert job["status"] == "done", job["phase"]
    assert job["previews"] <= 50 and job["details"] <= 24
    assert job["first_result_seconds"] is not None
    posts = job["posts"]
    assert 1 <= len(posts) <= 3

    # yeniden sırala ve kırpma değiştir
    p0 = posts[0]
    if len(p0["ids"]) > 1:
        ids = p0["ids"][::-1]
        assert client.post(f"/api/jobs/{jid}/posts/0", json={"ids": ids, "crop": "1:1"}).status_code == 200
        p0 = wait(client, jid)["posts"][0]
        assert p0["ids"] == ids and p0["crop"] == "1:1"
    # başka öneride kullanılan kare eklenemez
    if len(posts) > 1:
        r = client.post(f"/api/jobs/{jid}/posts/0", json={"ids": p0["ids"] + [posts[1]["ids"][0]]})
        assert r.status_code == 400

    # sabitle: değiştirilemez ve çıkarılamaz
    pinned = p0["ids"][0]
    assert client.post(f"/api/feedback/{pinned}", json={"pinned": True}).status_code == 200
    assert client.post(f"/api/jobs/{jid}/posts/0/replace", json={"position": 0}).status_code == 409
    if len(p0["ids"]) > 1:
        r = client.post(f"/api/jobs/{jid}/posts/0", json={"ids": p0["ids"][1:]})
        assert r.status_code == 409

    # kırpma önizlemesi ve dışa aktarma
    assert client.get(f"/api/jobs/{jid}/posts/0/crop/0").headers["content-type"] == "image/jpeg"
    z = zipfile.ZipFile(io.BytesIO(client.get(f"/api/jobs/{jid}/posts/0/export?size=1080").content))
    assert z.namelist()[0] == "01.jpg" and "siralama.json" in z.namelist()
    assert len([n for n in z.namelist() if n.endswith(".jpg")]) == len(p0["ids"])

    # beğen → değerlendirme
    assert client.post(f"/api/jobs/{jid}/posts/0/accept").status_code == 200
    ev = client.get("/api/evaluation").json()
    assert ev["kabul_edilen_oneri"] == 1 and ev["kullanici_paylasma_istegi"] == "bekliyor"
    assert "photos.google.com" not in json.dumps(ev) and "/lib/" not in json.dumps(ev)

    # yeni tur: önceki kareler yeniden indirilmez, sabit kare korunur
    second = client.post("/api/jobs", json={"previews": 50, "details": 24, "continue_from": jid}).json()["id"]
    job2 = wait(client, second)
    assert job2["status"] == "done"
    assert any(pinned in p["ids"] for p in job2["posts"]), "sabitlenen kare yeni turda korunmalı"

    # tercih sıfırlama ve önbellek temizliği
    assert client.post("/api/preferences/reset").status_code == 200
    assert client.get("/api/status").json()["pinned"] == []
    assert client.post("/api/cache/clear").status_code == 200
    assert client.get("/api/status").json()["cache"]["files"] == 0
    assert client.get(f"/api/jobs/{jid}/posts/0/export").status_code == 409


def test_me_style_needs_person_page(client):
    jid = client.post("/api/jobs", json={"style": "me", "previews": 10, "details": 2}).json()["id"]
    job = wait(client, jid)
    assert job["status"] == "blocked" and job["error"] == "person_required"


def test_cancel_and_resume(client):
    jid = client.post("/api/jobs", json={"previews": 60, "details": 20}).json()["id"]
    client.post(f"/api/jobs/{jid}/cancel")
    job = wait(client, jid)
    assert job["status"] == "cancelled"
    assert client.post(f"/api/jobs/{jid}/resume").status_code == 200
    assert wait(client, jid)["status"] == "done"
