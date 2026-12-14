# Teknik kararlar

> 14 Aralık 2026: Ana hedef Android APK oldu (Galaxy S25+). Bölüm 0 Android sürümünü anlatır. Bölüm 1–8 Mac/Python prototipi (PR #1) için yazıldı; seçim motoru Kotlin'e aynı eşik ve ağırlıklarla aktarıldı, Google Fotoğraflar web erişimi Android'e taşınmadı.

## 0. Android: Google Fotoğraflar'a hangi yoldan erişilir?

Kod yazmadan önce bugün gerçekten çalışan yollar birincil kaynaklardan okundu (14 Aralık 2026):

| Yol | Bugünkü durum | Karar |
|---|---|---|
| Google Photos Library API | 31 Mart 2025'te `photoslibrary.readonly`, `photoslibrary.sharing` ve `photoslibrary` kapsamları kaldırıldı; çağrılar 403 döner. Uygulama yalnız kendi yüklediği öğeleri listeleyebilir. Kaynak: developers.google.com/photos/support/updates | Kullanılamaz: kullanıcının arşivini okuyamaz. |
| Google Photos Picker API | Kullanıcının seçtiği öğeleri verir. Google'ın kütüphane erişimi için önerdiği yol budur. | Ana akış olamaz (şart: kullanıcıdan önceden seçim isteme, Picker ana akış olmasın). Yol haritasında isteğe bağlı ek kaynak. |
| WebView içinde photos.google.com | Google, 30 Eylül 2021'den beri gömülü WebView içinde OAuth girişini `disallowed_useragent` hatasıyla engelliyor; Custom Tabs veya tarayıcı öneriliyor. Kaynak: developers.googleblog.com, "Upcoming security changes to Google's OAuth 2.0 authorization endpoint in embedded webviews" | Reddedildi: engeli aşmaya çalışmak olur, belgelenmemiş sayfa yapısına bağlıdır. |
| Android MediaStore (telefondaki galeri) | `READ_MEDIA_IMAGES` ile tam erişim; Android 14+ `READ_MEDIA_VISUAL_USER_SELECTED` ile kısmi erişim. İzin her açılışta yeniden okunmalı. Kaynak: developer.android.com/about/versions/14/changes/partial-photo-video-access | **Seçildi.** Kullanıcı bir kez "Tümüne izin ver" der, hiçbir fotoğraf seçmez. |
| Bulut medya sağlayıcısı (Android) | Yalnız bulutta duran Google Fotoğraflar öğeleri, belgelerden anladığım kadarıyla uygulamalara yalnız sistem fotoğraf seçicisi üzerinden ve kullanıcının seçtiği öğeler için gelir. Bu açıkça yazmıyor; belgelerden çıkarımdır. Kaynak: developer.android.com/guide/topics/providers/cloud-media-provider | Ana akış olamaz (yine seçim ister). |

**Sonuç ve ödünleşim (açıkça):** Bu sürüm yalnız **telefonda bulunan** fotoğrafları tarar. Google Fotoğraflar'da yedekli olup telefondan silinmiş (yalnız bulutta duran) kareler görünmez. Şartları koruyan, bugün çalışan başka bir yol bulamadım. Şartlardan "Google Fotoğraflar erişimi için internet kullanılabilir" maddesi bu sürümde kullanılmıyor; uygulamanın internet izni yok.

- Galaxy telefonlarda Samsung Galeri ile Google Fotoğraflar aynı MediaStore'u okur; telefondaki her kare taranabilir. Galaxy'de MediaStore `IS_FAVORITE` alanının Galeri'deki kalplerle eşleşip eşleşmediği **doğrulanmadı**.
- Kısmi erişimde arama yalnız kullanıcının seçtiği kareler arasında yapılır ve arayüz bunu söyler.

## 0.1 Android mimarisi
- `android/engine`: saf Kotlin/JVM seçim motoru (Python motorunun karşılığı; aynı bütçe, eşik ve ağırlıklar). Bilgisayarda test edilir.
- `android/app`: Jetpack Compose arayüzü, MediaStore okuyucu (yalnız okuma), OpenCV DNN ile yerel modeller, SQLite analiz önbelleği, JSON tercih/ölçüm dosyaları.
- **İnternet izni yok.** Manifest `INTERNET` iznini açıkça kaldırır; CI derlenen APK'da bu izni arar ve varsa derlemeyi düşürür.
- Modeller APK içinde gelir (opencv_zoo, sabit commit, boyut ve SHA-256 doğrulamalı): MobileNetV2 (görüntü benzerliği), YuNet (yüz var mı, nerede), SFace int8 (yalnız "Bu benim").
- **"Bu benim":** kullanıcı bir karede kendini işaretler; en büyük yüzün 128 boyutlu özelliği yalnız bu telefonda saklanır (en çok 5). Eşleşme eşiği SFace'in yayımlanan kosinüs eşiği 0,363. Başka kişilerin yüz özellikleri saklanmaz. Model açılamazsa bu özellik kapalıdır ve arayüz söyler.
- Kaynak fotoğraflar silinmez, değiştirilmez, taşınmaz. "Paylaş" ve "Galeriye kaydet" kırpılmış yeni kopyalar üretir (en çok 1080 px genişlik, EXIF/konum yazılmaz). Paylaşım Android menüsüyle olur; Instagram'ı kullanıcı seçer.
- Yedekleme kapalı (`allowBackup=false`): önbellek, yüz bilgisi ve tercihler buluta gitmez.

## 0.2 Derleme ve imza
- APK GitHub Actions'ta derlenir ve her başarılı derleme `android-N` etiketiyle Release olur; dosya adı sabit `KareSec.apk`, böylece `releases/latest/download/KareSec.apk` bağlantısı hep son sürümü verir. Depo özel olduğu için indirmek GitHub girişi ister.
- İmza: depo sırrı `KARESEC_KEYSTORE_BASE64` varsa o; yoksa dal için Actions önbelleğinde tutulan anahtar; o da yoksa yeni anahtar üretilir. Önbellek 7 gün kullanılmazsa silinebilir ve `main` dalı kendi anahtarını üretir; anahtar değişirse telefondaki eski sürümün üstüne kurulmaz, önce kaldırmak gerekir. Kalıcı çözüm, sahibin depo sırrını eklemesidir (ben bu ortamdan sır ekleyemiyorum).

## 1. Başarı tanımı ve durma
Başarı, kullanıcının paylaşmak istediği gönderiye az işlemle ulaşmasıdır; arşivin tamamını indekslemek değildir. Kalibre edilmiş bir “yeterince iyi” eşiği olmadığı için arama **bütçe bitince** durur ve o ana kadarki en iyi öneriler gösterilir. Kullanıcı “Aramaya devam et” ile yeni bütçe açar.

## 2. Mimari
- **Python 3.11+**, **FastAPI/uvicorn** yalnızca 127.0.0.1'de; Host/Origin denetimi, her açılışta yeni bir istek belirteci (`X-Karesec-Token`), sıkı CSP.
- **SQLite (WAL)**, şema sürümü 2. 0.1 sürümünün veritabanı uyumsuz olduğu için `state.v1-*.sqlite.bak` olarak yedeklenir.
- **Adaptör ayrımı:** motor yalnızca `adapters/base.py` sözleşmesini (`sources`, `discover`, `download`) bilir. Google arayüzü değişince yalnız `google_photos.py` değişir. `folder.py` yalnızca deneme ve CI içindir.
- **Tek tarayıcı iş parçacığı:** Playwright senkron API'si tek iş parçacığında kalmalı; bağlanma, arama, kişi seçimi ve tanı aynı kuyruktan geçer.

## 3. Google Fotoğraflar erişimi
- Uygulamaya ait **ayrı Chromium profili** (`~/.karesec/browser-profile`). Normal tarayıcı profili kopyalanmaz; parola veya çerez istenmez. Giriş ve iki adımlı doğrulamayı kullanıcı kendisi yapar.
- Yalnız sayfada **gözlenen** öğeler kullanılır: fotoğraf kartı bağlantıları, kart görsellerinin `currentSrc` adresi, varsa `time[datetime]` ve erişilebilirlik etiketi. Belgelenmemiş uç nokta, yanıt şeması veya görüntü URL parametresi **uydurulmaz**. Görüntüler yalnızca `*.googleusercontent.com` adreslerinden, yönlendirme izlenmeden indirilir.
- **Kimlik:** `/photo/<anahtar>` bölümündeki anahtarın SHA-256 özeti. Geçici görüntü adresi kimlik olarak kullanılmaz ve veritabanına yazılmaz. Anahtar kalıcılığı canlı doğrulanmadı.
- **Kaynaklar:** yakın tarihler (ana ızgara), Favoriler bağlantısı, Albümler listesinin başı/üçte biri/üçte ikisi/sonu, Google'ın kendi arama kutusu (konu için), kullanıcının bir kez seçtiği kişi sayfası (“Ben”). Var olmayan filtre uydurulmaz; örneğin tarih aralığı Google'a filtre olarak gönderilmez, kart tarihleriyle yerelde uygulanır.
- **“Ben”:** kimlik tahmini veya yüz tanıma yok. Kullanıcı kendi kişi sayfasını açıp kaydeder.
- **Durma koşulları:** 401/oturum sonu, 403, 429, CAPTCHA/olağan dışı trafik, arayüz öğesi bulunamaması ve art arda 6 adayın ağ hatasıyla düşmesi işi durdurur ve kullanıcıya gösterilir. Tek görüntüdeki 5xx/zaman aşımı 2 kez yeniden denenir, sonra o aday atlanır.
- **Açık kaynak kod:** üçüncü taraf kazıyıcı kodu kopyalanmadı. Silme, taşıma, yükleme veya düzenleme işlevi yoktur; bir test adaptör kaynağında bu tür çağrılar olmadığını denetler.
- **Tanı aracı (`probe.py`):** canlı arayüzü doğrulamak için sayfa yapısını yalnızca sayılarla ölçer; harf ve rakamlar maskelenir, URL yazılmaz.

## 4. Arama algoritması
- **İstek tipleri:** varsayılan, dump, gezi, ben, tek fotoğraf, konu/tarih. Uzun anket yok.
- **Bütçe:** varsayılan 400 önizleme, 40 ayrıntı, 3 öneri (üst sınır 500/50/3). Bunlar başlangıç değerleridir, kalite garantisi değildir.
- **Örnekleme:** derinlik örneklenebilen her kaynağın kaydırılabilir yüksekliği 8 dilime bölünür; her dilimde rastgele (iş başına tohumlu) bir noktadan küçük bir grup alınır. Kaynaklar dönüşümlü işlenir ve önizleme bütçesi dilimlere eşit paylaştırılır (dilim başına en az 8). “Daha eski” isteğinde ilk %35 atlanır.
- **Kademeli:** her dilimden sonra birkaç ayrıntılı inceleme ve öneri güncellemesi; ilk öneri erken gelir. Ayrıntı bütçesi olaylara ve sahnelere dönüşümlü dağıtılır, her tekrar grubundan yalnız bir temsilci incelenir.
- **Sonraki tur:** önceki turda bakılan kareler yeni işe “taşınır”, yeniden indirilmez ve bütçeden düşmez; sabitlenen kareler korunur.

## 5. Ölçümler ve puanlama
- **Önizleme (≤256 px):** bayt özeti, pHash, 4×4 Lab renk düzeni, düz alan oranı, baskın renk oranı, en-boy. Ekran görüntüsü/belge yalnız **ipucu**; kullanıcı “ekran görüntüsü/belge” istemediyse ayrıntı bütçesi harcanmaz. Netlik kararı verilmez.
- **Ayrıntı (≤1024 px analiz):** 4×4 karonun Laplace varyansının 85. yüzdeliği (arka planı bulanık portreyi cezalandırmamak için), parlaklık, uç tonlar, kontrast, ton aralığı, renk zenginliği, yüz varlığı/boyutu, odak noktası, 4:5 ve 1:1 kırpmada korunan ayrıntı.
- **Puan:** havuz içi yüzdelikler (netlik 0,35, pozlama 0,25, ton aralığı 0,15, renk 0,10, kırpma uyumu 0,15) + beğeni/beğenmeme/zevk benzerliği. Mutlak eşik yok. “Zayıf” = hem kalite hem netlikte havuzun alt çeyreği.
- **Gerekçeler** yalnız ölçülen şeyi söyler (“bu turda incelenen 40 karenin netlik ölçümünde üst %10”). “Arşivin en iyisi” gibi iddia yok. İnsanların çekiciliği veya bedeni puanlanmaz; yüz modeli yalnız yüz var mı ve ne kadar büyük sorusuna yanıt verir.

## 6. Gruplama eşikleri (kalibre edilmedi)
- Tekrar: aynı bayt özeti; ya da pHash Hamming ≤ 6 ve renk düzeni uzaklığı < 0,10; ya da özellik kosinüsü ≥ 0,96 ve Hamming ≤ 16.
- Sahne: özellik kosinüsü ≥ 0,86 **ve** (renk düzeni < 0,15 veya Hamming ≤ 22); model yoksa Hamming ≤ 14 ve renk düzeni < 0,06. Gruplar geçişli birleştiği için yalnız özellik benzerliğine dayanmak zincirleme birleşme üretti (sentetik verilerle gözlendi); ek koşul bu yüzden var.
- Sahne tekrarı setten tamamen dışlanmaz, cezalandırılır (aynı sahneden en çok 4 kare).
- Bu değerler gerçek arşivlerle kalibre edilmedi; canlı denemeden sonra gözden geçirilecek.

## 7. Yerel modeller ve lisans denetimi
Kod lisansı ile ağırlık lisansı ayrı denetlendi. Ağırlıklar repoya konmaz; kullanıcı `karesec models install` ile sabit commit'ten indirir, boyut ve SHA-256 doğrulanır.

| Model | Kaynak (opencv_zoo, commit `48b10fa505aeb51fbd127fc60a5c660040e823b7`) | Ağırlık lisansı | Boyut | SHA-256 |
|---|---|---|---|---|
| MobileNetV2 2022apr (ImageNet) | `models/image_classification_mobilenet/image_classification_mobilenetv2_2022apr.onnx` | Apache-2.0 (klasör README'si: “All files in this directory are licensed under Apache 2.0”, klasördeki LICENSE) | 13.964.571 B | `c0c3f76d…2ad5` |
| YuNet 2023mar | `models/face_detection_yunet/face_detection_yunet_2023mar.onnx` | MIT (klasördeki LICENSE) | 232.589 B | `8f2383e4…52fa4` |

- Çıkarım **OpenCV DNN** ile yapılır; ek çalışma zamanı bağımlılığı yok. ONNX Runtime 1.32 (MIT) değerlendirildi ve modeli yükledi, ancak gereksiz bağımlılık olduğu için kullanılmadı.
- MobileNetV2'nin sınıflandırma çıktısı kullanılmaz; GlobalAveragePool katmanının 1280 boyutlu çıktısı (L2 normalize) benzerlik ve çeşitlilik için kullanılır.
- Model yoksa: yüz varlığı için OpenCV'nin Haar sınıflandırıcısı (OpenCV ile gelir, Intel lisansı), benzerlik için pHash + renk düzeni. Arayüz bunu açıkça belirtir; kural tabanlı sonuç model sonucu diye sunulmaz.
- Hugging Face erişimi geliştirme ortamında engelliydi; daha büyük modeller (CLIP benzeri estetik/anlam modelleri) değerlendirilmedi. Lisansları ve boyutları ayrı denetim gerektirir.

### Ölçümler (geliştirme ortamı: Linux x86-64, 4 vCPU, 16 GB; Mac ölçümü değildir)
| | Boyut | İlk çağrı | Görüntü başına | Bellek artışı |
|---|---|---|---|---|
| MobileNetV2 | 13,3 MB | ~52 ms | ~8–12 ms | ~47–55 MB |
| YuNet | 0,2 MB | ~75 ms | ~15–24 ms | — |

GitHub Actions macOS çalıştırıcısında (Apple Silicon, `karesec bench`, 14 Ara 2026): MobileNetV2 görüntü başına ~12 ms, YuNet ~20 ms. Bu bir CI sanal makinesidir; MacBook Air M4 ölçümü bekliyor.

Deneme klasöründe (61 sentetik kare, 40 ayrıntı) bir tam tur modellerle ~12 sn, modelsiz ~10 sn sürdü; ilk öneri ~3 sn'de geldi. Bu sayılar Google Fotoğraflar ağ gecikmesini içermez. Mac'te `karesec bench` ile ölçülebilir; CI macOS işi (çalıştırıcı varsa) her commit'te `bench` çıktısını kaydeder.

## 8. Dışa aktarma
Sıralı JPEG (kalite 95), EXIF/konum yok, büyütme yok, `siralama.json` ile sıra ve kırpma. Kaynak, Google Fotoğraflar sayfasında görülen en büyük görüntüdür; özgün dosya çözünürlüğü garanti edilmez. Instagram'a otomatik paylaşım yapılmaz.

## 9. Gizlilik
Fotoğraflar, oturum profili, çerezler ve özel bağlantılar yalnız `~/.karesec` altında kalır. Geçici görüntü adresleri saklanmaz. `scripts/privacy_check.py` her commit'te repoda görüntü, veritabanı, profil, model dosyası veya özel bağlantıya benzer metin olmadığını denetler. Değerlendirme özeti yalnız sayılar içerir.
