"""Python ↔ Kotlin (Android) motor eşliği.

Ortak dosyalar Kotlin testinde üretilir (android/engine/.../eval/ParityTest.kt, KARESEC_PARITY_WRITE=1):
aynı ölçülmüş adaylarla iki motor aynı grupları, olayları, ayrıntı sırasını, kusurları, gönderileri ve
gerekçeleri vermelidir. Görüntü ölçüleri (netlik, gürültü, pozlama) iki dilde aynı formülle çizilen görüntülerde toleransla karşılaştırılır.
Görüntüler çizilmiş sahnelerdir; gerçek fotoğraf veya kişisel veri değildir.
"""
from __future__ import annotations

import json
from pathlib import Path

import numpy as np
import pytest

from karesec import analysis
from karesec.composer import build_posts, replacement, score_pool
from karesec.engine import detail_order
from karesec.grouping import duplicate_groups, events, scene_groups
from karesec.request import Request

DIR = Path(__file__).parent / "fixtures" / "parity"
CASES = sorted(DIR.glob("case-*.json"))


def _items(raw):
    out = []
    for o in raw:
        x = dict(o)
        x["p"] = dict(o["p"])
        if o.get("d"):
            x["d"] = dict(o["d"])
        else:
            x.pop("d", None)
        out.append(x)
    return out


# score_pool ve build_posts sözlüklere alan ekler; her karar temiz bir kopyayla sınanır.
_fresh = _items


@pytest.mark.parametrize("path", CASES, ids=[p.stem for p in CASES])
def test_decisions_match_kotlin(path):
    case = json.loads(path.read_text())
    exp = case["expect"]
    req = Request(style=case["style"], details=case["details"])
    raw = case["items"]
    fb = case.get("feedback") or None

    items = _fresh(raw)
    assert duplicate_groups(items) == exp["dup"]
    assert scene_groups(items) == exp["scene"]
    assert events(items, req.style) == exp["events"]

    order, _, _ = detail_order(_fresh(raw), req)
    assert [x["id"] for x in order] == exp["detail_order"]

    pool = score_pool(_fresh(raw), req, feedback=fb)
    assert {x["id"]: x["weak"] for x in pool} == exp["weak"]
    assert {x["id"]: x["flaws"] for x in pool} == exp["flaws"]

    posts = build_posts(_fresh(raw), req, feedback=fb)
    got = [{"id": p["id"], "ids": p["ids"], "kind": p["kind"], "event": p["event"],
            "event_label": p["event_label"], "reasons": p["reasons"]} for p in posts]
    assert got == exp["posts"]

    reps = []
    for i, p in enumerate(posts):
        for pos in sorted({0, len(p["ids"]) - 1}):
            reps.append({"post": i, "position": pos, "id": replacement(_fresh(raw), req, p, pos, feedback=fb)})
    assert reps == exp["replacement"]


# --- Ortak görüntüler: Kotlin SharedImages ile birebir aynı tamsayı formülü (repoya görüntü dosyası girmez) ---
W, H = 128, 96
M32 = 0xFFFFFFFF


def _h(x, y, s):
    n = (x * 374761393 + y * 668265263 + s * 1274126177) & M32
    n = ((n ^ (n >> 13)) * 1274126177) & M32
    n ^= n >> 16
    return n & 0xFF


def _box_h(ch, r):
    out = np.zeros_like(ch)
    for k in range(-r, r + 1):
        idx = np.clip(np.arange(W) + k, 0, W - 1)
        out += ch[:, :, idx]
    return out // (2 * r + 1)


def _box_v(ch, r):
    out = np.zeros_like(ch)
    for k in range(-r, r + 1):
        idx = np.clip(np.arange(H) + k, 0, H - 1)
        out += ch[:, idx, :]
    return out // (2 * r + 1)


def shared_image(name):
    ys, xs = np.mgrid[0:H, 0:W]
    hv = np.vectorize(_h)
    if name == "doc":
        text = (xs >= 16) & (xs < W - 16) & (ys >= 12) & (ys < H - 12) & ((ys // 6) % 2 == 0) & ((xs // 4) % 3 != 0)
        v = np.where(text, 40, 240).astype(np.int64)
        ch = np.stack([v, v, v])
    else:
        t = hv(xs // 3, ys // 3, 7).astype(np.int64)
        ch = np.stack([t, t * 3 // 4 + hv(xs // 7, ys // 7, 8) // 4, 255 - t])
        if name == "blur":
            ch = _box_v(_box_h(ch, 2), 2)
        elif name == "motion":
            ch = _box_h(ch, 3)
        elif name == "dark":
            ch = ch * 30 // 100
        elif name == "bright":
            ch = np.minimum(255, ch * 230 // 100)
        amp = 34 if name == "noise" else 4
        ch = np.stack([np.clip(ch[c] + hv(xs, ys, 9 + c) % (2 * amp + 1) - amp, 0, 255) for c in range(3)])
    return np.ascontiguousarray(np.moveaxis(ch, 0, -1).astype(np.uint8))


def test_measurements_match_kotlin(tmp_path):
    from PIL import Image

    m = json.loads((DIR / "measure.json").read_text())
    assert len(m) >= 7, "ölçü dosyası eksik"
    for name, want in m.items():
        rgb = shared_image(name)
        g = analysis.gray_k(rgb)
        gs = analysis.gaussian5(g)
        got = {
            "sharp_smooth": analysis._pctl(analysis.tile_variances(analysis.laplacian_k(gs)), 85.0),
            "sharp_min": analysis.directional_sharpness(gs),
            "noise": analysis.noise_sigma(g),
            **{"p_" + k: v for k, v in analysis.preview_extras(rgb).items()},
        }
        for k, v in got.items():
            assert v == pytest.approx(want[k], rel=1e-3, abs=1e-4), f"{name}.{k}"
        # Belge ipucu: iki motor aynı karara varmalı (geçici dosya; repoya girmez).
        path = tmp_path / f"{name}.png"
        Image.fromarray(rgb).save(path)
        preview, _ = analysis.analyze_preview(path)
        assert preview["doc_hint"] == want["doc_hint"], f"{name}.doc_hint"


def test_fixtures_present():
    assert len(CASES) >= 4
