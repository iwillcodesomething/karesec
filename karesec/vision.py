"""İsteğe bağlı yerel görsel modeller (cihazda çalışır, uzak servis yok).

Modeller depoya/pakete gömülmez. Kullanıcı isterse sabit commit'teki resmi
OpenCV Model Zoo dosyaları indirilir ve SHA-256 ile doğrulanır. Model yoksa
uygulama kural tabanlı ölçümlerle çalışır ve bunu arayüzde açıkça söyler.

Lisanslar (kaynak klasördeki LICENSE dosyaları, commit 48b10fa):
- MobileNetV2 (image_classification_mobilenet): Apache-2.0, klasördeki tüm dosyalar.
- YuNet (face_detection_yunet): MIT, klasördeki tüm dosyalar.
"""
from __future__ import annotations

import hashlib
import threading
import time
import urllib.request
from dataclasses import dataclass
from pathlib import Path

import cv2
import numpy as np

ZOO_COMMIT = "48b10fa505aeb51fbd127fc60a5c660040e823b7"
ZOO_BASE = f"https://media.githubusercontent.com/media/opencv/opencv_zoo/{ZOO_COMMIT}/models/"


@dataclass(frozen=True)
class ModelSpec:
    key: str
    filename: str
    path: str
    sha256: str
    size: int
    license: str
    purpose: str

    @property
    def url(self):
        return ZOO_BASE + self.path


MODELS = {
    "embed": ModelSpec(
        "embed", "image_classification_mobilenetv2_2022apr.onnx",
        "image_classification_mobilenet/image_classification_mobilenetv2_2022apr.onnx",
        "c0c3f76d93fa3fd6580652a45618618a220fced18babf65774ed169de0432ad5", 13964571,
        "Apache-2.0", "Sahne benzerliği ve çeşitlilik (1280 boyutlu görsel özellik)"),
    "face": ModelSpec(
        "face", "face_detection_yunet_2023mar.onnx",
        "face_detection_yunet/face_detection_yunet_2023mar.onnx",
        "8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4", 232589,
        "MIT", "Yüz VARLIĞI ve boyutu (kimlik tanıma veya çekicilik puanı yok)"),
}

_MEAN = np.array([0.485, 0.456, 0.406], dtype=np.float32)
_STD = np.array([0.229, 0.224, 0.225], dtype=np.float32)


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


class Vision:
    """Model yükleme ve çıkarım. Thread-safe (tek kilit)."""

    def __init__(self, root: Path):
        self.dir = Path(root) / "models"
        self._lock = threading.Lock()
        self._embed = None
        self._face = None
        self._haar = None
        self.load_ms = {}

    # -- kurulum -----------------------------------------------------------
    def model_path(self, key):
        return self.dir / MODELS[key].filename

    def installed(self, key) -> bool:
        p = self.model_path(key)
        return p.is_file() and p.stat().st_size == MODELS[key].size

    def status(self):
        return {k: {"installed": self.installed(k), "size": s.size, "license": s.license, "purpose": s.purpose}
                for k, s in MODELS.items()}

    @property
    def version(self) -> str:
        parts = ["rules-0.2"]
        if self.installed("embed"):
            parts.append("mnv2")
        if self.installed("face"):
            parts.append("yunet")
        else:
            parts.append("haar")
        return "+".join(parts)

    def install(self, keys=("embed", "face"), opener=urllib.request.urlopen):
        """Pinned URL'den indirir; hash tutmazsa dosyayı silip hata verir."""
        self.dir.mkdir(parents=True, exist_ok=True, mode=0o700)
        report = {}
        for key in keys:
            spec = MODELS[key]
            target = self.model_path(key)
            if self.installed(key) and sha256_file(target) == spec.sha256:
                report[key] = {"status": "zaten kurulu", "bytes": 0}
                continue
            tmp = target.with_suffix(".part")
            started = time.perf_counter()
            h = hashlib.sha256()
            size = 0
            with opener(spec.url, timeout=60) as resp, open(tmp, "wb") as out:
                while True:
                    chunk = resp.read(1 << 20)
                    if not chunk:
                        break
                    size += len(chunk)
                    if size > spec.size * 1.1:
                        break
                    h.update(chunk)
                    out.write(chunk)
            if h.hexdigest() != spec.sha256 or size != spec.size:
                tmp.unlink(missing_ok=True)
                raise RuntimeError(f"{spec.filename} doğrulanamadı (SHA-256 uyuşmadı); kurulmadı.")
            tmp.replace(target)
            report[key] = {"status": "kuruldu", "bytes": size, "seconds": round(time.perf_counter() - started, 2)}
        with self._lock:
            self._embed = self._face = None
        return report

    # -- çıkarım -----------------------------------------------------------
    def _embed_net(self):
        if self._embed is None and self.installed("embed"):
            t = time.perf_counter()
            net = cv2.dnn.readNet(str(self.model_path("embed")))
            pool = [n for n in net.getLayerNames() if "GlobalAveragePool" in n]
            self._embed = (net, pool[-1] if pool else None)
            self.load_ms["embed"] = round((time.perf_counter() - t) * 1000, 1)
        return self._embed

    def embed(self, rgb: np.ndarray):
        """L2-normalize 1280 boyutlu vektör; model yoksa None."""
        with self._lock:
            pair = self._embed_net()
            if not pair or not pair[1]:
                return None
            net, layer = pair
            h, w = rgb.shape[:2]
            scale = 256 / min(h, w)
            im = cv2.resize(rgb, (max(224, round(w * scale)), max(224, round(h * scale))), interpolation=cv2.INTER_AREA)
            y, x = (im.shape[0] - 224) // 2, (im.shape[1] - 224) // 2
            im = (im[y:y + 224, x:x + 224].astype(np.float32) / 255 - _MEAN) / _STD
            net.setInput(im.transpose(2, 0, 1)[None].astype(np.float32))
            vec = net.forward(layer).reshape(-1)
        n = float(np.linalg.norm(vec))
        return (vec / n).astype(np.float32) if n > 0 else None

    def faces(self, rgb: np.ndarray):
        """[(x, y, w, h, güven)] — yalnızca konum/boyut. Kimlik çıkarımı yapılmaz."""
        h, w = rgb.shape[:2]
        with self._lock:
            if self.installed("face"):
                if self._face is None:
                    t = time.perf_counter()
                    self._face = cv2.FaceDetectorYN.create(str(self.model_path("face")), "", (320, 320), 0.75, 0.3, 50)
                    self.load_ms["face"] = round((time.perf_counter() - t) * 1000, 1)
                self._face.setInputSize((w, h))
                _, found = self._face.detect(cv2.cvtColor(rgb, cv2.COLOR_RGB2BGR))
                if found is None:
                    return []
                return [(float(f[0]), float(f[1]), float(f[2]), float(f[3]), float(f[-1])) for f in found]
            if self._haar is None:
                path = Path(getattr(cv2, "data", None).haarcascades if hasattr(cv2, "data") else "") / "haarcascade_frontalface_default.xml"
                self._haar = cv2.CascadeClassifier(str(path)) if path.is_file() else False
            if not self._haar:
                return []
            gray = cv2.cvtColor(rgb, cv2.COLOR_RGB2GRAY)
            min_side = max(24, int(min(h, w) * 0.06))
            found = self._haar.detectMultiScale(gray, 1.1, 6, minSize=(min_side, min_side))
            return [(float(x), float(y), float(fw), float(fh), 1.0) for x, y, fw, fh in found]
