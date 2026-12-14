# Durum — 14 Aralık 2026 (Android 0.3)

**Ana hedef Android APK (Galaxy S25+).** APK GitHub Actions'ta derlenir ve Release olarak yayımlanır. **Uygulama henüz gerçek bir telefonda çalıştırılmadı.** Aşağıdaki "otomatik sınanan" maddeleri, bilgisayarda sentetik görüntülerle koşan motor testleri ve CI'daki APK denetimleridir.

## Kaynak: telefondaki fotoğraflar

Google'ın 31 Mart 2025 kısıtından sonra, kullanıcıya fotoğraf seçtirmeden Google Fotoğraflar arşivini okuyan bir yol bulamadım (ayrıntılar [DECISIONS.md](DECISIONS.md) bölüm 0). Bu yüzden KareSeç telefondaki galeriyi (MediaStore) okur. **Yalnız bulutta duran Google Fotoğraflar kareleri bu sürümde görünmez.**

## Çalışan ve otomatik sınanan (motor, bilgisayarda; `android/engine`, 25 test)

- **Bütçe:** önizleme ve ayrıntı bütçesi aşılmaz (varsayılan 400 / 40, en çok 500 / 50, en çok 3 öneri). Bütçe arşivin 8 derinlik dilimine yayılır; "Daha eski tarihlerden bul" ilk %35'i atlar.
- **Kademeli sonuç:** her gruptan sonra öneriler güncellenir; durdurulunca tamamlanan öneriler korunur.
- **Tarih aralığı:** aralık dışı ve tarihi bilinmeyen kareler tarihli aramaya alınmaz.
- **Ön eleme:** pHash + renk düzeni (+ varsa görsel özellik) ile tekrar ve sahne grupları, gün/ardışık gün/albüm olayları, ekran görüntüsü ve belge ipuçları (istenmedikçe aranmaz).
- **Set kurma:** 4–8 kareli karusel veya tek kare, tekrar yok, öneriler birbirinden ayrık, zayıf kareyle doldurma yok, ölçülmüş gerekçeler.
- **Geri bildirim:** Bunu sevdim (öneri korunur, benzerler öne alınır), Bu fotoğrafı değiştir (aynı olaydan), Bu fotoğraf kalsın, sıralama, 4:5 / 1:1 kırpma, Daha eski tarihlerden bul, Daha çok benim olduğum kareler, Başka tarz dene, Aramaya devam et (önceki kareler yeniden incelenmez, önbellek kullanılır).
- **"Bu benim" dürüstlüğü:** işaret yoksa gerekçe bunu söyler; yüz eşleştirme yalnız işaretten sonra kullanılır.
- **Yerel ölçümler:** kullanıcı değerlendirmesi olmayan her ölçüm "bekliyor" yazılır.

## CI'da denetlenen (her derleme)

- APK derlenir; **INTERNET izni yoksa geçer, varsa derleme düşer.**
- Üç model APK içinde (sabit sürüm, boyut ve SHA-256 doğrulamalı) ve OpenCV arm64 kütüphanesi mevcut.
- Repoda fotoğraf, veritabanı, model dosyası, imza anahtarı veya özel bağlantı yok (gizlilik denetimi).

## Yazıldı ama telefonda doğrulanmadı

| Konu | Risk |
|---|---|
| Uygulamanın S25+ üzerinde açılması ve arama süresi | Hiç çalıştırılmadı. İlk öneriye kadar süre bilinmiyor. |
| OpenCV modellerinin telefonda yüklenmesi | Aynı OpenCV 4.12 sürümüyle bilgisayarda (Python) doğrulandı; Android'de denenmedi. Açılmazsa uygulama kural tabanlı çalışır ve Ayarlar'da söyler. |
| Galaxy'de favoriler | MediaStore `IS_FAVORITE` alanının Samsung Galeri kalpleriyle eşleşmesi doğrulanmadı; eşleşmezse favoriler kaynağı boş kalır. |
| Paylaşımda kare sırası | Instagram'ın çoklu paylaşımda sırayı koruması doğrulanmadı. Bozulursa "Galeriye kaydet" ile kaydedilen 01, 02… sıralı kopyalar kullanılabilir. |
| Güncellemelerin üstüne kurulması | İmza anahtarı Actions önbelleğinde tutuluyor; önbellek silinirse yeni APK eskisinin üstüne kurulmaz, önce kaldırmak gerekir. |

## Kullanıcı ölçümleri

Gerçek kullanıcı değerlendirmesi yapılmadı; hepsi **bekliyor** ([EVALUATION.md](EVALUATION.md)).

## Canlı deneme adımları (Ekrem, S25+, yaklaşık 10 dakika)

1. Telefonda GitHub'a giriş yapılmış tarayıcıda `https://github.com/iwillcodesomething/karesec/releases/latest/download/KareSec.apk` adresini aç ve indir.
2. Dosyayı aç; "bilinmeyen uygulamalar" uyarısında bu kaynak için izin ver ve kur.
3. KareSeç'i aç, **İzin ver** de ve **Tümüne izin ver** seç.
4. Hiçbir seçeneğe dokunmadan **Bana gönderi bul**. İlk öneriye kadar geçen süreyi ve önerilerin sana uyup uymadığını not et.
5. Bir öneri hoşuna giderse **Bunu sevdim** ve **Paylaş** dene (Instagram'ı sen seçersin, otomatik paylaşım yok).
6. Ayarlar > Yerel ölçümler > **Kopyala** ile sayıları bana gönder, bir de kısa not: paylaşmak isteyeceğin bir öneri var mıydı, hata mesajı çıktıysa metni.

## Önceki Mac/Python prototipi

PR #1'deki Mac prototipi (Playwright ile Google Fotoğraflar web arayüzü) repoda başvuru olarak duruyor; canlı hesapta hiç doğrulanmadı ve artık ana hedef değil.
