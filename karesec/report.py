"""Değerlendirme özeti: yalnızca sayılar. Fotoğraf, bağlantı, kimlik veya isim içermez.

Buradaki ölçümler cihazdaki gerçek kullanımdan gelir. Kullanıcı denemesi
yapılmamışsa ilgili alanlar “bekliyor” olarak döner; tahmin üretilmez.
"""
from __future__ import annotations

import json
import statistics

PENDING = "bekliyor"


def _median(values):
    values = [v for v in values if v is not None]
    return round(statistics.median(values), 1) if values else PENDING


def evaluation_summary(store) -> dict:
    with store.db() as db:
        jobs = [dict(r) for r in db.execute("SELECT * FROM jobs ORDER BY id")]
        events = [dict(r) for r in db.execute("SELECT job, kind, detail FROM events")]
    finished = [j for j in jobs if j["status"] in {"done", "cancelled", "blocked", "error"}]
    accepted = []
    for e in events:
        if e["kind"] == "accepted":
            try:
                accepted.append(json.loads(e["detail"]))
            except ValueError:
                pass
    first = [j["first_result"] - j["started"] for j in jobs if j["first_result"]]
    blocked = {}
    for j in jobs:
        if j["status"] == "blocked":
            blocked[j["error"] or "?"] = blocked.get(j["error"] or "?", 0) + 1
    return {
        "not": "Yerel ölçümler; fotoğraf, bağlantı veya kişisel bilgi içermez.",
        "aramalar": len(jobs),
        "biten_aramalar": len(finished),
        "ilk_oneriye_kadar_saniye_medyan": _median(first),
        "arama_basina_onizleme_medyan": _median([j["previews"] for j in finished]),
        "arama_basina_ayrintili_inceleme_medyan": _median([j["details"] for j in finished]),
        "arama_basina_aktarilan_MB_medyan": _median([j["bytes"] / 1048576 for j in finished]),
        "basarisiz_indirme_toplam": sum(j["failed"] for j in jobs),
        "engellenen_aramalar": blocked,
        "kabul_edilen_oneri": len(accepted) if accepted else PENDING,
        "kabule_kadar_tur_medyan": _median([a.get("round") for a in accepted]),
        "kabul_edilen_oneride_degistirilen_fotograf_medyan": _median([a.get("changes") for a in accepted]),
        "disa_aktarma": sum(1 for e in events if e["kind"] == "exported"),
        "kullanici_paylasma_istegi": PENDING,
    }
