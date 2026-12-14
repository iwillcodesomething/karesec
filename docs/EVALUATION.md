# Değerlendirme

Ana soru: **Kullanıcıya ne kadar az işlemle paylaşmak istediği bir gönderi buldum?**

Kalite puanı paylaşılabilirliğin kanıtı değildir. Aşağıdaki kullanıcı ölçümleri ancak gerçek kişilerin kendi arşivleriyle yaptığı denemeden gelir. Deneme yapılmadığı için hepsi **bekliyor**.

## Kullanıcı ölçümleri

| Ölçüm | Nasıl toplanır | Sonuç |
|---|---|---|
| İlk öneriye kadar geçen süre | Uygulama ölçer (Android: Ayarlar > Yerel ölçümler; Mac: `karesec report`) | bekliyor |
| Kabul edilen gönderi oranı | “Bunu sevdim” / gösterilen öneri | bekliyor |
| Kabule kadar tur sayısı | Uygulama ölçer | bekliyor |
| Kabul edilen gönderide değiştirilen fotoğraf sayısı | Uygulama ölçer | bekliyor |
| Tur başına önizleme, ayrıntı, aktarılan veri | Uygulama ölçer | bekliyor |
| “Bunu gerçekten paylaşır mıydın?” | Kullanıcıya sorulur (evet/hayır) | bekliyor |
| Önerilerin birbirinden farklı bulunması | Kullanıcıya sorulur | bekliyor |
| Rastgele seçime karşı tercih | Aynı turdan rastgele kurulmuş setle kör karşılaştırma | bekliyor |

Android uygulamasının ölçüm metni ve `karesec report` yalnız sayılar üretir; fotoğraf, bağlantı veya isim içermez. Kullanıcı isterse bu çıktıyı paylaşır.

## Otomatik doğrulama (her commit, CI)

Bunlar yazılımın doğru çalıştığını gösterir; önerilerin beğenileceğini göstermez.

- Tekrar ve sahne gruplama, ekran görüntüsü ipucu, netliğin önizlemeden değil ayrıntıdan ölçülmesi
- Bütçe aşılmaması ve örneklemenin yalnız en yeni kareler olmaması
- Tarih aralığına uyum
- Sabitlenen karenin düzenlemede ve yeni turda korunması
- Kesintiden sonra sürdürme, yeniden indirme olmaması
- Önbellek sınırı ve temizleme, bozuk indirmenin önbelleğe alınmaması
- 401/403/429/ağ/bozuk görüntü hatalarının ayrı ele alınması ve “incelendi” sayılmaması
- Dışa aktarma dosyaları, sıra, kırpma oranı, EXIF olmaması, büyütme olmaması
- Gerçek modellerle (MobileNetV2, YuNet) çıkarım
- API güvenliği (Host, Origin, belirteç) ve gerçek tarayıcıyla uçtan uca arayüz akışı (deneme klasörüyle)

Doğrulama raporu `scripts/verify.py` ile üretilir ve CI'da `verification-<işletim sistemi>-<commit>` adıyla saklanır.

## Android otomatik doğrulama (CI)

- `android/engine` testleri (37): ekran kuralları (Türkçe/İngilizce tarih okuma, okunamayanda tahmin uydurmama, yasaklı düğmeler, Paylaş'ın yalnız tam eşleşmede tanınması, kare tanıma, maskeleme, tarama derinlikleri) ve bütçe, derinlik yayılımı, eski tarih, tarih aralığı, ekran görüntüsü atlama, ayrık öneriler, 4–8 kare, tekrar olmaması, devam turu ve önbellek kullanımı, durdurma, boş galeri, değiştirme, sabitleme, beğenilen önerinin korunması, "Bu benim" gerekçesinin dürüstlüğü, ölçümlerde "bekliyor", bulut havuzunun her aramada örneklenmesi, "yalnız bulut" süzgeci ve boş havuz mesajı.
- APK denetimi: INTERNET izni yok, üç model ve OpenCV kütüphanesi APK içinde.
- Telefonda çalışma bunlarla gösterilmez; canlı deneme bekliyor.

## Canlı deneme protokolü (ilk kullanıcı)

[STATUS.md](STATUS.md) içindeki adımlar. İlk deneme sonucu bu dosyaya, tarihiyle ve “tek kullanıcı, tek arşiv” notuyla eklenecek; genelleme yapılmayacak.
