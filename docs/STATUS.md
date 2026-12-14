# Durum — 14 Aralık 2026 (sürüm 0.2.0)

**Google Fotoğraflar bağlantısı canlı hesapta henüz doğrulanmadı.** Bu ortamda oturum açılmış bir Google hesabı yok ve KareSeç kimsenin hesabına onun yerine giriş yapmaz. Aşağıdaki “çalışıyor” maddeleri sentetik görüntüler, sahte adaptör ve yerel deneme klasörüyle otomatik testlerde gösterilmiştir.

## Çalışan ve otomatik sınanan

- **Uçtan uca dikey akış (deneme klasörüyle):** bağlan → “Bana gönderi bul” → aday bulma → gruplama → ayrıntılı inceleme → en fazla 3 öneri → düzenleme → dışa aktarma. CI'da gerçek Chromium ile mobil genişlikte de sınanır.
- **Bütçe:** önizleme ve ayrıntı bütçesi aşılmaz (varsayılan 400 / 40, en çok 500 / 50, en çok 3 öneri). Bütçe arşivin farklı derinliklerine ve kaynaklara eşit paylarla yayılır; yalnızca en yeni kareler alınmaz.
- **Kademeli sonuç:** her küçük gruptan sonra öneriler güncellenir; ilk öneri bütçenin bitmesini beklemez. İlk öneriye kadar geçen süre ve aktarılan bayt ölçülür.
- **Tarih aralığı:** aralık dışı ve tarihi bilinmeyen kareler tarihli aramaya alınmaz.
- **Ön eleme:** birebir ve neredeyse aynı tekrarlar (bayt özeti, pHash, renk düzeni, varsa görsel özellik), sahne grupları, olay grupları (gün, ardışık günler, albüm), ekran görüntüsü ve belge **ipuçları** (ret nedeni değil). Düşük çözünürlüklü önizlemeden netlik kararı verilmez.
- **Ayrıntılı ölçümler:** karo bazlı netlik, parlaklık, patlamış/çökmüş tonlar, kontrast, ton aralığı, renk zenginliği, yüz varlığı ve boyutu (yakın/orta/geniş), odak noktası, 4:5 ve 1:1 kırpmada korunan ayrıntı. Puanlar havuz içinde görelidir.
- **Set kurma:** güçlü kapak, tekrar yok, olay bütünlüğü, yakın/geniş çeşitliliği, renk uyumu, anlamlı sıra; 4–8 kare karusel ya da gerekirse tek kare; zayıf kareyle doldurma yok; öneriler birbirinden ayrık.
- **Geri bildirim:** Bunu sevdim, Bu fotoğrafı değiştir, Bu fotoğraf kalsın (sabitleme yeni turda da korunur), sıralama, kırpma (4:5 / 1:1 / orijinal), Daha eski tarihlerden bul, Daha çok benim olduğum kareler, Başka tarz dene, Aramaya devam et. Tercihler yerelde tutulur ve sıfırlanabilir.
- **Kesinti ve hata:** iş sıradadır, durdurulabilir, uygulama kapansa da kaldığı yerden sürer. 401/403/429, CAPTCHA, oturum sonu, arayüz değişikliği ve art arda ağ hataları ayrı ayrı ele alınır; başarısız indirme “incelendi” sayılmaz.
- **Önbellek:** disk sınırı (varsayılan 512 MB), en eski erişilenden temizleme, elle temizleme; tüm fotoğraflar belleğe yüklenmez.
- **Dışa aktarma:** sıralı 01.jpg, 02.jpg… ve `siralama.json` içeren ZIP; tam boyut veya 1080 px; EXIF/konum yazılmaz; büyütme yapılmaz.
- **Yerel modeller (isteğe bağlı):** MobileNetV2 (sahne benzerliği) ve YuNet (yüz varlığı), OpenCV DNN ile cihazda; sabit sürüm ve SHA-256 doğrulaması. Model yoksa arayüz kural tabanlı çalıştığını söyler.
- **Güvenlik ve gizlilik:** yalnızca 127.0.0.1; Host/Origin denetimi, istek başına belirteç, CSP. Geçici görüntü adresleri veritabanına yazılmaz. Repo ve CI çıktısında fotoğraf, profil, çerez ve özel bağlantı olmadığı her commit'te denetlenir.

## Yazıldı ama canlı hesapta doğrulanmadı

| Konu | Neden doğrulanmadı / risk |
|---|---|
| Google Fotoğraflar adaptörünün tamamı | Canlı hesap yok. Sayfa yapısı (fotoğraf kartları `a[href*="/photo/"]`, kart görselleri, kaydırılabilir alan) gözlenmedi. |
| Fotoğraf anahtarının kalıcılığı | `/photo/<anahtar>` anahtarının oturumlar ve kaynaklar arasında aynı kaldığı varsayımı doğrulanmadı. |
| Çekim tarihi | Kartta `time[datetime]` veya “9 Ara 2026” gibi tam tarih içeren etiket aranır. Bulunamazsa tarih “bilinmiyor” kalır ve **tarihli aramalar sonuç vermez** (sessizce aralık dışına çıkılmaz). |
| Favoriler, Albümler, arama kutusu | Bağlantılar metinle (“Favoriler/Favorites”, “Albümler/Albums”) ve `searchbox` rolüyle bulunur; canlı adlar farklıysa kaynak atlanır veya “arayüz değişti” uyarısı çıkar. |
| Ayrıntılı görüntü | Fotoğraf sayfasındaki en büyük (≥800 px) görsel kullanılır; özgün dosya çözünürlüğü garanti edilmez. URL parametresi değiştirilmez. |
| “Ben” kaynağı | Kullanıcının açtığı kişi sayfasının adresi saklanır; o sayfanın kaydırılarak örneklenmesi doğrulanmadı. |
| Giriş/CAPTCHA algılama | Metin ve adres kalıplarıyla; canlı ekranlarda sınanmadı. |
| macOS'ta çalışma | CI'da macOS 14 (Apple Silicon) üzerinde testler ve gerçek tarayıcıyla arayüz denemesi koşar; Ekrem'in kendi Mac'inde kurulum denenmedi. |

## Kullanıcı ölçümleri

Gerçek kullanıcı değerlendirmesi yapılmadı; tüm kullanıcı ölçümleri **bekliyor** (bkz. [EVALUATION.md](EVALUATION.md)). Kalite puanı, paylaşılabilirliğin kanıtı değildir.

## Engel

Tek engel canlı Google hesabıyla deneme. Bunu yalnızca hesap sahibi kendi bilgisayarında yapabilir.

## Canlı deneme adımları (Ekrem, MacBook'ta, yaklaşık 15 dakika)

1. README'deki macOS kurulumunu yapın ve `karesec models install` çalıştırın.
2. `karesec` ile uygulamayı açın, **Google hesabını bağla** düğmesine basın.
3. Açılan **KareSeç tarayıcısında** Google'a kendiniz giriş yapın (iki adımlı doğrulama dahil), sonra düğmeye bir kez daha basın. Durum “Bağlı” olmalı.
4. Ayarlar'da **Tanıyı çalıştır**. `~/.karesec/probe-<tarih>.json` dosyası oluşur. Dosya yalnızca sayılar ve maskelenmiş kalıplar içerir (URL, isim, görüntü yok); paylaşmadan önce yine de açıp göz atın.
5. **Bana gönderi bul** (seçeneklere dokunmadan). İlk öneriye kadar geçen süreyi ve önerilerin size uyup uymadığını not edin.
6. Bir öneriyi beğenirseniz **Bunu sevdim** ve **Dışa aktar** deneyin. Bir de tarih aralığıyla arama deneyin.
7. Bana şunları iletin: tanı dosyası, `karesec report` çıktısı (yalnızca sayılar) ve kısa bir not: öneri paylaşmak isteyeceğiniz bir şey miydi, kaç değişiklik yaptınız, hata mesajı çıktıysa metni.

Giriş engeli veya Google doğrulaması çıkarsa uygulama durur ve size gösterir; o adımı tarayıcıda siz tamamlarsınız.
