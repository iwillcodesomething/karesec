"""Deneme modu adaptörü: yerel bir klasördeki görüntüleri okur.

Bu bir geliştirme ve deneme aracıdır; ana akış DEĞİLDİR. Ana akış Google
Fotoğraflar adaptörüdür. Arayüz bu modda açık bir “Deneme modu” uyarısı gösterir.
Klasördeki dosyalar okunur, asla değiştirilmez/silinmez.
"""
from __future__ import annotations

import hashlib
import io
from datetime import datetime
from pathlib import Path

from PIL import Image, ImageOps

from .base import AccessBlocked, BadImage, Candidate, SourceRef

EXTS = {".jpg", ".jpeg", ".png", ".webp"}


def _exif_date(path: Path):
    try:
        with Image.open(path) as im:
            exif = im.getexif()
            raw = exif.get(36867) or exif.get(306)
            if not raw and hasattr(exif, "get_ifd"):
                raw = exif.get_ifd(0x8769).get(36867)
        if raw:
            return datetime.strptime(str(raw)[:10], "%Y:%m:%d").date().isoformat(), "exif"
    except Exception:
        pass
    return None, None


class FolderSource:
    name = "folder_demo"
    live_verified = False  # Google Fotoğraflar değil; deneme klasörü

    def __init__(self, folder):
        self.folder = Path(folder).expanduser().resolve()
        self.state = "disconnected"
        self._files = None
        self.downloads = []

    def connect(self):
        if not self.folder.is_dir():
            raise AccessBlocked("browser", "Deneme klasörü bulunamadı.")
        if self._files is None:
            files = [p for p in self.folder.rglob("*") if p.suffix.lower() in EXTS and p.is_file()]
            # En yeni dosya başta (Google'ın “yakın tarihler” sırasına benzetme).
            self._files = sorted(files, key=lambda p: p.stat().st_mtime, reverse=True)
        self.state = "connected"

    def status(self):
        return {"state": self.state, "adapter": self.name, "live_verified": False, "demo": True}

    def current_page_url(self):
        return None

    def sources(self, request):
        self.connect()
        if request.style == "me":
            raise AccessBlocked("person_required", "Deneme modunda kişi kaynağı yok.")
        subdirs = sorted({p.parent for p in self._files if p.parent != self.folder})
        found = [SourceRef("folder", "Deneme klasörü", str(self.folder))]
        for d in subdirs[:6]:
            tag = hashlib.sha256(str(d).encode()).hexdigest()[:10]
            found.append(SourceRef(f"album:{tag}", f"Alt klasör {d.name[:30]}", str(d), depth_sampling=False))
        return found

    def _cid(self, path):
        return hashlib.sha256(f"folder:{path.relative_to(self.folder)}".encode()).hexdigest()[:32]

    def discover(self, request, source, stop, exclude, limit, depth=None):
        self.connect()
        root = Path(source.url)
        files = [p for p in self._files if root in p.parents] if source.scope != "folder" else self._files
        start = int(len(files) * depth) if (depth is not None and source.depth_sampling) else 0
        emitted = 0
        for path in files[start:]:
            if stop() or emitted >= limit:
                return
            cid = self._cid(path)
            if cid in exclude:
                continue
            taken, origin = _exif_date(path)
            if not taken:
                taken = datetime.fromtimestamp(path.stat().st_mtime).date().isoformat()
                origin = "file"
            emitted += 1
            yield Candidate(id=cid, source=path.as_uri(), scope=source.scope, taken=taken,
                            taken_origin=origin, preview_url=str(path),
                            position=depth)

    def download(self, candidate, detail=False):
        from urllib.parse import unquote, urlsplit
        raw = candidate.preview_url or unquote(urlsplit(candidate.source).path)
        path = Path(raw).resolve()
        if self.folder not in path.parents:
            raise BadImage("Klasör dışı dosya")
        try:
            with Image.open(path) as src:
                im = ImageOps.exif_transpose(src).convert("RGB")
        except Exception:
            raise BadImage("Görüntü okunamadı") from None
        im.thumbnail((2048, 2048) if detail else (512, 512))
        buf = io.BytesIO()
        im.save(buf, "JPEG", quality=90)
        self.downloads.append((candidate.id, detail))
        return buf.getvalue()

    def close(self):
        self.state = "disconnected"
