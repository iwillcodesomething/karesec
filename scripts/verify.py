"""Aynı commit için tekrarlanabilir doğrulama raporu (gizlilik güvenli).

Yalnızca sentetik test verisi kullanır; canlı Google hesabına erişmez.
Rapor: commit, kaynak dosya özetleri, paket sürümleri, test çıktısı, model durumu.
"""
import hashlib
import importlib.metadata
import json
import os
import platform
import subprocess
import sys
import time
from pathlib import Path

root = Path(__file__).resolve().parents[1]
os.chdir(root)
sys.path.insert(0, str(root))
paths = sorted([*root.glob("karesec/**/*.py"), *root.glob("karesec/static/*"), *root.glob("tests/*.py"),
                *root.glob("scripts/*.py"), root / "pyproject.toml"])
manifest = {str(p.relative_to(root)): hashlib.sha256(p.read_bytes()).hexdigest() for p in paths}
privacy = subprocess.run([sys.executable, "scripts/privacy_check.py"], capture_output=True, text=True)
started = time.monotonic()
result = subprocess.run([sys.executable, "-m", "pytest", "-q", "-rs"], capture_output=True, text=True)
from karesec.vision import MODELS, Vision  # noqa: E402

model_home = os.environ.get("KARESEC_MODEL_HOME")
vision = Vision(Path(model_home)) if model_home else None


def version(name):
    try:
        return importlib.metadata.version(name)
    except importlib.metadata.PackageNotFoundError:
        return None


report = {
    "commit": os.environ.get("GITHUB_SHA") or subprocess.run(["git", "rev-parse", "HEAD"], capture_output=True, text=True).stdout.strip() or "uncommitted",
    "source_sha256": hashlib.sha256(json.dumps(manifest, sort_keys=True).encode()).hexdigest(),
    "files": manifest,
    "platform": f"{platform.system()} {platform.machine()}",
    "python": platform.python_version(),
    "packages": {n: version(n) for n in ["karesec", "fastapi", "uvicorn", "pillow", "numpy", "opencv-python-headless", "playwright", "pytest"]},
    "privacy_check": privacy.stdout.strip() or privacy.stderr.strip(),
    "privacy_exit_code": privacy.returncode,
    "test_exit_code": result.returncode,
    "test_output": result.stdout[-20000:],
    "verification_seconds": round(time.monotonic() - started, 3),
    "models": {k: {"file": s.filename, "sha256": s.sha256, "bytes": s.size, "license": s.license,
                   "installed_for_tests": bool(vision and vision.installed(k))} for k, s in MODELS.items()},
    "live_google_photos": "bekliyor: bu ortamda oturum açılmış hesap yok; adaptör canlı doğrulanmadı",
    "user_shareability_evaluation": "bekliyor",
}
path = Path(os.environ.get("KARESEC_REPORT", "/tmp/karesec-verification.json"))
path.parent.mkdir(parents=True, exist_ok=True)
path.write_text(json.dumps(report, indent=2, ensure_ascii=False))
print(json.dumps({k: v for k, v in report.items() if k not in {"files", "test_output"}}, indent=2, ensure_ascii=False))
print(result.stdout[-6000:])
sys.exit(result.returncode or privacy.returncode)
