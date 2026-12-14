from __future__ import annotations

from dataclasses import dataclass, asdict
from datetime import date

STYLES = {"auto", "dump", "trip", "single", "me"}
STYLE_LABELS = {
    "auto": "Bana gönderi bul",
    "dump": "Karışık dump",
    "trip": "Gezi / aynı olay",
    "single": "Tek güçlü fotoğraf",
    "me": "Benim olduğum fotoğraflar",
}

# İlk deneysel bütçe (ölçülerek değiştirilecek başlangıç değerleri; garanti değil).
DEFAULT_PREVIEWS = 400
DEFAULT_DETAILS = 40
MAX_PREVIEWS = 500
MAX_DETAILS = 50
MAX_POSTS = 3
BATCH = 25


@dataclass
class Request:
    style: str = "auto"
    query: str = ""
    start: str | None = None
    end: str | None = None
    previews: int = DEFAULT_PREVIEWS
    details: int = DEFAULT_DETAILS
    older: bool = False
    seed: int = 0

    def __post_init__(self):
        if self.style not in STYLES:
            raise ValueError("Geçersiz tarz")
        if not isinstance(self.previews, int) or not isinstance(self.details, int):
            raise ValueError("Bütçe tam sayı olmalı")
        if not 1 <= self.previews <= MAX_PREVIEWS or not 1 <= self.details <= MAX_DETAILS:
            raise ValueError(f"Bütçe sınırı: {MAX_PREVIEWS} önizleme / {MAX_DETAILS} ayrıntı")
        self.start = self.start or None
        self.end = self.end or None
        for value in (self.start, self.end):
            if value:
                date.fromisoformat(value)
        if self.start and self.end and self.start > self.end:
            raise ValueError("Başlangıç tarihi bitişten sonra olamaz")
        self.query = (self.query or "").strip()
        if len(self.query) > 200:
            raise ValueError("Arama metni en fazla 200 karakter")

    @property
    def dated(self) -> bool:
        return bool(self.start or self.end)

    def allows(self, taken: str | None) -> bool:
        """Tarih sınırı varsa çekim tarihi bilinmeyen kare sessizce kabul edilmez."""
        if not self.dated:
            return True
        if not taken:
            return False
        return (not self.start or taken >= self.start) and (not self.end or taken <= self.end)

    def wants_screens(self) -> bool:
        q = self.query.lower()
        return any(w in q for w in ("ekran görüntüsü", "screenshot", "belge", "document", "fiş", "makbuz"))

    def to_dict(self):
        return asdict(self)
