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

- `android/engine` testleri (43; ölçüm düzeneği ve eşlik testleri dahil): ekran kuralları (Türkçe/İngilizce tarih okuma, okunamayanda tahmin uydurmama, yasaklı düğmeler, Paylaş'ın yalnız tam eşleşmede tanınması, kare tanıma, maskeleme, tarama derinlikleri) ve bütçe, derinlik yayılımı, eski tarih, tarih aralığı, ekran görüntüsü atlama, ayrık öneriler, 4–8 kare, tekrar olmaması, devam turu ve önbellek kullanımı, durdurma, boş galeri, değiştirme, sabitleme, beğenilen önerinin korunması, "Bu benim" gerekçesinin dürüstlüğü, ölçümlerde "bekliyor", bulut havuzunun her aramada örneklenmesi, "yalnız bulut" süzgeci ve boş havuz mesajı.
- APK denetimi: INTERNET izni yok, üç model ve OpenCV kütüphanesi APK içinde.
- Telefonda çalışma bunlarla gösterilmez; canlı deneme bekliyor.

## Çevrimdışı ölçüm düzeneği (seçim motoru)

Kullanıcı denemesi beklerken motorun yapısal davranışı ölçülür. Kod: `android/engine/src/test/kotlin/com/karesec/engine/eval/`.

**Ne kullanılıyor:** Doğruluk etiketli sahte film ruloları (`Roll.kt`). Her rulo yaklaşık 1.100 kare: 9 günlük olay, gece yarısını geçen 3 akşam, aynı günde ikişer ayrı olay olan 3 gün, 4–6 günlük 2 gezi, 260 günlük tekil kare (birkaçı 2'li seri), 110 ekran görüntüsü, fotoğrafı çekilmiş 25 belge. Olay içindeki sahneler aynı ışık/renk ailesini paylaşır (ayırması zor olsun diye). Seri çekimlerde tam bir temiz kare vardır; diğerleri odak bulanık, hareket bulanık, karanlık, patlamış veya gürültülüdür. Tekil karelerin bir kısmı da kusurludur.

**Ne değildir:** Gerçek fotoğraf değildir; çizilmiş sahnelerdir. Estetik beğeniyi, yüzleri, gerçek kamera gürültüsünü veya Instagram'da beğenilmeyi ölçmez. Görüntü modelleri (MobileNetV2, YuNet) JVM testinde yüklü değildir; sayılar modelsiz yolu (`NoVision`) ölçer. Süre ve bellek dizüstü JVM'inde ve küçük görüntülerle (önizleme 256, ayrıntı 384 piksel) ölçülür; orta seviye telefon ölçümü **bekliyor**.

**Çalıştırma:** `cd android && KARESEC_EVAL=1 KARESEC_EVAL_ROLLS=8 KARESEC_EVAL_LABEL=ad gradle :engine:test --tests '*EvalTest.fullReport'`. Her commit'te iki ruloyla hızlı alt sınır testi (`floorsOnTwoRolls`) çalışır; sınırlar iyileştirmelerle yükseltilir.

### Ölçümler ve hedefler

| Ölçüm | Tanım | Hedef |
|---|---|---|
| Tekrar gruplama kesinlik / duyarlılık | Aynı seriden kare çiftlerinin aynı tekrar grubuna düşmesi (çift sayımı) | ≥ 0,98 / ≥ 0,85 |
| Sahne gruplama kesinlik / duyarlılık | Aynı sahne (aynı yer, farklı kadraj dahil) | ≥ 0,95 / ≥ 0,60 |
| Olay ayırma kesinlik / duyarlılık | Aynı andan (olay veya gezi günü) karelerin aynı olay anahtarına düşmesi; tekil kareler başka olaya katılırsa hata | ≥ 0,85 / ≥ 0,90 |
| Gezi birleştirme kesinlik / duyarlılık | Gezi tarzında aynı gezinin günlerinin tek olayda toplanması, araya tekil günlerin girmemesi | ≥ 0,80 / ≥ 0,90 |
| Temiz gönderi oranı | Öneri 4+ kare (tek kare tarzı hariç), tek hikâyeden (dump hariç), kusurlu/tekrar/ekran görüntüsü içermiyor | ≥ 0,80 |
| Zayıf kare sızması | Önerilerdeki kusurlu karelerin oranı | ≤ 0,03 |
| Kapak temiz | İlk karenin kusursuz olması | ≥ 0,97 |
| Seriden doğru kare | Serinin temiz karesi ayrıntılı incelendiyse öneride serinin o karesinin bulunması | ≥ 0,97 |
| Tekrar sızması | Aynı öneride aynı seriden ikinci kare | 0 |
| Ekran görüntüsü/belge sızması | — | 0 |
| Olay tutarlılığı | Otomatik ve Gezi önerilerinde baskın hikâyeden kare oranı | ≥ 0,95 |
| Sahne çeşitliliği | Farklı sahne / kare | ≥ 0,90 |
| Önerilerin farklı hikâyeden olması | Üç önerinin ayrı hikâyelerden gelmesi | 1,0 |
| Bütçeye uyum, ortak kare yok | — | 1,0 |

### Başlangıç (v0, 8 rulo × 4 tarz = 32 arama)

En büyük sorun: gürültülü kareler netlik ölçümünde **daha net** görünüyor (Laplace varyansı gürültüyle artar) ve önerilere giriyor.

| Ölçüm | v0 |
|---|---:|
| Tekrar gruplama kesinlik / duyarlılık | 1,000 / 0,443 |
| Sahne gruplama kesinlik / duyarlılık | 0,976 / 0,363 |
| Olay ayırma kesinlik / duyarlılık | 0,639 / 0,954 |
| Gezi birleştirme kesinlik / duyarlılık | 0,210 / 1,000 |
| Temiz gönderi oranı | 0,167 |
| Zayıf kare sızması | 0,315 (gürültülü 0,217) |
| Kapak temiz | 0,708 |
| Seriden doğru kare | 0,958 |
| Tekrar sızması | 0,009 |
| Ekran görüntüsü/belge sızması | 0,000 |
| Olay tutarlılığı | 0,728 |
| Önerilerin farklı hikâyeden olması | 0,906 |
| Bütçeye uyum / ortak kare yok | 1,000 / 1,000 |
| Arama süresi (JVM, ort.) | 3,4 sn |

İyileştirme adımları ve her adımın önce/sonra sayıları aşağıda, commit sırasıyla.

### İyileştirme günlüğü

**1. Gürültü ve pozlama kusuru (rules-a0.4).** Netlik artık hafif yumuşatılmış görüntüden ölçülüyor; gürültü Immerkær yöntemiyle tahmin ediliyor. Kusur işaretleri: gürültülü (turun ortancasının 2 katı ve 5 seviyenin üstü), karanlık/patlamış (aşırı uçta veya aynı serideki eşine göre), bulanık (aynı serideki en net eşinin %45'inin altında). Kusurlu kare zayıf sayılır ve sete girmez.

| Ölçüm | v0 | v1 |
|---|---:|---:|
| Temiz gönderi oranı | 0,167 | 0,365 |
| Zayıf kare sızması | 0,315 | 0,094 |
| sızan gürültülü | 0,217 | 0,000 |
| sızan karanlık / patlamış | 0,023 | 0,000 |
| sızan bulanık (odak + hareket) | 0,075 | 0,094 |
| Kapak temiz | 0,708 | 0,927 |
| Seriden doğru kare | 0,958 | 0,992 |
| Tekrar sızması | 0,009 | 0,000 |
| Karusel oranı | 0,792 | 0,667 |

Kalan sorun: bulanık kareler, temiz eşleriyle aynı tekrar grubuna düşmediği için (tekrar duyarlılığı 0,44) eşe göre karşılaştırılamıyor. Karusel oranı düştü çünkü kusurlu kareler artık seti doldurmuyor.

**2. Seri ve sahne gruplama.** Seri karesi: 30 saniye içinde ve yapı benzer (hash farkı ≤ 12, ya da ≤ 20 ve pozlamadan bağımsız renk düzeni yakın). Sahne: 3 dakika içinde ve renk düzeni yakın (farklı kadraj, yakın/uzak). Modelsiz yolda zaman bilgisi en güçlü ipucu; telefonda MobileNetV2 benzerliği de eklenir.

| Ölçüm | v1 | v2 |
|---|---:|---:|
| Tekrar gruplama kesinlik / duyarlılık | 1,000 / 0,443 | 1,000 / 0,993 |
| Sahne gruplama kesinlik / duyarlılık | 0,976 / 0,363 | 0,958 / 0,947 |
| Temiz gönderi oranı | 0,365 | 0,385 |
| Karusel oranı | 0,667 | 0,778 |
| Kapak temiz | 0,927 | 0,958 |
| Seriden doğru kare | 0,992 | 1,000 |
| Sahne çeşitliliği | 0,951 | 0,983 |
| Önerilerin farklı hikâyeden olması | 0,885 | 0,948 |
| Zayıf kare sızması | 0,094 | 0,113 |

Zayıf kare sızması biraz arttı: setler artık daha çok farklı sahneden kuruluyor ve serisi olmayan (tek) bulanık kareler eşle karşılaştırılamıyor. Sıradaki adım bu.

**3. Yönlü netlik.** Her karoda dört yöndeki ikinci türev enerjisinin en küçüğü ölçülüyor (hareket bulanıklığı tek yönü siler). Turun ortancasının %30'unun altı, serisi olmasa da bulanık sayılır. Netlik sırası artık iki ölçünün geometrik ortalaması.

| Ölçüm | v2 | v3 |
|---|---:|---:|
| Zayıf kare sızması | 0,113 | 0,001 |
| Kapak temiz | 0,958 | 1,000 |
| Temiz gönderi oranı | 0,385 | 0,542 |
| Karışık dump temiz | 0,417 | 0,958 |
| Karusel oranı | 0,778 | 0,667 |
| Olay tutarlılığı | 0,761 | 0,754 |

Otomatik ve Gezi tarzlarında temiz gönderi hâlâ düşük (0,08 / 0,13): öneriler aynı takvim gününde çekilmiş ilgisiz kareleri olaya katıyor (tutarlılık 0,75) ve gezi birleştirmesi neredeyse bütün ayları tek "gezi" yapıyor (kesinlik 0,21).

**4. Olay ayırma: takvim günü yerine zaman boşluğu.** Kareler saat sırasına dizilir; 3 saatten uzun boşlukta yeni olay başlar (gece yarısını geçen akşam bölünmez, aynı gündeki sabah ve akşam ayrılır). Gezi tarzında en az 4 karelik olaylar arasında 36 saatten az boşluk varsa zincirlenir; eskiden aralarında en çok bir boş gün olan bütün günler birleşiyordu ve günlük tekil kareler aylarca süren tek bir "gezi" oluşturuyordu.

**5. Ayrıntı bütçesinin dağıtımı.** Eskiden her önizleme diliminden sonra ayrıntı harcanıyordu; bütçe ilk bulunan olaylara gidiyor, olay başına 2–4 ayrıntı kalıyordu. Şimdi yalnız ilk 2 dilimden sonra küçük bir pay erken sonuç için harcanır, kalanı bütün adaylar görüldükten sonra en umutlu olaylara (farklı sahne sayısına göre) olay başına ~10 olarak verilir. Seri içinde ayrıntıya gidecek kare önizlemedeki netliğe ve pozlamaya göre seçilir. Masada çekilmiş belgeler için orta bölgeye bakan belge ipucu eklendi.

| Ölçüm | v3 | v4 (olay) | v5 (bütçe) |
|---|---:|---:|---:|
| Olay ayırma kesinlik / duyarlılık | 0,639 / 0,954 | 0,848 / 0,956 | 0,848 / 0,956 |
| Gezi birleştirme kesinlik / duyarlılık | 0,210 / 1,000 | 0,735 / 0,937 | 0,735 / 0,937 |
| Temiz gönderi oranı | 0,542 | 0,521 | 0,698 |
| Otomatik / Gezi temiz | 0,083 / 0,125 | 0,042 / 0,083 | 0,458 / 0,333 |
| Karusel oranı | 0,667 | 0,444 | 0,903 |
| Ortalama kare sayısı | 3,5 | 2,9 | 4,7 |
| Olay tutarlılığı | 0,754 | 0,794 | 0,888 |
| Zayıf kare sızması | 0,001 | 0,001 | 0,004 |
| Ekran görüntüsü/belge sızması | 0 | 0 | 0 |
| Arama süresi (JVM) | 3,3 sn | 3,3 sn | 3,7 sn |

**6. Ton uyumu.** Kalan hataların çoğu, olayın saatleri içinde çekilmiş ilgisiz tek bir karenin sete girmesiydi. Her karenin genel tonu (renk düzeninin ortalama L, a, b) ölçülür; olayın ortanca tonundan, olayın kendi yayılımının 3 katından (en az 0,06) uzak kare sete alınmaz, kalanlar için uyum ödülü tona göre verilir. Karışık ışıklı olaylarda yayılım büyüdüğü için sınır kendiliğinden gevşer. Dump tarzında uygulanmaz.

| Ölçüm | v5 | v6 |
|---|---:|---:|
| Temiz gönderi oranı | 0,698 | 0,802 |
| Otomatik / Gezi temiz | 0,458 / 0,333 | 0,708 / 0,500 |
| Olay tutarlılığı | 0,888 | 0,933 |
| Zayıf kare sızması | 0,004 | 0,000 |
| Karusel oranı | 0,903 | 0,861 |

Gezi tarzındaki hataların çoğu üçüncü önerinin tek kare olması: iki gezi bulunduktan sonra 4 güçlü kareli üçüncü bir olay kalmıyor.

**Zor durum denetimi.** Sahte rulolarda bir olayın sahneleri aynı ışık/renk ailesini paylaşıyor; ton uyumu buna yaslanıyor olabilir. Bu yüzden aynı ölçüm, olay içindeki her sahnenin kendi renginde olduğu rulolarla da yapılıyor (`sharedLight = false`). v6'da: temiz gönderi 0,688, karusel oranı 0,958, olay tutarlılığı 0,835, zayıf kare sızması 0,006, tekrar kesinliği 0,998. Yani ton uyumu yardımcı oluyor ama tek dayanak değil.

Her commit'te iki ruloyla çalışan alt sınır testi artık şu sınırları denetler: tekrar kesinliği ≥ 0,97, duyarlılığı ≥ 0,90, olay kesinliği ≥ 0,75, temiz gönderi ≥ 0,60, kapak temiz ≥ 0,95, karusel oranı ≥ 0,70, zayıf kare sızması ≤ 0,03, tekrar sızması 0.

### Python ↔ Android eşliği

İki motorun aynı girdiyle aynı kararı verdiği ortak dosyalarla denetlenir (`tests/fixtures/parity`). Kotlin testi (`ParityTest`) sahte rulolarda otomatik, gezi, dump ve tek kare aramalarından 150'şer ölçülmüş aday (40'ı ayrıntılı; biri sabitlenmiş, biri beğenilmiş, biri beğenilmemiş) ve kendi kararlarını yazar. Python testi (`tests/test_parity.py`) aynı adaylarla şunların **birebir** aynı olmasını bekler: tekrar ve sahne grupları, olaylar, ayrıntı sırası, zayıf işareti ve kusurlar, gönderiler (kareler, sıra, olay, gerekçe metni) ve yerine önerilen kare. Netlik, yönlü netlik, gürültü ve önizleme ölçüleri iki dilde aynı tamsayı formülüyle çizilen 7 görüntüde (temiz, bulanık, hareketli, karanlık, patlamış, gürültülü, belge) %0,1 toleransla karşılaştırılır; repoya görüntü dosyası girmez. Kotlin motoru değişince Kotlin testi kırılır; dosyalar `KARESEC_PARITY_WRITE=1` ile yeniden yazılır ve Python aynı değişikliği almadan geçmez.

Sınırı: pHash ve renk düzeni iki motorda farklı küçültme kodu kullandığı için aynı görüntüden birkaç bit farklı çıkabilir; eşlik karar katmanında ve yeni ölçülerde denetlenir, bu iki özetin bit düzeyinde aynılığı denetlenmez. Python'da yalnız gün bilinen (saati olmayan) karelerde her gün ayrı olaydır ve seri çekim penceresi uygulanmaz.

## Canlı deneme protokolü (ilk kullanıcı)

[STATUS.md](STATUS.md) içindeki adımlar. İlk deneme sonucu bu dosyaya, tarihiyle ve “tek kullanıcı, tek arşiv” notuyla eklenecek; genelleme yapılmayacak.
