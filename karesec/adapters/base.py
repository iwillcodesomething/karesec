"""Kaynak adaptörü sözleşmesi.

Seçim motoru Google Fotoğraflar'ı tanımaz; yalnızca bu protokolü kullanır.
Google arayüzü değiştiğinde yalnızca adaptör güncellenir.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Callable, Iterator, Protocol


class AccessBlocked(RuntimeError):
    """Kullanıcının müdahalesi gereken veya işi durdurması gereken durum.

    code değerleri:
      login_required  oturum yok / bitti (401 dahil)
      captcha         Google doğrulaması istendi
      forbidden       403
      rate_limited    429
      ui_changed      beklenen arayüz öğesi bulunamadı
      browser         tarayıcı açılamadı
      person_required "Ben" kaynağı ayarlanmadı
      network         art arda ağ hataları (bağlantı yok)
    """

    STOP_JOB = {"login_required", "captcha", "forbidden", "rate_limited", "ui_changed",
                "browser", "person_required", "network"}

    def __init__(self, code: str, message: str):
        self.code = code
        super().__init__(message)


class TransientError(RuntimeError):
    """Tekrar denenebilir ağ hatası. Tek fotoğrafı etkiler, işi durdurmaz."""


class BadImage(RuntimeError):
    """Kaynak görüntü yerine bozuk/başka içerik geldi. Aday atlanır."""


@dataclass
class SourceRef:
    """Bir aday kaynağı: yakın tarihler, favoriler, albüm, arama, kişi."""

    scope: str          # "recent", "favorites", "album:<kısa-hash>", "search", "me", "folder"
    label: str          # Kullanıcıya gösterilebilir Türkçe ad (özel bağlantı içermez)
    url: str = ""       # Yalnızca yerelde tutulur; log/rapora yazılmaz
    depth_sampling: bool = True


@dataclass
class Candidate:
    """Adaptörün gözlediği bir fotoğraf.

    id: kalıcı kaynak kimliğinden türetilen anahtar. Geçici görüntü URL'si değildir.
    source: kullanıcıyı kaynak fotoğrafa geri götüren bağlantı.
    preview_url: geçici; asla kimlik olarak kullanılmaz ve SQLite'a yazılmaz.
    """

    id: str
    source: str
    scope: str
    taken: str | None = None
    taken_origin: str | None = None   # "time_element", "aria_label", "exif", "file", None
    preview_url: str | None = None
    position: float | None = None     # kaynak içindeki göreli derinlik (0 = en yeni)
    extra: dict = field(default_factory=dict)


StopFn = Callable[[], bool]


class PhotoSource(Protocol):
    name: str
    live_verified: bool

    def connect(self) -> None: ...

    def status(self) -> dict: ...

    def sources(self, request) -> list[SourceRef]: ...

    def discover(self, request, source: SourceRef, stop: StopFn,
                 exclude: set[str], limit: int, depth: float | None) -> Iterator[Candidate]:
        """En fazla `limit` yeni aday üretir. `depth` 0..1 göreli kaydırma konumu."""

    def download(self, candidate: Candidate, detail: bool = False) -> bytes: ...

    def close(self) -> None: ...
