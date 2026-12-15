"""Geri bildirimden öğrenilen biçim tercihi (Kotlin Taste ile aynı; model gerektirmez).

Beğenilen/paylaşılan gönderilerdeki kareler ile "değiştir" denen kareler ölçülen birkaç özellikle
tutulur. Her aramada özellikler o turun havuzuna göre ölçeklenir ve beğenilenlerle değiştirilenler
arasındaki fark yönünde küçük bir puan eklenir. Güzellik hükmü değildir; kimseyi veya bedeni puanlamaz.
"""
from __future__ import annotations

import math

DIM = 8
MIN_EVIDENCE = 4
WEIGHT = 0.35
KEEP = 48
NAMES = ["parlaklık", "kontrast", "renk doygunluğu", "ton aralığı", "yüz oranı", "dikey kadraj",
         "kırmızı-yeşil tonu", "sarı-mavi tonu"]


def features(d) -> list[float]:
    a = b = 0.0
    lay = d["layout"]
    for i in range(16):
        a += lay[i * 3 + 1] / 16.0
        b += lay[i * 3 + 2] / 16.0
    return [float(d["brightness"]), float(d["contrast"]), float(d["colorfulness"]), float(d["range"]),
            float(d.get("face_ratio") or 0.0), 1.0 if d["aspect"] < 0.9 else 0.0, a, b]


class Model:
    def __init__(self, names, mean, std, direction):
        self.names, self.mean, self.std, self.dir = names, mean, std, direction

    def score(self, f) -> float:
        s = 0.0
        for i in range(len(self.dir)):
            s += (f[i] - self.mean[i]) / self.std[i] * self.dir[i]
        return WEIGHT * min(2.0, max(-2.0, s)) / 2.0

    def top(self):
        k = 0
        for i in range(1, len(self.dir)):
            if abs(self.dir[i]) > abs(self.dir[k]):
                k = i
        return self.names[k], self.dir[k] > 0


def evidence(feedback) -> int:
    if not feedback:
        return 0
    return len(feedback.get("liked") or ()) + len(feedback.get("dropped") or ())


def model(pool_details, feedback):
    """Havuzun ayrıntılı ölçümlerine göre tercih yönü; yeterli örnek yoksa None."""
    if evidence(feedback) < MIN_EVIDENCE or len(pool_details) < 2:
        return None
    fs = [features(d) for d in pool_details]
    mean = [0.0] * DIM
    for f in fs:
        for i in range(DIM):
            mean[i] += f[i]
    for i in range(DIM):
        mean[i] /= len(fs)
    std = [0.0] * DIM
    for f in fs:
        for i in range(DIM):
            std[i] += (f[i] - mean[i]) * (f[i] - mean[i])
    for i in range(DIM):
        std[i] = max(math.sqrt(std[i] / len(fs)), 1e-6)
    direction = [0.0] * DIM

    def add(xs, sign):
        if not xs:
            return
        for f in xs:
            for i in range(DIM):
                direction[i] += sign * ((f[i] - mean[i]) / std[i]) / len(xs)

    add(feedback.get("liked") or [], 1.0)
    add(feedback.get("dropped") or [], -1.0)
    norm = math.sqrt(sum(v * v for v in direction))
    if norm < 1e-9:
        return None
    cap = max(norm, 1.0)
    return Model(NAMES, mean, std, [v / cap for v in direction])
