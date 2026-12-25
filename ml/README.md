# ml/ — Anomali tespiti modeli (yol haritası Madde 11)

Isolation Forest, HTTP isteklerinin 20 sayısal feature'ı üzerinde **yalnız normal trafikle** eğitilir ve ONNX'e
aktarılır. Agent modeli `onnxruntime-java` ile çalıştırır. Skor scikit-learn `decision_function` ile aynıdır:
**negatif = anormal**.

## Kurulum ve çalıştırma

```bash
uv venv ml/.venv --python python3.12
uv pip install --python ml/.venv/bin/python scikit-learn numpy skl2onnx onnx onnxruntime
ml/download.sh                                  # CSIC 2010 normalTrafficTraining (yalnız eğitim için)
ml/.venv/bin/python ml/train.py csic            # → ml/data/models/csic-iforest.onnx + .json
ml/.venv/bin/python ml/make_golden.py           # feature veya model kodu değişince altın test dosyalarını yeniler
```

`ml/.venv/` ve `ml/data/` repoya girmez.

## Dosyalar

| Dosya | Ne yapar |
|---|---|
| `features.py` | 20 feature. Java karşılığı `engine/.../ml/HttpFeatures.java`; **ikisi birebir aynı olmalı** |
| `csic.py` | CSIC dosyalarını (metod, URL, gövde) olarak okur |
| `train.py` | Eğitim, ONNX'e aktarma, ONNX ile sklearn skorlarının aynılık kontrolü, meta dosyası |
| `make_golden.py` | `engine/src/test/resources/ml/`: altın feature dosyası, küçük test modeli, beklenen skorlar |
| `download.sh` | Eğitim verisini SHA-256 ile doğrulayarak indirir |

## Aynılık (en kritik nokta)

Model Python'da eğitilir, Java'da çalışır; iki taraf aynı isteğe aynı sayıları üretmezse skorlar sessizce bozulur.

- URL karakter değil **bayt** olarak işlenir (`%XX` → bayt, `+` → boşluk, geçersiz `%` olduğu gibi). Java ve Python
  bozuk UTF-8'i farklı karaktere çevirebilir; baytlarda bu belirsizlik yok.
- Gövde varsa sorgu kısmına eklenir (`request()`), POST parametreleri de görülür.
- `HttpFeaturesTest`: 200 satır × 20 feature Python ile aynı. `OnnxModelTest`: Java'nın kendi hesapladığı feature'lar
  ve onnxruntime-java skorları, Python'daki onnxruntime skorlarıyla aynı.
- Feature tanımı değişirse `FEATURE_VERSION` / `HttpFeatures.VERSION` artırılır; eski sürümle eğitilmiş model reddedilir.

## Eşik

Eşik **eğitim verisinin** skor yüzdeliklerinden seçilir (meta dosyasında `thresholdPercentiles`); test verisi eşik
seçiminde kullanılmaz. Feature veya parametre ayarı yapılırken yalnız `eval/`'deki dev bölümüne bakılır.
