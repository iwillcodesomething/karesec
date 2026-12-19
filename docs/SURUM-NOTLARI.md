## 0.6 (19 Aralık 2026)

İlk kararlı sürüm. Tüm denetimler (motor testleri, Python testleri, gizlilik denetimi, APK izin denetimi) geçti. Gerçek telefonda henüz denenmedi; deneme adımları docs/TELEFON-TEST-LISTESI.md içinde.

**Kurulum:** KareSec.apk dosyasını telefonda indir ve aç; bilinmeyen kaynak uyarısında bu kez izin ver. 0.5 sürümünün üstüne kaldırmadan kurulur. Uygulamanın internet izni yoktur; fotoğraf analizi yalnız telefonda çalışır.

**Yenilikler**
- Google Fotoğraflar taraması daha az bekler: ayrıntısı alınacak kareler bulundukları döneme göre art arda açılır; aynı dönemde baştan atlamak yerine birkaç sayfa kaydırılır (sahte arşiv modelinde dönem atlaması arama başına 30'dan 19'a, aşama 2 süresi ~240 sn'den ~190 sn'ye; telefonda ölçülmedi).
- Tarama sırasında taranan kareler dizini her karede değil, taramanın sonunda bir kez yazılır; ekran görüntüleri ve kesitler işi bitince bellekten bırakılır.
- Ekran görüntüleri Google Fotoğraflar ızgarasındaki kare küçük resimlerde de tanınır (sahte veride yakalama 0,47'den 0,97'ye; fotoğrafta yanlış işaret 0,001). Kare açıklaması "ekran görüntüsü" diyorsa ayrıca işaretlenir.
- Analiz önbelleği en çok 20.000 kareyle sınırlandı.
- Beğeni ve "Bu fotoğrafı değiştir" seçimlerinden modelsiz tercih öğrenme (0.5.22'den).

**Bilinen sınırlar**
- Gerçek telefonda denenmedi; tarama süresi ve veri kullanımı telefonda ölçülecek.
- Seçim kalitesi gerçek fotoğraflarla değil, çizilmiş sahte rulolarla ölçüldü (docs/EVALUATION.md).
- Masada çekilmiş belge fotoğrafları kare küçük resimde %69 oranında tanınıyor.
