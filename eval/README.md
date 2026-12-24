# eval/ — Tespit kurallarının bağımsız değerlendirmesi

`rules/` altındaki SQLi kurallarını, kurallar yazılırken görülmemiş açık veri setleriyle ölçer (yol haritası Madde 16.3).
Ölçüm, Agent'ın kullandığı motorla (`engine`) ve aynı parser sırasıyla yapılır: sonuç Agent'ın canlıda vereceği kararla aynıdır.

## Çalıştırma

```bash
cd engine && ./mvnw -q install      # engine değiştiyse
cd ../eval && ./run_sqli_eval.sh    # dev bölümü (varsayılan)
./run_sqli_eval.sh task2            # Task 2'nin elle yazılmış 30+30 seti (dosya varsa)
./run_sqli_eval.sh test             # KİLİTLİ bölüm: yalnız kural çalışması bittiğinde, bir kez
```

İlk çalıştırmada `download.sh` verileri `eval/data/` altına indirir ve SHA-256 ile doğrular. Veri ve sonuçlar repoya girmez.

## Veri

| Kaynak | Lisans | Ne için |
|---|---|---|
| [HttpParamsDataset](https://github.com/Morzeux/HttpParamsDataset) (commit `926670a`) | MIT | 10.852 SQLi (sqlmap), 19.304 normal parametre değeri, 911 başka saldırı (XSS, cmdi, path traversal) |
| CSIC 2010 `normalTrafficTest` ([4TU.ResearchData paketi](https://data.4tu.nl/datasets/ae5d2dd8-20c7-46ec-a1da-d97a8122343f)) | MIT | Gerçekçi normal istek yolları (yanlış alarm ölçümü) |
| CSIC 2010 `anomalousTrafficTest` (aynı paket) | MIT | Türü etiketsiz saldırılar; yalnız bilgi, metriklere girmez |

- Parametre değerleri `/index.php?id=<URL-encode edilmiş değer>` biçiminde istek yoluna konur.
- CSIC'ten yalnız istek satırındaki yol alınır. nginx access log'una POST gövdesi düşmez ve SQLi kuralları yalnız `url` alanına bakar.
- Aynı URL bir kaynakta bir kez sayılır.
- CSIC `normalTrafficTraining` bilerek kullanılmaz. Bu dosya ML eğitimine (Madde 11) ayrıldı.

## Bölme

Sabit tohumla (163), etiket ve kaynak katmanlarına göre: **%30 dev**, **%70 test**.

- Kural düzeltmeleri (16.1) yalnız dev bölümüne ve onun çalışma listelerine bakılarak yapılır: `data/results/dev_missed_sqli.tsv`, `dev_false_positives.tsv`.
- Test bölümü en sonda bir kez ölçülür. Kurallar test sonucuna göre yeniden ayarlanırsa test sonucu bağımsız ölçüm olmaktan çıkar.

## Modlar

- **anında**: SQL_INJECTION türünde, `block` ve eşiği 1 olan kurallar (bugün `sqli-strong`). Tek istekte ban.
- **eşikli**: tüm SQL_INJECTION + `block` kurallar (`sqli-comment` gibi eşikli olanlar dahil). Set tek isteklerden oluştuğu için bu mod üst sınır olarak okunmalı.

## Sınırlar

- SQLi örneklerinin tamamı sqlmap üretimi. Elle yazılmış ve kodlama (encoding) ile gizlenmiş saldırılar az temsil ediliyor; bu yüzden Task 2 seti ayrıca raporlanır.
- Normal istekler tek bir uygulamadan geliyor (CSIC'in İspanyolca e-ticaret sitesi). Yanlış alarm oranı gerçek trafikte daha yüksek olabilir: Task 2'deki zor örneklerde eşikli modda 30 normal istekten 5'i alarm verdi.
