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


# --- Android motoruyla (Kotlin Analyzer) aynı tanımlı ölçüler. Eşlik testi bunları karşılaştırır. ---

def gray_k(rgb: np.ndarray) -> np.ndarray:
    """Kotlin Rgb.gray(): 0.299R + 0.587G + 0.114B, yarım yukarı yuvarlanmış (float32)."""
    f = rgb.astype(np.float32)
    v = np.float32(0.299) * f[..., 0] + np.float32(0.587) * f[..., 1] + np.float32(0.114) * f[..., 2]
    return np.floor(v + np.float32(0.5)).astype(np.float32)


def _reflect_idx(n: int, pad: int) -> np.ndarray:
    idx = np.arange(-pad, n + pad)
    idx = np.where(idx < 0, -idx, idx)
    idx = np.where(idx >= n, 2 * n - 2 - idx, idx)
    return np.clip(idx, 0, n - 1)


def gaussian5(g: np.ndarray) -> np.ndarray:
    """5x5 Gauss (sigma 1.1), kenarda yansıtma; Kotlin ImageOps.gaussian5 ile aynı."""
    sigma = 1.1
    k = np.exp(-((np.arange(5) - 2) ** 2) / (2 * sigma * sigma))
    k = k / k.sum()
    h, w = g.shape
    xi = _reflect_idx(w, 2)
    padded = g[:, xi].astype(np.float64)
    tmp = sum(padded[:, j:j + w] * k[j] for j in range(5)).astype(np.float32)
    yi = _reflect_idx(h, 2)
    padded = tmp[yi, :].astype(np.float64)
    return sum(padded[j:j + h, :] * k[j] for j in range(5)).astype(np.float32)


def laplacian_k(g: np.ndarray) -> np.ndarray:
    h, w = g.shape
    p = g[_reflect_idx(h, 1)][:, _reflect_idx(w, 1)]
    return (p[1:-1, :-2] + p[1:-1, 2:] + p[:-2, 1:-1] + p[2:, 1:-1] - np.float32(4) * g).astype(np.float32)


def _pctl(values, q: float) -> float:
    if not values:
        return 0.0
    s = sorted(values)
    pos = q / 100.0 * (len(s) - 1)
    lo = int(pos)
    hi = min(lo + 1, len(s) - 1)
    return s[lo] + (s[hi] - s[lo]) * (pos - lo)


def tile_variances(v: np.ndarray, n: int = 4) -> list[float]:
    h, w = v.shape
    out = []
    for i in range(n):
        for j in range(n):
            t = v[i * h // n:(i + 1) * h // n, j * w // n:(j + 1) * w // n].astype(np.float64)
            out.append(float((t * t).mean() - t.mean() ** 2) if t.size else 0.0)
    return out


def directional_sharpness(g: np.ndarray, n: int = 4) -> float:
    """Her karoda yatay, dikey ve iki çapraz ikinci türev enerjisinin EN KÜÇÜĞÜ; karoların 85. yüzdeliği.

    Hareket bulanıklığı tek yöndeki ayrıntıyı bütün karede siler; doğal sahnede dokulu karolar her yönde
    ayrıntı taşır.
    """
    h, w = g.shape
    tiles = []
    for i in range(n):
        for j in range(n):
            y0, y1 = max(1, i * h // n), min(h - 1, (i + 1) * h // n)
            x0, x1 = max(1, j * w // n), min(w - 1, (j + 1) * w // n)
            if y1 <= y0 or x1 <= x0:
                continue
            c = np.float32(2) * g[y0:y1, x0:x1]
            a = g[y0:y1, x0 - 1:x1 - 1] - c + g[y0:y1, x0 + 1:x1 + 1]
            b = g[y0 - 1:y1 - 1, x0:x1] - c + g[y0 + 1:y1 + 1, x0:x1]
            d1 = g[y0 - 1:y1 - 1, x0 - 1:x1 - 1] - c + g[y0 + 1:y1 + 1, x0 + 1:x1 + 1]
            d2 = g[y0 - 1:y1 - 1, x0 + 1:x1 + 1] - c + g[y0 + 1:y1 + 1, x0 - 1:x1 - 1]
            acc = [float((a * a).astype(np.float64).sum()), float((b * b).astype(np.float64).sum()),
                   float((d1 * d1).astype(np.float64).sum()) / 4.0, float((d2 * d2).astype(np.float64).sum()) / 4.0]
            tiles.append(min(acc) / ((y1 - y0) * (x1 - x0)))
    return _pctl(tiles, 85.0)


def noise_sigma(g: np.ndarray, n: int = 8) -> float:
    """Gürültü (gri seviye standart sapması). Immerkær (1996) hızlı tahmini, karoların alt %20'si."""
    h, w = g.shape
    if w < 3 * n or h < 3 * n:
        return 0.0
    k = np.sqrt(np.pi / 2) / 6
    est = []
    for i in range(n):
        for j in range(n):
            y0, y1 = max(1, i * h // n), min(h - 1, (i + 1) * h // n)
            x0, x1 = max(1, j * w // n), min(w - 1, (j + 1) * w // n)
            if y1 <= y0 or x1 <= x0:
                continue
            S = lambda dy, dx: g[y0 + dy:y1 + dy, x0 + dx:x1 + dx]
            v = (S(-1, -1) - 2 * S(-1, 0) + S(-1, 1) - 2 * S(0, -1) + 4 * S(0, 0) - 2 * S(0, 1)
                 + S(1, -1) - 2 * S(1, 0) + S(1, 1))
            est.append(float(k * np.abs(v).astype(np.float64).sum() / v.size))
    return _pctl(est, 20.0)


def preview_extras(rgb: np.ndarray) -> dict:
    """Önizlemede seri içi temsilci seçimi için kaba ölçüler (Kotlin Preview.brightness/clipped/sharp)."""
    g = gray_k(rgb)
    n = g.size
    return {
        "brightness": round(float(g.astype(np.float64).sum()) / n / 255, 6),
        "clipped": round(float(((g <= 8).sum() + (g >= 247).sum()) / n), 6),
        "sharp": round(directional_sharpness(gaussian5(g)), 6),
    }


def central_doc_hint(rgb: np.ndarray, flat: float) -> bool:
    """Masada çekilmiş sayfa: orta bölge (%15–%85) parlak, renksiz ve düz."""
    h, w = rgb.shape[:2]
    c = rgb[h * 15 // 100:h * 85 // 100, w * 15 // 100:w * 85 // 100].astype(np.int32)
    if c.size == 0:
        return False
    mx, mn = c.max(axis=2), c.min(axis=2)
    sat = np.where(mx == 0, 0.0, (mx - mn) / np.maximum(mx, 1))
    g = gray_k(rgb)[h * 15 // 100:h * 85 // 100, w * 15 // 100:w * 85 // 100]
    return bool((g > 200).mean() > 0.6 and sat.mean() < 0.10 and flat >= 0.3)


def uniform_rows(gray: np.ndarray) -> float:
    """Bütün genişliği boyunca gri değeri en çok 3 seviye değişen satırların payı."""
    h, w = gray.shape[:2]
    if w < 8 or h < 8:
        return 0.0
    g = gray.astype(np.int32)
    return float(((g.max(axis=1) - g.min(axis=1)) <= 3).mean())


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
    # Kare kesit küçük resimde (Google Fotoğraflar ızgarası) en-boy işe yaramaz: tümüyle düz satırlar.
    screen_hint = bool(long_ratio >= 1.95 and top_color >= 0.45 and flat >= 0.2) or bool(
        uniform_rows(gray) >= 0.30 and top_color >= 0.40 and flat >= 0.35)
    doc_hint = bool((gray > 200).mean() > 0.6 and sat.mean() < 0.12 and flat >= 0.35) or central_doc_hint(rgb, flat)
    out = {
        "width": width, "height": height, "aspect": round(aspect, 4),
        "phash": phash(gray), "layout": color_layout(rgb),
        "mean": (rgb.reshape(-1, 3).mean(axis=0) / 255).round(4).tolist(),
        "flat": round(flat, 4), "top_color": round(top_color, 4), "screen_hint": screen_hint, "doc_hint": doc_hint,
        "digest": hashlib.sha256(data).hexdigest(), "bytes": len(data),
        **preview_extras(rgb),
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
    gk = gray_k(rgb)
    gs = gaussian5(gk)
    out = {
        "width": width, "height": height, "aspect": round(width / height, 4),
        "sharpness": round(sharp, 2),
        # Gürültü Laplace varyansını yükseltir: netlik hafif yumuşatılmış görüntüden de ölçülür.
        "sharp_smooth": round(_pctl(tile_variances(laplacian_k(gs)), 85.0), 4),
        # En zayıf yöndeki netlik (hareket bulanıklığı).
        "sharp_min": round(directional_sharpness(gs), 4),
        "noise": round(noise_sigma(gk), 4),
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
