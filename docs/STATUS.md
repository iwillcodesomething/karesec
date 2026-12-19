# Durum — 14 Aralık 2026 (Android 0.5: Google Fotoğraflar ekran taraması)

**Ana hedef Android APK (Galaxy S25+).** APK GitHub Actions'ta derlenir ve Release olarak yayımlanır. **Uygulama henüz gerçek bir telefonda çalıştırılmadı.** Aşağıdaki "otomatik sınanan" maddeleri, bilgisayarda koşan motor testleri ve CI'daki APK denetimleridir. Bulut erişiminin yönetilen planı: [BULUT-ERISIM-PLANI.md](BULUT-ERISIM-PLANI.md).

## Kaynak: Google Fotoğraflar bulutu + telefondaki galeri

Google 31 Mart 2025'ten beri uygulamaların bulut arşivini API ile okumasına izin vermiyor. 0.5'te ana yol **"Tara ve gönderi bul"**: KareSeç'in erişilebilirlik hizmeti Google Fotoğraflar uygulamasını açar, ızgarayı 8 farklı döneme kaydırır (her dönemde 2 sayfa), ekranda zaten görünen küçük resimleri ekran görüntüsünden keser; sonra arama yapılır ve motorun ayrıntı istediği 30–50 aday Google Fotoğraflar'da tam ekran açılıp yakalanır. Sil/arşiv/düzenle/paylaş gibi düğmelere dokunulmaz; beklenmeyen ekranda durur. Uygulamanın hâlâ internet izni yok; görüntüleri indiren Google Fotoğraflar'ın kendisidir.

Veri: aşama başına telefonun toplam indirmesi ölçülür ve kartta gösterilir (ölçüm cihazın tamamınındır). "Yalnız Wi-Fi'de tara" varsayılan olarak açık. Tahmin: önizleme 6–15 MB, tam ekran 8–16 MB; gerçek değer telefonda ölçülecek.

Elle yedek yollar duruyor: sistem seçicisi ("Google Fotoğraflar'dan ekle") ve Google Fotoğraflar'da seç > Paylaş > KareSeç. Telefondaki galeri de kaynak olarak kalır.

## Çalışan ve otomatik sınanan (motor, bilgisayarda; `android/engine`, 37 test)

- **Bütçe:** önizleme ve ayrıntı bütçesi aşılmaz (varsayılan 400 / 40, en çok 500 / 50, en çok 3 öneri). Bütçe arşivin 8 derinlik dilimine yayılır; "Daha eski tarihlerden bul" ilk %35'i atlar.
- **Kademeli sonuç:** her gruptan sonra öneriler güncellenir; durdurulunca tamamlanan öneriler korunur.
- **Tarih aralığı:** aralık dışı ve tarihi bilinmeyen kareler tarihli aramaya alınmaz.
- **Ön eleme:** pHash + renk düzeni (+ varsa görsel özellik) ile tekrar ve sahne grupları, gün/ardışık gün/albüm olayları, ekran görüntüsü ve belge ipuçları (istenmedikçe aranmaz).
- **Set kurma:** 4–8 kareli karusel veya tek kare, tekrar yok, öneriler birbirinden ayrık, zayıf kareyle doldurma yok, ölçülmüş gerekçeler.
- **Geri bildirim:** Bunu sevdim (öneri korunur, benzerler öne alınır), Bu fotoğrafı değiştir (aynı olaydan), Bu fotoğraf kalsın, sıralama, 4:5 / 1:1 kırpma, Daha eski tarihlerden bul, Daha çok benim olduğum kareler, Başka tarz dene, Aramaya devam et (önceki kareler yeniden incelenmez, önbellek kullanılır).
- **"Bu benim" dürüstlüğü:** işaret yoksa gerekçe bunu söyler; yüz eşleştirme yalnız işaretten sonra kullanılır.
- **Bulut havuzu (motor):** havuz ayrı kaynak olarak her aramada örneklenir; "Yalnız Google Fotoğraflar seçimi" yalnız havuzu kullanır; havuz boşken bunu açıkça söyler.
- **Ekran kuralları:** Türkçe/İngilizce tarih okuma (okunamayınca tahmin uydurmaz), yasaklı düğme listesi, kare tanıma, tanı raporunda ad maskeleme, tarama derinlikleri.
- **Yerel ölçümler:** kullanıcı değerlendirmesi olmayan her ölçüm "bekliyor" yazılır.

## CI'da denetlenen (her derleme)

- APK derlenir; **INTERNET izni yoksa geçer, varsa derleme düşer.**
- Üç model APK içinde (sabit sürüm, boyut ve SHA-256 doğrulamalı) ve OpenCV arm64 kütüphanesi mevcut.
- Repoda fotoğraf, veritabanı, model dosyası, imza anahtarı veya özel bağlantı yok (gizlilik denetimi).

## Yazıldı ama telefonda doğrulanmadı

| Konu | Risk |
|---|---|
| Ekran taraması (M0–M2) | Google Fotoğraflar'ın erişilebilirlik ağacı, kare açıklamalarının biçimi, kaydırma çubuğuyla derine atlama, kareyi yeniden bulma ve tam ekran yakalama telefonda hiç denenmedi. Kaydırma çubuğu çalışmazsa yalnız en yeni 16 sayfa taranır ve bu açıkça yazılır. "Ekranı tanı" raporu bunu ölçer. |
| Kısıtlı ayar | Android 13+'ta mağaza dışından kurulan uygulamada erişilebilirlik izni kilitli gelir; Uygulama bilgisi > ⋮ > "Kısıtlı ayarlara izin ver" gerekir. |
| Asıl çözünürlük (M3) | Henüz yok; gönderiler tam ekran görüntüsünden (yaklaşık 1080 piksel genişlik) dışa aktarılır. |
| 0.4 telefonda | APK CI'da derlendi ve yayımlandı (0.4.6, internet izni yok denetimi geçti); telefonda henüz açılmadı. |
| Seçicide bulut kareleri | S25+'ta seçicinin bulut uygulaması olarak Google Fotoğraflar'ı kullanıp kullanmadığı doğrulanmadı. Görünmezse seçici ayarlarından Google Fotoğraflar seçilir. |
| Tek seçim sınırı | `MediaStore.getPickImagesMaxLimit()` değeri cihazda okunuyor; S25+'taki sayı bilinmiyor. |
| Paylaşımla yalnız bulutta duran kare | Google Fotoğraflar'ın paylaşımda bulut karesini indirip gönderdiği ve kaç kareye kadar izin verdiği doğrulanmadı. |
| Aktarım süresi | Yüzlerce bulut karesinin indirilip kopyalanması ne kadar sürer, bilinmiyor. |
| Uygulamanın S25+ üzerinde açılması ve arama süresi | Hiç çalıştırılmadı. İlk öneriye kadar süre bilinmiyor. |
| OpenCV modellerinin telefonda yüklenmesi | Aynı OpenCV 4.12 sürümüyle bilgisayarda (Python) doğrulandı; Android'de denenmedi. Açılmazsa uygulama kural tabanlı çalışır ve Ayarlar'da söyler. |
| Galaxy'de favoriler | MediaStore `IS_FAVORITE` alanının Samsung Galeri kalpleriyle eşleşmesi doğrulanmadı; eşleşmezse favoriler kaynağı boş kalır. |
| Paylaşımda kare sırası | Instagram'ın çoklu paylaşımda sırayı koruması doğrulanmadı. Bozulursa "Galeriye kaydet" ile kaydedilen 01, 02… sıralı kopyalar kullanılabilir. |
| Güncellemelerin üstüne kurulması | İmza anahtarı Actions önbelleğinde tutuluyor; önbellek silinirse yeni APK eskisinin üstüne kurulmaz, önce kaldırmak gerekir. |

## Kullanıcı ölçümleri

Gerçek kullanıcı değerlendirmesi yapılmadı; hepsi **bekliyor** ([EVALUATION.md](EVALUATION.md)).

## Canlı deneme adımları (Ekrem, S25+, yaklaşık 15 dakika)

1. Telefonda `https://github.com/iwillcodesomething/karesec/releases/latest/download/KareSec.apk` adresini aç ve indir (repo şu an açık olduğu için giriş gerekmez). Eski sürüm kuruluysa üstüne kurulur.
2. Dosyayı aç, bu kaynak için izin ver ve kur.
3. Ayarlar > Uygulamalar > KareSeç > sağ üstteki ⋮ > **Kısıtlı ayarlara izin ver** (menüde yoksa bu adımı geç).
4. Ayarlar > Erişilebilirlik > Yüklü uygulamalar > **KareSeç** > Aç. (KareSeç'teki "Erişilebilirlik" düğmesi de buraya götürür.)
5. Wi-Fi'ye bağlıyken KareSeç'te **Ekranı tanı**. Google Fotoğraflar açılır, kısa bir süre kendi kendine kayar ve KareSeç'e döner. Raporu **Paylaş** ya da **Kopyala** ile bana gönder; kişi ve yer adları gizlidir.
6. **Tara ve gönderi bul**. Telefona dokunmadan bekle; süreyi not et. Bitince karttaki "Son tarama" satırını (aşama 1 ve 2 veri ölçümü) bana gönder.
7. Önerilerden paylaşmak isteyeceğin biri var mıydı, kısa not; hata ya da "durdu" mesajı çıktıysa metni.

Elle yedek: **Google Fotoğraflar'dan ekle** (sistem seçicisi) ve Google Fotoğraflar'da Paylaş > KareSeç'e ekle hâlâ çalışır.

## Önceki Mac/Python prototipi

PR #1'deki Mac prototipi (Playwright ile Google Fotoğraflar web arayüzü) repoda başvuru olarak duruyor; canlı hesapta hiç doğrulanmadı ve artık ana hedef değil.
