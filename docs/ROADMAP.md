# Yol haritası

## Aşama 1 — Erken dikey akış (bu sürüm, 0.2.0)
- [x] Yerel arayüz, iş kuyruğu, SQLite, önbellek
- [x] Bütçeli ve kademeli arama, derinlik örneklemesi
- [x] Ön eleme, tekrar/sahne/olay gruplama
- [x] Ayrıntılı ölçümler, isteğe bağlı yerel modeller
- [x] Set düzeyinde öneri, geri bildirim, düzenleme, dışa aktarma
- [x] Testler, Ubuntu + macOS CI, gizlilik denetimi
- [ ] **Canlı Google Fotoğraflar doğrulaması** (hesap sahibinin denemesi, bkz. STATUS.md)

## Aşama 2 — Canlı arayüze uyum ve kalibrasyon
- Tanı raporuna göre adaptörü düzeltmek (kart seçicileri, tarih kaynağı, favoriler/albümler, ayrıntılı görüntü)
- Fotoğraf anahtarı kalıcılığını doğrulamak
- Gruplama eşiklerini ve bütçeyi gerçek arşivle gözden geçirmek
- Fotoğraf sayfası bilgi panelinden tarih okumak (yalnız ayrıntı adayları için, gözlenen öğelerle)
- Mac'te süre/bellek ölçümü

## Aşama 3 — Kişiselleştirme
- Beğenilerden yerel zevk modeli (özellik vektörü üzerinde basit, açıklanabilir ağırlıklar)
- “Başka tarz dene” için daha belirgin stil profilleri
- Rastgele sete karşı kör karşılaştırmalı küçük kullanıcı değerlendirmesi

## Aşama 4 — Android (ana hedef, 0.3)
- [x] Motorun Kotlin'e aktarılması (aynı bütçe, eşik ve ağırlıklar)
- [x] Telefondaki galeriyi okuyan, internet izni olmayan Compose uygulaması; yerel modeller APK içinde
- [x] GitHub Actions'ta APK ve sabit bağlantılı Release
- [ ] **S25+ üzerinde ilk canlı deneme** (bkz. STATUS.md)
- [ ] Kalıcı imza anahtarı için depo sırrı (sahibi ekler)
- [ ] Galaxy'de favoriler alanının doğrulanması, arama süresi ve pil ölçümü
- [ ] Konu araması (ör. "deniz"): yalnız yerel ve ölçülebilir bir yöntem bulunursa

## Aşama 5 — Buluttan çekme

Güncel ve yönetilen plan: [BULUT-ERISIM-PLANI.md](BULUT-ERISIM-PLANI.md). Aşağıdaki A maddesi tamamlandı; yeni ana yol erişilebilirlik sürücüsüdür (plan §2.6, §3).


Google 2025'ten beri bulut arşivini kullanıcı seçimi olmadan okumaya izin vermiyor. Yollar en az sürtünmeden en çok kuruluma doğru sıralı:

### A. Sistem seçicisi + paylaşım hedefi (0.4, kurulumsuz) — uygulandı
- [x] "Google Fotoğraflar'dan ekle": Android seçicisi, bulut albümleri dahil; tek seferde cihaz sınırına kadar, tekrarlanabilir
- [x] Google Fotoğraflar'da seç > Paylaş > KareSeç (çoklu)
- [x] Bulut havuzu: uygulama içinde küçültülmüş kopya, motorda ayrı kaynak, "Yalnız Google Fotoğraflar seçimi" süzgeci, "Havuzu boşalt"
- [x] İnternet izni yok (CI denetimi sürüyor)
- [ ] S25+'ta doğrulama: seçicide bulut karelerinin ve albümlerinin görünmesi, tek seçim sınırı, yalnız bulutta duran karenin seçici ve paylaşımla gelmesi, 500+ karelik aktarım süresi

### B. Google Photos Picker API (oturum başına 2000 kare) — sahibin kararı bekleniyor
Gerekenler (sahibin yapması ya da onaylaması gereken adımlar kalın):
1. **Google Cloud projesi açmak ve Google Cloud koşullarını kabul etmek.**
2. Projede Photos Picker API'yi etkinleştirmek; OAuth izin ekranını "Harici, test" olarak kurup **kendi hesabını test kullanıcısı eklemek**.
3. Android OAuth istemcisi: paket `com.karesec.app` ve imza SHA-1'i. Bunun için önce **`KARESEC_KEYSTORE_BASE64` depo sırrı** (imza her derlemede aynı kalmalı).
4. **Uygulamaya internet izni eklemek** (bugünkü "internet izni yok" garantisi değişir; yalnız `photospicker.googleapis.com` ve Google'ın görüntü sunucularına bağlanılır).
5. Kod: Google Identity yetkilendirmesi (`photospicker.mediaitems.readonly`), `sessions.create` → `pickerUri`'yi Google Fotoğraflar'da açmak → `sessions.get` yoklaması → `mediaItems.list` → `baseUrl` ile indirme (adresler 60 dakika geçerli), sonra aynı bulut havuzu.
- Kazancı: tek oturumda 2000 kareye kadar ve Google Fotoğraflar'ın kendi araması. Bedeli: kurulum, internet izni, "doğrulanmamış uygulama" uyarısı.

### C. Erişilebilirlik sürücüsüyle ekran taraması (seçilen yol)
- [x] Güvenlik kuralları, tarih okuyucu, maskeleme, tarama planı (motorda, 9 test).
- [x] M0 tanı raporu, M1 önizleme taraması, M2 tam ekran ayrıntı, veri sayacı ve "Yalnız Wi-Fi" (kod yazıldı; telefonda doğrulanmadı).
- [ ] M3 asıl dosya: onaylanan gönderinin 4–8 karesi Paylaş ile.
- [ ] M5 dayanıklılık.
- Takeout reddedildi (veri yükü); ayrıntı planda.

### Seçilmeyenler
- Mac'te Playwright yardımcısı: Google'ın web arayüzünü otomatik gezmek koşullarla çatışır ve hesabı riske atar; Mac çoğu zaman kapalı. PR #1'deki kod referans olarak duruyor.
- WebView, kullanıcı ajanı taklidi: güvenlik denetimini aşmak sayılır, yapılmaz. Erişilebilirlik sürücüsü bu sınıfta değildir (Google'ın kendi uygulaması ve oturumu kullanılır); 14 Aralık 2026'da seçildi.

Her aşamada değişmez şartlar geçerlidir: uzak yapay zekâ yok, kaynak fotoğraflara dokunmak yok, otomatik paylaşım yok, kanıtlanamayan iddia yok.
