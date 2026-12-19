"""Ortak test araçları. Gerçek fotoğraf yok; tüm görüntüler sentetik üretilir."""
from __future__ import annotations

import io
import os
import time
from datetime import datetime
from pathlib import Path

import cv2
import numpy as np
import pytest
from PIL import Image

from karesec.adapters.base import AccessBlocked, BadImage, Candidate, SourceRef, TransientError


def scene(seed: int, size=(1200, 900), shift=0, blur=0, noise=0.0) -> np.ndarray:
    """Tohuma göre farklı, kenar ve renk içeren bir sahne (RGB)."""
    w, h = size
    rng = np.random.default_rng(seed)
    base = rng.integers(40, 200, 3)
    top = rng.integers(60, 230, 3)
    grad = np.linspace(0, 1, h)[:, None, None]
    img = (base * (1 - grad) + top * grad).repeat(w, axis=1).astype(np.uint8)
    for _ in range(14):
        color = tuple(int(c) for c in rng.integers(0, 255, 3))
        x, y = int(rng.integers(0, w)), int(rng.integers(0, h))
        r = int(rng.integers(20, max(21, w // 6)))
        if rng.random() < 0.5:
            cv2.circle(img, (x + shift, y), r, color, -1)
        else:
            cv2.rectangle(img, (x + shift, y), (x + shift + r, y + r // 2), color, -1)
    for _ in range(40):
        p1 = (int(rng.integers(0, w)) + shift, int(rng.integers(0, h)))
        p2 = (p1[0] + int(rng.integers(-80, 80)), p1[1] + int(rng.integers(-80, 80)))
        cv2.line(img, p1, p2, tuple(int(c) for c in rng.integers(0, 255, 3)), 2)
    if noise:
        img = np.clip(img + np.random.default_rng(seed + 99).normal(0, noise, img.shape), 0, 255).astype(np.uint8)
    if blur:
        img = cv2.GaussianBlur(img, (0, 0), blur)
    return img


def screenshot(seed: int, size=(900, 1950)) -> np.ndarray:
    w, h = size
    img = np.full((h, w, 3), 250, np.uint8)
    rng = np.random.default_rng(seed)
    for y in range(120, h - 100, 60):
        cv2.rectangle(img, (40, y), (40 + int(rng.integers(200, w - 80)), y + 18), (40, 40, 40), -1)
    return img


def jpeg(rgb: np.ndarray, quality=92) -> bytes:
    buf = io.BytesIO()
    Image.fromarray(rgb).save(buf, "JPEG", quality=quality)
    return buf.getvalue()


def write(path: Path, rgb: np.ndarray, day: str, quality=92):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(jpeg(rgb, quality))
    ts = time.mktime(datetime.fromisoformat(day + "T12:00:00").timetuple())
    os.utime(path, (ts, ts))


def make_library(root: Path, days=6, per_day=8) -> Path:
    """Gün başına farklı sahneler + tekrarlar + bulanık kare + ekran görüntüsü."""
    lib = root / "lib"
    for d in range(days):
        day = f"2026-11-{d + 1:02d}"
        for k in range(per_day):
            seed = d * 100 + k
            write(lib / f"{day}-{k}.jpg", scene(seed), day)
        # aynı karenin yeniden sıkıştırılmış kopyası (tam tekrar adayı)
        write(lib / f"{day}-dup.jpg", scene(d * 100), day, quality=80)
        # bulanık kare
        write(lib / f"{day}-blur.jpg", scene(d * 100 + 50, blur=6), day)
    write(lib / "2026-11-03-shot.jpg", screenshot(7), "2026-11-03")
    return lib


class FakeSource:
    """Motor testleri için Google benzeri adaptör. Ağ yok."""

    name = "fake"
    live_verified = False

    def __init__(self, n=80, days=4, fail=None, fail_ids=(), bad_ids=(), transient=0):
        self.n, self.days = n, days
        self.fail, self.fail_ids, self.bad_ids = fail, set(fail_ids), set(bad_ids)
        self.transient = transient
        self.downloads = []
        self.discover_calls = 0

    def connect(self):
        pass

    def status(self):
        return {"state": "connected"}

    def current_page_url(self):
        return None

    def sources(self, request):
        if request.style == "me":
            raise AccessBlocked("person_required", "kişi yok")
        return [SourceRef("recent", "Yakın tarihler"), SourceRef("album:a", "Albüm", depth_sampling=False)]

    def discover(self, request, source, stop, exclude, limit, depth=None):
        self.discover_calls += 1
        start = int(self.n * (depth or 0))
        emitted = 0
        for i in list(range(start, self.n)) + list(range(0, start)):
            if stop() or emitted >= limit:
                return
            cid = f"c{i:04d}"
            if cid in exclude:
                continue
            emitted += 1
            day = f"2026-11-{1 + i % self.days:02d}"
            yield Candidate(id=cid, source=f"https://photos.google.com/photo/AF1Qip{i:08d}", scope=source.scope,
                            taken=day, taken_origin="test", preview_url=f"https://lh3.googleusercontent.com/x{i}",
                            position=depth)

    def download(self, cand, detail=False):
        self.downloads.append((cand.id, detail))
        if self.fail and (not self.fail_ids or cand.id in self.fail_ids):
            if self.fail == "transient":
                raise TransientError("ağ")
            raise AccessBlocked(self.fail, "test")
        if cand.id in self.bad_ids:
            raise BadImage("bozuk")
        if self.transient:
            self.transient -= 1
            raise TransientError("geçici")
        i = int(cand.id[1:])
        # her 5 karede bir, bir önceki karenin neredeyse aynısı
        seed = i - 1 if i % 5 == 4 else i
        size = (1200, 900) if detail else (400, 300)
        return jpeg(scene(seed, size=size))

    def close(self):
        pass


@pytest.fixture
def library(tmp_path):
    return make_library(tmp_path)
