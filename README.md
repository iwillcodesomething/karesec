# KareSeç

Google Fotoğraflar bulutundan ve telefonundaki galeriden, gönderiyi senin yerine seçerek Instagram gönderisi önerileri hazırlayan Android uygulaması (önceki Mac/Python prototipi de repoda).

Başarı ölçütü bütün arşivi taramak değil, makul sayıda kareye bakarak paylaşmak isteyeceğin bir veya birkaç gönderiyi az işlemle bulmaktır.

> **Durum:** APK GitHub Actions'ta derleniyor; **gerçek telefonda henüz denenmedi**. Google 2025'ten beri bulut arşivini API ile okumaya izin vermediği için 0.5'te KareSeç, erişilebilirlik izniyle Google Fotoğraflar uygulamasını kendisi kaydırıp ekranda görünen küçük resimleri okur ("Tara ve gönderi bul"); yalnız güçlü adayları tam ekran açar. Elle yedek: Android seçicisi ve Paylaş. Bulut erişim planı: [docs/BULUT-ERISIM-PLANI.md](docs/BULUT-ERISIM-PLANI.md). Telefonda deneme listesi: [docs/TELEFON-TEST-LISTESI.md](docs/TELEFON-TEST-LISTESI.md). Sürüm notları: [docs/SURUM-NOTLARI.md](docs/SURUM-NOTLARI.md). Ayrıntılar: [docs/STATUS.md](docs/STATUS.md), [docs/DECISIONS.md](docs/DECISIONS.md).

## Android: kurulum

1. Telefonda GitHub'a giriş yapılmış tarayıcıda son sürümü indir: `https://github.com/iwillcodesomething/karesec/releases/latest/download/KareSec.apk` (depo özel olduğu için giriş gerekir).
2. Dosyayı aç, bilinmeyen kaynak uyarısında bu kaynak için izin ver, kur.
3. KareSeç'te **İzin ver** → **Tümüne izin ver**. Sonra **Bana gönderi bul**.

Gereken: Android 10+ (Google Fotoğraflar taraması için Android 11+) (geliştirme hedefi Galaxy S25+, arm64). Uygulamanın internet izni yoktur; görüntü analizi (OpenCV, MobileNetV2, YuNet, SFace) yalnız telefonda çalışır. Kaynak fotoğraflar silinmez, değiştirilmez, taşınmaz. Paylaşım Android menüsüyle olur; otomatik Instagram paylaşımı yoktur.

## Android: geliştirme

```bash
cd android
./gradlew :engine:test          # motor testleri (Android SDK gerekmez)
./gradlew :app:assembleRelease  # APK (ANDROID_HOME gerekir; modeller CI'da indirilir)
```

Modeller `app/src/main/assets/models/` altına CI adımındaki adreslerden indirilir ve SHA-256 ile doğrulanır; repoya girmez.

---

# Mac/Python prototipi (PR #1, başvuru)

## Nasıl çalışır

1. Google'a, KareSeç'in kendi tarayıcı profilinde **kendiniz** giriş yaparsınız (parola veya çerez istenmez, normal tarayıcı profiliniz kopyalanmaz).
2. **Bana gönderi bul** düğmesine basarsınız. İsterseniz tarz, konu veya tarih aralığı verirsiniz.
3. KareSeç yakın tarihler, favoriler, albümler ve (verdiyseniz) arama sonuçlarından, arşivin farklı derinliklerine yayılan **en fazla 300–500 önizleme** indirir, tekrarları ve benzer kareleri gruplar.
4. Seçilen **30–50 kareyi** ayrıntılı inceler (netlik, pozlama, kırpmaya uygunluk, çeşitlilik) ve **en fazla 3 gönderi** önerir: kapak, sıra ve kısa, ölçülmüş gerekçelerle.
5. Kabul edersiniz, kareleri değiştirir/sabitler/sıralarsınız ya da “Daha eski tarihlerden bul”, “Başka tarz dene”, “Aramaya devam et” ile yönlendirirsiniz. Önceki turda bakılan kareler yeniden indirilmez.
6. Beğendiğiniz öneriyi sıralı JPEG'ler olarak dışa aktarıp kendiniz paylaşırsınız.

Her şey bilgisayarınızda çalışır. Uzak yapay zekâ servisi kullanılmaz; fotoğraflar ve oturum bilgileri üçüncü taraflara gönderilmez. Kaynak fotoğraflar silinmez, değiştirilmez, taşınmaz. Instagram'a otomatik paylaşım yoktur.

## macOS kurulumu (Apple Silicon, ör. MacBook Air M4)

Gerekenler: macOS 13+ ve Python 3.11 veya üstü (`python3 --version`). Python yoksa [python.org](https://www.python.org/downloads/macos/) yükleyicisini veya `brew install python@3.12` kullanın.

```bash
git clone https://github.com/iwillcodesomething/karesec.git
cd karesec
python3 -m venv .venv
source .venv/bin/activate
pip install -e .
python -m playwright install chromium
```

İsteğe bağlı ama önerilir, yerel görsel modeller (yaklaşık 14 MB, bir kez indirilir, SHA-256 ile doğrulanır):

```bash
karesec models install
```

Modeller olmadan da çalışır; o zaman benzerlik ve kalite ölçümleri kural tabanlı (OpenCV) yapılır ve arayüz bunu açıkça söyler.

## Çalıştırma

```bash
source .venv/bin/activate
karesec
```

Tarayıcınızda `http://127.0.0.1:8765/` açılır. Sunucu yalnızca bu bilgisayardan erişilebilir (127.0.0.1).

1. **Google hesabını bağla** düğmesine basın. Ayrı bir Chromium penceresi açılır.
2. O pencerede Google girişini ve iki adımlı doğrulamayı tamamlayın, sonra düğmeye bir kez daha basın.
3. **Bana gönderi bul**.

“Benim olduğum kareler” için bir kez: KareSeç tarayıcısında Google Fotoğraflar'da kendi yüzünüzün kişi sayfasını açın, ardından Ayarlar'da **Açık kişi sayfasını “Ben” olarak kaydet**. Kimliğiniz tahmin edilmez.

Durdurmak için terminalde `Ctrl+C`. Veriler `~/.karesec` klasöründedir (oturum profili, önbellek, durum veritabanı). Silmek isterseniz bu klasörü silmeniz yeterli.

### Diğer komutlar

| Komut | Ne yapar |
|---|---|
| `karesec models install` / `status` | Yerel modelleri kurar veya durumunu gösterir |
| `karesec bench` | Modellerin bu cihazdaki süre ve bellek ölçümü |
| `karesec report` | Değerlendirme özeti (yalnızca sayılar) |
| `karesec serve --demo KLASÖR` | Google yerine yerel bir klasörle **deneme modu** |
| `karesec serve --port 9000` | Başka port |

Önbellek sınırı varsayılan 512 MB'dir; `KARESEC_CACHE_MB=1024 karesec` ile değiştirilebilir.

## Geliştirme ve testler

```bash
pip install -e '.[test]'
python -m pytest -q
python scripts/privacy_check.py
python scripts/verify.py      # aynı commit için doğrulama raporu (JSON)
```

CI (GitHub Actions) her değişiklikte Ubuntu ve macOS (Apple Silicon) üzerinde testleri, gerçek modellerle çıkarım testini, Chromium ile uçtan uca arayüz denemesini (deneme klasörüyle) ve gizlilik denetimini çalıştırır.

## Belgeler

- [docs/STATUS.md](docs/STATUS.md): neler çalışıyor, neler doğrulanmadı, canlı deneme adımları
- [docs/DECISIONS.md](docs/DECISIONS.md): teknik kararlar, model lisans denetimi, ölçümler
- [docs/EVALUATION.md](docs/EVALUATION.md): değerlendirme planı ve sonuçlar
- [docs/ROADMAP.md](docs/ROADMAP.md): aşamalar
- [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md): üçüncü taraf lisansları

Google Fotoğraflar ve Instagram üçüncü taraf hizmetlerdir; KareSeç onlarla bağlantılı değildir.
