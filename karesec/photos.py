"""Read-only browser adapter. DOM contracts require live-account validation.
No private RPC, cookie export, profile copying, or download URL rewriting.
"""
import hashlib
import re
from urllib.parse import urlsplit
from playwright.sync_api import sync_playwright, TimeoutError as PlaywrightTimeout


class AccessBlocked(RuntimeError):
    def __init__(self, code, message):
        self.code = code
        super().__init__(message)


def photo_url(url):
    p = urlsplit(url)
    return p.scheme == "https" and p.hostname == "photos.google.com" and bool(re.search(r"/photo/[^/]+$", p.path))


def image_url(url):
    p = urlsplit(url)
    return p.scheme == "https" and bool(p.hostname) and (p.hostname == "googleusercontent.com" or p.hostname.endswith(".googleusercontent.com"))


class GooglePhotos:
    def __init__(self, root):
        self.root = root
        self.pw = self.context = self.page = None
        self.state = "disconnected"

    def connect(self):
        if not self.context:
            self.pw = sync_playwright().start()
            try:
                self.context = self.pw.chromium.launch_persistent_context(
                    str(self.root / "browser-profile"), headless=False,
                    viewport={"width": 1280, "height": 900}, accept_downloads=False)
                self.page = self.context.pages[0] if self.context.pages else self.context.new_page()
                self.page.goto("https://photos.google.com/", wait_until="domcontentloaded")
            except Exception:
                self.close()
                raise AccessBlocked("browser", "Tarayıcı açılamadı. Playwright Chromium kurulumu ve masaüstü oturumu gerekli.")
        self.check(self.page)

    def check(self, page):
        url = urlsplit(page.url)
        body = page.locator("body").inner_text(timeout=10000)
        if "/sorry" in url.path or page.locator('iframe[src*="recaptcha"], input[name="captcha"]').count():
            self.state = "captcha"
            raise AccessBlocked("captcha", "Google doğrulaması gerekli. İşlem durduruldu; açık tarayıcıda tamamlayın.")
        if url.hostname != "photos.google.com" or page.get_by_role("link", name=re.compile(r"^(Go to Google Photos|Google Fotoğraflar'a git|Sign in|Oturum aç)$", re.I)).count():
            self.state = "login_required"
            raise AccessBlocked("login_required", "Açılan uygulama tarayıcısında Google girişini ve iki adımlı doğrulamayı tamamlayın, sonra Bağlan'a yeniden basın.")
        if "unusual traffic" in body.lower():
            raise AccessBlocked("captcha", "Google erişimi durdurdu; açık tarayıcıyı kontrol edin.")
        self.state = "connected"

    def sources(self, request):
        self.check(self.page)
        if request.style == "me":
            raise AccessBlocked("person_required", "Kişi eşleştirmesi bu sürümde hazır değil; kimliğiniz varsayılmadı. Başka tarz seçin.")
        self.page.goto("https://photos.google.com/", wait_until="domcontentloaded")
        self.check(self.page)
        if request.query or request.start or request.end:
            # Use only a visible search box, no invented search URL or AI endpoint.
            boxes = self.page.get_by_role("searchbox")
            if boxes.count() != 1:
                boxes = self.page.locator('input[type="search"]')
            if boxes.count() != 1:
                raise AccessBlocked("ui_changed", "Google arama alanı doğrulanamadı; adaptör güncellemesi gerekiyor.")
            term = request.query or " ".join(x for x in (request.start, request.end) if x)
            boxes.fill(term)
            boxes.press("Enter")
            self.page.wait_for_timeout(1500)
            self.check(self.page)
            return [("search", self.page.url)]
        links = self.page.locator("a[href]").evaluate_all("els => els.map(e=>({url:e.href,text:(e.innerText||e.getAttribute('aria-label')||'').trim()}))")
        sources = [("recent", self.page.url)]
        for link in links:
            p = urlsplit(link["url"])
            if p.hostname != "photos.google.com":
                continue
            if re.search(r"favorite|favori", link["text"], re.I):
                sources.append(("favorites", link["url"]))
            if re.search(r"album|albü", link["text"], re.I):
                self.page.goto(link["url"], wait_until="domcontentloaded")
                self.check(self.page)
                albums = self.page.locator('a[href*="/album/"]').evaluate_all("els=>els.map(e=>e.href)")
                # Spread over the observed album listing rather than taking only its first rows.
                if albums:
                    for i in sorted(set([0, len(albums)//2, len(albums)-1])):
                        sources.append(("album:" + hashlib.sha256(albums[i].encode()).hexdigest()[:12], albums[i]))
                break
        return list(dict.fromkeys(sources))

    def discover(self, request, stop):
        self.connect()
        sources = self.sources(request)
        pages = []
        try:
            for scope, url in sources:
                p = self.context.new_page()
                p.goto(url, wait_until="domcontentloaded")
                pages.append((scope, p))
            seen = set()
            # Bounded DOM exploration even if no usable candidates are observed.
            for round_no in range(20):
                for scope, page in pages:
                    if stop():
                        return
                    self.check(page)
                    if request.older and round_no == 0:
                        page.mouse.wheel(0, 6000)
                        page.wait_for_timeout(500)
                    cards = page.locator('a[href*="/photo/"]').evaluate_all('''els => els.map(e=>{
                      const im=e.querySelector('img'); const t=e.querySelector('time[datetime]');
                      return {source:e.href,url:im?.currentSrc||im?.src,taken:t?.dateTime?.slice(0,10)};
                    })''')
                    emitted = 0
                    for card in cards:
                        if stop():
                            return
                        if not photo_url(card["source"]) or not card.get("url") or not image_url(card["url"]):
                            continue
                        cid = hashlib.sha256(card["source"].encode()).hexdigest()
                        if cid in seen:
                            continue
                        if emitted >= 25:
                            break
                        seen.add(cid)
                        emitted += 1
                        taken = card.get("taken")
                        if taken and not re.fullmatch(r"\d{4}-\d{2}-\d{2}", taken):
                            taken = None
                        yield dict(card, id=cid, scope=scope, taken=taken)
                    page.mouse.wheel(0, 1800 + round_no * 250)
                    page.wait_for_timeout(350)
            if not seen:
                raise AccessBlocked("ui_changed", "Kaynak bağlantılı fotoğraf kartı bulunamadı. Canlı DOM sözleşmesi doğrulanmalı; sahte sonuç üretilmedi.")
        finally:
            for _, page in pages:
                page.close()

    def download(self, item, detail=False):
        page = None
        try:
            url = item.get("url")
            if detail:
                if not photo_url(item["source"]):
                    raise AccessBlocked("source", "Kaynak bağlantısı geçersiz")
                page = self.context.new_page()
                page.goto(item["source"], wait_until="domcontentloaded")
                self.check(page)
                page.wait_for_timeout(500)
                images = page.locator("img").evaluate_all("els=>els.map(e=>({url:e.currentSrc||e.src,w:e.naturalWidth,h:e.naturalHeight})).filter(e=>e.w>=800&&e.h>=600).sort((a,b)=>b.w*b.h-a.w*a.h)")
                images = [x for x in images if image_url(x["url"])]
                if not images:
                    raise AccessBlocked("detail_unavailable", "Ayrıntılı görüntü bulunamadı; önizleme yüksek çözünürlük diye sunulmadı.")
                url = images[0]["url"]
            if not url or not image_url(url):
                raise AccessBlocked("image_source", "Görüntü kaynağı doğrulanamadı")
            response = self.context.request.get(url, timeout=20000, max_redirects=0)
            if response.status in (401, 403, 429):
                code = {401: "login_required", 403: "forbidden", 429: "rate_limited"}[response.status]
                raise AccessBlocked(code, {401: "Oturum yenilenmeli", 403: "Google görüntü erişimini reddetti", 429: "Google hız sınırı; işlem durduruldu"}[response.status])
            if response.status != 200:
                raise AccessBlocked("network", "Görüntü isteği başarısız; yeniden denenebilir")
            if not response.headers.get("content-type", "").startswith("image/"):
                raise AccessBlocked("invalid_image", "Görüntü yerine farklı içerik döndü")
            data = response.body()
            response.dispose()
            if len(data) > 25 * 1024 * 1024:
                raise AccessBlocked("image_size", "Tek görüntü boyutu 25 MiB sınırını aşıyor")
            return data
        except PlaywrightTimeout:
            raise AccessBlocked("network", "Ağ zaman aşımı; işlem yeniden denenebilir") from None
        finally:
            if page:
                page.close()

    def close(self):
        if self.context:
            self.context.close()
        if self.pw:
            self.pw.stop()
        self.context = self.pw = None
        self.state = "disconnected"
