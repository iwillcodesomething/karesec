"""Reproducible, privacy-safe report. Synthetic fixtures only; no live account."""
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
paths = sorted([*root.glob('karesec/**/*.py'), *root.glob('karesec/static/*'), *root.glob('tests/*.py'), root/'pyproject.toml'])
manifest = {str(p.relative_to(root)): hashlib.sha256(p.read_bytes()).hexdigest() for p in paths}
started = time.monotonic()
result = subprocess.run([sys.executable, '-m', 'pytest', '-q'], capture_output=True, text=True)
report = {
    'commit': os.environ.get('GITHUB_SHA') or subprocess.run(['git','rev-parse','HEAD'], capture_output=True,text=True).stdout.strip() or 'uncommitted',
    'source_sha256': hashlib.sha256(json.dumps(manifest, sort_keys=True).encode()).hexdigest(),
    'files': manifest,
    'python': platform.python_version(),
    'packages': {n: importlib.metadata.version(n) for n in ['fastapi','pillow','numpy','opencv-python-headless','playwright','pytest']},
    'test_exit_code': result.returncode,
    'test_output': result.stdout,
    'verification_seconds': round(time.monotonic()-started,3),
    'live_google_photos': 'pending: no authenticated account available',
    'user_shareability_evaluation': 'pending',
    'model_weights_download_bytes': 0,
    'learned_model': None,
}
path = Path(os.environ.get('KARESEC_REPORT', '/tmp/karesec-verification.json'))
path.parent.mkdir(parents=True, exist_ok=True)
path.write_text(json.dumps(report,indent=2))
print(json.dumps({k:v for k,v in report.items() if k not in {'files','test_output'}},indent=2))
print(result.stdout)
sys.exit(result.returncode)
