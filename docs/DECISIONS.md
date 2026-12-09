# Teknik kararlar

1. **Başarı tanımı:** kullanıcının paylaşmak istediği gönderiye az işlemle ulaşması. Tüm arşivi indeksleme yok. Kalibre edilmemiş “yeterince iyi” puanı yok; tur bütçesi bitince mevcut sonuç gösterilir.
2. **Erişim sınırı:** Playwright DOM adaptörü ayrı modüldür; motor adapter protokolünün `discover` ve `download` yöntemlerini kullanır. Normal profil kopyalanmaz. Uygulamaya ait görünür Chromium profili Google oturumunu tutar. Giriş engeli/403/429/CAPTCHA durdurur. Ağ/indirme hatası başarılı analiz sayılmaz.
3. **Keşif:** sadece gözlenen DOM bağlantıları ve `img.currentSrc` kullanılır. Fotoğraf kimliği doğrulanmış kaynak URL'nin SHA-256'sıdır; URL'nin hesaplar/arayüz değişiklikleri arasında kalıcılığı henüz doğrulanmadı. Özel uç nokta, yanıt şeması veya URL çözünürlük parametresi uydurulmaz. Kaynak başına turda en fazla 25 kart, en fazla 20 kaydırma turu. Albüm listesinde gözlenen ilk/orta/son bağlantı örneklenir; bu tüm tarihlerden temsilî örnekleme garantisi vermez.
4. **Tarih güvenliği:** sadece ISO biçimli DOM `time[datetime]` kabul edilir; yoksa bilinmiyor. Arama metni bir tarih filtresi kanıtı değildir. Tarih isteğinde bilinmeyenler elenir. Canlı adaptörün bilgi paneli desteği eksiktir.
5. **Analiz:** önizlemede pHash, byte hash, renk; ayrıntıda kenar varyansı, kontrast, uç ton oranı, 4:5 merkez kırpmanın koruduğu alan. Önizleme keskinlik puanı üretilmez. Çok beyaz içerik yalnızca zayıf belge ipucudur; güvenilir sınıflandırıcı değildir ve otomatik eleme nedeni yapılmaz. Algısal hash+renk semantik sahne anlama değildir. Kompozisyon kapsamı kırpma payıyla sınırlıdır.
6. **Set:** tekrar gruplarından temsilci; kapakta teknik ölçüm/kırpma önceliği. Otomatik/gezi modunda aynı gün veya aynı albüm; zaman bilgisi yoksa karıştırmama. Dump'ta çeşitlilik serbest. En-boy oranı çeşitliliği yakın/geniş planın kanıtı değildir. Karuseli 4'e tamamlamak için başka olaydan kare eklenmez; 2–3 kare kalırsa tekil öneriler.
7. **Tercih:** beğenilen fotoğrafa yerel öncelik, sabitlenen fotoğrafın aynı öneri düzenlemesinde çıkarılmasını engelleme. Yeni turda sabitler sıralama önceliği alır; farklı tarza geçişte sınırlı öneri sayısı nedeniyle tüm sabitleri taşıma henüz garanti edilmez. Genellenen kişisel estetik modeli yok.
8. **Kaynak sınırı:** Python bir seferde bir görüntüyü işler; tüm arşiv belleğe alınmaz. Tek yanıt 25 MiB'den büyükse reddedilir, ancak Playwright yanıtı önce belleğe alır. Normalleştirilmiş analiz belleği en çok 768px görüntüdür. 512 MiB LRU yalnızca uygulama görüntü önbelleğini kapsar. SQLite bağlantıları kısa ömürlüdür.
9. **Güvenlik:** loopback, Host/Origin kontrolü, değişiklik isteklerinde rastgele yerel token, CSP, EXIF'siz dışa aktarma, özel URL içerebilecek tarayıcı hata metinlerini göstermeme. Uygulama harici analiz servisine istek yapmaz; Google web sayfasının kendi ağ davranışı uygulama tarafından filtrelenmez.
10. **Ölçüm dürüstlüğü:** `bytes`, yalnızca adaptörün uygulamaya aldığı görüntü gövdelerini ölçer; tarayıcının kendi ön yüklemeleri/HTML/JS ve başarısız istekleri dahil değildir. `details` yeni başarılı ayrıntılı analiz sayısıdır; yeniden kullanılan analizler sayılmaz. İlk sonuç süresi duvar saati, kesinti/bekleme dahil. Bu kullanıcı deneyimi kanıtı değildir.

## Yerel model değerlendirmesi

- **OpenCV:** çalıştırılan sürümde kural tabanlı ölçümler için kullanıldı. Yeni öğrenilmiş ağırlık indirilmedi; ağırlık transferi 0 byte.
- **ONNX Runtime:** MIT lisanslı çalışma zamanı adayı. Henüz model entegre edilmedi; bellek/hız ölçümü yok. Kaynak: https://github.com/microsoft/onnxruntime/blob/main/LICENSE
- **MobileNetV4 conv medium:** `timm/mobilenetv4_conv_medium.e500_r256_in1k` model kartı Apache-2.0 etiketi taşıyor. Ancak ağırlık dosyasının ayrı lisans/yeniden dağıtım ve sabit sürüm incelemesi tamamlanmadı; ağırlık indirilmedi ve uygulamaya eklenmedi. Download boyutu, RAM, embedding başarımı ve cihaz süresi **ölçülmedi**. Model kartı: https://huggingface.co/timm/mobilenetv4_conv_medium.e500_r256_in1k
- Model ekleme kapısı: kod lisansı + ağırlık lisansı ayrı kayıt, sabit revision/hash, gerçek indirme boyutu, CPU/RAM/süre, aynı gerçek adaylarla kurallara karşı karşılaştırma. Hazır değilken “AI sonucu” etiketi kullanılmaz.

## İncelenen resmi referanslar

- Ayrı kalıcı profil: https://playwright.dev/python/docs/api/class-browsertype#browser-type-launch-persistent-context
- Google araması, özelliklerin hesap/bölgeye göre farklılaşması: https://support.google.com/photos/answer/15235862?co=GENIE.Platform%3DDesktop&hl=en
- Albümler: https://support.google.com/photos/answer/6128849?co=GENIE.Platform%3DDesktop&hl=en
- Bu belgeler canlı hesabın mevcut DOM'unun doğrulanması yerine geçmez. Harici scraper projesinden kod kopyalanmadı.
