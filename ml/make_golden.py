"""Python↔Java feature aynılığı için altın dosyayı üretir (Madde 11).

Çıktı: engine/src/test/resources/ml/golden-features.tsv — method, url ve 20 feature (float32). Java'daki
HttpFeaturesTest aynı satırlar için aynı sayıları üretmek zorunda. Örnekler eval/data/sqli_set.tsv'den (CSIC 2010 ve
HttpParamsDataset, MIT) sabit tohumla seçilir + köşe durumları. VDS verisi KULLANILMAZ (dosya repoya girer).

Çalıştırma: ml/.venv/bin/python ml/make_golden.py   (önce: eval/run_sqli_eval.sh veriyi indirip seti kurar)
"""
import csv
import random
import struct
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
sys.path.insert(0, str(HERE))
from features import FEATURE_VERSION, FEATURES, features  # noqa: E402

SEED = 11
OUT = ROOT / "engine/src/test/resources/ml/golden-features.tsv"

EDGE = [
    ("GET", "/"),
    ("GET", ""),
    ("GET", "/index.php?"),
    ("GET", "/a//b///c.css?v=1"),
    ("GET", "/x?a=%zz&b=%4&c=%"),                  # geçersiz % kodlamaları
    ("GET", "/x?a=%00%0a%7f%ff"),                  # kontrol ve yüksek baytlar
    ("GET", "/arama?q=%C3%A7i%C4%9Fd%C3%B6ner"),   # UTF-8 Türkçe
    ("GET", "/arama?q=çiğdöner"),                  # kodlanmamış UTF-8
    ("GET", "/x?q=a+b+c&r=1+1"),                   # + → boşluk
    ("GET", "/x?a=1&&b=&c"),                       # boş parametreler
    ("POST", "/wp-admin/admin-ajax.php"),
    ("HEAD", "/robots.txt"),
    ("PUT", "/api/v1/items/42"),
    ("get", "/LowerMethod.JSP"),
    ("GET", "/x?id=1'--+-&b=<script>alert(1)</script>"),
    ("GET", "/x?q=----#/*/*"),
    ("GET", "/%2e%2e/%2e%2e/etc/passwd"),
    ("GET", "/file.tar.gz"),
    ("GET", "/dir.with.dots/"),
    ("GET", "/x?a=" + "A" * 300),
]


def f32(x: float) -> float:
    return struct.unpack("f", struct.pack("f", x))[0]


def main():
    rows = list(csv.DictReader(open(ROOT / "eval/data/sqli_set.tsv", encoding="utf-8"), delimiter="\t",
                               quoting=csv.QUOTE_NONE))
    rng = random.Random(SEED)
    by_source = {}
    for r in rows:
        by_source.setdefault(r["source"], []).append(r["url"])
    picks = []
    for source in sorted(by_source):
        urls = by_source[source]
        picks += [("GET", u) for u in rng.sample(urls, min(30, len(urls)))]
    samples = EDGE + picks[: 200 - len(EDGE)]

    OUT.parent.mkdir(parents=True, exist_ok=True)
    with open(OUT, "w", encoding="utf-8", newline="\n") as f:
        f.write(f"# feature_version={FEATURE_VERSION}; ml/make_golden.py ile üretildi, elle düzenlemeyin\n")
        f.write("method\turl\t" + "\t".join(FEATURES) + "\n")
        for method, url in samples:
            vals = [repr(f32(v)) for v in features(method, url)]
            f.write(method + "\t" + url + "\t" + "\t".join(vals) + "\n")
    print(f"{len(samples)} satır → {OUT.relative_to(ROOT)}")

    # ONNX aynılığı: küçük bir test modeli (golden satırlarıyla eğitilir) + onnxruntime'ın Python'da verdiği skorlar.
    # Java OnnxModelTest aynı model ve aynı feature'larla aynı skorları üretmeli.
    import numpy as np
    import onnxruntime as ort
    from skl2onnx import to_onnx
    from sklearn.ensemble import IsolationForest
    X = np.array([features(m, u) for m, u in samples], dtype=np.float32)
    model = IsolationForest(n_estimators=10, max_samples=64, random_state=SEED).fit(X)
    onx = to_onnx(model, X[:1], target_opset={"": 17, "ai.onnx.ml": 3})
    mpath = OUT.parent / "test-iforest.onnx"
    mpath.write_bytes(onx.SerializeToString())
    import hashlib
    import json
    (OUT.parent / "test-iforest.json").write_text(json.dumps({
        "name": "test-iforest", "featureVersion": FEATURE_VERSION,
        "sha256": hashlib.sha256(mpath.read_bytes()).hexdigest(),
        "note": "yalnız test: golden-features.tsv satırlarıyla eğitilmiş küçük model"}, indent=2) + "\n", encoding="utf-8")
    sess = ort.InferenceSession(str(mpath))
    scores = np.asarray(sess.run(None, {sess.get_inputs()[0].name: X})[1]).ravel()
    with open(OUT.parent / "golden-scores.tsv", "w", encoding="utf-8", newline="\n") as f:
        f.write("# test-iforest.onnx ile onnxruntime (Python) skorları; satırlar golden-features.tsv ile aynı sırada\n")
        for v in scores:
            f.write(repr(float(v)) + "\n")
    print(f"test modeli {mpath.stat().st_size // 1024} KB, {len(scores)} skor")

    # v2 birleşik skor aynılığı: aynı test modeli + golden satırlarının ilk yarısından küçük bir site profili.
    # Java SiteProfileTest 4 sinyali ve birleşik skoru (ve onu veren sinyali) aynı üretmeli.
    import profile as prof
    p = prof.build([(m, u, "") for m, u in samples[:100]], min_count=1)
    sig = np.array([prof.signals(p, m, u, "", sc) for (m, u), sc in zip(samples, scores)])
    p["signals"] = prof.SIGNALS
    p["z"] = {n: [float(sig[:, i].mean()), float(sig[:, i].std() or 1.0)] for i, n in enumerate(prof.SIGNALS)}
    comb = [prof.combined(p, row) for row in sig]
    p["threshold"] = float(np.percentile([c[0] for c in comb], 90))
    ppath = OUT.parent / "test-combo-profile.json"
    ppath.write_text(json.dumps(p, separators=(",", ":")), encoding="utf-8")
    (OUT.parent / "test-combo.onnx").write_bytes(mpath.read_bytes())
    (OUT.parent / "test-combo.json").write_text(json.dumps({
        "name": "test-combo", "featureVersion": FEATURE_VERSION, "scoreType": "combined-v1", "threshold": p["threshold"],
        "sha256": hashlib.sha256(mpath.read_bytes()).hexdigest(),
        "profile": {"file": ppath.name, "sha256": hashlib.sha256(ppath.read_bytes()).hexdigest(), "version": prof.PROFILE_VERSION},
        "note": "yalnız test: test-iforest modeli + golden satırlarından küçük site profili"}, indent=2) + "\n", encoding="utf-8")
    with open(OUT.parent / "golden-combined.tsv", "w", encoding="utf-8", newline="\n") as f:
        f.write("# test-combo ile: " + "\t".join(prof.SIGNALS) + "\tcombined\tsignal; satırlar golden-features.tsv sırasında\n")
        for row, (c, n) in zip(sig, comb):
            f.write("\t".join(repr(float(x)) for x in row) + "\t" + repr(float(c)) + "\t" + n + "\n")
    print(f"test-combo profili {ppath.stat().st_size // 1024} KB, eşik {p['threshold']:.3f}")


if __name__ == "__main__":
    main()
