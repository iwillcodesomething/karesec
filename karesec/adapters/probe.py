"""Gizlilik korumalı arayüz tanılaması (canlı doğrulama için).

Kullanıcının kendi Google Fotoğraflar oturumunda sayfanın YAPISINI ölçer:
öğe sayıları, bağlantı yolu şekilleri, etiket kalıpları. Hiçbir URL, fotoğraf,
kişi adı, albüm adı veya yer adı rapora yazılmaz. Harfler ve rakamlar maskelenir;
yalnızca sabit bir sözcük listesi (ay adları, “Photo/Fotoğraf” gibi) açık kalır.
Rapor yerel bir JSON dosyasıdır; hiçbir yere gönderilmez.
"""
from __future__ import annotations

import re
from collections import Counter
from urllib.parse import urlsplit

from .google_photos import _MONTHS, date_from_label, image_url, photo_key

KEEP = set(_MONTHS) | {
    "photo", "video", "fotoğraf", "landscape", "portrait", "square", "yatay", "dikey", "kare",
    "favorites", "favoriler", "albums", "albümler", "search", "ara", "am", "pm", "öö", "ös",
}


def mask_text(text: str, limit: int = 80) -> str:
    """Bilinen sözcükler dışındaki her harfi 'a', her rakamı '9' yapar."""
    out = []
    for token in re.split(r"(\s+|[,.:\-–/|()])", text[:limit]):
        low = token.lower()
        if low in KEEP or not token.strip() or re.fullmatch(r"[,.:\-–/|()]", token):
            out.append(low if low in KEEP else token)
        else:
            out.append(re.sub(r"\d", "9", re.sub(r"[^\W\d_]", "a", token)))
    return "".join(out)


def mask_path(url: str) -> str:
    p = urlsplit(url)
    if p.hostname != "photos.google.com":
        return "(dış bağlantı)"
    parts = []
    for seg in p.path.strip("/").split("/"):
        parts.append(seg if re.fullmatch(r"[a-z]{2,12}", seg) else "{id}")
    return "/" + "/".join(parts)


PROBE_JS = """() => {
  const links = [...document.querySelectorAll('a[href]')].map(a => ({href: a.href,
      text: (a.innerText || a.getAttribute('aria-label') || '').trim().slice(0, 80)}));
  const cards = [...document.querySelectorAll('a[href*="/photo/"]')].slice(0, 60).map(a => {
    const im = a.querySelector('img');
    return {href: a.href, img: im ? (im.currentSrc || im.src) : null,
            nw: im ? im.naturalWidth : 0, nh: im ? im.naturalHeight : 0,
            time: !!a.querySelector('time[datetime]'), label: a.getAttribute('aria-label') || '',
            role: a.getAttribute('role') || ''};
  });
  const scrollers = [document.scrollingElement, ...document.querySelectorAll('*')].filter(e => e &&
     (e === document.scrollingElement || /(auto|scroll)/.test(getComputedStyle(e).overflowY)) &&
     e.scrollHeight > e.clientHeight + 200).length;
  return {links, cards, scrollers,
          searchbox: document.querySelectorAll('[role=searchbox], input[type=search]').length,
          times: document.querySelectorAll('time[datetime]').length,
          imgs: document.querySelectorAll('img').length};
}"""


def summarize(raw: dict, page_kind: str) -> dict:
    cards = raw.get("cards", [])
    labels = Counter(mask_text(c["label"]) for c in cards if c.get("label"))
    return {
        "sayfa": page_kind,
        "fotograf_karti": len(cards),
        "kart_yol_sekilleri": dict(Counter(mask_path(c["href"]) for c in cards)),
        "kart_anahtari_cikarilabilen": sum(1 for c in cards if photo_key(c["href"])),
        "kart_gorseli_googleusercontent": sum(1 for c in cards if image_url(c.get("img"))),
        "kart_gorsel_boyutlari": dict(Counter(f"{c['nw']//100*100}x{c['nh']//100*100}" for c in cards)),
        "kartta_time_ogesi": sum(1 for c in cards if c.get("time")),
        "etiketten_tarih_cikarilabilen": sum(1 for c in cards if date_from_label(c.get("label"))),
        "etiket_kaliplari": dict(labels.most_common(8)),
        "arama_kutusu": raw.get("searchbox", 0),
        "kaydirilabilir_alan": raw.get("scrollers", 0),
        "time_ogesi_toplam": raw.get("times", 0),
        "img_toplam": raw.get("imgs", 0),
        "baglanti_yol_sekilleri": dict(Counter(mask_path(x["href"]) for x in raw.get("links", [])).most_common(20)),
        "favori_baglantisi": sum(1 for x in raw.get("links", []) if re.search(r"favorite|favori", x["text"], re.I)),
        "albumler_baglantisi": sum(1 for x in raw.get("links", []) if re.fullmatch(r"(albums|albümler)", x["text"], re.I)),
    }


def run_probe(adapter) -> dict:
    """Uygulama tarayıcısında ana sayfa, favoriler, albümler ve bir fotoğraf sayfasını ölçer."""
    adapter.connect()
    page = adapter.page
    report = {"surum": 1, "uyari": "URL, ad ve görüntü içermez. Paylaşmadan önce yine de göz atın.", "sayfalar": []}
    page.goto("https://photos.google.com/", wait_until="domcontentloaded")
    page.wait_for_timeout(2500)
    adapter.check(page)
    home = page.evaluate(PROBE_JS)
    report["sayfalar"].append(summarize(home, "ana_sayfa"))
    targets = []
    for link in home["links"]:
        if re.search(r"favorite|favori", link["text"], re.I):
            targets.append(("favoriler", link["href"]))
            break
    for link in home["links"]:
        if re.fullmatch(r"(albums|albümler)", link["text"], re.I):
            targets.append(("albumler", link["href"]))
            break
    first_photo = next((c["href"] for c in home["cards"] if photo_key(c["href"])), None)
    if first_photo:
        targets.append(("fotograf_sayfasi", first_photo))
    for kind, url in targets:
        page.goto(url, wait_until="domcontentloaded")
        page.wait_for_timeout(2500)
        adapter.check(page)
        data = page.evaluate(PROBE_JS)
        summary = summarize(data, kind)
        if kind == "fotograf_sayfasi":
            big = page.locator("img").evaluate_all(
                "els => els.map(e => ({url: e.currentSrc || e.src, w: e.naturalWidth, h: e.naturalHeight}))")
            summary["buyuk_gorsel_800px_ustu"] = sum(1 for b in big if (b["w"] >= 800 or b["h"] >= 800) and image_url(b["url"]))
            summary["en_buyuk_gorsel"] = max((f"{b['w']}x{b['h']}" for b in big if image_url(b["url"])),
                                             key=lambda s: int(s.split("x")[0]) * int(s.split("x")[1]), default=None)
        if kind == "albumler":
            summary["album_baglantisi"] = sum(1 for x in data["links"] if "/album/" in x["href"])
        report["sayfalar"].append(summary)
    page.goto("https://photos.google.com/", wait_until="domcontentloaded")
    return report
