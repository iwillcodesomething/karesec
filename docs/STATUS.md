# Durum — 2026-12-09

**Canlı Google Fotoğraflar → gönderi önerisi akışı henüz doğrulanmadı. Aşama 1 tamamlandı denmiyor.**

## Uygulanan ve otomatik sınanan bağımsız işler

- Python paketi, yerel FastAPI arayüzü, SQLite adaylar/işler/geri bildirim.
- Bütçe, tarih sınırı, birebir/algısal tekrar gruplama, ayrıntılı görüntü ölçümleri.
- Ayrık gönderiler, tarih/albüm bütünlüğü, tek kare veya 4–8 kare.
- Önbellek tekrar kullanımı/temizleme, iptal ve kesintiden sonra devam.
- Sabitleme, değiştirme, sıralama, 4:5 önizleme, sıralı JPEG ZIP.
- Host/Origin/token koruması; kaynak fotoğrafı değiştiren işlem yok.
- GitHub Actions doğrulama raporu ve wheel paketleme tanımı.

## Uygulanan fakat canlı hesapta doğrulanmayan

- Google oturumu, giriş/2FA/CAPTCHA algısı.
- Favoriler/albümler/arama/tarih kaynak keşfi ve fotoğraf kartı seçicileri.
- Tarayıcıdan ayrıntılı görüntü erişimi, özel kaynağa geri dönüş.
- Gerçek hesapta 403/429/oturum sonu davranışları (motor tepkileri test adaptörüyle sınandı).

## Somut engel ve sonraki adım

Bu geliştirme ortamında Playwright Chromium indirmesi ağ tarafından reddedildi; `/usr/bin/chromium` başlatıcısının hedef çalıştırılabilir dosyası da yok. Kullanıcının Google Fotoğraflar oturumu sağlanmadı. Google hesabına girilmiş veya fotoğraf keşfedilmiş gibi raporlanmıyor.

Bilgisayarda README kurulumunu yapın, `karesec` çalıştırın ve **Google hesabını bağla** ile açılan uygulama profilinde giriş yapın. Önce küçük bir gerçek tur yapılmalı. `ui_changed` görünürse gerçek DOM gözlenerek yalnızca `photos.py` adaptörü düzeltilmeli. Fotoğrafları, özel URL'leri veya profil klasörünü GitHub issue/CI'a eklemeyin.

## Tamamlanmayan ürün özellikleri

- Öğrenilmiş görsel embedding, semantik sahne/kompozisyon, yüz grubu eşleştirme.
- Tüm geçmişten etkin dönem atlama ve güvenilir tarih bilgi paneli.
- Özgün dosya çözünürlüğü doğrulaması; mevcut dışa aktarma görüntü çözünürlüğünü korur, büyütmez.
- Genellenen zevk öğrenmesi; tüm tarz değişikliklerinde tüm sabitleri koruma garantisi.
- Bütün tarayıcı ağ trafiği, gerçek cihaz performansı ve gerçek kullanıcı kabulü.
- Android APK bu teslimin kapsamı değildir.
