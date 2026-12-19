"""Ön eleme, tekrar gruplama, set kurma ve dışa aktarma."""
import io
import json
import zipfile
from pathlib import Path

import pytest
from PIL import Image

from karesec.analysis import analyze_detail, analyze_preview, crop_box
from karesec.composer import build_posts, posts_disjoint, replacement
from karesec.export import export_post
from karesec.grouping import duplicate_groups, event_key, merge_trip_days, scene_groups
from karesec.request import Request
from karesec.store import Store
from karesec.adapters.base import Candidate
from tests.conftest import jpeg, scene, screenshot


def item(tmp, cid, rgb, taken="2026-11-01", scope="recent", detail=True, **extra):
    p = Path(tmp) / f"{cid}.jpg"
    p.write_bytes(jpeg(rgb))
    pa, _ = analyze_preview(p)
    da = analyze_detail(p)[0] if detail else None
    return {"id": cid, "taken": taken, "scope": scope, "p": pa, "d": da, "emb": None,
            "pinned": 0, "liked": 0, "disliked": 0, **extra}


def test_duplicate_and_scene_grouping(tmp_path):
    base = scene(1)
    items = [item(tmp_path, "a", base), item(tmp_path, "a2", base),  # aynı kare
             item(tmp_path, "b", scene(1, noise=4)),                # hafif gürültü: neredeyse aynı
             item(tmp_path, "c", scene(2)), item(tmp_path, "d", scene(3))]
    dups = duplicate_groups(items)
    assert dups["a"] == dups["a2"] == dups["b"]
    assert len({dups["a"], dups["c"], dups["d"]}) == 3
    scenes = scene_groups(items)
    assert scenes["a"] == scenes["b"] and scenes["c"] != scenes["d"]


def test_screenshot_is_flagged_not_rejected_by_sharpness(tmp_path):
    shot = item(tmp_path, "s", screenshot(1), detail=False)
    photo = item(tmp_path, "p", scene(5), detail=False)
    tall = item(tmp_path, "t", scene(3, size=(900, 1950), noise=3), detail=False)
    assert shot["p"]["screen_hint"] and not photo["p"]["screen_hint"] and not tall["p"]["screen_hint"]
    assert "sharpness" not in shot["p"], "düşük çözünürlüklü önizlemeden netlik kararı verilmez"


def test_square_grid_crop_of_screenshot_is_flagged(tmp_path):
    """Google Fotoğraflar ızgarasındaki gibi ortadan kare kesilmiş küçük resimde en-boy işe yaramaz."""
    full = screenshot(2)
    h, w = full.shape[:2]
    y0 = (h - w) // 2
    shot = item(tmp_path, "sq", full[y0:y0 + w], detail=False)
    photo = item(tmp_path, "ph", scene(7, size=(900, 900), noise=3), detail=False)
    assert shot["p"]["screen_hint"] and not photo["p"]["screen_hint"]


def test_blur_measured_on_detail(tmp_path):
    sharp = item(tmp_path, "s", scene(9))["d"]["sharpness"]
    blurred = item(tmp_path, "b", scene(9, blur=5))["d"]["sharpness"]
    assert blurred < sharp / 5


def test_crop_box_keeps_focus_and_ratio():
    x, y, w, h = crop_box(4000, 3000, 4 / 5, 0.9, 0.5)
    assert abs(w / h - 0.8) < 0.01 and h == 3000 and x + w == 4000
    x, y, w, h = crop_box(3000, 4000, 1.0, 0.5, 0.0)
    assert (w, h, y) == (3000, 3000, 0)


def test_trip_days_merge_only_when_adjacent():
    m = merge_trip_days(["day:2026-07-01", "day:2026-07-02", "day:2026-07-03", "day:2026-07-10"])
    assert m["day:2026-07-01"] == m["day:2026-07-03"] != m["day:2026-07-10"]
    assert event_key({"id": "x", "taken": None, "scope": "recent"}, "trip").startswith("solo:")


def build_pool(tmp, days=3, per_day=6):
    pool = []
    for d in range(days):
        for k in range(per_day):
            pool.append(item(tmp, f"d{d}k{k}", scene(d * 50 + k, size=(800, 600)), taken=f"2026-11-0{d + 1}"))
    return pool


def test_posts_are_distinct_and_trip_does_not_mix_days(tmp_path):
    pool = build_pool(tmp_path)
    posts = build_posts(pool, Request(style="trip"), max_posts=3)
    assert posts and posts_disjoint(posts)
    by_id = {x["id"]: x for x in pool}
    for p in posts:
        assert len({by_id[i]["taken"] for i in p["ids"]}) == 1 or p["event"].startswith("trip:")
        assert 1 <= len(p["ids"]) <= 8
        assert p["reasons"] and not any("model" in r.lower() for r in p["reasons"])


def test_trip_with_days_far_apart_stays_separate(tmp_path):
    pool = [item(tmp_path, f"a{k}", scene(k, size=(800, 600)), taken="2026-01-05") for k in range(5)]
    pool += [item(tmp_path, f"b{k}", scene(100 + k, size=(800, 600)), taken="2026-06-20") for k in range(5)]
    for p in build_posts(pool, Request(style="trip"), max_posts=3):
        assert len({i[0] for i in p["ids"]}) == 1


def test_duplicates_not_padded_into_one_post(tmp_path):
    base = scene(7, size=(800, 600))
    pool = [item(tmp_path, f"x{k}", base) for k in range(6)] + [item(tmp_path, "y", scene(8, size=(800, 600)))]
    posts = build_posts(pool, Request(style="dump"), max_posts=3)
    for p in posts:
        assert len([i for i in p["ids"] if i.startswith("x")]) <= 1


def test_pinned_kept_and_replacement_skips_pinned(tmp_path):
    pool = build_pool(tmp_path, days=1, per_day=8)
    pool[5]["pinned"] = 1
    posts = build_posts(pool, Request(), max_posts=1)
    assert "d0k5" in posts[0]["ids"]
    post = posts[0]
    pos = next(i for i, cid in enumerate(post["ids"]) if cid != "d0k5")
    new = replacement(pool, Request(), post, pos, banned=set(post["ids"]))
    assert new is None or new not in post["ids"]


def test_export_order_crop_and_no_exif(tmp_path):
    s = Store(tmp_path / "h")
    ids = []
    for k, size in enumerate([(1600, 1200), (1200, 1600), (1000, 1000)]):
        cid = f"e{k}"
        s.register(Candidate(id=cid, source="https://photos.google.com/photo/x", scope="recent"))
        s.save_image(cid, "detail", jpeg(scene(k, size=size)))
        ids.append(cid)
    post = {"ids": ["e2", "e0", "e1"], "crop": "4:5", "focus": {}}
    data = export_post(s, post, {}, "1080")
    z = zipfile.ZipFile(io.BytesIO(data))
    assert z.namelist() == ["01.jpg", "02.jpg", "03.jpg", "siralama.json"]
    meta = json.loads(z.read("siralama.json"))
    assert meta["files"][0]["cover"] is True
    for name in ["01.jpg", "02.jpg", "03.jpg"]:
        im = Image.open(io.BytesIO(z.read(name)))
        assert abs(im.width / im.height - 0.8) < 0.01 and im.width <= 1080
        assert not im.getexif()
    # sıra kapakla başlar: 01.jpg kare kaynaktan (e2) gelir → 1000 px'ten büyütülmez
    assert Image.open(io.BytesIO(z.read("01.jpg"))).height <= 1000
    full = zipfile.ZipFile(io.BytesIO(export_post(s, {"ids": ids, "crop": "original"}, {}, "full")))
    assert Image.open(io.BytesIO(full.read("01.jpg"))).size == (1600, 1200)


def test_export_missing_detail_is_an_error(tmp_path):
    s = Store(tmp_path)
    with pytest.raises(FileNotFoundError):
        export_post(s, {"ids": ["nope"], "crop": "4:5"}, {}, "full")
