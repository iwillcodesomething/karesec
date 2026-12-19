"""Set düzeyinde gönderi oluşturma.

Tek tek en yüksek ölçümlü kareleri sıralamak yerine: güçlü kapak, tekrarların
azaltılması, olay bütünlüğü, yakın/geniş plan çeşitliliği, renk uyumu ve
anlamlı sıra hedeflenir. Ölçümler bu turdaki aday havuzuna GÖRELİdir
(kalibre edilmemiş mutlak “iyi” eşiği yoktur).
"""
from __future__ import annotations

import hashlib

import numpy as np

from .grouping import (describe_event, duplicate_groups, event_key, merge_trip_days,
                       scene_groups, similarity)

MIN_CAROUSEL = 4
MAX_CAROUSEL = 8


def _pct(values):
    """Her değerin havuzdaki yüzdelik sırası (0..1)."""
    arr = np.asarray(values, dtype=float)
    if len(arr) <= 1:
        return np.full(len(arr), 0.5)
    order = arr.argsort().argsort()
    return order / (len(arr) - 1)


def score_pool(items, request, liked_embs=()):
    """Ayrıntılı analizi olan adaylara göreli ölçüm ve tercih puanı ekler."""
    pool = [x for x in items if x.get("d")]
    if not pool:
        return []
    d = [x["d"] for x in pool]
    sharp = _pct([v["sharpness"] for v in d])
    exposure = _pct([1 - min(1.0, v["highlights"] * 4 + v["shadows"] * 3) - abs(v["brightness"] - 0.5) * 0.6 for v in d])
    rng = _pct([v["range"] for v in d])
    color = _pct([v["colorfulness"] for v in d])
    fit = np.array([v["crops"]["4:5"]["detail_kept"] * (1.0 if v["crops"]["4:5"]["faces_inside"] else 0.6) for v in d])
    taste = None
    if liked_embs:
        taste = np.mean(np.stack(liked_embs), axis=0)
        taste /= np.linalg.norm(taste) or 1
    screens_ok = request.wants_screens()
    for i, x in enumerate(pool):
        q = 0.35 * sharp[i] + 0.25 * exposure[i] + 0.15 * rng[i] + 0.10 * color[i] + 0.15 * fit[i]
        hint = x["p"].get("screen_hint") or x["p"].get("doc_hint")
        pref = 0.0
        if x.get("liked"):
            pref += 0.25
        if x.get("disliked"):
            pref -= 0.5
        if taste is not None and x.get("emb") is not None:
            pref += 0.15 * float(np.dot(taste, x["emb"]))
        if request.style == "me" and x["d"]["faces"]:
            pref += 0.15
        if hint and not screens_ok:
            pref -= 0.4
        x["m"] = {"sharp_pct": float(sharp[i]), "exposure_pct": float(exposure[i]), "range_pct": float(rng[i]),
                  "fit": float(fit[i]), "quality": float(q), "hint": bool(hint)}
        x["score"] = float(q + pref)
    cut = np.percentile([x["m"]["quality"] for x in pool], 25)
    for x in pool:
        # Göreli “zayıf”: bu turun alt çeyreğinde VE netlikte de alt çeyrekte.
        x["weak"] = bool(x["m"]["quality"] <= cut and x["m"]["sharp_pct"] < 0.25) or (x["m"]["hint"] and not screens_ok)
    return pool


def _post_id(ids):
    return hashlib.sha256("|".join(ids).encode()).hexdigest()[:12]


def _order(cover, rest):
    """Kapak → plan ölçeği dönüşümlü orta bölüm → güçlü kapanış."""
    if not rest:
        return [cover]
    rest = sorted(rest, key=lambda x: x["score"], reverse=True)
    closer = rest[0] if len(rest) >= 3 else None
    middle = [x for x in rest if x is not closer]
    lanes = {}
    for x in middle:
        lanes.setdefault(x["d"]["scale"], []).append(x)
    pattern = [s for s in ("geniş", "yakın", "orta") if s != cover["d"]["scale"]] + [cover["d"]["scale"]]
    ordered = []
    while any(lanes.values()):
        for s in pattern:
            if lanes.get(s):
                ordered.append(lanes[s].pop(0))
    return [cover] + ordered + ([closer] if closer else [])


def _reasons(cover, members, event_label, dup_removed, pool):
    out = [f"{event_label} · {len(members)} kare" if len(members) > 1 else event_label]
    if dup_removed:
        out.append(f"Birbirine çok benzeyen {dup_removed} kare elendi; her gruptan en net ölçülen kaldı.")
    sp = cover["m"]["sharp_pct"]
    if sp >= 0.75:
        out.append(f"Kapak, bu turda ayrıntılı incelenen {len(pool)} karenin netlik ölçümünde üst %{max(1, round((1 - sp) * 100))} içinde.")
    kept = cover["d"]["crops"]["4:5"]
    out.append(f"Kapak 4:5 kırpmada ayrıntının %{round(kept['detail_kept'] * 100)}'ini koruyor"
               + ("; yüzler kadrajda kalıyor." if cover["d"]["faces"] and kept["faces_inside"] else "."))
    if len(members) > 1:
        scales = {}
        for m in members:
            scales[m["d"]["scale"]] = scales.get(m["d"]["scale"], 0) + 1
        if len(scales) > 1:
            out.append("Plan çeşitliliği (yüz boyutuna göre): " + ", ".join(f"{n} {s}" for s, n in scales.items()) + ".")
        hints = sum(1 for m in members if m["m"]["hint"])
        if hints:
            out.append(f"{hints} kare ekran görüntüsü/belge olabilir diye işaretlendi.")
    return out


def build_posts(items, request, max_posts=3, liked_embs=(), exclude_ids=frozenset()):
    """En fazla `max_posts` ayrık öneri. Yeterli aday yoksa daha az öneri döner."""
    pool = [x for x in score_pool(items, request, liked_embs) if x["id"] not in exclude_ids]
    if not pool:
        return []
    style = request.style
    dups = duplicate_groups(pool)
    scenes = scene_groups(pool)
    for x in pool:
        x["dup"], x["scene"] = dups[x["id"]], scenes[x["id"]]

    # Her tekrar grubundan bir temsilci (sabitlenen öncelikli).
    reps, removed = {}, {}
    for x in sorted(pool, key=lambda x: (x.get("pinned", 0), x["score"]), reverse=True):
        if x["dup"] not in reps:
            reps[x["dup"]] = x
        elif x.get("pinned"):
            reps.setdefault("pin:" + x["id"], x)
        else:
            removed[x["dup"]] = removed.get(x["dup"], 0) + 1

    keys = {x["id"]: event_key(x, style) for x in reps.values()}
    if style == "trip":
        merge = merge_trip_days(list(keys.values()))
        keys = {k: merge[v] for k, v in keys.items()}
    buckets = {}
    for x in reps.values():
        buckets.setdefault(keys[x["id"]], []).append(x)

    def bucket_rank(xs):
        strong = sorted((x["score"] for x in xs if not x["weak"]), reverse=True)
        return (any(x.get("pinned") for x in xs), min(len(strong), MIN_CAROUSEL), sum(strong[:MIN_CAROUSEL]))

    posts, used_scenes = [], set()
    for key, members in sorted(buckets.items(), key=lambda kv: bucket_rank(kv[1]), reverse=True):
        avail = sorted(members, key=lambda x: (x.get("pinned", 0), x["score"]), reverse=True)
        while avail and len(posts) < max_posts:
            if style == "dump":
                avail = [x for x in avail if x["scene"] not in used_scenes or x.get("pinned")]
                if not avail:
                    break
            strong = [x for x in avail if not x["weak"] or x.get("pinned")]
            if not strong:
                break
            cover = max(strong, key=lambda x: (x.get("pinned", 0), x["score"] + 0.3 * x["m"]["fit"]))
            chosen = [cover]
            if style != "single":
                scene_count = {cover["scene"]: 1}
                while len(chosen) < MAX_CAROUSEL:
                    best, best_gain = None, None
                    for x in strong:
                        if x in chosen:
                            continue
                        # Aynı sahneden kare: önce ceza, sonra üst sınır (sahne grupları kalibre edilmedi).
                        repeat = scene_count.get(x["scene"], 0)
                        if repeat >= 4 and not x.get("pinned"):
                            continue
                        sim = max(similarity(x, y) for y in chosen)
                        if sim > 0.93 and not x.get("pinned"):
                            continue
                        novelty = 0.15 if all(x["d"]["scale"] != y["d"]["scale"] for y in chosen) else 0.0
                        harmony = 0.1 * max(0.0, 1 - np.linalg.norm(np.array(x["d"]["layout"]) - cover["d"]["layout"]) * 2)
                        gain = (x["score"] - (0.25 if style == "dump" else 0.45) * sim + novelty + harmony
                                - (0.25 if style == "dump" else 0.12) * repeat + 10 * x.get("pinned", 0))
                        if best_gain is None or gain > best_gain:
                            best, best_gain = x, gain
                    if best is None:
                        break
                    chosen.append(best)
                    scene_count[best["scene"]] = scene_count.get(best["scene"], 0) + 1
                if len(chosen) < MIN_CAROUSEL:
                    # Zayıf karelerle doldurma yok: kısa set tek kareye iner.
                    # Sabitlenen kareler kullanıcının kararıdır; korunur.
                    chosen = [cover] + [x for x in chosen[1:] if x.get("pinned")]
            ordered = _order(chosen[0], chosen[1:]) if len(chosen) > 1 else chosen
            ids = [x["id"] for x in ordered]
            dup_removed = sum(removed.get(x["dup"], 0) for x in ordered)
            posts.append({
                "id": _post_id(ids),
                "ids": ids,
                "kind": "carousel" if len(ids) > 1 else "single",
                "event": key,
                "event_label": describe_event(key, ordered),
                "reasons": _reasons(ordered[0], ordered, describe_event(key, ordered), dup_removed, pool)
                + ([] if len(ids) > 1 or style == "single" else
                   ["Tek kare öneriliyor: bu olayda 4 kareyi tamamlayacak kadar güçlü ve birbirinden farklı aday yoktu."]),
                "crop": "4:5",
                "focus": {},
            })
            for x in ordered:
                used_scenes.add(x["scene"])
            avail = [x for x in avail if x not in ordered and x["scene"] not in {o["scene"] for o in ordered}]
            if style not in {"dump", "single"}:
                break  # Aynı olaydan ikinci öneri üretme; farklı olaylara geç.
        if len(posts) >= max_posts:
            break
    return posts


def replacement(items, request, post, position, banned=frozenset(), liked_embs=()):
    """Bir karenin yerine aynı olaydan, setteki diğer karelere benzemeyen en iyi adayı seçer."""
    pool = score_pool(items, request, liked_embs)
    by_id = {x["id"]: x for x in pool}
    current = [by_id[i] for i in post["ids"] if i in by_id]
    target = post["ids"][position]
    others = [x for x in current if x["id"] != target]
    style = request.style
    ev = post.get("event")
    options = []
    for x in pool:
        if x["id"] in post["ids"] or x["id"] in banned or x.get("disliked") or x["weak"]:
            continue
        if style not in {"dump", "single"} and ev and event_key(x, style) != ev and not ev.startswith("trip:"):
            continue
        sim = max((similarity(x, y) for y in others), default=0)
        if sim > 0.93:
            continue
        options.append((x["score"] - 0.45 * sim, x["id"]))
    options.sort(reverse=True)
    return options[0][1] if options else None


def posts_disjoint(posts) -> bool:
    seen = set()
    for p in posts:
        if seen & set(p["ids"]):
            return False
        seen |= set(p["ids"])
    return True
