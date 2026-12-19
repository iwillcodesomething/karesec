"""Repoya özel veri girmediğini denetler: fotoğraf, profil, çerez, veritabanı, özel bağlantı.

Takip edilen dosyalarda (git ls-files) çalışır; CI'da her commit için koşar.
"""
import re
import subprocess
import sys
from pathlib import Path

root = Path(__file__).resolve().parents[1]
files = subprocess.run(["git", "ls-files"], cwd=root, capture_output=True, text=True, check=True).stdout.split()
BAD_EXT = {".jpg", ".jpeg", ".png", ".heic", ".webp", ".gif", ".sqlite", ".db", ".onnx", ".zip", ".mp4", ".mov"}
BAD_PATH = re.compile(r"(browser-profile|cookies?|Local State|\.karesec/|probe-\d)", re.I)
# Gerçek googleusercontent görüntü bağlantısı veya photos.google.com fotoğraf anahtarı (AF1Qip + uzun gövde)
BAD_TEXT = [re.compile(r"https://lh\d\.googleusercontent\.com/[A-Za-z0-9_\-]{40,}"),
            re.compile(r"AF1Qip[A-Za-z0-9_\-]{30,}")]
problems = []
for name in files:
    path = root / name
    if Path(name).suffix.lower() in BAD_EXT:
        problems.append(f"{name}: izin verilmeyen dosya türü")
    if BAD_PATH.search(name):
        problems.append(f"{name}: özel veri yolu")
    try:
        text = path.read_text(encoding="utf-8")
    except (UnicodeDecodeError, FileNotFoundError):
        continue
    for rx in BAD_TEXT:
        if rx.search(text):
            problems.append(f"{name}: özel bağlantıya benzeyen metin")
if problems:
    print("\n".join(problems))
    sys.exit(1)
print(f"Gizlilik denetimi geçti ({len(files)} dosya).")
