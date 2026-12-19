"""Komut satırı. Sunucu yalnızca 127.0.0.1'de dinler."""
from __future__ import annotations

import argparse
import ipaddress
import json
import sys
import time
import webbrowser
from pathlib import Path

from . import __version__

DEFAULT_PORT = 8765


def _loopback(host: str) -> bool:
    if host == "localhost":
        return True
    try:
        return ipaddress.ip_address(host).is_loopback
    except ValueError:
        return False


def _root(args):
    from .app import default_root
    return Path(args.home) if args.home else default_root()


def cmd_serve(args):
    if not _loopback(args.host):
        sys.exit("KareSeç yalnızca bu bilgisayardan (127.0.0.1) erişilecek şekilde çalışır.")
    import uvicorn

    from .app import create_app
    app = create_app(root=_root(args), demo_dir=args.demo)
    url = f"http://127.0.0.1:{args.port}/"
    print(f"KareSeç {__version__} açılıyor: {url}")
    if args.demo:
        print("Deneme modu: Google Fotoğraflar yerine yerel klasör kullanılıyor.")
    if not args.no_browser:
        webbrowser.open(url)
    uvicorn.run(app, host="127.0.0.1", port=args.port, log_level="warning", access_log=False)


def cmd_models(args):
    from .vision import MODELS, Vision
    vision = Vision(_root(args))
    if args.action == "install":
        print("Yerel modeller indiriliyor (sabit sürüm, SHA-256 doğrulamalı)…")
        report = vision.install()
        for key, item in report.items():
            print(f"  {MODELS[key].filename}: {item['status']}")
    for key, item in vision.status().items():
        state = "kurulu" if item["installed"] else "yok"
        print(f"{MODELS[key].filename}: {state} · {item['size'] / 1048576:.1f} MB · {item['license']} · {item['purpose']}")
    print(f"Analiz sürümü: {vision.version}")


def cmd_bench(args):
    """Model boyutu, yükleme süresi, görüntü başına süre ve bellek artışı (bu cihazda)."""
    import resource

    import numpy as np

    from .vision import MODELS, Vision
    vision = Vision(_root(args))
    rss = lambda: resource.getrusage(resource.RUSAGE_SELF).ru_maxrss  # noqa: E731
    scale = 1 if sys.platform == "darwin" else 1024  # macOS bayt, Linux KiB verir
    rng = np.random.default_rng(0)
    images = [rng.integers(0, 255, (768, 1024, 3), dtype=np.uint8) for _ in range(args.n)]
    out = {"platform": sys.platform, "models": {}}
    for key, fn in (("embed", vision.embed), ("face", vision.faces)):
        if not vision.installed(key):
            out["models"][key] = {"installed": False}
            continue
        before = rss()
        t0 = time.perf_counter()
        fn(images[0])
        first = time.perf_counter() - t0
        t0 = time.perf_counter()
        for im in images:
            fn(im)
        per = (time.perf_counter() - t0) / len(images)
        out["models"][key] = {"file": MODELS[key].filename, "mb": round(MODELS[key].size / 1048576, 2),
                              "first_call_ms": round(first * 1000, 1), "per_image_ms": round(per * 1000, 1),
                              "max_rss_increase_mb": round((rss() - before) * scale / 1048576, 1)}
    print(json.dumps(out, ensure_ascii=False, indent=2))


def cmd_report(args):
    from .report import evaluation_summary
    from .store import Store
    print(json.dumps(evaluation_summary(Store(_root(args))), ensure_ascii=False, indent=2))


def main(argv=None):
    p = argparse.ArgumentParser(prog="karesec", description="Google Fotoğraflar'dan paylaşılabilir gönderi önerileri (yerel).")
    p.add_argument("--home", help="Veri klasörü (varsayılan ~/.karesec)")
    p.add_argument("--version", action="version", version=__version__)
    sub = p.add_subparsers(dest="cmd")
    s = sub.add_parser("serve", help="Yerel arayüzü başlat (varsayılan)")
    s.add_argument("--port", type=int, default=DEFAULT_PORT)
    s.add_argument("--host", default="127.0.0.1")
    s.add_argument("--demo", metavar="KLASÖR", help="Google yerine yerel bir klasörle dene (geliştirme/deneme)")
    s.add_argument("--no-browser", action="store_true")
    m = sub.add_parser("models", help="Yerel modelleri kur veya durumunu göster")
    m.add_argument("action", choices=["install", "status"])
    b = sub.add_parser("bench", help="Model süre ve bellek ölçümü")
    b.add_argument("-n", type=int, default=20)
    sub.add_parser("report", help="Değerlendirme özetini yazdır (yalnızca sayılar)")
    argv = list(sys.argv[1:] if argv is None else argv)
    commands = {"serve", "models", "bench", "report"}
    if not any(a in commands for a in argv) and not any(a in {"-h", "--help", "--version"} for a in argv):
        # Alt komut verilmezse “serve”; --home gibi genel seçenekler önde kalır.
        split = 2 if argv[:1] == ["--home"] else 0
        argv = argv[:split] + ["serve"] + argv[split:]
    args = p.parse_args(argv)
    {"serve": cmd_serve, "models": cmd_models, "bench": cmd_bench, "report": cmd_report}[args.cmd](args)


if __name__ == "__main__":
    main()
