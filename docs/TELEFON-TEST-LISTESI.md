# Galaxy S25+ kritik test listesi

KareSeç'in gerçek telefonda çalıştığını söyleyebilmek için bu 10 deneme gerekir. Bu belge yazıldığında hiçbiri telefonda yapılmamıştı; masaüstü ve CI ölçümleri telefonun yerini tutmaz.

Her maddede: **Adımlar**, **Beklenen** sonuç ve **Olmazsa gönder** (bize ne lazım). Gönderilen hiçbir şeyde kişisel fotoğraf olmasın; "Ekranı tanı" raporu adları maskeler.

Hazırlık: Wi-Fi açık, şarj %40 üstü, Google Fotoğraflar güncel ve hesabında oturum açık. Bir kronometre (saat uygulaması) hazır.

Durum sütunu deneme yapıldıkça doldurulur.

| # | Deneme | Durum |
|---|---|---|
| 1 | Kurulum ve güncelleme | bekliyor |
| 2 | Erişilebilirlik izni ve izin reddi | bekliyor |
| 3 | Galeri izni reddi | bekliyor |
| 4 | "Ekranı tanı" raporu | bekliyor |
| 5 | Ağ kopması ve "Yalnız Wi-Fi" | bekliyor |
| 6 | Tam tarama: süre ve veri | bekliyor |
| 7 | 10.000+ fotoğraflı arşivde derin tarama ve bellek | bekliyor |
| 8 | Güvenlik sınırı: hiçbir şey silinmez, beklenmeyen ekranda durur | bekliyor |
| 9 | Önerilerin kalitesi ve dışa aktarma | bekliyor |
| 10 | Kesintiler: Durdur, arka plan, kilit, yeniden başlatma | bekliyor |

## 1. Kurulum ve güncelleme

**Adımlar:** Sürümler sayfasındaki kalıcı bağlantıdan `KareSec.apk`'yı indir (`https://github.com/iwillcodesomething/karesec/releases/latest/download/KareSec.apk`). Dosyayı aç; "bilinmeyen uygulamalar" uyarısında bu kez izin ver. Önceki bir KareSeç kuruluysa üstüne kur.

**Beklenen:** "Uygulama yüklendi". Önceki sürüm varsa kaldırmadan güncellenir; taranmış kareler ve beğeniler durur. Ayarlar > Uygulamalar > KareSeç > İzinler'de "İnternet" yok.

**Olmazsa gönder:** Hata metninin ekran görüntüsü. "Paket mevcut paketle çakışıyor" yazıyorsa imza anahtarı değişmiştir; bunu da yaz.

## 2. Erişilebilirlik izni ve izin reddi

**Adımlar:** KareSeç'i aç, "Google Fotoğraflar'ı otomatik tara" kartındaki iki adımı uygula: Uygulama bilgisi > ⋮ > "Kısıtlı ayarlara izin ver", sonra Erişilebilirlik > Yüklü uygulamalar > KareSeç > Aç. Uygulamaya dön. Sonra izni Erişilebilirlik'ten kapat ve uygulamaya yeniden dön.

**Beklenen:** İzin açıkken kartta "Tara ve gönderi bul" ve "Ekranı tanı" düğmeleri görünür. İzin kapatılınca düğmeler yerine yine iki adımlı açıklama görünür; uygulama çökmez. "Tara ve gönderi bul"a izin kapalıyken basılabiliyorsa "Önce KareSeç'in erişilebilirlik iznini aç" uyarısı çıkar.

**Olmazsa gönder:** Hangi adımda takıldığın; "Kısıtlı ayarlara izin ver" menüde yoksa bunu yaz (Samsung bazı sürümlerde farklı yerde gösteriyor).

## 3. Galeri izni reddi

**Adımlar:** Uygulamayı ilk açışta "Fotoğraflar ve videolar" iznine "İzin verme" de (zaten verdiysen Ayarlar > Uygulamalar > KareSeç > İzinler'den kaldır). Sonra "Tara ve gönderi bul"u çalıştır.

**Beklenen:** Uygulama çökmez. Galeri yerine yalnız Google Fotoğraflar taramasından gelen karelerle öneri çıkar. Kısmi izin seçilirse "Tüm fotoğraflara izin ver" açıklaması görünür.

**Olmazsa gönder:** Hata mesajının ekran görüntüsü ve izin ekranında neyi seçtiğin.

## 4. "Ekranı tanı" raporu

**Adımlar:** Google Fotoğraflar'ın ana "Fotoğraflar" sekmesi açık bırakılmışken KareSeç'te "Ekranı tanı"ya bas. Telefona dokunma; uygulama Google Fotoğraflar'ı kendisi açıp geri döner. Rapor penceresinde "Kopyala ve kapat".

**Beklenen:** Rapor sonunda "M0 çıkış testi geçti". "Tarihi okunan kare" görünen karelerin en az yarısı. "Derine atlama (kaydırma çubuğu): çalıştı". Kare örneklerinde gerçek ad veya yer adı görünmez (maskelenir).

**Olmazsa gönder:** Raporun tamamı (kopyaladığın metin). Bu rapor tarama hızını ve tarih okumayı ayarlamak için en önemli girdidir; ayrıca Google Fotoğraflar'ın ekran görüntülerini açıklamasında nasıl adlandırdığını da gösterir.

## 5. Ağ kopması ve "Yalnız Wi-Fi"

**Adımlar:** (a) Wi-Fi'yi kapat, mobil veriyi aç; "Yalnız Wi-Fi'de tara" açıkken "Tara ve gönderi bul"a bas. (b) Wi-Fi'yi aç, taramayı başlat, Google Fotoğraflar kaydırılırken uçak modunu aç, 10 saniye bekle, kapat.

**Beklenen:** (a) Tarama başlamaz; "Mobil veridesin ve "Yalnız Wi-Fi" açık" mesajı çıkar. (b) Uygulama çökmez; küçük resmi yüklenmemiş (gri) kareler alınmaz. Tarama ya devam eder ya da nedenini söyleyerek durur; o ana kadar okunan kareler korunur.

**Olmazsa gönder:** (b)'de çıkan mesajın ekran görüntüsü ve "Son tarama" satırı.

## 6. Tam tarama: süre ve veri

**Adımlar:** Wi-Fi açık. Kronometreyi başlat ve "Tara ve gönderi bul"a bas. Telefona dokunma. Öneriler görününce kronometreyi durdur.

**Beklenen:** Öneriler gelir (en çok 3 gönderi; her biri 4–8 kare ya da tek kare). "Son tarama" satırında aşama 1 ve aşama 2 veri miktarı ile "Tam ekran alınan" sayısı yazar. Masaüstü modeline göre beklenen süre birkaç dakika; bu telefonda ölçülmedi.

**Olmazsa gönder:** Kronometre süresi, "Son tarama" satırının tamamı ve Ayarlar > "Yerel ölçümler" > Kopyala metni.

## 7. 10.000+ fotoğraflı arşivde derin tarama ve bellek

**Adımlar:** Arşivin 10.000'den fazla fotoğraf içeriyorsa (Google Fotoğraflar > Kitaplık sayfasının altında toplam görünür) taramayı arka arkaya 3 kez çalıştır. Her birinden sonra "Taranmış kare" sayısına bak. Ayarlar > Pil ve cihaz bakımı > Bellek'te KareSeç'in kullandığı belleğe bak.

**Beklenen:** Her tarama farklı yıllardan kare getirir ("Taranmış kare" her seferinde artar, en çok 2000'de durur). Uygulama donmaz ve kapanmaz. Masaüstü ölçümünde arama başına okunan önizleme sayısı kitaplık büyüklüğünden bağımsız 400'dür; telefonda doğrulanacak.

**Olmazsa gönder:** Kaçıncı taramada sorun çıktığı, "Son tarama" satırı ve kapanma olduysa Samsung'un "KareSeç durdu" mesajının ekran görüntüsü.

## 8. Güvenlik sınırı

**Adımlar:** Taramadan önce Google Fotoğraflar > Kitaplık > Çöp kutusu ve Arşiv'deki öğe sayısını not et. Tarama sırasında bir kez bildirim panelini aşağı çek. Tarama bitince sayıları yeniden kontrol et.

**Beklenen:** Çöp kutusu ve Arşiv sayıları değişmez; hiçbir fotoğraf düzenlenmez veya paylaşılmaz. Bildirim paneli veya başka bir uygulama öne gelince tarama "Beklenmeyen ekran" veya "Google Fotoğraflar ekranı okunamadı" diyerek durur; o ana kadar okunanlar korunur.

**Olmazsa gönder:** Hemen yaz; hangi öğenin değiştiğini ve tarama sırasında ekranda ne olduğunu anlat. Bu en yüksek öncelikli hatadır.

## 9. Önerilerin kalitesi ve dışa aktarma

**Adımlar:** Gelen önerilere bak. Bir gönderide "Bu fotoğrafı değiştir"i dene; birinde "Bunu sevdim"e bas; birinde "Paylaş"ı seçip Instagram'ı sen seç ama paylaşmadan geri çık; birinde "Galeriye kaydet".

**Beklenen:** Önerilerde ekran görüntüsü, belge fotoğrafı, belirgin bulanık, çok karanlık veya patlamış kare yok. Gerekçeler ölçülen şeyi söyler ("arşivin en iyisi" gibi iddia yok). Paylaş yalnız telefonun paylaşım menüsünü açar, otomatik paylaşım yapmaz. Galeriye kaydet kareleri Resimler/KareSeç klasörüne kopyalar; asıl fotoğraflar yerinde durur.

**Olmazsa gönder:** Sızan karenin türünü yaz (ekran görüntüsü, bulanık, karanlık…) ve o gönderinin gerekçe metnini kopyala. Fotoğrafın kendisini gönderme.

## 10. Kesintiler

**Adımlar:** (a) Tarama sırasında "Durdur"a bas. (b) Yeni taramada ana ekran tuşuyla uygulamadan çık, 30 saniye sonra dön. (c) Tarama sırasında ekranı kilitle, aç. (d) Telefonu yeniden başlat, KareSeç'i aç.

**Beklenen:** (a) Tarama durur, tamamlanan öneriler korunur. (b) ve (c) Tarama ya devam eder ya da anlaşılır bir nedenle durur; uygulama çökmez. (d) Erişilebilirlik izni açık kalır ya da kart yeniden açma adımlarını gösterir; önceki öneriler ve beğeniler durur.

**Olmazsa gönder:** Hangi alt adımda ne olduğu ve görünen mesajın ekran görüntüsü.

## Sonuçları gönderme

Her madde için tek satır yeter: "3: tamam" ya da "6: 7 dk 40 sn, aşama 1 22 MB, aşama 2 9 MB". 4. maddenin raporu ve 6. maddenin "Son tarama" satırı en değerli girdilerdir.
