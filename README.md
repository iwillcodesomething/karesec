# KareSeç — yerel gönderi bulma prototipi

Google Fotoğraflar arşivinden, sınırlı sayıda aday inceleyerek paylaşmak isteyeceğiniz gönderilere ulaşmayı amaçlar. Başarı ölçütü taranan fotoğraf sayısı değil, kabul edilen gönderiye kadar gereken kullanıcı işlemidir.

**Durum: deneysel prototip; canlı Google Fotoğraflar hesabı entegrasyonu henüz doğrulanmadı.** Yerel motor ve API otomatik testlerle sınanır. DOM adaptörü, hesapta beklenen fotoğraf bağlantılarını bulamazsa durur. Hesap erişiminin çalışacağı veya önerilerin paylaşılmaya değer olacağı garanti edilmez. Ayrıntılar: [STATUS](docs/STATUS.md), [doğrulama](docs/EVALUATION.md).

## Kurulum

Python 3.11+ ve grafik masaüstü olan Windows, macOS veya Linux gerekir. İlk bağımlılık ve Chromium kurulumu internet kullanır; görüntü analizi uzaktaki AI servislerine başvurmaz.

```bash
git clone https://github.com/iwillcodesomething/karesec.git
cd karesec
python -m venv .venv
# macOS / Linux:
source .venv/bin/activate
# Windows PowerShell: .venv\Scripts\Activate.ps1
python -m pip install -e ".[test]"
python -m playwright install chromium
karesec
```

Linux'ta eksik sistem bağımlılıkları için `python -m playwright install --with-deps chromium` gerekebilir. Tarayıcı indirmesi engellenirse uygulama bağlantı hatası gösterir; bu durum Google hesabı testi sayılmaz.

[http://127.0.0.1:8765](http://127.0.0.1:8765) adresini açın. Servis yalnızca loopback dinler. Sunucuyu internete açmayın.

1. **Google hesabını bağla**: uygulamaya ait ayrı Chromium profili açılır. Google girişini ve 2FA'yı bu normal, görünür tarayıcı penceresinde tamamlayın. Uygulama parola veya çerez istemez; mevcut tarayıcı profilinizi kopyalamaz.
2. Giriş tamamlanınca **Google hesabını bağla** düğmesine tekrar basın. CAPTCHA varsa tarayıcıda çözün; uygulama atlatmaya çalışmaz.
3. **Bana gönderi bul** veya isteğe bağlı tarz/tarih/konu seçin. Dosya yükleme, Picker veya Takeout gerekmez.
4. Önizlemeler 25'lik gruplarla işlenir. Varsayılan bütçe 400 önizleme, 40 ayrıntılı aday, en fazla 3 öneridir. Bunlar süre veya kalite garantisi değildir.
5. Sonuçları durdurduktan veya işlem tamamlandıktan sonra sabitleyin, değiştirin, öne alın, 4:5 merkez kırpmayı önizleyin ve sıralı JPEG ZIP indirin. İlk kare kapaktır. Dışa aktarma özgün dosyayı değil, tarayıcıda gözlenen ayrıntılı görüntüyü kullanır; dosya boyutları gösterilir.
6. **Aramaya devam et** yeni bütçeli tur açar; eski adaylar korunur, önbellek tekrar indirmeyi azaltır. **Kesilen işlemi sürdür** aynı turun kalan bütçesini kullanır. **Daha eski tarihler** daha aşağıdan örneklemeyi dener; belirtilmiş tarih sınırını kaldırmaz.

## Yerellik ve sınırlar

- Veriler varsayılan `~/.karesec` altında: `state.sqlite`, `cache/`, `browser-profile/`. `KARESEC_HOME` ile farklı konum seçilebilir. Bu konumu depo dışında tutun; yedeklerken hassas hesap verisi içerdiğini bilin.
- SQLite kaynak bağlantıları, tarih mevcutsa tarih, ölçümler, tekrar grupları, işler ve tercihler tutar. Geçici indirme URL'si kalıcı kimlik değildir; kaydedilmez.
- Uygulamanın görüntü önbelleği 512 MiB LRU sınırındadır. Chromium profilinin kendi disk kullanımı bu sınıra dahil değildir. Uygulamayı kapattıktan sonra `cache/` temizlenebilir; tekrar gerektiğinde görüntüler indirilir. Tam oturum sıfırlama için uygulama kapalıyken `browser-profile/` silinebilir. Bu işlem Google'daki fotoğrafları etkilemez.
- İnsan çekiciliği veya beden puanı yoktur. Yüz tanıma ve “benim olduğum kareler” eşleştirmesi henüz yoktur; kimliğiniz tahmin edilmez.
- Öğrenilmiş model yoktur. OpenCV/Pillow ölçümleri, algısal hash, renk ve en-boy oranı kullanılır. Semantik konu/kompozisyon anlama veya paylaşılabilirlik kanıtı değildir.
- Tarih doğrulanamıyorsa tarihli istekte aday elenir. Olay tarihi olmayan, albüm dışı kareler otomatik/gezi modunda karıştırılmaz; tek fotoğraflı öneriler çıkabilir.
- Silme, taşıma, fotoğraf değiştirme veya Instagram'da paylaşma işlemi bulunmaz. Özgün dosyalar ve oturumlar GitHub'a/CI'a gönderilmez.

## Test, paketleme ve kanıt

```bash
python -m pytest -q
python scripts/verify.py
python -m pip wheel --no-deps . -w dist
```

`verify.py`, kaynak dosya hash'leri, commit, paket sürümleri ve test çıktısını içeren rapor üretir (varsayılan `/tmp/karesec-verification.json`; Windows'ta `KARESEC_REPORT` ile yazılabilir yol belirtin). CI ayrıca Chromium ile yerel arayüzü sınar. Actions içindeki `verification-<commit>` raporu ve `karesec-wheel-<commit>` paketi aynı commit'e aittir. Testler sentetik görüntüler kullanır; gerçek kullanıcı değerlendirmesi değildir.

[Kararlar](docs/DECISIONS.md) · [Yol haritası](docs/ROADMAP.md) · [Lisans bildirimleri](THIRD_PARTY_NOTICES.md)
