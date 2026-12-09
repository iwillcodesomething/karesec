# Doğrulama ve kullanıcı değerlendirmesi

## Tekrarlanabilir kanıt

`python scripts/verify.py` pytest'i çalıştırır; kod/static/test dosyalarının SHA-256 manifestini, kaynak özetini, Python/paket sürümlerini, test sonucunu ve `GITHUB_SHA` commit'ini rapora ekler. GitHub Actions `verification-<commit>` artifact'i aynı commit'in kanıtıdır. CI ayrıca yerel Chromium arayüz testi çalıştırır. Başka commit'in sonucu taşınmaz; commit'e ait Actions durumu kontrol edilmelidir.

Yerel geliştirmede başlangıçta 14 çekirdek/API testi geçti. Sonraki değişikliklerin geçerli sonucu, en son CI artifact'i veya yeniden çalıştırılan rapordur. Yerel tarayıcı testi, Chromium ortam engeli nedeniyle atlanır. Atlanan test başarı diye sayılmaz.

Test kapsamı: tekrarlar, bütçe, tarih/bilinmeyen tarih, sabit koruma ve sıra, yeniden başlatma/iptal/devam, önbellek tekrar kullanım/taşma, 401/403/429/ağ ve bozuk dosya, ZIP sırası/kırpma/metadata, olay bütünlüğü, kaynak host denetimi, yerel servis CSRF/Origin/Host. Sentetik test verileri geçici dizinde üretilir; üretim arayüzüne sahte öneri olarak yüklenmez.

## Gerçek kullanıcı değerlendirmesi

| Ölçüt | Sonuç |
|---|---|
| Gerçek hesapta ilk öneriye kadar geçen süre | Bekliyor |
| İncelenen gerçek önizleme/ayrıntı sayısı | Bekliyor |
| Toplam aktarılan veri (tarayıcı dahil) | Bekliyor |
| En az bir öneri paylaşılmaya değer mi? | Bekliyor |
| Kabul edilene kadar gereken tur | Bekliyor |
| Kullanıcının değiştirdiği kare sayısı | Bekliyor |
| Gerçek cihaz CPU/RAM ve işlem süresi | Bekliyor |
| Yerel model indirme boyutu | Model yok; 0 byte |

## Canlı test protokolü

1. Test edilen commit, işletim sistemi, RAM/CPU ve tarih aralığı yerel olarak kaydedilir; özel fotoğraf bağlantıları rapora eklenmez.
2. Ayrı profilde kullanıcı kendi girişini yapar; küçük bütçeyle kaynak doğruluğu ve geri dönüş kontrol edilir. 400/40 varsayılanına ancak bu geçtikten sonra çıkılır.
3. Gerçek ilk öneri süresi ve sayaçlar kaydedilir. Uygulamanın byte sayacının tarayıcı trafiğini kapsamadığı özellikle belirtilir. Tam ölçüm için işletim sistemi ağ sayacıyla karşılaştırılır.
4. Kullanıcıya “Bunlardan birini paylaşır mıydın?” sorulur. Evet/hayır, kabul edilen öneri, tur ve değiştirilen kare sayısı tutulur. Teknik görüntü puanı kabul yerine geçmez.
5. Aynı tarih/konu isteği ve önbellekle tekrar turu yapılır; gereksiz indirmeler, sabitlerin korunması, 4:5 kırpma ve ZIP sırası kontrol edilir.
6. CAPTCHA/engelde durulur. Başarısızlığa rağmen başarı yazılmaz. Hesap fotoğrafları/profil/loglar CI'a aktarılmaz.

Hedefler deneysel; süre/kalite eşiği henüz kalibre edilmedi. “Arşivin en iyileri” iddiası yok.
