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
- [x] Motorun Kotlin'e aktarılması (aynı bütçe, eşik ve ağırlıklar), 25 motor testi
- [x] Telefondaki galeriyi okuyan, internet izni olmayan Compose uygulaması; yerel modeller APK içinde
- [x] GitHub Actions'ta APK ve sabit bağlantılı Release
- [ ] **S25+ üzerinde ilk canlı deneme** (bkz. STATUS.md)
- [ ] Kalıcı imza anahtarı için depo sırrı (sahibi ekler)
- [ ] Google Photos Picker API: yalnız bulutta duran kareler için **isteğe bağlı** ek kaynak (ana akış değil; internet izni ve kullanıcının açık onayı gerekir)
- [ ] Galaxy'de favoriler alanının doğrulanması, arama süresi ve pil ölçümü
- [ ] Konu araması (ör. "deniz"): yalnız yerel ve ölçülebilir bir yöntem bulunursa

Her aşamada değişmez şartlar geçerlidir: uzak yapay zekâ yok, kaynak fotoğraflara dokunmak yok, otomatik paylaşım yok, kanıtlanamayan iddia yok.
