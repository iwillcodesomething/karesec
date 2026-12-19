"""Google Fotoğraflar web arayüzü için salt okunur Playwright adaptörü.

DURUM: Canlı hesapta DOĞRULANMADI. Seçiciler, kullanıcının kendi oturumunda
arayüzdeki “Bağlantı tanısı” raporuyla doğrulanmalıdır.

Kurallar:
- Özel RPC/uç nokta, çerez dışa aktarma, normal tarayıcı profilini kopyalama yok.
- Görüntü URL'si yeniden yazılmaz (boyut parametresi uydurulmaz); yalnızca
  sayfada gözlenen `img.currentSrc` kullanılır.
- Silme, taşıma, düzenleme, paylaşma işlemi yok. Sayfada hiçbir düğmeye basılmaz;
  yalnızca gezinme, kaydırma ve arama kutusuna metin yazma yapılır.
- Giriş/CAPTCHA görülürse durur; atlatmaya çalışmaz.
"""
from __future__ import annotations

import hashlib
import re
from datetime import date
from urllib.parse import urlsplit, urlunsplit

from .base import AccessBlocked, BadImage, Candidate, SourceRef, TransientError

HOME = "https://photos.google.com/"
MAX_IMAGE_BYTES = 25 * 1024 * 1024

_MONTHS = {
    # İngilizce
    "jan": 1, "january": 1, "feb": 2, "february": 2, "mar": 3, "march": 3, "apr": 4, "april": 4,
    "may": 5, "jun": 6, "june": 6, "jul": 7, "july": 7, "aug": 8, "august": 8, "sep": 9, "sept": 9,
    "september": 9, "oct": 10, "october": 10, "nov": 11, "november": 11, "dec": 12, "december": 12,
    # Türkçe
    "oca": 1, "ocak": 1, "şub": 2, "şubat": 2, "mart": 3, "nis": 4, "nisan": 4, "mayıs": 5,
    "haz": 6, "haziran": 6, "tem": 7, "temmuz": 7, "ağu": 8, "ağustos": 8, "eyl": 9, "eylül": 9,
    "eki": 10, "ekim": 10, "kas": 11, "kasım": 11, "ara": 12, "aralık": 12,
}


def photo_key(url: str) -> str | None:
    """Fotoğraf sayfası bağlantısından fotoğraf anahtarını çıkarır.

    Hem /photo/K hem /album/A/photo/K biçimleri aynı K anahtarını verir; böylece
    aynı fotoğraf farklı kaynaklarda görülse de tek aday olur. Anahtarın
    hesap/arayüz değişikliklerinde kalıcılığı canlı doğrulanmadı.
    """
    p = urlsplit(url)
    if p.scheme != "https" or p.hostname != "photos.google.com":
        return None
    m = re.search(r"/photo/([A-Za-z0-9_\-]{8,})/?$", p.path)
    return m.group(1) if m else None


def candidate_id(key: str) -> str:
    return hashlib.sha256(f"gphotos:{key}".encode()).hexdigest()[:32]


def image_url(url: str | None) -> bool:
    if not url:
        return False
    p = urlsplit(url)
    host = p.hostname or ""
    return p.scheme == "https" and (host == "googleusercontent.com" or host.endswith(".googleusercontent.com"))


def clean_source(url: str) -> str:
    """Sorgu/parça kısmını atar (oturuma özgü parametre taşımasın)."""
    p = urlsplit(url)
    return urlunsplit((p.scheme, p.netloc, p.path, "", ""))


def date_from_label(label: str | None) -> str | None:
    """Erişilebilirlik etiketinden tam tarih çıkarır; emin değilse None.

    Yalnızca gün + ay adı + 4 haneli yıl birlikte varsa kabul eder.
    Etiket biçimi canlı arayüzde doğrulanmadı; bu nedenle origin='aria_label'
    olarak işaretlenir ve STATUS.md'de doğrulanmamış listesindedir.
    """
    if not label:
        return None
    text = label.lower()
    # "Dec 9, 2026" / "December 9, 2026"
    for m in re.finditer(r"([a-zçğıöşü]{3,9})\.?\s+(\d{1,2}),?\s+(\d{4})", text):
        out = _mkdate(m.group(3), m.group(1), m.group(2))
        if out:
            return out
    # "9 Ara 2026" / "9 Aralık 2026"
    for m in re.finditer(r"(\d{1,2})\s+([a-zçğıöşü]{3,9})\.?\s+(\d{4})", text):
        out = _mkdate(m.group(3), m.group(2), m.group(1))
        if out:
            return out
    return None


def _mkdate(year, month_name, day):
    month = _MONTHS.get(month_name)
    if not month:
        return None
    try:
        return date(int(year), month, int(day)).isoformat()
    except ValueError:
        return None


# Sayfadaki en büyük kaydırılabilir öğeyi bulur ve göreli konuma kaydırır.
_SCROLL_JS = """(frac) => {
  const cands = [document.scrollingElement, ...document.querySelectorAll('*')].filter(e => {
    if (!e) return false;
    const s = getComputedStyle(e);
    const can = e === document.scrollingElement || /(auto|scroll)/.test(s.overflowY);
    return can && e.scrollHeight > e.clientHeight + 200;
  });
  if (!cands.length) return {found: false};
  cands.sort((a, b) => b.scrollHeight - a.scrollHeight);
  const el = cands[0];
  if (frac !== null) el.scrollTop = Math.floor((el.scrollHeight - el.clientHeight) * frac);
  return {found: true, top: el.scrollTop, height: el.scrollHeight, client: el.clientHeight};
}"""

_SCROLL_BY_JS = """(px) => {
  const cands = [document.scrollingElement, ...document.querySelectorAll('*')].filter(e => {
    const s = e && getComputedStyle(e);
    return e && (e === document.scrollingElement || /(auto|scroll)/.test(s.overflowY)) && e.scrollHeight > e.clientHeight + 200;
  });
  if (!cands.length) return false;
  cands.sort((a, b) => b.scrollHeight - a.scrollHeight);
  cands[0].scrollTop += px; return true;
}"""

_CARDS_JS = """els => els.map(e => {
  const im = e.querySelector('img');
  const t = e.querySelector('time[datetime]');
  return {href: e.href, img: im ? (im.currentSrc || im.src) : null,
          time: t ? t.dateTime : null, label: e.getAttribute('aria-label') || ''};
})"""


class GooglePhotos:
    name = "google_photos"
    live_verified = False

    def __init__(self, root, person_url_getter=None, headless=False):
        self.root = root
        self.pw = self.context = self.page = None
        self.state = "disconnected"
        self.person_url_getter = person_url_getter or (lambda: None)
        self.headless = headless
        self._pages = {}

    # -- oturum -----------------------------------------------------------
    def connect(self):
        if not self.context:
            from playwright.sync_api import sync_playwright
            self.pw = sync_playwright().start()
            try:
                # Uygulamaya ait ayrı profil. Normal Chrome profili kullanılmaz.
                self.context = self.pw.chromium.launch_persistent_context(
                    str(self.root / "browser-profile"), headless=self.headless,
                    viewport={"width": 1280, "height": 900}, accept_downloads=False)
                self.page = self.context.pages[0] if self.context.pages else self.context.new_page()
                self.page.goto(HOME, wait_until="domcontentloaded")
            except Exception:
                self.close()
                raise AccessBlocked("browser", "Tarayıcı açılamadı. `python -m playwright install chromium` kurulumunu ve masaüstü oturumunu kontrol edin.")
        self.check(self.page)

    def status(self):
        return {"state": self.state, "adapter": self.name, "live_verified": self.live_verified}

    def check(self, page):
        url = urlsplit(page.url)
        if "/sorry" in url.path or page.locator('iframe[src*="recaptcha"], input[name="captcha"]').count():
            self.state = "captcha"
            raise AccessBlocked("captcha", "Google doğrulama istiyor. İşlem durdu; açık KareSeç tarayıcısında doğrulamayı siz tamamlayın, sonra devam edin.")
        login_link = page.get_by_role("link", name=re.compile(
            r"^(Go to Google Photos|Google Fotoğraflar'a git|Sign in|Oturum aç)$", re.I))
        if url.hostname != "photos.google.com" or login_link.count():
            self.state = "login_required"
            raise AccessBlocked("login_required", "Açılan KareSeç tarayıcısında Google girişini ve iki adımlı doğrulamayı tamamlayın, sonra Bağlan'a yeniden basın.")
        try:
            body = page.locator("body").inner_text(timeout=5000).lower()
        except Exception:
            body = ""
        if "unusual traffic" in body or "olağan dışı trafik" in body:
            self.state = "captcha"
            raise AccessBlocked("captcha", "Google erişimi geçici olarak durdurdu; açık tarayıcıyı kontrol edin.")
        self.state = "connected"

    def current_page_url(self):
        """Kullanıcının uygulama tarayıcısında açtığı sayfa (kişi kaynağı seçimi için)."""
        self.connect()
        p = urlsplit(self.page.url)
        if p.hostname != "photos.google.com" or p.path in ("", "/"):
            return None
        return clean_source(self.page.url)

    # -- kaynaklar --------------------------------------------------------
    def sources(self, request):
        self.connect()
        if request.style == "me":
            url = self.person_url_getter()
            if not url:
                raise AccessBlocked("person_required", "“Benim olduğum kareler” için önce kendi kişi sayfanızı bir defalık seçin (Bağlantı bölümü). Kimliğiniz tahmin edilmez.")
            return [SourceRef("me", "Seçtiğiniz kişi sayfası", url)]
        self.page.goto(HOME, wait_until="domcontentloaded")
        self.page.wait_for_timeout(1200)
        self.check(self.page)
        if request.query:
            return [self._search(request.query)]
        found = [SourceRef("recent", "Yakın tarihler", HOME)]
        links = self.page.locator("a[href]").evaluate_all(
            "els => els.map(e => ({url: e.href, text: (e.innerText || e.getAttribute('aria-label') || '').trim()}))")
        album_index = None
        for link in links:
            p = urlsplit(link["url"])
            if p.hostname != "photos.google.com":
                continue
            if re.search(r"favorite|favori", link["text"], re.I) and not any(s.scope == "favorites" for s in found):
                found.append(SourceRef("favorites", "Favoriler", clean_source(link["url"])))
            if album_index is None and re.search(r"^(albums|albümler)$", link["text"], re.I):
                album_index = clean_source(link["url"])
        if album_index:
            self.page.goto(album_index, wait_until="domcontentloaded")
            self.page.wait_for_timeout(1200)
            self.check(self.page)
            albums = list(dict.fromkeys(self.page.locator('a[href*="/album/"]').evaluate_all("els => els.map(e => e.href)")))
            # Albüm listesinin başı/ortası/sonundan örnekle (yalnızca ilk satırlar değil).
            if albums:
                picks = sorted({0, len(albums) // 3, (2 * len(albums)) // 3, len(albums) - 1})
                for i, idx in enumerate(picks):
                    url = clean_source(albums[idx])
                    tag = hashlib.sha256(url.encode()).hexdigest()[:10]
                    found.append(SourceRef(f"album:{tag}", f"Albüm {i + 1}", url, depth_sampling=False))
        return found

    def _search(self, term):
        box = self.page.get_by_role("searchbox")
        if box.count() != 1:
            box = self.page.locator('input[type="search"]')
        if box.count() != 1:
            raise AccessBlocked("ui_changed", "Google Fotoğraflar arama kutusu bulunamadı; adaptörün canlı arayüze göre güncellenmesi gerekiyor.")
        box.fill(term)
        box.press("Enter")
        self.page.wait_for_timeout(2000)
        self.check(self.page)
        return SourceRef("search", f"Arama: {term[:40]}", self.page.url)

    # -- keşif ------------------------------------------------------------
    def _page_for(self, source):
        page = self._pages.get(source.url)
        if page is None or page.is_closed():
            page = self.context.new_page()
            page.goto(source.url, wait_until="domcontentloaded")
            page.wait_for_timeout(1500)
            self._pages[source.url] = page
        self.check(page)
        return page

    def discover(self, request, source, stop, exclude, limit, depth=None):
        self.connect()
        page = self._page_for(source)
        if depth is not None and source.depth_sampling:
            info = page.evaluate(_SCROLL_JS, depth)
            page.wait_for_timeout(900)
            if not info.get("found") and depth > 0:
                return  # kaydırılabilir alan yok; derin örnekleme yapılamaz
        emitted, idle_rounds = 0, 0
        seen_here = set()
        while emitted < limit and idle_rounds < 4:
            if stop():
                return
            self.check(page)
            cards = page.locator('a[href*="/photo/"]').evaluate_all(_CARDS_JS)
            new_here = 0
            for card in cards:
                key = photo_key(card["href"])
                if not key or not image_url(card.get("img")):
                    continue
                cid = candidate_id(key)
                if cid in seen_here:
                    continue
                seen_here.add(cid)
                if cid in exclude:
                    continue
                new_here += 1
                taken, origin = None, None
                if card.get("time") and re.match(r"^\d{4}-\d{2}-\d{2}", card["time"]):
                    taken, origin = card["time"][:10], "time_element"
                else:
                    taken = date_from_label(card.get("label"))
                    origin = "aria_label" if taken else None
                yield Candidate(id=cid, source=clean_source(card["href"]), scope=source.scope,
                                taken=taken, taken_origin=origin, preview_url=card["img"],
                                position=depth)
                emitted += 1
                if emitted >= limit:
                    return
            idle_rounds = idle_rounds + 1 if new_here == 0 else 0
            page.evaluate(_SCROLL_BY_JS, 1400)
            page.wait_for_timeout(450)
        if not seen_here and (depth in (None, 0)):
            raise AccessBlocked("ui_changed", "Fotoğraf kartı bulunamadı. Ayarlar’daki “Bağlantı tanısı” ile canlı arayüz ölçülmeli; sahte sonuç üretilmedi.")

    # -- indirme ----------------------------------------------------------
    def download(self, candidate, detail=False):
        from playwright.sync_api import Error as PlaywrightError
        from playwright.sync_api import TimeoutError as PlaywrightTimeout
        self.connect()
        page = None
        try:
            url = candidate.preview_url
            if detail:
                if not photo_key(candidate.source):
                    raise BadImage("Kaynak bağlantısı geçersiz")
                page = self.context.new_page()
                page.goto(candidate.source, wait_until="domcontentloaded")
                self.check(page)
                page.wait_for_timeout(900)
                images = page.locator("img").evaluate_all(
                    "els => els.map(e => ({url: e.currentSrc || e.src, w: e.naturalWidth, h: e.naturalHeight}))"
                    ".filter(e => e.w >= 800 || e.h >= 800).sort((a, b) => b.w * b.h - a.w * a.h)")
                images = [x for x in images if image_url(x["url"])]
                if not images:
                    raise BadImage("Ayrıntılı görüntü bulunamadı; önizleme yüksek çözünürlük diye sunulmadı.")
                url = images[0]["url"]
            if not image_url(url):
                raise BadImage("Görüntü kaynağı doğrulanamadı")
            response = self.context.request.get(url, timeout=20000, max_redirects=0)
            status = response.status
            if status == 401:
                raise AccessBlocked("login_required", "Google oturumu sona erdi; yeniden giriş yapın.")
            if status == 403:
                raise AccessBlocked("forbidden", "Google görüntü erişimini reddetti (403). İşlem durdu.")
            if status == 429:
                raise AccessBlocked("rate_limited", "Google hız sınırı (429). Bir süre bekleyip devam edin.")
            if status >= 500:
                raise TransientError(f"Sunucu hatası {status}")
            if status != 200:
                raise BadImage(f"Beklenmeyen yanıt {status}")
            if not response.headers.get("content-type", "").startswith("image/"):
                raise BadImage("Görüntü yerine farklı içerik döndü")
            data = response.body()
            response.dispose()
            if len(data) > MAX_IMAGE_BYTES:
                raise BadImage("Tek görüntü 25 MiB sınırını aşıyor")
            return data
        except PlaywrightTimeout:
            raise TransientError("Ağ zaman aşımı") from None
        except PlaywrightError as exc:
            if "net::" in str(exc) or "ECONN" in str(exc):
                raise TransientError("Ağ hatası") from None
            raise
        finally:
            if page:
                page.close()

    def close(self):
        for page in self._pages.values():
            try:
                page.close()
            except Exception:
                pass
        self._pages = {}
        if self.context:
            try:
                self.context.close()
            except Exception:
                pass
        if self.pw:
            self.pw.stop()
        self.context = self.pw = self.page = None
        self.state = "disconnected"
