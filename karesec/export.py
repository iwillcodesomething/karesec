"""Sıralı JPEG dışa aktarma (ZIP). Kaynak fotoğraflara dokunulmaz.

- Dosyalar 01.jpg, 02.jpg ... sırasıyla; 01 kapaktır.
- Kırpma: orijinal, 4:5 veya 1:1; odak noktası ölçümden ya da kullanıcı ayarından.
- Büyütme yapılmaz. EXIF/konum ve kaynak bağlantısı dosyalara yazılmaz.
- Çözünürlük: Google Fotoğraflar web sayfasında gözlenen en büyük görüntü;
  özgün dosya çözünürlüğü garanti edilmez.
"""
from __future__ import annotations

import io
import json
import zipfile

from PIL import Image, ImageOps

from .analysis import CROPS, crop_box


def render(path, crop: str, focus, max_width: int | None = None) -> Image.Image:
    with Image.open(path) as src:
        im = ImageOps.exif_transpose(src).convert("RGB")
    if crop in CROPS:
        fx, fy = focus or (0.5, 0.5)
        x, y, w, h = crop_box(im.width, im.height, CROPS[crop], fx, fy)
        im = im.crop((x, y, x + w, y + h))
    if max_width and im.width > max_width:
        im = im.resize((max_width, round(im.height * max_width / im.width)), Image.Resampling.LANCZOS)
    return im


def export_post(store, post, analyses: dict, size: str = "full") -> bytes:
    if size not in {"full", "1080"}:
        raise ValueError("Geçersiz boyut")
    crop = post.get("crop", "4:5")
    if crop not in {"original", *CROPS}:
        raise ValueError("Geçersiz kırpma")
    files = []
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        for index, cid in enumerate(post["ids"], 1):
            path = store.cached(cid, "detail")
            if not path:
                raise FileNotFoundError("Ayrıntılı görüntü önbellekte yok; “Aramaya devam et” ile yeniden indirilebilir.")
            focus = post.get("focus", {}).get(cid) or (analyses.get(cid) or {}).get("focus")
            im = render(path, crop, focus, 1080 if size == "1080" else None)
            buf = io.BytesIO()
            im.save(buf, "JPEG", quality=95, optimize=True)  # EXIF yazılmaz
            name = f"{index:02d}.jpg"
            z.writestr(name, buf.getvalue())
            files.append({"file": name, "cover": index == 1, "width": im.width, "height": im.height})
        z.writestr("siralama.json", json.dumps({
            "files": files, "crop": crop, "size": size,
            "not": "Görüntüler Google Fotoğraflar web arayüzünde gözlenen en büyük boyuttan üretildi; özgün dosya çözünürlüğü garanti edilmez. Instagram karuselde tüm kareleri ilk karenin oranına getirir.",
        }, ensure_ascii=False, indent=2))
    return out.getvalue()
