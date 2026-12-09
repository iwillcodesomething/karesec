# Third-party notices

No third-party scraper source or model weights are bundled. Dependencies are installed from their distributions; their license texts and bundled third-party notices remain applicable. The wheel contains KareSeç source and static assets, not Chromium or dependency binaries.

| Dependency | License / primary source | Use |
|---|---|---|
| Python | PSF, https://docs.python.org/3/license.html | Runtime / SQLite wrapper |
| SQLite | Public domain, https://sqlite.org/copyright.html | Local state |
| Playwright Python | Apache-2.0, https://github.com/microsoft/playwright-python/blob/main/LICENSE | Browser adapter |
| Chromium | BSD-style plus third-party notices, https://www.chromium.org/developers/how-tos/get-the-code/ | Separately installed browser |
| OpenCV 4.5+ | Apache-2.0, https://opencv.org/license/ | Image measurements |
| opencv-python packaging | MIT; bundled components have separate notices, https://github.com/opencv/opencv-python/blob/master/LICENSE.txt | Python distribution |
| Pillow | HPND / Pillow license, https://github.com/python-pillow/Pillow/blob/main/LICENSE | Decode/crop/export |
| NumPy | BSD-3-Clause plus bundled notices, https://github.com/numpy/numpy/blob/main/LICENSE.txt | Arrays |
| FastAPI | MIT, https://github.com/fastapi/fastapi/blob/master/LICENSE | Local API |
| Starlette | BSD-3-Clause, https://github.com/Kludex/starlette/blob/main/LICENSE.md | ASGI dependency |
| Uvicorn | BSD-3-Clause, https://github.com/Kludex/uvicorn/blob/main/LICENSE.md | Loopback server |
| pytest | MIT, https://github.com/pytest-dev/pytest/blob/main/LICENSE | Development tests |
| HTTPX | BSD-3-Clause, https://github.com/encode/httpx/blob/master/LICENSE.md | Test client |

ONNX Runtime (MIT) and MobileNetV4/timm model card (Apache-2.0 label) were evaluated as future options only. No ONNX runtime dependency or learned weights are currently shipped. Code license and weight license must be checked separately before integration; model-card metadata is not a completed weight redistribution audit. See docs/DECISIONS.md.

Google Photos and Instagram are third-party services/trademarks. KareSeç is not affiliated with them. No Google or Instagram source/assets are bundled.
