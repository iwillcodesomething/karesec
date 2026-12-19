# Bulut erişim planı (yaşayan belge)

Bu belge yalnız bir soruyu yönetir: **KareSeç, Google Fotoğraflar'da yalnız bulutta duran kareleri, tek tek seçtirmeden ve mobil veriyi boşa harcamadan nasıl görür?** Her karar ve yeni bilgi buraya tarihle yazılır. Seçim motorunun kalitesi ayrı bir konudur, burada ele alınmaz.

Son güncelleme: 14 Aralık 2026.

## 1. Hedef ve başarı ölçütleri

| Ölçüt | Ne demek | Ölçülebilir eşik |
|---|---|---|
| E — Erişim | Yalnız bulutta duran kareler de görülür | Telefonda olmayan karelerden en az birkaç yüzü bir aramada incelenir |
| S — Seçim yükü | Kullanıcı tek tek fotoğraf seçmez | Bir arama için en çok 3 dokunuş (başlat + izinler bir kez) |
| V — Veri | Mobil veri boşa gitmez | Bir arama (önizleme + ayrıntı) ölçülen veri ≤ 25 MB; asıl dosya yalnız onaylanan gönderi için |
| C — Cihazda | Analiz telefonda, uzak yapay zekâ ve dış API yok | Uygulamada internet izni yok |
| R — Hesap riski | Google hesabı kısıtlanma riskine girmez | Parola, çerez, kimlik hilesi, web kazıma yok |
| K — Kırılganlık | Google arayüzü değişince sessizce bozulmaz | Beklenmeyen ekranda durur ve kullanıcıya gösterir |

Puanlar 1–5: 5 = ölçütü tam karşılar, 1 = karşılamaz.

## 2. Bütün yollar

Kaynaklar 14 Aralık 2026'da okundu. "Doğrulanmadı" yazan her şey S25+ üzerinde denenmeli.

### 2.1 Google Photos Library API
- **Nasıl:** OAuth ile uygulama arşivi listeler.
- **Doğrulanmış:** 31 Mart 2025'te `photoslibrary.readonly`, `photoslibrary.sharing`, `photoslibrary` kapsamları kaldırıldı; uygulama yalnız kendi yüklediği öğeleri görür. Kaynak: developers.google.com/photos/support/updates
- **Puan:** E1 S5 V4 C1 R5 K5. **Durum: reddedildi** (arşivi okuyamaz).

### 2.2 Google Photos Picker API
- **Nasıl:** Uygulama oturum açar, kullanıcı Google Fotoğraflar uygulamasında seçer, uygulama seçilenleri `baseUrl` ile indirir.
- **Doğrulanmış:** Oturum başına en çok 2000 öğe (`pickingConfig.maxItemCount`); `baseUrl` boyut parametresi alır (`=wN-hN`), yani küçük önizleme indirilebilir; adresler 60 dakika geçerli; Google Cloud projesi, OAuth izin ekranı ve istemci gerekir; doğrulanmamış uygulama yalnız test kullanıcısıyla, uyarı ekranıyla çalışır. Kaynak: developers.google.com/photos/picker
- **Doğrulanmadı:** Seçim ekranında bir günü ya da aralığı toplu seçme hareketi.
- **Veri:** Düşük (önizleme boyutunda indirme mümkün).
- **Puan:** E5 S3 V5 C2 R5 K5. **Durum: yedek.** Internet izni ve dış API gerektirir; Ekrem API'ye bağlı projelere karşı. Onayı olmadan yapılmaz.

### 2.3 Android sistem fotoğraf seçicisi (bulut medya sağlayıcısı)
- **Nasıl:** Uygulama sistem seçicisini açar; Google Fotoğraflar bulut sağlayıcıysa bulut kareleri ve albümleri görünür.
- **Doğrulanmış:** Android 12+ ve Şubat 2024 Google sistem güncellemesiyle Google Fotoğraflar bulut sağlayıcı olabilir; izin gerekmez; tek seçim üst sınırı `MediaStore.getPickImagesMaxLimit()`. Kaynak: developer.android.com/training/data-storage/shared/photo-picker, developer.android.com/guide/topics/providers/cloud-media-provider
- **Doğrulanmadı:** S25+'ta varsayılan bulut sağlayıcı; sınırın değeri; `loadThumbnail` ile yalnız önizleme alınıp alınamayacağı (alınabiliyorsa veri düşer).
- **Veri:** Bugünkü kod seçilen her karenin aslını okur: yüksek.
- **Puan:** E5 S2 V2 C5 R5 K5. **Durum: uygulandı (0.4), elle yedek.** Ekrem tek tek seçmeyi kabul etmedi.

### 2.4 Google Fotoğraflar'da seç > Paylaş > KareSeç
- **Nasıl:** Kullanıcı Google Fotoğraflar'da seçip KareSeç'e paylaşır.
- **Veri:** Bulut karesinin aslı indirilir: yüksek.
- **Puan:** E5 S2 V1 C5 R5 K5. **Durum: uygulandı (0.4); ileride yalnız son 4–8 kareyi asıl çözünürlükte almak için kullanılacak (Aşama 3).**

### 2.5 MediaStore (telefondaki galeri)
- **Doğrulanmış:** `READ_MEDIA_IMAGES` ile telefondaki tüm kareler. Bulutta duranlar yok.
- **Puan:** E1 S5 V5 C5 R5 K5. **Durum: yedek kaynak (0.3'ten beri).**

### 2.6 Erişilebilirlik sürücüsü + ekran görüntüsü (aşamalı, az veri)
- **Nasıl:** KareSeç'in erişilebilirlik hizmeti, kullanıcının zaten oturum açtığı Google Fotoğraflar uygulamasını açar, ızgarayı farklı tarih derinliklerine kaydırır ve **ekranda zaten görünen küçük resimleri** ekran görüntüsünden keser. Kare sınırları ve tarihleri erişilebilirlik ağacından okunur.
  - Aşama 1 (önizleme): ızgara küçük resimleri; uygulamanın kaydırırken zaten indirdiğinden fazlası indirilmez.
  - Aşama 2 (ayrıntı): yalnız en güçlü 30–50 aday tam ekran açılıp ekran görüntüsü alınır.
  - Aşama 3 (asıl): yalnız kullanıcının onayladığı gönderinin 4–8 karesi Paylaş ile asıl çözünürlükte gelir.
- **Doğrulanmış:** Android 11+ erişilebilirlik hizmetleri `takeScreenshot` ile ekran görüntüsü alabilir (`canTakeScreenshot`, en sık üç saniyede bir değil, yaklaşık saniyede üç). Kaynak: developer.android.com/reference/android/accessibilityservice/AccessibilityService#takeScreenshot. Android 13+'ta dışarıdan kurulan uygulamalarda erişilebilirlik izni "kısıtlı ayar" olarak kilitlidir; Uygulama bilgisi > ⋮ > "Kısıtlı ayarlara izin ver" ile açılır. Kaynak: support.google.com/android/answer/12623953
- **Doğrulanmadı:** Google Fotoğraflar ızgarasının erişilebilirlik ağacında kare sınırlarını ve tarih açıklamasını verip vermediği; hızlı kaydırma çubuğuyla veri harcamadan derine atlanıp atlanamadığı; aynı kareyi sonradan yeniden bulma oranı; gerçek veri tüketimi.
- **Veri (tahmin, ölçülecek):** Aşama 1 ~300–400 küçük resim × ~20–40 KB ≈ 6–15 MB; Aşama 2 ~40 tam ekran × ~200–400 KB ≈ 8–16 MB; Aşama 3 4–8 asıl × 2–5 MB ≈ 10–40 MB, yalnız onaylanan gönderi için. Google Fotoğraflar daha önce yüklediği küçük resimleri önbellekten gösterir; tekrar aramalarda daha az olmalı.
- **Hesap riski:** Parola, çerez, oturum, ağ isteği yok; Google'ın sunucusuyla konuşan yine Google'ın kendi uygulaması, insan hızında. Google'ın web için koyduğu otomatik erişim kuralları bu kullanım için açık değil; düşük ama sıfır değil.
- **Güvenlik:** Sürücü yalnız izin listesindeki eylemleri yapar: kareye dokunma, kaydırma, geri, Paylaş ve KareSeç hedefi. Sil, çöp, arşiv, düzenle, taşı, gizle gibi yazılar içeren hiçbir öğeye dokunmaz; beklenmeyen ekranda durur ve tanı raporu yazar.
- **Puan:** E5 S5 V4 C5 R4 K2. **Durum: seçildi (14 Aralık 2026).**

### 2.7 Mac/PC'de Playwright yardımcısı
- **Nasıl:** Bilgisayarda photos.google.com otomatik gezilir, telefona yerel ağdan aktarılır.
- **Durum ve gerekçe:** Kod PR #1'de var, canlı doğrulanmadı. Google'ın web hizmetlerinde otomatik erişim kuralları açıkça kısıtlayıcı; hesap işaretlenebilir. Ekrem'in Mac'i çoğu zaman kapalı.
- **Puan:** E5 S5 V3 C3 R2 K2. **Durum: reddedildi (yedek bile değil).**

### 2.8 Uygulama içi WebView ile photos.google.com
- **Doğrulanmış:** Google 30 Eylül 2021'den beri gömülü WebView'da girişi `disallowed_useragent` ile engelliyor. Kaynak: developers.googleblog.com
- **Puan:** E5 S5 V3 C4 R1 K1. **Durum: reddedildi** (engeli aşmak, kullanıcı ajanı taklidi gerekir).

### 2.9 Custom Tabs / gerçek tarayıcıyla giriş
- **Nasıl:** Güvenli giriş yapılır, ama 2025'ten sonra arşivi okuyan kapsam yok.
- **Puan:** E1 S5 V5 C2 R5 K5. **Durum: reddedildi** (tek başına bir şey okumaz; yalnız 2.2'nin parçası olur).

### 2.10 Google Takeout (Drive'a veya indirme)
- **Nasıl:** Fotoğraflar arşivi zip olarak dışa aktarılır; Drive API ile zip'in yalnız gerekli parçaları okunabilir.
- **Doğrulanmış:** Takeout Drive'a teslim edebilir ve 2 ayda bir tekrarlanabilir; Drive indirmeleri HTTP aralık isteklerini destekler. Kaynak: support.google.com/accounts/answer/3024190, developers.google.com/drive/api/guides/manage-downloads
- **Sorun:** Zip içinde küçük resim yok; her aday karenin tamamı indirilmeli (veri yüksek). Arşivin kopyası Drive kotasını yer. Saatler/günler sürer, yeni kareleri içermez. Internet izni ve dış API gerektirir.
- **Puan:** E5 S4 V1 C2 R5 K4. **Durum: reddedildi (14 Aralık 2026, Ekrem: "felaket internet harcatır").**

### 2.11 Google Fotoğraflar'ın telefondaki önbelleği
- **Nasıl:** Uygulamanın indirdiği küçük resimleri doğrudan okumak.
- **Gerçek:** Önbellek uygulamanın özel klasöründe; root olmadan başka uygulama okuyamaz.
- **Puan:** E3 S5 V5 C5 R3 K1. **Durum: reddedildi** (root ve güvenlik sınırını aşmak gerekir).

### 2.12 Google Fotoğraflar'da "İndir" / albümü cihaza kaydet
- **Nasıl:** Kareler cihaza indirilir, sonra MediaStore'dan okunur.
- **Sorun:** Aslı indirir (veri yüksek), elle yapılır, telefonda yer kaplar.
- **Puan:** E5 S2 V1 C5 R5 K5. **Durum: reddedildi.**

### 2.13 Samsung Galeri / OneDrive eşitlemesi
- **Gerçek:** Samsung Galeri OneDrive ile eşitlenir, Google Fotoğraflar bulutuyla değil; Google'da yalnız bulutta duran kareleri göstermez.
- **Puan:** E1 S5 V3 C5 R5 K5. **Durum: reddedildi.**

### 2.14 Başka cihazdan yakın paylaşım / yerel ağ (tablet)
- **Gerçek:** Tablette de aynı Google kısıtları geçerli; tablet çoğu zaman kapalı. Sorunu yalnız başka cihaza taşır.
- **Puan:** E3 S3 V3 C4 R4 K2. **Durum: reddedildi.**

### 2.15 Google Fotoğraflar paylaşılan albüm bağlantısı
- **Nasıl:** Bir albümü bağlantıyla paylaşıp bağlantıdan okumak.
- **Sorun:** Bağlantı web sayfasıdır; okumak web kazıma olur, albümü elle doldurmak gerekir, bağlantı herkese açık olur.
- **Puan:** E4 S2 V3 C3 R2 K1. **Durum: reddedildi.**

### 2.16 Uzaktaki yapay zekâ asistanları (Gemini vb.)
- **Durum: reddedildi** (değişmez şart: uzak yapay zekâ yok).

### Sıralama (toplam puan, 30 üzerinden)

| Sıra | Yol | Toplam | Durum |
|---|---|---|---|
| 1 | 2.6 Erişilebilirlik sürücüsü + ekran görüntüsü | 25 | Seçildi |
| 2 | 2.2 Picker API (önizleme boyutunda indirme) | 25 | Yedek, Ekrem'in onayını bekler (API + internet izni) |
| 3 | 2.3 Android seçicisi (+ önizleme denemesi) | 24 | Uygulandı, elle yedek |

Picker API puanda eşit, ama "C — cihazda/dış API yok" ölçütü Ekrem için kesin şart olduğu için ikinci sırada.

## 3. Seçilen yol: aşamalar ve çıkış testleri

| Kilometre taşı | İçerik | Çıkış testi (S25+'ta) | Durum |
|---|---|---|---|
| M0 Tanı | Sürücü Google Fotoğraflar ekranını okur, maskelenmiş tanı raporu üretir | Raporda ≥ 12 kare sınırı ve en az yarısında okunan tarih | Kod yazıldı, telefonda bekliyor |
| M1 Önizleme taraması | En az 6 farklı tarih derinliğinden 300–400 küçük resim | Süre ≤ 3 dk, ölçülen veri ≤ 15 MB, hiçbir izin dışı dokunuş yok | Kod yazıldı, telefonda bekliyor |
| M2 Ayrıntı | Motorun seçtiği 30–50 aday tam ekran açılıp yakalanır | Yeniden bulma ≥ %90, ek veri ≤ 16 MB | Kod yazıldı, telefonda bekliyor |
| M3 Asıl dosya | Onaylanan gönderinin 4–8 karesi Paylaş ile asıl çözünürlükte gelir ve doğru karelerle eşleşir | Eşleşme 4–8/4–8, veri ölçülür | Sırada |
| M4 Veri denetimi | Yalnız Wi-Fi seçeneği, aşama başına veri sayacı | Mobil veride "yalnız Wi-Fi" açıkken tarama başlamaz | Kod yazıldı, telefonda bekliyor |
| M5 Dayanıklılık | Türkçe/İngilizce arayüz, araya giren pencereler, yarıda kalma | 10 ardışık taramada izin dışı dokunuş 0, beklenmeyen durumda durma 100% | Sırada |

**Telefonda yapılacak 10 kritik deneme:** [TELEFON-TEST-LISTESI.md](TELEFON-TEST-LISTESI.md) (adımlar, beklenen sonuç, başarısızlıkta ne gönderileceği).

**Yalnız Ekrem'in yapabileceği denetimler:** APK kurulumu; kısıtlı ayar ve erişilebilirlik izninin açılması; M0 tanı raporunun paylaşılması; M1–M3 sürelerini ve veri sayaçlarını okumak; önerilerin işe yarayıp yaramadığı.

## 4. Açık sorular

- **Tarama hâlâ yavaş (açık iş).** Ekrem'in değerlendirmesi: yöntem mantıklı ama yavaş sayılır. 0.6'da ayrıntılar döneme göre sıralanıyor (kaba modelde aşama 2 ~240 sn → ~190 sn); telefonda ölçülmedi. Kalan fikirler: ekran görüntüsü sayısını azaltmak (bir ekrandan birden çok küçük resim zaten alınıyor), derinlik sayısını aramanın ihtiyacına göre azaltmak, önceki taramanın önbelleğini yeniden kullanmak, ayrıntı yakalamayı yalnız ilk gönderinin adaylarıyla başlatıp sonucu erken göstermek.
- Google Fotoğraflar ızgara karelerinin erişilebilirlik açıklaması hangi biçimde (tarih, tür)? (M0 cevaplar)
- Hızlı kaydırma çubuğu sürüklenince ara küçük resimler indiriliyor mu?
- Ekran görüntüsü hızı (saniyede yaklaşık üç) tarama süresini ne kadar uzatır?
- Paylaş ile tek seferde kaç kare gönderilebilir?
- Android seçicisinde `loadThumbnail` bulut karesi için yalnız önizleme indiriyor mu? (2.3'ü az veriyle kullanılabilir yapabilir)

## 5. Karar günlüğü

- 14 Aralık 2026 — Hedef Android APK (Ekrem: "apk lazım"). Telefondaki galeri ana kaynak yapıldı (0.3).
- 14 Aralık 2026 — Amaç buluttan çekmek (Ekrem). Android seçicisi + Paylaş eklendi (0.4).
- 14 Aralık 2026 — Tek tek seçmek reddedildi (Ekrem: "tek tek seçmek saçmalık"). Erişilebilirlik sürücüsü seçildi.
- 14 Aralık 2026 — Toplu Paylaş ile asıl dosya çekmek ve Takeout reddedildi (Ekrem: "felaket internet harcatır"). Aşamalı, ekran görüntüsüne dayalı az veri yolu seçildi; asıl dosya yalnız onaylanan gönderi için.
- 14 Aralık 2026 — Repo derleme için geçici olarak herkese açık yapıldı (Ekrem).
- 14 Aralık 2026 — M0–M2 ve M4 kodu yazıldı (0.5). Kaydırma çubuğu çalışmazsa sürücü veri harcamamak için uzun kaydırma yapmaz, yalnız en yeni sayfaları tarar ve bunu açıkça söyler. Tam ekran yakalama yaklaşık 1080 piksel genişliktedir; Instagram'ın gösterdiği çözünürlüğe yakın olduğundan M3'ün (asıl dosya) her gönderi için gerekip gerekmediği telefonda görülecek.
- 14 Aralık 2026 — Ekrem: tarama hâlâ yavaş, ama öncelik seçim algoritmasını "mükemmele yakın" yapmak. Tarama hızı açık iş olarak 4. bölüme yazıldı; algoritma için ölçüm düzeneği kuruluyor (docs/EVALUATION.md).
- 15 Aralık 2026 — Seçim motoru ikinci tur (0.5.21): uyarlamalı ayrıntı bütçesi, setlere öncelik ve modelsiz tercih öğrenme. 16 sahte ruloda temiz gönderi 0,78 → 0,79, gezi 0,48 → 0,52, ortak ışığı olmayan zor senaryo 0,71 → 0,76. Tam boy (1024 px) ayrıntıda masaüstünde arama ~11 sn; telefon ölçümü bekliyor. Tarama hızı açık iş olarak kalıyor.
- 19 Aralık 2026 — Ekrem: "gerçek ve çalışan bir release". 0.6: ayrıntılar döneme göre sıralı (dönem atlaması 30→19, kararlar aynı), tarama dizini toplu yazılıyor, görüntüler bırakılıyor, ızgara karesinde ekran görüntüsü tanıma 0,47→0,97, analiz önbelleği 20.000 kareyle sınırlı. Telefon test listesi eklendi. Sürüm ön sürüm işaretsiz; telefonda hâlâ denenmedi.
