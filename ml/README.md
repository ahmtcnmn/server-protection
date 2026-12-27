# ml/ — Anomali tespiti modeli (yol haritası Madde 11)

Model, bir sitenin **yalnız normal trafiğiyle** eğitilir (etiket gerekmez), ONNX'e aktarılır ve `rules/models/` altına
konur. Manager modeli çalıştırmadan doğrular ve Agent'lara dağıtır; Agent `onnxruntime-java` ile skorlar. Çalışma
anında Python yoktur.

İki model türü var:

| | v1 (`scoreType: iforest`) | v2 (`scoreType: combined-v1`), canlıda kullanılan |
|---|---|---|
| Girdi | 20 sayısal feature (uzunluklar, özel karakter sayıları, entropi, metod, uzantı) | v1 + site profili: karakter 3-gram sıklıkları, şablonlanmış yol + parametre başına değer uzunluğu |
| Skor | Isolation Forest `decision_function`; **küçük = anormal** | 4 sinyalin (iforest, ngram_mean, ngram_unseen, length) z-skorlarının en büyüğü; **büyük = anormal** |
| Dosyalar | `<ad>.onnx` + `<ad>.json` | `<ad>.onnx` + `<ad>.json` + `<ad>-profile.json` |
| CSIC 2010 testinde regex'e katkı | yakalama %11,3 → %28,7, yanlış alarm %0,96 | yakalama %11,3 → %50,1, yanlış alarm %0,31 |

## Kurulum

```bash
uv venv ml/.venv --python python3.12
uv pip install --python ml/.venv/bin/python scikit-learn numpy skl2onnx onnx onnxruntime
ml/download.sh                  # CSIC 2010 normalTrafficTraining (SHA-256 doğrulamalı; yalnız eğitim için)
```

`ml/.venv/` ve `ml/data/` repoya girmez.

## Eğitim

```bash
ml/.venv/bin/python ml/train.py csic-combo   # CSIC ile v2  → ml/data/models/csic-combo.{onnx,json} + -profile.json
ml/.venv/bin/python ml/train.py vds-combo    # kendi sitenle v2 (önce vds_prep.py)
ml/.venv/bin/python ml/train.py csic         # v1 (yalnız karşılaştırma için)
```

v2'de eğitim verisi ikiye bölünür: profil ilk yarıdan; Isolation Forest, z katsayıları ve eşik ikinci yarıdan (aynı
veriyle hem öğrenip hem eşik seçmek skoru iyimser gösterirdi). Eşik, birleşik skorun eğitimdeki **p99,9** yüzdeliğidir;
diğer yüzdelikler meta dosyasında (`thresholdPercentiles`). Test verisi eşik seçiminde kullanılmaz.

### Kendi siten için model

1. Access log'ları (IP içerir, repoya girmez) `eval/data/sentinel-logs/` altına koy.
2. `ml/.venv/bin/python ml/vds_prep.py`: log'ları birleştirir, Agent Replay ve kurallarla saldırı sayılabilecek her
   şeyi **otomatik ayıklar** (kurala takılan satır, banlanan ya da bir kez kurala takılan IP'nin tüm istekleri, 4xx/5xx),
   son 30 günü test olarak ayırır.
3. `ml/.venv/bin/python ml/train.py vds-combo`
4. `ml/.venv/bin/python ml/check_vds.py vds-combo`: temiz test trafiğinde yanlış alarm oranı ve şüpheli trafikte
   işaretleme oranı (statik dosyalar ayrı).
5. Üç dosyayı `rules/models/` altına, kuralı `rules/detectors/` altına koy (örnek `anomaly-http`: statik dosya ve 304
   ön filtreyle elenir, kova ile tek anormal istek olay olmaz, önce `mode: simulate`).

Site profili gerçek ziyaretçi isteklerinden (3-gram'lar, yol ve parametre adları) üretilir: siteye özel model ve kuralı
`.gitignore`'dadır. Başka bir sitenin modeli kullanılmamalı: CSIC modeli VDS trafiğinde %81,7 yanlış alarm verdi.

## Ölçüm

```bash
ml/.venv/bin/python ml/eval_csic.py dev    # eşik adaylarını CSIC dev bölümünde karşılaştırır
ml/.venv/bin/python ml/eval_csic.py test   # tez ölçümü: test bölümü, bir kez
```

CSIC test istekleri canlıdaki gövdeli log biçimine çevrilir ve Agent Replay'den geçirilir: regex ile regex + ML aynı
kodla, satır bazında ölçülür. Bölme sabit tohumla %30 dev / %70 test; ayar yalnız dev'de yapılır.

## Yapay zekâ ile etiketleme (deney)

Kullanıcıdan etiket istenmediği için, modelin yeni bulduklarının kaçının saldırı olduğu bir dil modeline sorularak
ölçüldü. Dışarı giden her istek `mask.py`'den geçer: IP ve User-Agent hiç gitmez, hassas parametre değerleri yalnız
şekil özeti olarak gider (`<redacted len=N has=quote,sql>`).

- `label_prep.py`: CSIC'ten etiketi bilinen 100 normal + 100 saldırı (doğruluk sınavı) ve VDS'te ML'in işaretleyip
  regex'in yakalamadığı istekler.
- `label_eval.py`: CSIC sınavında doğruluk %98,5, precision %100, recall %93; normal istekleri saldırı sayma 0/100.

## Dosyalar

| Dosya | Ne yapar |
|---|---|
| `features.py` | 20 feature. Java karşılığı `engine/.../ml/HttpFeatures.java`; **ikisi birebir aynı olmalı** |
| `profile.py` | v2 site profili ve birleşik skor. Java karşılığı `engine/.../ml/SiteProfile.java`; **birebir aynı olmalı** |
| `train.py` | Eğitim, ONNX'e aktarma, ONNX ile sklearn skorlarının aynılık kontrolü, meta ve profil dosyası |
| `make_golden.py` | `engine/src/test/resources/ml/`: altın feature/sinyal dosyaları, küçük test modelleri, beklenen skorlar |
| `csic.py` | CSIC dosyalarını (metod, URL, gövde) olarak okur |
| `vds_prep.py` | Site log'larından otomatik ayıklanmış eğitim ve test verisi |
| `check_vds.py` | v2 modelin site test verisinde davranışı |
| `eval_csic.py` | CSIC'te regex ile regex + ML karşılaştırması (Agent Replay ile) |
| `mask.py`, `label_prep.py`, `label_eval.py` | Maskeleme ve yapay zekâ etiketleme deneyi |
| `experiment_features.py` | v2'yi seçtiren feature deneyi (yalnız Python, yalnız CSIC dev) |
| `download.sh` | Eğitim verisini SHA-256 ile doğrulayarak indirir |

## Aynılık (en kritik nokta)

Model Python'da eğitilir, Java'da çalışır; iki taraf aynı isteğe aynı sayıları üretmezse skorlar sessizce bozulur.

- URL karakter değil **bayt** olarak işlenir (`%XX` → bayt, `+` → boşluk, geçersiz `%` olduğu gibi). Java ve Python
  bozuk UTF-8'i farklı karaktere çevirebilir; baytlarda bu belirsizlik yok.
- Gövde varsa sorgu kısmına eklenir (`request()`), POST parametreleri de görülür.
- Yol şablonlama iki tarafta aynı: sayı, 8+ hex, UUID ve 20+ karakterlik token parçaları `{x}` olur.
- Testler: `HttpFeaturesTest` (200 satır × 20 feature), `OnnxModelTest` (onnxruntime-java skorları), `SiteProfileTest`
  (200 satırda 4 sinyal ve birleşik skor) Python çıktısıyla aynı olmalı.
- Feature tanımı değişirse `FEATURE_VERSION` / `HttpFeatures.VERSION`, profil biçimi değişirse `PROFILE_VERSION` artırılır;
  eski sürümle eğitilmiş model reddedilir.

## Bilinen sınırlar

- VDS'te `ngram_unseen` sinyalinin z tavanı (16,8) eşiğe (13,9) yakın: normal trafikte de tamamen görülmemiş istekler var.
  V2 fikri: görülmemiş 3-gram **sayısı** sinyali.
- `length` sinyalinde eğitimde varyansı 0 olan parametrede her sapma tavana çıkar; varyans tabanı eklenmeli.
- Profil budaması (gizlilik için az görülen 3-gram'ları atmak) denendi: tespiti öldürdüğü için (%31 → %0,03) geri alındı.
