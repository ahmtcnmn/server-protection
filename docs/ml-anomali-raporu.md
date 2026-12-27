# Madde 11 — Makine öğrenmesi ile anomali tespiti: ayrıntılı rapor

Obsidian Sentinel · 2026-12-27 · Durum: v2 canlıda (VDS, `anomaly-http` kuralı `simulate` modunda; bkz. bölüm 12).

Bu rapor ML çalışmasının tamamını kayda geçirir: hangi kararları neden verdiğimizi, v1 ile v2'yi, adım adım ne yaptığımızı, sonuçların neden iyileştiğini ve yol boyunca yaptığımız hataları. Rapor `*.md` kuralı yüzünden gitignore'lu, yalnız yerelde duruyor.

---

## 1. Özet

| CSIC 2010 test bölümü (42.745 istek, bir kez ölçüldü) | Yakalama | Yanlış alarm | Precision | F1 |
|---|---|---|---|---|
| Yalnız regex kuralları | %11,3 | %0,00 | 1,000 | 0,203 |
| Regex + ML v1 (yalnız Isolation Forest) | %28,7 | %0,96 | 0,954 | 0,441 |
| **Regex + ML v2 (Isolation Forest + site profili, birleşik skor)** | **%50,1** | **%0,31** | **0,991** | **0,665** |

- ML'in katkısı: v1'de +3.048 saldırı ve +243 yanlış alarm, v2'de **+6.802 saldırı ve +77 yanlış alarm.**
- Gerçek trafik (VDS, son 30 günün temiz trafiği): v1 ile v2'nin yanlış alarm oranı aynı, **%0,26**.
- Eşikler yalnız eğitim verisinden seçildi; test bölümü her model için bir kez ölçüldü.

## 2. Hedef ve kısıtlar

- **Her sunucu kendi normalini öğrenir.** Genel bir model değil. Kullanıcı kararı: "ml'in amacı zaten her sunucuya ait öğrenmesi".
- **Kullanıcıdan etiket istenmez.** Kullanıcı: "bu sistemi kullanmak isteyenler etiket işinden pek anlayamabilirler".
- Model Agent'ta çalışır, düşük gecikme ve bellekle. Manager modeli çalıştırmaz, yalnız doğrular.
- **ML tek başına ban vermez.** Kural `mode: simulate` + kova (bucket) ile başlar; ban kararını yine kuralın `action`'ı verir (mimari değişmez 3).
- Dışarıya giden her veri maskelenir. Kullanıcı: "önemli bilgileri gizlememiz lazım".

## 3. Verilen kararlar

| Karar | Seçenekler | Seçilen | Gerekçe |
|---|---|---|---|
| Model türü | Isolation Forest, One-Class SVM, autoencoder | **Isolation Forest (A)** | Yalnız normal trafikle eğitilir, hızlı, ONNX'e aktarılabilir |
| Feature seti | Geniş (100+) / kompakt | **Kompakt 20 feature (b)** | Python↔Java aynılığı kolay, açıklanabilir |
| Çalıştırma | Java'da yeniden yazma / ONNX + onnxruntime-java | **ONNX** | Python'daki model birebir; ~30 MB kütüphane kabul ("30mb civarı problem olmaz") |
| Kural şeması | Ayrı ML ayarı / kuralda `model:` | **`model: {name, threshold}`** | Kurallar YAML'da kalır (değişmez 5), Simulation/Replay/kova aynen çalışır |
| Eğitim verisi | Yalnız CSIC / yalnız VDS / ikisi sırayla | **İkisi sırayla** | CSIC ölçüm için (etiketli), VDS gerçek sunucu için |
| v1 eşiği | p0,5 / p1 / p2 | **p1** | Kullanıcı seçimi (%1 yanlış alarm hedefi) |
| v2 tasarımı | Feature'ları IF'e ekle / ayrı sinyaller + birleşim | **Ayrı sinyaller, z-skor max** | Deneyle seçildi (bkz. 6.2) |
| v2 eşiği | p99 / p99,5 / p99,9 | **p99,9** | VDS'te v1 ile aynı yanlış alarmı (%0,26) veren nokta |

## 4. v1 — Isolation Forest (adım 1–4)

### 4.1 Feature'lar (adım 1)
- İstekten (URL + sorgu + POST gövdesi) **20 sayısal feature** çıkıyor: uzunluklar, parametre sayısı, en uzun parametre, özel karakter sayıları (`'`, `"`, `<`, `>`, `;`, `(`, `%`…), Shannon entropisi, rakam ve büyük harf oranı, metod, uzantı.
- **Bayt tabanlı:** Python ve Java'da aynı sonucu vermesi için metin değil bayt üzerinde çalışıyor. Çift `urlDecode` uygulanıyor.
- **Aynılık testi:** Python 200 satırlık altın dosya üretiyor (`golden-features.tsv`), Java (`HttpFeaturesTest`) aynı satırlarda aynı 20 değeri bulmak zorunda.

### 4.2 Eğitim ve ONNX (adım 2)
- `ml/train.py csic`: CSIC 2010 normalTrafficTraining (36.000 istek), Isolation Forest, skl2onnx (opset 17).
- Dışa aktarma ONNX ≈ sklearn farkını kontrol ediyor (~2e-7). Meta dosyasında SHA-256, featureVersion ve eşik yüzdelikleri var.
- Java tarafında `OnnxModel` (onnxruntime 1.32.0) yalnız Agent'ta. Skor aynılığı da altın testle doğrulanıyor (`golden-scores.tsv`).

### 4.3 Sisteme bağlama (adım 3)
- Kural şemasına `model:` eklendi; model dosyaları `rules/models/<ad>.onnx` + `<ad>.json`.
- Manager modeli **çalıştırmadan** doğruluyor: ≤4 MB, SHA-256, featureVersion. Sonra kural senkronuyla Agent'a gönderiyor (onnx base64).
- `ModelStage` Agent'ta ve Replay'de aynı kod; sırası model → kova → olay.
- Panel: kurallar sayfasında ML ve BUCKET rozetleri.

### 4.4 CSIC ölçümü (adım 4)
- `ml/eval_csic.py`: CSIC'in test kısmı %30 dev ve %70 kilitli test olarak ayrıldı (seed 163). Ölçüm gerçek Agent'ın Replay moduyla (`--replay`) yapılıyor; Python simülasyonu değil.
- Sonuç (test): regex %11,3 → regex+v1 %28,7 yakalama, %0,96 yanlış alarm, AUC 0,816.

## 5. VDS verisi ve yapay zekâ etiketleme (adım 5a–5b)

### 5.1 Etiketsiz gerçek trafikten temiz eğitim verisi (5a)
- **Veri ve ayıklama:** `ml/vds_prep.py`, VDS'in 4 aylık nginx loglarını kullanıyor. Şüpheli olanlar otomatik çıkarılıyor:
  - regex kurallarına takılan satırlar,
  - Replay'de ban yiyen IP'lerin tüm satırları,
  - 4xx/5xx yanıtlar.
- **Bölme:** son 30 gün test olarak ayrıldı. Eğitimde her IP en fazla 300 satırla temsil ediliyor; böylece tek bir yoğun ziyaretçi modeli ezmiyor.
- **Sonuç:** `vds-iforest` modeli, son 30 günün temiz trafiğinde %0,26 yanlış alarm (eşik p1).

### 5.2 Maskeleme (`ml/mask.py`)
- Parola, token, e-posta, oturum ve kimlik alanları maskeleniyor; JSON, XML ve multipart içleri de dahil.
- Tanınmayan formatlar varsayılan olarak tamamen maskeleniyor (fail-closed).
- Değer silinmiyor, **şekil özeti** bırakılıyor: `<redacted len=24 has=quote,sql>`. Böylece parola alanına gömülü saldırı da görünür kalıyor.

### 5.3 Yapay zekâ ile etiketleme denemesi (5b)
API anahtarı olmadığı için projeden bağımsız alt ajanlar "API" yerine kullanıldı.

| Sınav | Doğruluk | Precision | Recall | Normali saldırı sanma |
|---|---|---|---|---|
| CSIC tur 1 (düz `<redacted>`) | %96 | — | — | — |
| CSIC tur 2 (şekil özetli maske) | **%98,5** | %100 | %93 | 0/100 |

- **VDS (gerçek trafik):** ML'in işaretleyip regex'in kaçırdığı istekler etiketlendi.
  - 46 şüpheli gruptan 26'sı gerçek saldırıydı: DoH kötüye kullanımı, veritabanı ve protokol yoklamaları, xmlrpc kaba kuvvet, açık proxy denemesi vb.
  - 18'i site sahibinin WordPress yönetim istekleri ve wp-includes JS dosyalarıydı (yanlış alarm).
  - Temiz trafikteki 4 alarmın 4'ü normaldi: CORS OPTIONS, Next.js `_rsc`.
- **Sonuç:** Yapay zekâ ban kararının önünde değil arkasında, ikinci görüş ve zayıf etiket olarak kullanılacak.

## 6. v2 — Feature zenginleştirme

### 6.1 Neden
- **Araştırma:** `research/http-anomali-ml-egitim-turleri.md` (38 kaynak, fact-check yapıldı). Isolation Forest kalsın; yanına karakter n-gram ve Kruegel & Vigna parametre profilleri eklensin.
- **v1'in zayıf noktası:** 20 feature isteğin *şeklini* ölçüyor (uzunluk, karakter sayısı) ama *içeriğini* görmüyor. Normal uzunlukta, birkaç özel karakterli bir saldırı v1'den geçebiliyor.

### 6.2 Deney (yalnız Python, CSIC dev + VDS son 30 gün) — `ml/experiment_features.py`

| Deneme | AUC | Eğitim p1 eşiğinde yakalama (dev yanlış alarm) |
|---|---|---|
| A: 20 feature (v1) | 0,815 | %21,6 (%1,02) |
| B: + n-gram (IF'e ek feature) | 0,913 | %30,2 (%1,86) |
| C: + profil (IF'e ek feature) | 0,836 | %27,3 |
| D: + ikisi (IF'e ek feature) | 0,913 | %32,7 (%1,69) |
| Tek sinyal: görülmemiş 3-gram oranı | **0,954** | dev %1 FP'de %51,7 |

Çıkan dersler:
1. **Güçlü sinyalleri IF'e ek feature olarak vermek onları sulandırıyor.** AUC yükseliyor ama düşük yanlış alarmda yakalama az artıyor. Bu yüzden sinyaller ayrı ayrı standartlaştırılıp (z-skor) en yükseği alındı.
2. **Profil bayrakları CSIC'te kusursuz, gerçekte zararlı.** "Bilinmeyen yol", "bilinmeyen parametre adı" ve "görülmemiş enum değeri" CSIC dev'de %0 yanlış alarmla %78,7 yakalıyordu. VDS'te aynı bayraklar %2,4 yanlış alarm verdi. CSIC yapay: saldırılar parametre kurcalanarak üretilmiş, normal istekler eğitimle aynı kalıptan. Bayraklar ban sinyalinden çıkarıldı.
3. **Yol şablonlama gerekli.** VDS yanlış alarmlarının bir kısmı yoldaki kimliklerden geliyordu (`/vehicles/8`, `/api/jobs/9`, Let's Encrypt token'ları). Sayı, hex, uuid ve 20+ karakterlik parçalar `{x}` oldu.

Birleşik skorun eşik taraması:

| Eşik (eğitimden) | VDS temiz trafik yanlış alarm | CSIC dev yanlış alarm | CSIC dev yakalama |
|---|---|---|---|
| p99 | %3,42 | %2,26 | %61,1 |
| p99,5 | %2,02 | %1,10 | %57,0 |
| **p99,9 (seçilen)** | **%0,26** | **%0,31** | **%48,8** |

### 6.3 v2 tasarımı
- **Isolation Forest aynen kalıyor** (20 feature, ONNX).
- **Site profili** (`<ad>-profile.json`) yalnız normal trafikten öğreniliyor:
  - isteğin karakter 3-gram sıklıkları;
  - şablonlanmış yol + parametre adı başına değer uzunluğunun ortalaması ve varyansı (Kruegel & Vigna uzunluk modeli).
- **Dört sinyal** (büyük = anormal):

  | Sinyal | Ne ölçüyor |
  |---|---|
  | `iforest` | Isolation Forest skorunun tersi |
  | `ngram_mean` | 3-gram'ların ortalama "şaşırtıcılığı" (negatif log-olasılık) |
  | `ngram_unseen` | eğitimde hiç görülmemiş 3-gram oranı |
  | `length` | parametre uzunluğunun normalden sapması (Chebyshev) |

- **Birleşik skor** = dört sinyalin z-skorlarının en büyüğü. Anomali = skor > eşik.
- **Alarm metni** belirleyici sinyali de yazıyor: `skor 11,20 > 9,17 (ngram_unseen)`.
- **Sızıntı önlemi:** Eğitim verisi ikiye bölünüyor. Profil ve 3-gram tablosu 1. yarıdan; IF, z katsayıları ve eşik 2. yarıdan öğreniliyor. Aynı veriden hem profil hem eşik çıkarılırsa eşik iyimser kalıyor (bkz. 8, hata 9).

### 6.4 Uygulama
- **Python:**
  - `ml/profile.py`: şablonlama, profil, sinyaller, birleşim.
  - `ml/train.py csic-combo | vds-combo`: meta'ya `scoreType: combined-v1`, `threshold` ve `profile {file, sha256}` yazıyor. Profil boyutları: csic-combo 265 KB, vds-combo 49 KB.
- **Java (engine):**
  - `ml/SiteProfile`: Python ile birebir aynı hesap.
  - `RuleLoader`:
    - profili sahip modelin meta'sındaki SHA-256 ile doğruluyor;
    - profil ≤4 MB;
    - sahipsiz profili ve profilsiz birleşik modeli reddediyor;
    - birleşik modelde eşik 0–100, v1'de −1..1.
  - `RuleSet.profile()`.
  - `ModelStage`: profil varsa birleşik skoru kullanıyor; yoksa v1 gibi davranıyor (geriye uyumlu).
- **Testler:**
  - `SiteProfileTest`: 200 satırda dört sinyal, birleşik skor ve belirleyici sinyal Python ile aynı; şablonlama; bozuk profil reddi.
  - `ModelRuleTest`: +2 test (profil eksik, SHA uyuşmazlığı, sahipsiz profil, eşik aralığı; birleşik skorla tespit).
  - Toplam: engine 230, Agent 17, Manager 29 test; hepsi geçti.

### 6.5 Sonuç (Agent Replay ile, `ml/eval_csic.py`)

| CSIC | Regex | Regex + v1 (p1) | Regex + v2 (p99,9) |
|---|---|---|---|
| Dev yakalama / yanlış alarm | %10,9 / %0 | %28,6 / %0,93 | **%49,7 / %0,31** |
| **Test** yakalama / yanlış alarm | %11,3 / %0 | %28,7 / %0,96 | **%50,1 / %0,31** |
| Test precision / F1 | 1,000 / 0,203 | 0,954 / 0,441 | **0,991 / 0,665** |
| Test: ML'in katkısı | — | +3.048 saldırı / +243 FP | **+6.802 saldırı / +77 FP** |

Dev'de ayrıca p99,5 denendi: %57,7 yakalama, %1,10 yanlış alarm. Java'daki Replay sonuçları Python deneyiyle aynı çıktı (dev FP %0,31).

## 7. Sonuçlar neden iyileşti

1. **İçerik sinyali eklendi.** v1 yalnız isteğin şekline bakıyordu. 3-gram sinyalleri sitenin "dilini" öğreniyor: `UNION`, `<script`, `%27--`, `../` gibi parçalar normal trafikte hiç geçmediği için uzunluk normal olsa bile göze batıyor. En güçlü tek sinyal bu (AUC 0,954).
2. **Parametre bazında beklenti oluştu.** "`id` parametresi hep 1–4 karakter" bilgisi, `id`'ye 200 karakterlik bir değer gelince yakalanmayı sağlıyor. v1 bunu tüm istek ortalamasında kaybediyordu.
3. **Sinyaller sulandırılmadan birleştirildi.** Hepsini tek modele vermek yerine her biri kendi dağılımına göre standartlaştırılıp en yükseği alındı. Bir sinyal çok güçlü konuştuğunda diğerleri onu bastırmıyor.
4. **Yanlış alarm kaynakları tek tek temizlendi.** Yol şablonlama kimlikli yolları normalleştirdi. Profil bayrakları ban sinyalinden çıkarıldı. Eşik gerçek trafikte doğrulanan noktaya (p99,9) çekildi.
5. **Ölçüm dürüst tutuldu.** Profil ve eşik ayrı yarılardan; eşik yalnız eğitimden; test bir kez; ölçüm gerçek Agent koduyla (Replay). Dev ile test sonuçlarının çok yakın olması (%49,7 / %50,1) aşırı uyum olmadığını gösteriyor.

## 8. Yol boyunca yaptığımız hatalar ve düzeltmeler

| # | Hata | Nasıl fark edildi | Kök sebep | Düzeltme |
|---|---|---|---|---|
| 1 | Maskeleme saldırıları da gizledi | CSIC etiketleme tur 1: 8 saldırı kaçtı (%96) | Parola alanındaki SQLi düz `<redacted>` oldu | Şekil özeti (`len`, `has=quote,sql,…`); doğruluk %98,5 |
| 2 | JSON, multipart ve iç içe alanlar maskelenmiyordu | Güvenlik incelemesi | Yalnız form formatı ele alınmıştı | JSON/XML/multipart desteği, üst alan adının yayılması, tanınmayan format = tamamen maskele |
| 3 | Kodlanmış değerler maskeden kaçıyordu | Güvenlik incelemesi (2. tur) | Temizleme `urlDecode`'dan önce yapılıyordu | Önce decode, sonra temizleme; alan adları da decode ediliyor |
| 4 | Alan adı eşleşmesi kısmi isimleri kaçırıyordu | Güvenlik incelemesi | Tam eşleşme (`password` var, `user_password` yok) | Substring regex |
| 5 | http-404-scan'den `?x=.css` ve `/_next/../` ile kaçılabiliyordu | Güvenlik incelemesi | Hariç tutma deseni sorgu kısmına da bakıyordu | Desen yalnız yola sabitlendi (`^[^?]*`), `..`/`%2e` için negatif lookahead; testler eklendi |
| 6 | Profil bayrakları CSIC'te %0 yanlış alarm verdi | "Fazla iyi" sonuç şüphesi, VDS'te kontrol | CSIC yapay; normal istekler eğitimle aynı kalıp | VDS'te %2,4 FP görüldü; bayraklar ban sinyalinden çıkarıldı |
| 7 | Feature'ları IF'e eklemek beklenen kazancı vermedi | Deney A–D | Güçlü sinyaller 20 zayıf feature arasında sulandı | Ayrı sinyaller + z-skor max |
| 8 | Kimlikli yollar yanlış alarm üretti | VDS yanlış alarm incelemesi | `/vehicles/8` ile `/vehicles/9` farklı yol sayıldı | Yol şablonlama `{x}` |
| 9 | VDS n-gram deneyinde sızıntı | Sonuç tutarsızlığı | Profil ve eşik aynı veriden hesaplandı | Eğitim verisi ikiye bölündü (profil / IF+eşik) |
| 10 | Ölçümde yanlış test beklentileri | Testler kırıldı | Benim beklentilerim yanlıştı: max_param_len 8→9, detector sayısı "9" denmişti ama 8 | Beklentiler gerçek değere göre düzeltildi |
| 11 | jdtls (IDE dil sunucusu) derleme çıktısını bozdu | Sınıf sürümü 71 (JDK 27) görüldü; DevTools Manager'ı yeniden başlattı | Claude Code'un Java LSP'si her `.java` düzenlemesinde `target/`'a yazıyor | Her derlemeden önce jdtls'i kapat, `.classpath`/`.project`/`.settings` sil, sınıf sürümünü (65) kontrol et |
| 12 | Agent jar'ı tekrar tekrar silindi | Replay "jar yok" dedi | Stop hook'un `clean test`'i `target/`'ı siliyor | Ölçümden önce yeniden paketleme |

## 9. Sınırlar ve dürüstlük notları

- **CSIC yapay ve 2010 tarihli.** %50 yakalama gerçek dünyaya aynen aktarılmaz. Gerçek trafikteki asıl kanıt, yanlış alarmın %0,26'da kalması.
- **VDS'te yakalama ölçülemiyor.** Gerçek trafikte etiket yok. Yapay zekâ etiketleme (5b) bir fikir veriyor ama küçük bir örneklem.
- **VDS temiz kümesi otomatik ayıklandı.** Yanlış alarm oranı filtrelenmemiş trafikte biraz farklı olabilir; ölçülmesi gerekiyor.
- **Site değiştikçe profil eskir.** Yeni sayfalar yeni 3-gram'lar demek; periyodik yeniden eğitim gerekecek.
- **Statik dosyalar kuraldan hariç tutulmalı.** VDS'teki yanlış alarmların bir kısmı wp-includes ve `_next` JS dosyalarından geliyor; canlıya alırken eklenecek.

## 10. Sıradaki adımlar

1. **5d, canlıya alma:**
   - `vds-combo` modeli ve `anomaly-http` kuralı (`mode: simulate` + kova; statik dosyalar ve 2xx/304 hariç);
   - VDS'e yeni Agent jar'ı (eski jar `models/` klasörünü reddediyor);
   - simülasyon sekmesinden izleme.
2. **5c:** açık saldırı veri setleri + sunucunun normal trafiğiyle denetimli model ve bunun v2 ile karşılaştırılması.
3. Manager'da yapay zekâ ile alarmların ikinci kontrolü (şemaya bağlı yanıt; kuralları ezmez).
4. Playwright senaryo botu ile normal trafik üretimi ve otomatik yeniden eğitim.
5. Filtrelenmemiş trafikte yanlış alarm ölçümü; raporda AUC, F1 ve FPR@recall.

## 11. Dosyalar

| Dosya | Görev |
|---|---|
| `ml/features.py`, `engine/.../ml/HttpFeatures.java` | 20 feature (birebir aynı) |
| `ml/profile.py`, `engine/.../ml/SiteProfile.java` | v2 site profili ve birleşik skor (birebir aynı) |
| `ml/train.py` | `csic`, `vds`, `csic-combo`, `vds-combo` eğitimi, ONNX ve meta |
| `ml/make_golden.py` | altın test dosyaları (feature, skor, birleşik skor) |
| `ml/eval_csic.py` | regex / v1 / v2 karşılaştırması (Agent Replay) |
| `ml/experiment_features.py` | v2 öncesi feature deneyi |
| `ml/vds_prep.py` | VDS loglarından otomatik temiz eğitim verisi |
| `ml/mask.py`, `ml/label_prep.py`, `ml/label_eval.py` | maskeleme ve yapay zekâ etiketleme sınavı |
| `engine/.../ml/OnnxModel.java`, `ModelStage.java` | Agent/Replay'de skor ve tespit |
| `engine/.../RuleLoader.java` | model, meta ve profil doğrulama |
| `ml/data/` (gitignore'lu) | modeller, profiller, VDS verisi |

---

## 12. Canlıya hazırlık (5d, 2026-12-26)

- **Kural:** `rules/detectors/anomaly-http.yaml`. Model `vds-combo`, eşik 13,883 (p99,9), `mode: simulate`, kova (3 istek, dakikada 1 boşalır, taşınca 10 dk sessiz).
- **Ön filtre (yeni):** Model kuralında `conditions` artık yalnız hangi satırların skorlanacağını belirler. Statik dosyalar ve 304 yanıtları modele hiç girmez. Muafiyet yalnız yola bakar; `../` ve `%2e` içeren yollar muaf tutulmaz.

**Replay, 4 aylık VDS logu:** 23 simüle ban, 18 farklı IP.

| Grup | Ban | Örnek |
|---|---|---|
| Açık tarama/saldırı | 17 | `.env`/`.git` tarama, CRLF ile istek kaçakçılığı, DoH kötüye kullanımı, HNAP/CONNECT proxy, `/sdk` `/webui` |
| Belirsiz | 4 | `POST /?rest_route=/batch/v1` (404/500/405) |
| Zararsız tarayıcı | 2 | `/privacy`, `/iletisim`, `/hakkimizda` |

- 23 banın 14'ünü başka hiçbir kural yakalamamıştı.
- **Son 30 gün** (modelin hiç görmediği dönem): 2 ban, ikisi de DoH tarayıcısı, yanlış alarm yok.

**Sunucuya özel model şart:** CSIC ile eğitilmiş model VDS'in temiz trafiğinde %81,7 yanlış alarm veriyor, VDS'in kendi modeli %0,26.

**Uçtan uca doğrulama** (`/verify`, ayrı DB ve 9443 portu):
- Manager modeli ve profili doğrulayıp dağıttı; Agent üç dosyayı bayt bayt aynı yazdı.
- Statik ve 304 satırları olay üretmedi.
- Aynı IP'den 5 farklı DoH isteğinde kova 4. istekte taştı, tek olay oluştu, simüle karar üretildi; Agent'a ban gitmedi.

### Denenip reddedilenler

| Deneme | Amaç | Sonuç |
|---|---|---|
| Profil budaması (en az 2 veya 3 kez görülen 3-gram) | Gizlilik: tek ziyaretçiden gelen parçaları profilden çıkarmak | VDS'te `ngram_unseen` etkisizleşti; şüpheli trafikte işaretleme %31 → %0,03 |
| Yüzdelik / kuyruk olasılığı ölçekleme | z-skorun tavan sorununu çözmek | VDS'in normal trafiğinde de tamamen görülmemiş istekler olduğu için tavan sorunu çözülmedi |

### Bilinen sınırlar (V2)

1. **`ngram_unseen` tavanı:** Bu sinyal 0–1 arası bir oran. VDS'te z-skoru en fazla 16,8'e çıkabiliyor, eşik 13,88. Yani bir isteğin yakalanması için 3-gram'larının %82'sinden fazlasının hiç görülmemiş olması gerekiyor. Öneri: oranın yanına "görülmemiş 3-gram sayısı" sinyali (tavanı yok).
2. **Uzunluk sinyalinde sıfır varyans:** Eğitimde değeri hep aynı uzunlukta olan bir parametrede en küçük sapma bile en yüksek skoru alıyor (belirsiz gruptaki 83,4). Öneri: Kruegel & Vigna'nın varyans tabanı.

## 13. Yeni hatalar ve dersler (5d)

| # | Hata | Kök sebep | Düzeltme |
|---|---|---|---|
| 13 | Model kuralında statik dosyaları hariç tutmak mümkün değildi | Şema model kuralında `conditions`'ı yasaklıyordu | `conditions` ön filtre oldu; regex aşamasında olay üretmemesi testle sabitlendi |
| 14 | Kural testleri model kurallarını hiç çalıştırmıyordu | `RulesDirectoryTest` yalnız regex aşamasını kullanıyordu | Model kurallarında `ModelStage` de çalışıyor |
| 15 | Gizlilik için profil budaması tespiti öldürdü | Normal isteklerde görülmemiş oranı büyüdü, z dağılımı genişledi | Budama reddedildi; gizlilik repo düzeyinde çözülecek |
| 16 | CSIC'te görünmeyen tavan sorunu VDS'te ortaya çıktı | Sinyal ölçekleri siteye göre çok farklı (CSIC tavanı 118, VDS 16,8) | Kaydedildi; V2'de sayı sinyali önerildi |
