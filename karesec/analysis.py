"""Yerel görüntü ölçümleri.

Önizleme (ucuz): tekrar/benzerlik için hash ve renk düzeni, en-boy oranı,
ekran görüntüsü/belge İPUCU, isteğe bağlı görsel özellik vektörü.
Önizlemeden netlik veya kalite HÜKMÜ verilmez.

Ayrıntı (pahalı): netlik, pozlama, kontrast, renk canlılığı, yüz varlığı ve
boyutu (plan ölçeği), odak noktası, 4:5 ve 1:1 kırpma uygunluğu.

Bunlar ölçümdür; paylaşılabilirlik kanıtı değildir. İnsanların çekiciliği veya
bedeni puanlanmaz.
"""
from __future__ import annotations

import hashlib
from pathlib import Path

import cv2
import numpy as np
from PIL import Image, ImageOps

CROPS = {"4:5": 4 / 5, "1:1": 1.0}


def load_rgb(path: Path, max_side: int) -> tuple[np.ndarray, int, int]:
    with Image.open(path) as src:
        im = ImageOps.exif_transpose(src).convert("RGB")
        width, height = im.size
        im.thumbnail((max_side, max_side), Image.Resampling.LANCZOS)
        return np.asarray(im), width, height


def phash(gray: np.ndarray) -> str:
    small = cv2.resize(gray, (32, 32), interpolation=cv2.INTER_AREA).astype(np.float32)
    dct = cv2.dct(small)[:8, :8].flatten()[1:]
    bits = dct > np.median(dct)
    return f"{sum(int(b) << i for i, b in enumerate(bits)):016x}"


def hamming(a: str, b: str) -> int:
    return (int(a, 16) ^ int(b, 16)).bit_count()


def color_layout(rgb: np.ndarray) -> list[float]:
    """4x4 Lab ortalaması: renk dağılımının kaba düzeni (sahne tekrarı için)."""
    lab = cv2.cvtColor(cv2.resize(rgb, (4, 4), interpolation=cv2.INTER_AREA), cv2.COLOR_RGB2LAB).astype(np.float32)
    return (lab.reshape(-1) / 255).round(4).tolist()


def colorfulness(rgb: np.ndarray) -> float:
    r, g, b = [rgb[..., i].astype(np.float32) for i in range(3)]
    rg, yb = r - g, 0.5 * (r + g) - b
    return float(np.hypot(rg.std(), yb.std()) + 0.3 * np.hypot(rg.mean(), yb.mean()))


def _flat_fraction(gray: np.ndarray, block=8) -> float:
    h, w = (gray.shape[0] // block) * block, (gray.shape[1] // block) * block
    if h == 0 or w == 0:
        return 0.0
    tiles = gray[:h, :w].reshape(h // block, block, w // block, block).astype(np.float32)
    return float((tiles.std(axis=(1, 3)) < 1.5).mean())


def analyze_preview(path: Path, vision=None) -> dict:
    data = Path(path).read_bytes()
    rgb, width, height = load_rgb(path, 256)
    gray = cv2.cvtColor(rgb, cv2.COLOR_RGB2GRAY)
    aspect = width / height
    flat = _flat_fraction(gray)
    sat = cv2.cvtColor(rgb, cv2.COLOR_RGB2HSV)[..., 1].astype(np.float32) / 255
    long_ratio = max(aspect, 1 / aspect)
    # İpuçları: sınıflandırıcı değildir, eleme nedeni olarak tek başına kullanılmaz.
    q = (rgb // 32).reshape(-1, 3).astype(np.int32)
    top_color = float(np.bincount(q[:, 0] * 64 + q[:, 1] * 8 + q[:, 2]).max() / len(q))
    screen_hint = bool(long_ratio >= 1.95 and top_color >= 0.45 and flat >= 0.2)
    doc_hint = bool((gray > 200).mean() > 0.6 and sat.mean() < 0.12 and flat >= 0.35)
    out = {
        "width": width, "height": height, "aspect": round(aspect, 4),
        "phash": phash(gray), "layout": color_layout(rgb),
        "mean": (rgb.reshape(-1, 3).mean(axis=0) / 255).round(4).tolist(),
        "flat": round(flat, 4), "top_color": round(top_color, 4), "screen_hint": screen_hint, "doc_hint": doc_hint,
        "digest": hashlib.sha256(data).hexdigest(), "bytes": len(data),
    }
    emb = vision.embed(rgb) if vision else None
    return out, emb


def _focus_point(gray: np.ndarray, faces) -> tuple[float, float, str]:
    h, w = gray.shape
    if faces:
        areas = np.array([f[2] * f[3] for f in faces])
        cx = sum((f[0] + f[2] / 2) * a for f, a in zip(faces, areas)) / areas.sum()
        cy = sum((f[1] + f[3] / 2) * a for f, a in zip(faces, areas)) / areas.sum()
        return float(cx / w), float(cy / h), "yüz"
    energy = np.abs(cv2.Laplacian(cv2.GaussianBlur(gray, (5, 5), 0), cv2.CV_32F))
    energy = cv2.GaussianBlur(energy, (0, 0), max(h, w) / 20)
    total = energy.sum()
    if total <= 0:
        return 0.5, 0.5, "merkez"
    ys, xs = np.mgrid[0:h, 0:w]
    return float((energy * xs).sum() / total / w), float((energy * ys).sum() / total / h), "ayrıntı"


def crop_box(width: int, height: int, ratio: float, fx: float, fy: float):
    """Odak noktasını içine alan, en büyük `ratio` (g/y) kırpma kutusu (piksel)."""
    if width / height > ratio:
        cw, ch = round(height * ratio), height
    else:
        cw, ch = width, round(width / ratio)
    x = int(min(max(fx * width - cw / 2, 0), width - cw))
    y = int(min(max(fy * height - ch / 2, 0), height - ch))
    return x, y, cw, ch


def analyze_detail(path: Path, vision=None) -> tuple[dict, np.ndarray | None]:
    rgb, width, height = load_rgb(path, 1024)
    gray = cv2.cvtColor(rgb, cv2.COLOR_RGB2GRAY)
    h, w = gray.shape
    lap = cv2.Laplacian(gray, cv2.CV_64F)
    # 4x4 karo; en net karoların ölçüsü (arka planı bulanık portreleri cezalandırmamak için).
    tiles = [lap[i * h // 4:(i + 1) * h // 4, j * w // 4:(j + 1) * w // 4].var() for i in range(4) for j in range(4)]
    sharp = float(np.percentile(tiles, 85))
    faces = vision.faces(rgb) if vision else []
    faces = [f for f in faces if f[2] * f[3] >= 0.0015 * w * h]
    face_ratio = max((f[2] * f[3] / (w * h) for f in faces), default=0.0)
    scale = "yakın" if face_ratio >= 0.05 else ("orta" if face_ratio >= 0.008 else "geniş")
    fx, fy, focus_kind = _focus_point(gray, faces)
    energy = np.abs(lap).astype(np.float32)
    total_energy = float(energy.sum()) or 1.0
    crops = {}
    for name, ratio in CROPS.items():
        x, y, cw, ch = crop_box(w, h, ratio, fx, fy)
        inside = all(f[0] >= x and f[1] >= y and f[0] + f[2] <= x + cw and f[1] + f[3] <= y + ch for f in faces)
        crops[name] = {
            "box": [x / w, y / h, cw / w, ch / h],
            "area": round(cw * ch / (w * h), 4),
            "detail_kept": round(float(energy[y:y + ch, x:x + cw].sum()) / total_energy, 4),
            "faces_inside": inside,
        }
    thirds = min(np.hypot(fx - a, fy - b) for a in (1 / 3, 2 / 3) for b in (1 / 3, 2 / 3))
    p5, p95 = np.percentile(gray, [5, 95])
    out = {
        "width": width, "height": height, "aspect": round(width / height, 4),
        "sharpness": round(sharp, 2),
        "brightness": round(float(gray.mean()) / 255, 4),
        "highlights": round(float((gray >= 250).mean()), 4),
        "shadows": round(float((gray <= 5).mean()), 4),
        "contrast": round(float(gray.std()) / 255, 4),
        "range": round(float(p95 - p5) / 255, 4),
        "colorfulness": round(colorfulness(rgb), 2),
        "faces": len(faces),
        "face_ratio": round(face_ratio, 4),
        "scale": scale,
        "focus": [round(fx, 4), round(fy, 4)],
        "focus_kind": focus_kind,
        "thirds_dist": round(float(thirds), 4),
        "crops": crops,
        "phash": phash(gray),
        "layout": color_layout(rgb),
    }
    emb = vision.embed(rgb) if vision else None
    return out, emb
