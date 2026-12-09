# Yol haritası

## Aşama 1 — canlı erişim kapısı (henüz geçilmedi)
- [x] Ayrı Playwright profili, kullanıcı girişine bırakma, salt okunur adaptör.
- [x] DOM'da gözlenen kaynak bağlantıları/önizleme adresleriyle sınırlı keşif; özel RPC yok.
- [x] Yakın tarihler/favoriler/albüm bağlantılarını mevcut DOM'dan keşfetme girişimi.
- [ ] Gerçek hesapta giriş, favori/albüm/arama ve fotoğraf kartı DOM sözleşmesini doğrulama.
- [ ] Gerçek tarih bilgisinin bilgi panelinden yerelleştirmelere dayanıklı çıkarılması.
- [ ] Yüz binlerce fotoğrafta farklı dönemlere etkin atlama; mevcut yaklaşım sınırlı kaydırmadır.
- Çıkış kapısı: gerçek hesaptan sınırlı aday + önizleme + doğru kaynak fotoğrafa dönüş, kullanıcı tarafından teyit edilmeli.

## Aşama 2 — yerel analiz (bağımsız çekirdek hazır)
- [x] Birebir/algısal tekrar, renk ölçümü, tarih/albüm grupları.
- [x] Ayrıntılı ölçümler; önizlemeden netlik kararı vermeme.
- [x] Tek kare/4–8 kare, kapak ve sıra, olayları karıştırmama.
- [ ] Lisansı ve ağırlık hash'i sabitlenmiş küçük yerel embedding modelinin gerçek cihaz karşılaştırması.
- [ ] Semantik sahne, plan ölçeği ve güvenilir belge/ekran görüntüsü sınıflaması.

## Aşama 3 — öneri ve düzenleme (kural tabanlı akış hazır)
- [x] En fazla üç, fotoğraf kümeleri ayrık öneri; yetersiz seti tek kareye indirme.
- [x] Beğeni/sabitleme, değiştirme/sıralama, merkez kırpma, JPEG ZIP.
- [x] Yeni tur / aynı tur devam ayrımı, yerel tercihi sıfırlama.
- [ ] Bir defalık kişi seçimi ve izin verilen yüz grubuna göre daha çok “ben”.
- [ ] Beğenilen tekil fotoğraflardan genellenen tercih öğrenmesi; şimdiki geri bildirim tekil önceliktir.
- [ ] Serbest kırpma alanı, özgün dosya indirme doğrulaması, farklı tarza ait sabitleri taşıma politikası.

## Aşama 4 — ölçüm ve dağıtım (otomatik altyapı hazır)
- [x] Kalıcı SQLite işler, iptal/devam, LRU önbellek, güvenli yerel servis.
- [x] Testler, commit'e bağlı CI raporu, wheel üretimi, kullanım belgesi.
- [ ] Canlı ilk öneri süresi, tüm tarayıcı trafiği, CPU/bellek ve gerçek kullanıcı kabul ölçümü.
- [ ] Windows/macOS/Linux üzerinde masaüstü kurulum doğrulaması.
- [ ] APK: ancak gönderi bulma yaklaşımı kullanıcı değerlendirmesinde işe yaradıktan sonra.
