"""Python ↔ Kotlin (Android) motor eşliği.

Ortak dosyalar Kotlin testinde üretilir (android/engine/.../eval/ParityTest.kt, KARESEC_PARITY_WRITE=1):
aynı ölçülmüş adaylarla iki motor aynı grupları, olayları, ayrıntı sırasını, kusurları, gönderileri ve
gerekçeleri vermelidir. Görüntü ölçüleri (netlik, gürültü, pozlama) aynı PNG'lerde toleransla karşılaştırılır.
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

    items = _fresh(raw)
    assert duplicate_groups(items) == exp["dup"]
    assert scene_groups(items) == exp["scene"]
    assert events(items, req.style) == exp["events"]

    order, _, _ = detail_order(_fresh(raw), req)
    assert [x["id"] for x in order] == exp["detail_order"]

    pool = score_pool(_fresh(raw), req)
    assert {x["id"]: x["weak"] for x in pool} == exp["weak"]
    assert {x["id"]: x["flaws"] for x in pool} == exp["flaws"]

    posts = build_posts(_fresh(raw), req)
    got = [{"id": p["id"], "ids": p["ids"], "kind": p["kind"], "event": p["event"],
            "event_label": p["event_label"], "reasons": p["reasons"]} for p in posts]
    assert got == exp["posts"]

    reps = []
    for i, p in enumerate(posts):
        for pos in sorted({0, len(p["ids"]) - 1}):
            reps.append({"post": i, "position": pos, "id": replacement(_fresh(raw), req, p, pos)})
    assert reps == exp["replacement"]


def test_measurements_match_kotlin():
    m = json.loads((DIR / "measure.json").read_text())
    assert m, "ölçü dosyası boş"
    for name, want in m.items():
        rgb, _, _ = analysis.load_rgb(DIR / "img" / f"{name}.png", 1024)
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
        # Belge ipucu: iki motor aynı karara varmalı (eşikler aynı, gri/doygunluk hesabı küçük farklı).
        preview, _ = analysis.analyze_preview(DIR / "img" / f"{name}.png")
        assert preview["doc_hint"] == want["doc_hint"], f"{name}.doc_hint"


def test_fixtures_present():
    assert len(CASES) >= 4
    assert np.all([(DIR / "img" / f"{n}.png").exists() for n in json.loads((DIR / "measure.json").read_text())])
