"""Set düzeyinde gönderi oluşturma.

Tek tek en yüksek ölçümlü kareleri sıralamak yerine: güçlü kapak, tekrarların
azaltılması, olay bütünlüğü, yakın/geniş plan çeşitliliği, renk uyumu ve
anlamlı sıra hedeflenir. Ölçümler bu turdaki aday havuzuna GÖRELİdir
(kalibre edilmemiş mutlak “iyi” eşiği yoktur).
"""
from __future__ import annotations

import hashlib
import math

import numpy as np

from .taste import features as taste_features
from .taste import model as taste_model
from .grouping import _layout_dist, describe_event, duplicate_groups, events, scene_groups, similarity

MIN_CAROUSEL = 4
MAX_CAROUSEL = 8

# Gürültü turun ortancasının bu katını ve mutlak alt sınırı aşarsa kusur sayılır.
NOISE_REL = 2.0
NOISE_ABS = 5.0
# Aynı seriden daha net bir kare varsa ve bu kare onun bu oranının altındaysa bulanık sayılır.
BLUR_REL = 0.45
# Yönlü netlik turun ortancasının bu oranının altındaysa (seri eşi olmasa da) bulanık sayılır.
BLUR_POOL = 0.30
# Ton aykırılığı: olayın ortanca uzaklığının bu katı (alt sınır TONE_FLOOR).
TONE_OUTLIER = 3.0
TONE_FLOOR = 0.06
_SQRT48 = math.sqrt(48.0)


def percentile(values, q: float) -> float:
    """Doğrusal ara değerli yüzdelik (Kotlin ImageOps.percentile ile birebir)."""
    if not values:
        return 0.0
    s = sorted(float(v) for v in values)
    pos = q / 100.0 * (len(s) - 1)
    lo = int(pos)
    hi = min(lo + 1, len(s) - 1)
    return s[lo] + (s[hi] - s[lo]) * (pos - lo)


def _round(x: float) -> int:
    return int(math.floor(x + 0.5))  # Kotlin roundToInt


def _pct(values):
    """Her değerin havuzdaki yüzdelik sırası (0..1). Eşitlikte sıra korunur."""
    arr = np.asarray(values, dtype=float)
    if len(arr) <= 1:
        return np.full(len(arr), 0.5)
    order = np.empty(len(arr))
    for rank, idx in enumerate(np.argsort(arr, kind="stable")):
        order[idx] = rank / (len(arr) - 1)
    return order


def _dv(d, key):
    return float(d.get(key) or 0.0)


def defects(x, mates, pool_noise: float, pool_sharp_min: float = 0.0) -> list[str]:
    """Ölçülebilir teknik kusurlar (ayrıntı görüntüsünden); "kötü fotoğraf" hükmü değildir."""
    d = x.get("d")
    if not d:
        return []
    out = []
    if _dv(d, "noise") > max(NOISE_ABS, NOISE_REL * pool_noise):
        out.append("gürültülü")
    others = [m["d"] for m in mates if m["id"] != x["id"] and m.get("d")]
    best = max((_dv(o, "sharp_smooth") for o in others), default=0.0)
    if (best > 0 and _dv(d, "sharp_smooth") < BLUR_REL * best) or _dv(d, "sharp_min") < BLUR_POOL * pool_sharp_min:
        out.append("bulanık")
    brighter = max((o["brightness"] for o in others), default=0.0)
    if d["brightness"] < 0.12 or (d["brightness"] < 0.55 * brighter and d["shadows"] > 0.15):
        out.append("karanlık")
    clipped = min((o["highlights"] for o in others), default=1.0)
    if d["highlights"] > 0.25 or (d["highlights"] > 0.08 and d["highlights"] > 4 * clipped + 0.02):
        out.append("patlamış")
    return out


def score_pool(items, request, liked_embs=(), feedback=None):
    """Ayrıntılı analizi olan adaylara göreli ölçüm, kusur ve tercih puanı ekler."""
    pool = [x for x in items if x.get("d") and x.get("p")]
    if not pool:
        return []
    d = [x["d"] for x in pool]
    sharp = _pct([math.sqrt(_dv(v, "sharp_smooth") * _dv(v, "sharp_min")) for v in d])
    exposure = _pct([1 - min(1.0, v["highlights"] * 4 + v["shadows"] * 3) - abs(v["brightness"] - 0.5) * 0.6 for v in d])
    rng = _pct([v["range"] for v in d])
    color = _pct([v["colorfulness"] for v in d])
    fit = [v["crops"]["4:5"]["detail_kept"] * (1.0 if v["crops"]["4:5"]["faces_inside"] else 0.6) for v in d]
    pool_noise = percentile([_dv(v, "noise") for v in d], 50.0)
    pool_sharp_min = percentile([_dv(v, "sharp_min") for v in d], 50.0)
    dups = duplicate_groups(pool)
    by_dup = {}
    for x in pool:
        by_dup.setdefault(dups[x["id"]], []).append(x)
    taste = None
    if liked_embs:
        taste = np.sum(np.stack(liked_embs), axis=0)
        taste /= np.linalg.norm(taste) or 1
    habit = taste_model(d, feedback)
    screens_ok = request.wants_screens()
    for i, x in enumerate(pool):
        flaws = defects(x, by_dup[dups[x["id"]]], pool_noise, pool_sharp_min)
        q = (0.40 * sharp[i] + 0.25 * exposure[i] + 0.10 * rng[i] + 0.10 * color[i] + 0.15 * fit[i]
             - 0.35 * len(flaws))
        hint = bool(x["p"].get("screen_hint") or x["p"].get("doc_hint"))
        pref = 0.0
        if x.get("liked"):
            pref += 0.25
        if x.get("disliked"):
            pref -= 0.5
        if taste is not None and x.get("emb") is not None:
            pref += 0.15 * float(np.dot(taste, x["emb"]))
        if habit is not None:
            pref += habit.score(taste_features(x["d"]))
        if request.style == "me" and x["d"]["faces"]:
            pref += 0.15
        if hint and not screens_ok:
            pref -= 0.4
        x["m"] = {"sharp_pct": float(sharp[i]), "exposure_pct": float(exposure[i]), "range_pct": float(rng[i]),
                  "fit": float(fit[i]), "quality": float(q), "hint": hint}
        x["flaws"] = flaws
        x["score"] = float(q + pref)
    cut = percentile([x["m"]["quality"] for x in pool], 25.0)
    for x in pool:
        # Ölçülen kusur, ya da bu turun alt çeyreğinde VE netlikte de alt çeyrekte olmak.
        x["weak"] = bool(x["flaws"]) or (x["m"]["quality"] <= cut and x["m"]["sharp_pct"] < 0.25) \
            or (x["m"]["hint"] and not screens_ok)
    return pool


def tone(x):
    """Karenin genel tonu: 4x4 renk düzeninin ortalama L, a, b değeri (0..1)."""
    lay = [float(v) for v in np.asarray(x["d"]["layout"], dtype=np.float32)]
    out = [0.0, 0.0, 0.0]
    for i in range(16):
        for c in range(3):
            out[c] += lay[i * 3 + c] / 16.0
    return out


def tone_center(xs):
    ts = [tone(x) for x in xs]
    return [percentile([t[c] for t in ts], 50.0) for c in range(3)]


def tone_dist(a, b) -> float:
    s = 0.0
    for c in range(3):
        s += (a[c] - b[c]) * (a[c] - b[c])
    return math.sqrt(s)


def _post_id(ids):
    return hashlib.sha256("|".join(str(i) for i in ids).encode()).hexdigest()[:12]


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
        for k, v in lanes.items():
            if k not in pattern and v:
                ordered.append(v.pop(0))
    return [cover] + ordered + ([closer] if closer else [])


def _reasons(cover, members, event_label, dup_removed, pool_size, style):
    out = [f"{event_label} · {len(members)} kare" if len(members) > 1 else event_label]
    if dup_removed:
        out.append(f"Birbirine çok benzeyen {dup_removed} kare elendi; her gruptan en net ölçülen kaldı.")
    sp = cover["m"]["sharp_pct"]
    if sp >= 0.75:
        out.append(f"Kapak, bu turda ayrıntılı incelenen {pool_size} karenin netlik ölçümünde üst %{max(1, _round((1 - sp) * 100))} içinde.")
    kept = cover["d"]["crops"]["4:5"]
    out.append(f"Kapak 4:5 kırpmada ayrıntının %{_round(kept['detail_kept'] * 100)}'ini koruyor"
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
    if style == "me":
        out.append("Yalnızca yüz bulunan kareler öne alındı; kimin olduğu bilinmiyor.")
    return out


def build_posts(items, request, max_posts=3, liked_embs=(), exclude_ids=frozenset(), feedback=None):
    """En fazla `max_posts` ayrık öneri. Yeterli aday yoksa daha az öneri döner."""
    pool = [x for x in score_pool(items, request, liked_embs, feedback) if x["id"] not in exclude_ids]
    habit = taste_model([x["d"] for x in items if x.get("d") and x.get("p")], feedback)
    if not pool:
        return []
    style = request.style
    dups = duplicate_groups(pool)
    scenes = scene_groups(pool)
    for x in pool:
        x["dup"], x["scene"] = dups[x["id"]], scenes[x["id"]]

    # Her tekrar grubundan bir temsilci (sabitlenen öncelikli).
    reps, removed = {}, {}
    for x in sorted(pool, key=lambda x: (bool(x.get("pinned")), x["score"]), reverse=True):
        if x["dup"] not in reps:
            reps[x["dup"]] = x
        elif x.get("pinned"):
            reps.setdefault("pin:" + str(x["id"]), x)
        else:
            removed[x["dup"]] = removed.get(x["dup"], 0) + 1

    # Olaylar bütün havuz üzerinden (tekrarlar dahil).
    keys = events(pool, style)
    buckets = {}
    for x in reps.values():
        buckets.setdefault(keys[x["id"]], []).append(x)

    def bucket_rank(xs):
        strong = sorted((x["score"] for x in xs if not x["weak"]), reverse=True)
        return (any(x.get("pinned") for x in xs), min(len(strong), MIN_CAROUSEL), sum(strong[:MIN_CAROUSEL]))

    posts, used_scenes, pinned_posts = [], set(), set()
    one_each = style not in {"dump", "single"}
    for key, members in sorted(buckets.items(), key=lambda kv: bucket_rank(kv[1]), reverse=True):
        avail = sorted(members, key=lambda x: (bool(x.get("pinned")), x["score"]), reverse=True)
        while avail and (one_each or len(posts) < max_posts):
            if style == "dump":
                avail = [x for x in avail if x["scene"] not in used_scenes or x.get("pinned")]
                if not avail:
                    break
            tone_out = 0
            strong = [x for x in avail if not x["weak"] or x.get("pinned")]
            if not strong:
                break
            # Olayın ortanca tonundan çok uzak kare sete alınmaz (aynı saatlerde çekilmiş ilgisiz kare olabilir).
            center = tone_center(strong)
            spread = percentile([tone_dist(tone(x), center) for x in strong], 50.0)
            if style != "dump" and len(strong) >= MIN_CAROUSEL:
                limit = max(TONE_OUTLIER * spread, TONE_FLOOR)
                kept = [x for x in strong if x.get("pinned") or tone_dist(tone(x), center) <= limit]
                if kept:
                    tone_out = len(strong) - len(kept)
                    strong = kept
            cover = max(strong, key=lambda x: (bool(x.get("pinned")), x["score"] + 0.3 * x["m"]["fit"]))
            chosen = [cover]
            if style != "single":
                scene_count = {cover["scene"]: 1}
                while len(chosen) < MAX_CAROUSEL:
                    best, best_gain = None, None
                    for x in strong:
                        if x in chosen:
                            continue
                        repeat = scene_count.get(x["scene"], 0)
                        if repeat >= 4 and not x.get("pinned"):
                            continue
                        sim = max(similarity(x, y) for y in chosen)
                        if sim > 0.93 and not x.get("pinned"):
                            continue
                        novelty = 0.15 if all(x["d"]["scale"] != y["d"]["scale"] for y in chosen) else 0.0
                        if style == "dump":
                            harmony = 0.1 * max(0.0, 1 - _layout_dist(x["d"]["layout"], cover["d"]["layout"]) * _SQRT48 * 2)
                        else:
                            harmony = 0.15 * max(0.0, 1 - tone_dist(tone(x), tone_center(chosen)) / max(3 * spread, TONE_FLOOR))
                        gain = (x["score"] - (0.25 if style == "dump" else 0.45) * sim + novelty + harmony
                                - (0.25 if style == "dump" else 0.12) * repeat + (10.0 if x.get("pinned") else 0.0))
                        if best_gain is None or gain > best_gain:
                            best, best_gain = x, gain
                    if best is None:
                        break
                    chosen.append(best)
                    scene_count[best["scene"]] = scene_count.get(best["scene"], 0) + 1
                if len(chosen) < MIN_CAROUSEL:
                    # Zayıf karelerle doldurma yok: kısa set tek kareye iner. Sabitlenenler korunur.
                    chosen = [cover] + [x for x in chosen[1:] if x.get("pinned")]
            ordered = _order(chosen[0], chosen[1:]) if len(chosen) > 1 else chosen
            ids = [x["id"] for x in ordered]
            dup_removed = sum(removed.get(x["dup"], 0) for x in ordered)
            label = describe_event(key, ordered)
            rs = _reasons(ordered[0], ordered, label, dup_removed, len(pool), style)
            if style not in {"single", "dump"}:
                flaw_count = {}
                for m in avail:
                    if not m.get("pinned"):
                        for f in m["flaws"]:
                            flaw_count[f] = flaw_count.get(f, 0) + 1
                flawed = sum(1 for m in avail if m["flaws"] and not m.get("pinned"))
                if flawed:
                    rs.append(f"Bu olaydan ayrıntılı incelenen {flawed} kare ölçülen teknik kusur nedeniyle alınmadı ("
                              + ", ".join(f"{n} {f}" for f, n in flaw_count.items()) + ").")
                if tone_out:
                    rs.append(f"{tone_out} kare, olayın diğer karelerinden ışık ve renk olarak çok farklı ölçüldüğü "
                              "için alınmadı; aynı olaydan olmayabilir.")
            if habit is not None:
                name, up = habit.top()
                rs.append("Beğendiğin ve değiştirdiğin karelerden öğrenilen tercih sıralamaya katıldı (en belirgin: "
                          f"{name} {'yüksek' if up else 'düşük'}).")
            if len(ids) == 1 and style != "single":
                rs.append("Tek kare öneriliyor: bu olayda 4 kareyi tamamlayacak kadar güçlü ve birbirinden farklı aday yoktu.")
            posts.append({
                "id": _post_id(ids),
                "ids": ids,
                "kind": "carousel" if len(ids) > 1 else "single",
                "event": key,
                "event_label": label,
                "reasons": rs,
                "crop": "4:5",
                "focus": {},
            })
            if any(o.get("pinned") for o in ordered):
                pinned_posts.add(posts[-1]["id"])
            ordered_scenes = {o["scene"] for o in ordered}
            used_scenes |= ordered_scenes
            avail = [x for x in avail if x not in ordered and x["scene"] not in ordered_scenes]
            if one_each:
                break  # Aynı olaydan ikinci öneri üretme; farklı olaylara geç.
        if not one_each and len(posts) >= max_posts:
            break
        # Yeterince set bulunduysa kalan olaylara bakmaya gerek yok.
        if one_each and sum(1 for p in posts if len(p["ids"]) >= MIN_CAROUSEL or p["id"] in pinned_posts) >= max_posts:
            break
    if not one_each:
        return posts
    # Sabitlenen kare içeren öneriler, sonra 4+ karelik setler, en son tek kareler (olay sırası korunur).
    ranked = ([p for p in posts if p["id"] in pinned_posts]
              + [p for p in posts if p["id"] not in pinned_posts and len(p["ids"]) >= MIN_CAROUSEL]
              + [p for p in posts if p["id"] not in pinned_posts and len(p["ids"]) < MIN_CAROUSEL])
    return ranked[:max_posts]


def replacement(items, request, post, position, banned=frozenset(), liked_embs=(), feedback=None):
    """Bir karenin yerine aynı olaydan, setteki diğer karelere benzemeyen en iyi adayı seçer."""
    pool = score_pool(items, request, liked_embs, feedback)
    by_id = {x["id"]: x for x in pool}
    target = post["ids"][position]
    # Olay anahtarı yeni turlarda kayabilir: setin karelerinin bugünkü olayları kullanılır.
    evs = events(pool, request.style)
    post_events = {evs[i] for i in post["ids"] if i in evs}
    others = [by_id[i] for i in post["ids"] if i != target and i in by_id]
    best = None
    for x in pool:
        if x["id"] in post["ids"] or x["id"] in banned or x.get("disliked") or x["weak"]:
            continue
        if request.style not in {"dump", "single"} and evs.get(x["id"]) not in post_events:
            continue
        sim = max((similarity(x, y) for y in others), default=0.0)
        if sim > 0.93:
            continue
        v = x["score"] - 0.45 * sim
        if best is None or v > best[0]:
            best = (v, x["id"])
    return best[1] if best else None


def posts_disjoint(posts) -> bool:
    seen = set()
    for p in posts:
        if seen & set(p["ids"]):
            return False
        seen |= set(p["ids"])
    return True
