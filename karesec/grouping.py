"""Tekrar, sahne ve olay gruplama."""
from __future__ import annotations

from datetime import date, datetime, timezone

import numpy as np

from .analysis import hamming

DUP_HAMMING = 6
DUP_LAYOUT = 0.10
SCENE_COS = 0.86
DUP_COS = 0.96


def _f32(v):
    return np.asarray(v, dtype=np.float32)


def _layout_dist(a, b) -> float:
    # Kotlin'deki gibi: fark ve karesi 32 bit, toplam 64 bit (eşlik testi birebir sonuç bekler).
    d = _f32(a) - _f32(b)
    sq = (d * d).astype(np.float64)
    s = 0.0
    for v in sq:
        s += float(v)
    return float(np.sqrt(s) / np.sqrt(len(a)))


def layout_dist_norm(a, b) -> float:
    """Pozlamadan bağımsız renk düzeni farkı: L her görüntüde ortalama/sapmasıyla normalleşir, a/b olduğu gibi."""
    def norm(v):
        v = [float(x) for x in _f32(v)]
        ls = [v[i * 3] for i in range(len(v) // 3)]
        m = sum(ls) / len(ls)
        sd = max(0.02, float(np.sqrt(sum((x - m) * (x - m) for x in ls) / len(ls))))
        return [(v[i] - m) / sd * 0.1 if i % 3 == 0 else v[i] for i in range(len(v))]
    na, nb = norm(a), norm(b)
    s = 0.0
    for x, y in zip(na, nb):
        s += (x - y) * (x - y)
    return float(np.sqrt(s) / np.sqrt(len(na)))


BURST_SECONDS = 30
SCENE_SECONDS = 180
EVENT_GAP_MS = 3 * 3600_000
TRIP_GAP_MS = 36 * 3600_000
TRIP_MIN = 4


def taken_ms(item) -> int | None:
    """Çekim zamanı (ms). Yalnız gün biliniyorsa günün başı (UTC); hiç bilinmiyorsa None."""
    if item.get("taken_ms") is not None:
        return int(item["taken_ms"])
    if item.get("taken"):
        d = date.fromisoformat(item["taken"])
        return int(datetime(d.year, d.month, d.day, tzinfo=timezone.utc).timestamp() * 1000)
    return None


def _dt_seconds(a, b) -> int | None:
    ta, tb = taken_ms(a), taken_ms(b)
    if ta is None or tb is None or not (a.get("taken_ms") is not None and b.get("taken_ms") is not None):
        return None  # yalnız gün biliniyorsa saniye penceresi uygulanmaz
    return abs(ta - tb) // 1000


def _id_key(i):
    s = str(i)
    return (0, int(s), "") if s.isdigit() else (1, 0, s)


def _cos(a, b) -> float | None:
    if a is None or b is None:
        return None
    return float(np.dot(a, b))


def _feat(item):
    """Ayrıntı analizi varsa onu, yoksa önizlemeyi kullanır."""
    return item.get("d") or item["p"]


class _UF:
    def __init__(self, n):
        self.p = list(range(n))

    def find(self, i):
        while self.p[i] != i:
            self.p[i] = self.p[self.p[i]]
            i = self.p[i]
        return i

    def union(self, a, b):
        ra, rb = self.find(a), self.find(b)
        if ra != rb:
            self.p[max(ra, rb)] = min(ra, rb)


def similarity(a, b) -> float:
    """0..1 görsel benzerlik (özellik vektörü varsa o, yoksa hash + renk düzeni)."""
    c = _cos(a.get("emb"), b.get("emb"))
    fa, fb = _feat(a), _feat(b)
    hs = 1 - hamming(fa["phash"], fb["phash"]) / 64
    ls = max(0.0, 1 - _layout_dist(fa["layout"], fb["layout"]) * 4)
    base = 0.5 * hs + 0.5 * ls
    if c is None:
        return base
    return max(0.0, 0.7 * c + 0.3 * base)


def is_duplicate(a, b) -> bool:
    if a["p"].get("digest") and a["p"].get("digest") == b["p"].get("digest"):
        return True
    fa, fb = a["p"], b["p"]
    ham = hamming(fa["phash"], fb["phash"])
    if ham <= DUP_HAMMING and _layout_dist(fa["layout"], fb["layout"]) < DUP_LAYOUT:
        return True
    dt = _dt_seconds(a, b)
    if dt is not None and dt <= BURST_SECONDS and ham <= 20 and (
            ham <= 12 or layout_dist_norm(fa["layout"], fb["layout"]) < 0.12):
        return True  # seri çekim: saniyeler içinde, pozlaması farklı olsa da aynı kadraj
    c = _cos(a.get("emb"), b.get("emb"))
    return c is not None and c >= DUP_COS and ham <= 16


def is_same_scene(a, b) -> bool:
    if is_duplicate(a, b):
        return True
    c = _cos(a.get("emb"), b.get("emb"))
    fa, fb = a["p"], b["p"]
    ham, lay = hamming(fa["phash"], fb["phash"]), _layout_dist(fa["layout"], fb["layout"])
    if c is not None:
        # Gruplar geçişli birleştiği için yalnız özellik benzerliği zincirleme birleşmeye yol açar;
        # renk düzeni veya yapı da bir ölçüde uyuşmalı. Eşikler kalibre edilmedi (DECISIONS.md).
        return c >= SCENE_COS and (lay < 0.15 or ham <= 22)
    if ham <= 14 and lay < 0.06:
        return True
    # Aynı yerde birkaç dakika içinde farklı kadraj (yakın/uzak): renk düzeni yakın olmalı.
    dt = _dt_seconds(a, b)
    return dt is not None and dt <= SCENE_SECONDS and lay < 0.09 and ham <= 32


def _groups(items, pred) -> dict[str, str]:
    uf = _UF(len(items))
    for i in range(len(items)):
        for j in range(i):
            if pred(items[i], items[j]):
                uf.union(i, j)
    return {x["id"]: items[uf.find(i)]["id"] for i, x in enumerate(items)}


def duplicate_groups(items) -> dict[str, str]:
    return _groups(items, is_duplicate)


def scene_groups(items) -> dict[str, str]:
    return _groups(items, is_same_scene)


def _album(item):
    if item.get("bucket"):
        return "album:" + item["bucket"]
    if str(item.get("scope", "")).startswith("album:"):
        return item["scope"]
    return None


def events(items, style: str) -> dict[str, str]:
    """Olay anahtarları, havuzun tamamı üzerinden (Kotlin Grouping.events ile aynı).

    Takvim günü yerine zaman boşluğu: kareler saat sırasına dizilir, 3 saatten uzun boşlukta yeni
    olay başlar. Gezi tarzında en az 4 karelik olaylar aralarında 36 saatten az boşluk varsa
    zincirlenir; zincirin içine düşen küçük olaylar da katılır. Tarihi bilinmeyen kareler başka
    karelerle karıştırılmaz (albüm veya tek kare). Yalnız gün biliniyorsa her gün ayrı olaydır.
    """
    out = {}
    if style in {"dump", "single"}:
        return {x["id"]: "dump" for x in items}
    dated = sorted((x for x in items if taken_ms(x) is not None), key=lambda x: (taken_ms(x), _id_key(x["id"])))
    for x in items:
        if taken_ms(x) is None:
            out[x["id"]] = _album(x) or "solo:" + str(x["id"])
    runs = []
    for x in dated:
        if runs and taken_ms(x) - taken_ms(runs[-1][-1]) <= EVENT_GAP_MS:
            runs[-1].append(x)
        else:
            runs.append([x])
    if style == "trip":
        chains = []
        for r in runs:
            if len(r) < TRIP_MIN:
                continue
            s0, e0 = taken_ms(r[0]), taken_ms(r[-1])
            if chains and s0 - chains[-1][1] <= TRIP_GAP_MS:
                chains[-1] = (chains[-1][0], e0)
            else:
                chains.append((s0, e0))
        for r in runs:
            t = taken_ms(r[0])
            c = next((c for c in chains if c[0] <= t <= c[1]), None)
            key = f"trip:{c[0]}" if c else f"ev:{t}"
            for x in r:
                out[x["id"]] = key
    else:
        for r in runs:
            key = f"ev:{taken_ms(r[0])}"
            for x in r:
                out[x["id"]] = key
    return out


def _day(item):
    if item.get("taken"):
        return item["taken"]
    t = taken_ms(item)
    return datetime.fromtimestamp(t / 1000, tz=timezone.utc).date().isoformat() if t is not None else None


def event_key(item, style: str) -> str:
    """Olay anahtarı. Tarih yoksa albüm; o da yoksa kare tek başına bir olaydır.

    Tarihi bilinmeyen ve albüm dışı kareler başka karelerle karıştırılmaz.
    """
    if style in {"dump", "single"}:
        return "dump"
    if item.get("taken"):
        return "day:" + item["taken"]
    if item["scope"].startswith("album:"):
        return item["scope"]
    return "solo:" + item["id"]


def merge_trip_days(keys: list[str], max_gap_days: int = 1) -> dict[str, str]:
    """Gezi modu: aralarında en fazla 1 gün boşluk olan günleri tek olayda birleştirir."""
    days = sorted({k[4:] for k in keys if k.startswith("day:")})
    mapping, start, prev = {}, None, None
    for d in days:
        cur = date.fromisoformat(d)
        if prev is None or (cur - prev).days - 1 > max_gap_days:
            start = d
        mapping["day:" + d] = f"trip:{start}"
        prev = cur
    for k in keys:
        mapping.setdefault(k, k)
    return mapping


def describe_event(key: str, members) -> str:
    days = sorted({d for d in (_day(m) for m in members) if d})
    if key == "dump":
        return "Farklı anlardan karışık seçki" + (f" ({_fmt(days[0])} – {_fmt(days[-1])})" if len(days) > 1 else "")
    if key.startswith("day:"):
        return f"Aynı gün: {_fmt(key[4:])}"
    if key.startswith("ev:") or key.startswith("trip:"):
        if len(days) > 1:
            return ("Aynı olay" if key.startswith("ev:") else "Ardışık günler") + f": {_fmt(days[0])} – {_fmt(days[-1])}"
        return f"Aynı gün: {_fmt(days[0])}" if days else "Aynı olay"
    if key.startswith("album:"):
        return f"Aynı albüm: {key[6:]} (çekim tarihi yok)"
    return "Tek kare (tarih ve albüm bilgisi yok)"


_AYLAR = ["Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran", "Temmuz", "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık"]


def _fmt(iso: str) -> str:
    d = date.fromisoformat(iso)
    return f"{d.day} {_AYLAR[d.month - 1]} {d.year}"
