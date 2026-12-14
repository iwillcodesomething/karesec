# Üçüncü taraf bildirimleri

KareSeç paketi yalnızca KareSeç kaynak kodunu ve arayüz dosyalarını içerir. Bağımlılıklar kendi dağıtımlarından kurulur; lisans metinleri ve içerdikleri üçüncü taraf bildirimleri geçerlidir. Üçüncü taraf kazıyıcı kodu kopyalanmamıştır.

## Yazılım bağımlılıkları

| Bileşen | Lisans / kaynak | Kullanım |
|---|---|---|
| Python | PSF, https://docs.python.org/3/license.html | Çalışma zamanı |
| SQLite | Kamu malı, https://sqlite.org/copyright.html | Yerel durum |
| Playwright for Python | Apache-2.0, https://github.com/microsoft/playwright-python/blob/main/LICENSE | Tarayıcı adaptörü |
| Chromium (Playwright ile ayrıca kurulur) | BSD tarzı + üçüncü taraf bildirimleri, https://www.chromium.org/ | Uygulama tarayıcısı |
| OpenCV 4.5+ | Apache-2.0, https://opencv.org/license/ | Ölçümler, DNN çıkarımı |
| opencv-python-headless paketlemesi | MIT; içerdiği bileşenlerin ayrı bildirimleri vardır, https://github.com/opencv/opencv-python/blob/master/LICENSE.txt | Python dağıtımı |
| OpenCV Haar yüz sınıflandırıcısı (`haarcascade_frontalface_default.xml`, OpenCV ile gelir) | Intel License Agreement for Open Source Computer Vision Library (BSD benzeri) | Model kurulu değilken yüz varlığı |
| Pillow | MIT-CMU (HPND), https://github.com/python-pillow/Pillow/blob/main/LICENSE | Görüntü okuma, kırpma, dışa aktarma |
| NumPy | BSD-3-Clause, https://github.com/numpy/numpy/blob/main/LICENSE.txt | Diziler |
| FastAPI | MIT, https://github.com/fastapi/fastapi/blob/master/LICENSE | Yerel API |
| Starlette | BSD-3-Clause, https://github.com/Kludex/starlette/blob/main/LICENSE.md | ASGI |
| Uvicorn | BSD-3-Clause, https://github.com/Kludex/uvicorn/blob/main/LICENSE.md | Yerel sunucu |
| pytest | MIT, https://github.com/pytest-dev/pytest/blob/main/LICENSE | Testler (geliştirme) |
| HTTPX | BSD-3-Clause, https://github.com/encode/httpx/blob/master/LICENSE.md | Test istemcisi (geliştirme) |

## Model ağırlıkları (pakete dahil değil)

Ağırlıklar kullanıcının isteğiyle (`karesec models install`) aşağıdaki sabit kaynaktan indirilir ve SHA-256 ile doğrulanır. Repoda veya pakette yer almaz.

| Model | Kaynak | Lisans |
|---|---|---|
| MobileNetV2 2022apr (ONNX) | OpenCV Model Zoo, commit `48b10fa505aeb51fbd127fc60a5c660040e823b7`, https://github.com/opencv/opencv_zoo/tree/48b10fa505aeb51fbd127fc60a5c660040e823b7/models/image_classification_mobilenet | Apache-2.0 |
| YuNet 2023mar (ONNX) | OpenCV Model Zoo, aynı commit, https://github.com/opencv/opencv_zoo/tree/48b10fa505aeb51fbd127fc60a5c660040e823b7/models/face_detection_yunet | MIT |

MobileNetV2 ImageNet ile eğitilmiştir; ImageNet veri kümesinin kullanım koşulları veri kümesine aittir. KareSeç model çıktısını sınıf etiketi olarak kullanmaz.

Google Fotoğraflar ve Instagram üçüncü taraf hizmetler ve markalardır; KareSeç onlarla bağlantılı değildir. Google veya Instagram'a ait kaynak kodu ya da görsel varlık pakete dahil değildir.
