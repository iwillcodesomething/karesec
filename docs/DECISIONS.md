# Teknik kararlar

> 14 Aralık 2026: Ana hedef Android APK oldu (Galaxy S25+). Bölüm 0 Android sürümünü anlatır. Bölüm 1–8 Mac/Python prototipi (PR #1) için yazıldı; seçim motoru Kotlin'e aynı eşik ve ağırlıklarla aktarıldı, Google Fotoğraflar web erişimi Android'e taşınmadı.

## 0. Android: bulut arşivine hangi yoldan erişilir? (0.4, 14 Aralık 2026)

Amaç buluttan çekmek. Her yol birincil kaynaklardan (Google ve Android geliştirici belgeleri) okundu; uç nokta veya davranış uydurulmadı. Kesin sınırlar: Google'ın güvenlik denetimini aşan yol yok (kullanıcı ajanı taklidi, WebView hilesi yok), parola veya çerez işlenmez, hesabı kısıtlatabilecek kullanım koşulu ihlali yok.

### 0.0 Temel gerçek

31 Mart 2025'ten beri Google, üçüncü taraf uygulamaların bir kullanıcının Google Fotoğraflar arşivini **kendi başına** okumasına izin veren her kapsamı kaldırdı (`photoslibrary.readonly`, `photoslibrary.sharing`, `photoslibrary`). Kaynak: developers.google.com/photos/support/updates. Bugün yasal olarak kalan her yol, kullanıcının bir seçim yapmasını ister. Bu yüzden "seçim istememe" şartı bulut için tam karşılanamaz. KareSeç'in yaptığı: seçimi **bir kez, toplu ve özensiz** bir devre indirmek (bir albümü ya da bir dönemi baştan sona işaretlemek), asıl seçimi (hangi kareler gönderi olur) yine KareSeç'in yapması.

### 0.1 Sıralı yol tablosu

| Sıra | Yol | Buluttan ne alır | Bedel | Karar |
|---|---|---|---|---|
| 1 | **Android sistem fotoğraf seçicisi + Google Fotoğraflar bulut medya sağlayıcısı** | Kullanıcının işaretlediği her kare, yalnız bulutta duranlar dahil. Albümler sekmesinde bulut albümleri görünür. Tek seçimde üst sınır `MediaStore.getPickImagesMaxLimit()` (cihaza göre; değeri doğrulanmadı), seçim tekrarlanabilir. Kaynaklar: developer.android.com/training/data-storage/shared/photo-picker, developer.android.com/guide/topics/providers/cloud-media-provider | Kurulum yok, Google hesabı bağlama yok, OAuth yok, internet izni yok (indirmeyi sistem ve Google Fotoğraflar yapar). Bulut kareleri yalnız cihazın bulut uygulaması Google Fotoğraflar ise görünür (Android 12+, Şubat 2024 Google sistem güncellemesi); Samsung S25+'ta varsayılanın bu olduğu **doğrulanmadı**, seçici ayarlarından değiştirilebilir. | **Seçildi, 0.4'te uygulandı.** |
| 1b | **Google Fotoğraflar'da seç > Paylaş > KareSeç** | Google Fotoğraflar uygulamasında seçilen her kare; Google Fotoğraflar'ın kendi arama kutusu (yer, konu, kişi, tarih) burada kullanılabilir. | Kurulum yok. Paylaşımda kaç karenin birden gönderilebildiği ve yalnız bulutta duran karelerin paylaşımda tam çözünürlükte gelip gelmediği **doğrulanmadı**. | **Seçildi, 1 ile birlikte.** |
| 2 | **Google Photos Picker API** | Oturum başına en çok 2000 kare (`pickingConfig.maxItemCount` üst sınırı 2000). Seçim Google Fotoğraflar uygulamasında yapılır; anahtar kelime, tarih, yer ve albüm adıyla arama var. Kaynak: developers.google.com/photos/picker | Google Cloud projesi, Photos Picker API'yi açmak, OAuth izin ekranı, Android OAuth istemcisi (paket adı + sabit imza anahtarının SHA-1'i). Uygulamaya **internet izni** gerekir. Doğrulanmamış uygulama olarak yalnız sahibin kendi hesabıyla, "doğrulanmamış uygulama" uyarısıyla çalışır. Ekrem API'ye bağlı projelere karşı olduğunu söyledi. | **Yol haritası Aşama B**; sahibin kurulum ve internet izni kararını bekler. |
| 3 | Mac'te Playwright yardımcısı (photos.google.com'u otomatik gezip yerel ağdan telefona aktarma) | Kuramsal olarak tüm arşiv. | Google'ın web arayüzünü otomatik gezmek; Google Hizmet Şartları otomatik erişimi kısıtlar, hesap işaretlenebilir. Ekrem'in Mac'i çoğu zaman kapalı. Arayüz belgesiz ve değişken. | **Seçilmedi.** Kod PR #1'de duruyor, canlı doğrulanmadı. |
| — | Custom Tab / gerçek tarayıcıyla Google girişi | Giriş yapılır ama 2025'ten sonra arşivi okuyan kapsam yok; Picker API dışında bir şey kazandırmaz. | — | Reddedildi (tek başına işe yaramaz; 2 içinde kullanılır). |
| — | WebView içinde photos.google.com, kullanıcı ajanı taklidi | Google 2021'den beri gömülü WebView'da girişi `disallowed_useragent` ile engelliyor. | Güvenlik denetimini aşmak olur. | **Reddedildi.** |
| 1 (14 Aralık 2026'dan beri) | Erişilebilirlik hizmetiyle Google Fotoğraflar uygulamasını kaydırıp ekrandaki küçük resimleri okumak | Ekranda görüneni: önizleme, sonra seçilmiş adayların tam ekranı. | Kırılgan (arayüz değişebilir); Play mağazasında yayımlanamaz (uygulama mağaza dışından kuruluyor); kısıtlı ayar ve erişilebilirlik izni ister. Parola, çerez veya kimlik hilesi yoktur; Google'ın güvenlik denetimini aşmaz, sunucuyla konuşan Google'ın kendi uygulamasıdır. | **Seçildi.** Önceki ret kararı, tek tek seçmenin ve veri yükünün kabul edilmemesi üzerine değişti. Ayrıntı: [BULUT-ERISIM-PLANI.md](BULUT-ERISIM-PLANI.md) §2.6. |
| — | Google Drive | Google Fotoğraflar 2019'dan beri Drive ile eşitlenmiyor. | — | Reddedildi. |
| — | Google Takeout | Tüm arşiv, tek seferlik dışa aktarım. | Elle, çok büyük, saatler sürer; küçük resim içermez, veri yükü çok yüksek. | **Reddedildi** (14 Aralık 2026). |
| — | Telefondaki galeri (MediaStore) | Yalnız telefonda bulunan kareler. | `READ_MEDIA_IMAGES`. | **Yedek kaynak olarak kalıyor** (0.3'teki ana yol). |

### 0.2 Uygulama biçimi (0.4)

- Seçici ya da paylaşımla gelen kareler seçim anında bir kez okunur ve uygulamanın özel klasöründe en uzun kenarı 2048 piksel, EXIF'siz JPEG kopya olarak tutulur ("bulut havuzu"). Böylece sonraki aramalar Android'in geçici URI iznine bağlı kalmaz. Çekim zamanı seçicinin `datetaken` sütunundan, yoksa EXIF'ten alınır; konum gibi diğer üst veriler saklanmaz.
- Bulut kareleri negatif kimlik alır, galeri kareleriyle çakışmaz. Kimlik zamandan türetilir ve hiç yeniden kullanılmaz (analiz önbelleği kimliğe bağlı).
- Motor bulut havuzunu ayrı bir kaynak olarak örnekler ("Galeri + bulut"), ya da yalnız onu kullanır ("Yalnız Google Fotoğraflar seçimi"). Havuz yeni eklendiyse varsayılan "yalnız bulut"tur.
- "Havuzu boşalt" yalnız kopyaları siler; Google Fotoğraflar'daki asıl karelere dokunulmaz. Uygulama yine internet izni olmadan derlenir ve CI bunu denetler.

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
- **Kademeli:** yalnız ilk iki dilimden sonra küçük bir ayrıntı payı (bütçenin ~1/8'i) erken öneri için harcanır; bütçenin çoğu bütün adaylar görüldükten sonra harcanır. Her tekrar grubundan bir temsilci incelenir; temsilci önizlemede en net ve pozlaması aşırı olmayan karedir.
- **Odaklı ayrıntı bütçesi:** olaylar farklı sahne sayısına göre sıralanır, bütçe önce en umutlu birkaç olaya (olay başına ~10 ayrıntı) yoğunlaşır, sonra kalanlara. İnce dağıtılınca hiçbir olayda 4 güçlü ve farklı kare birikmiyordu (ölçüm: EVALUATION.md, v3).
- **Uyarlamalı odak (0.5.21):** son ayrıntı turunda (en az 8 ayrıntı birikince) sıra her 6 ayrıntıda yeniden hesaplanır. En az 6 farklı sahneden güçlü karesi olan olay "tamam", 5 ayrıntıya rağmen 2'den az sahneden güçlü karesi olan olay "umutsuz" sayılır; ikisi de sıranın sonuna gider, bütçe sıradaki olaya kayar. Dump ve tek kare tarzında uygulanmaz. Sabitler kalibre edilmedi (16 sahte ruloda seçildi).
- **Setlere öncelik (0.5.21):** dump ve tek kare dışındaki tarzlarda her olaydan bir aday çıkar; önce sabitlenen kare içerenler, sonra 4+ karelik setler, en son tek kareler önerilir. Eskiden ilk iki olay set, üçüncüsü sıklıkla tek kare oluyordu.
- **Denenip geri alınanlar (0.5.21):** gezi zincirinden tek karelik anları çıkarmak (gerçek gezi günlerini de kesti), günlük yoğunlukla gezi tohumu seçmek (zincire daha çok ilgisiz kare kattı), öğrenilen tercihi önizleme aşamasında ayrıntı sırasına uygulamak (tercih payını ve temiz oranı düşürdü). Sayılar: EVALUATION.md, 7–8.
- **Ayrıntı okuma sırası (0.6):** kitaplık bir karenin "maliyet yerini" verebilir (Google Fotoğraflar'da dönem ve sayfa). Motor her adımda okuyacağı kareleri değiştirmeden yalnız kendi aralarında bu yere göre sıralar; böylece hangi karelere bakıldığı ve öneriler değişmez (8/8 rulo aynı), sürücü daha az başa dönüp atlar. Sürücü aynı dönemde 2 sayfa geriye, 6 sayfa ileriye kadar kaydırır; daha uzaksa yeniden atlar.
 yeni işe “taşınır”, yeniden indirilmez ve bütçeden düşmez; sabitlenen kareler korunur.

## 5. Ölçümler ve puanlama
- **Önizleme (≤256 px):** bayt özeti, pHash, 4×4 Lab renk düzeni, düz alan oranı, baskın renk oranı, en-boy. Ekran görüntüsü/belge yalnız **ipucu**; kullanıcı “ekran görüntüsü/belge” istemediyse ayrıntı bütçesi harcanmaz. Netlik kararı verilmez.
- **Ayrıntı (≤1024 px analiz):** 4×4 karonun Laplace varyansının 85. yüzdeliği (arka planı bulanık portreyi cezalandırmamak için), parlaklık, uç tonlar, kontrast, ton aralığı, renk zenginliği, yüz varlığı/boyutu, odak noktası, 4:5 ve 1:1 kırpmada korunan ayrıntı.
- **Netlik ve gürültü (0.5):** Laplace varyansı gürültüyle şişer. Bu yüzden netlik hafif yumuşatılmış görüntüden de ölçülür ve en zayıf yöndeki ikinci türev enerjisi (hareket bulanıklığı) ayrıca tutulur; gürültü Immerkær (1996) yöntemiyle tahmin edilir.
- **Kusurlar (ölçülen, hüküm değil):** gürültülü (turun ortancasının 2 katı ve en az 5 gri seviye), bulanık (aynı serinin en net karesinin %45'inin altında ya da yönlü netlik turun ortancasının %30'unun altında), karanlık, patlamış (mutlak uçlar ya da aynı serinin daha iyi pozlanmış eşine göre). Kusurlu kare zayıf sayılır ve sete girmez; gerekçede sayısı söylenir.
- **Puan:** havuz içi yüzdelikler (netlik 0,40, pozlama 0,25, ton aralığı 0,10, renk 0,10, kırpma uyumu 0,15) − kusur başına 0,35 + beğeni/beğenmeme/zevk benzerliği. Mutlak kalite eşiği yok. “Zayıf” = ölçülen kusur, ya da hem kalite hem netlikte havuzun alt çeyreği.
- **Ton uyumu (0.5):** olay içinde ortanca tondan (4×4 renk düzeninin ortalaması) olayın kendi yayılımının 3 katından uzak kare sete alınmaz (aynı saatlerde çekilmiş ilgisiz kare olabilir); gerekçede söylenir. Dump bilerek çeşitli olduğu için uygulanmaz. Ortak ışığı olmayan zor senaryoda da ölçülür.
- **Kullanıcı tercihinden öğrenme (0.5.21, model yok):** beğenilen/paylaşılan gönderilerin kareleri ve "değiştir" denen kareler 8 ölçülen özellikle (parlaklık, kontrast, renk doygunluğu, ton aralığı, yüz oranı, dikey kadraj, iki renk tonu) telefonda saklanır, en çok 48'er örnek; görüntü saklanmaz. Her aramada özellikler o turun havuzuna göre standartlaştırılır, yön = beğenilenlerin ortalaması − değiştirilenlerin ortalaması. Etki en çok ±0,35 (bir kusur cezası kadar) ve toplam en az 4 örnek yoksa sıfırdır; uygulanınca gerekçede en belirgin yön söylenir. Yüz oranı yalnız "yüz ne kadar yer kaplıyor" ölçümüdür; kişilerin çekiciliği veya bedeni puanlanmaz. Bu yapay zekâ değildir, basit bir istatistiktir ve öyle anlatılır.
- **Ekran görüntüsü ipucu, kare kesit (0.6):** en-boy oranı ≥ 1,95 kuralına ek olarak, bütün genişliği boyunca gri değeri en çok 3 seviye değişen satırların payı ≥ 0,30, baskın renk ≥ 0,40 ve düz alan ≥ 0,35 ise ipucu verilir. Google Fotoğraflar ızgarasındaki kare küçük resimde en-boy bilgisi yoktur. Google Fotoğraflar açıklaması "ekran görüntüsü/screenshot" diyorsa kare Screenshots klasöründeymiş gibi işaretlenir. İpucu tek başına silme veya gizleme değildir; kullanıcı ekran görüntüsü istemediyse ayrıntı bütçesi harcanmaz.
 (“bu turda incelenen 40 karenin netlik ölçümünde üst %10”). “Arşivin en iyisi” gibi iddia yok. İnsanların çekiciliği veya bedeni puanlanmaz; yüz modeli yalnız yüz var mı ve ne kadar büyük sorusuna yanıt verir.

## 6. Gruplama eşikleri (kalibre edilmedi)
- Tekrar: aynı bayt özeti; ya da pHash Hamming ≤ 6 ve renk düzeni uzaklığı < 0,10; ya da özellik kosinüsü ≥ 0,96 ve Hamming ≤ 16.
- Seri çekim (0.5): 30 saniye içinde, Hamming ≤ 20 ve (Hamming ≤ 12 ya da pozlamadan bağımsız renk düzeni farkı < 0,12). Karanlık veya patlamış seri karesi temiz eşiyle aynı gruba girer. Yalnız gün biliniyorsa (saat yoksa) uygulanmaz.
- Sahne: özellik kosinüsü ≥ 0,86 **ve** (renk düzeni < 0,15 veya Hamming ≤ 22); model yoksa Hamming ≤ 14 ve renk düzeni < 0,06, ya da 3 dakika içinde renk düzeni < 0,09 ve Hamming ≤ 32 (aynı yerde yakın/uzak kadraj). Gruplar geçişli birleştiği için yalnız özellik benzerliğine dayanmak zincirleme birleşme üretti (sentetik verilerle gözlendi); ek koşul bu yüzden var.
- Olay (0.5): takvim günü yerine zaman boşluğu. Kareler saat sırasına dizilir, 3 saatten uzun boşlukta yeni olay başlar; gece yarısını geçen akşam bölünmez, aynı gündeki sabah ve akşam ayrılır. Gezi tarzında en az 4 karelik olaylar aralarında 36 saatten az boşluk varsa zincirlenir. Eski yöntem (aynı gün, gezide en çok 1 gün boşlukla günleri birleştirme) aylarca ayrı olayları tek geziye topluyordu (gezi kesinliği 0,21).
- Python ve Android motorları aynı kararları verir; ortak test dosyalarıyla denetlenir (`tests/fixtures/parity`, EVALUATION.md).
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
