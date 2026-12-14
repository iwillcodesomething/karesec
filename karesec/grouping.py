"""Tekrar, sahne ve olay gruplama."""
from __future__ import annotations

from datetime import date

import numpy as np

from .analysis import hamming

DUP_HAMMING = 6
DUP_LAYOUT = 0.10
SCENE_COS = 0.86
DUP_COS = 0.96


def _layout_dist(a, b) -> float:
    return float(np.linalg.norm(np.asarray(a) - np.asarray(b)) / np.sqrt(len(a)))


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
    if a["p"]["digest"] == b["p"]["digest"]:
        return True
    fa, fb = a["p"], b["p"]
    ham = hamming(fa["phash"], fb["phash"])
    if ham <= DUP_HAMMING and _layout_dist(fa["layout"], fb["layout"]) < DUP_LAYOUT:
        return True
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
    return ham <= 14 and lay < 0.06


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
    if key == "dump":
        days = sorted({m["taken"] for m in members if m.get("taken")})
        return "Farklı anlardan karışık seçki" + (f" ({_fmt(days[0])} – {_fmt(days[-1])})" if len(days) > 1 else "")
    if key.startswith("day:"):
        return f"Aynı gün: {_fmt(key[4:])}"
    if key.startswith("trip:"):
        days = sorted({m["taken"] for m in members if m.get("taken")})
        if len(days) > 1:
            return f"Ardışık günler: {_fmt(days[0])} – {_fmt(days[-1])}"
        return f"Aynı gün: {_fmt(days[0])}" if days else "Aynı olay"
    if key.startswith("album:"):
        return "Aynı albüm (çekim tarihi okunamadı)"
    return "Tek kare (tarih ve albüm bilgisi yok)"


_AYLAR = ["Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran", "Temmuz", "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık"]


def _fmt(iso: str) -> str:
    d = date.fromisoformat(iso)
    return f"{d.day} {_AYLAR[d.month - 1]} {d.year}"
