"""Isolation Forest eğitimi ve ONNX'e aktarma (Madde 11).

Kullanım:
  ml/.venv/bin/python ml/train.py csic      # tez ölçümü modeli: CSIC normalTrafficTraining (ml/download.sh)

Çıktı ml/data/models/<ad>.onnx ve <ad>.json (meta; sha256 ve featureVersion'ı Manager kural setini yüklerken
doğrular). Canlıya almak için ikisi rules/models/ altına kopyalanır. Skor = ONNX 'scores' = sklearn decision_function:
NEGATİF = anormal (eşik altı). Eşik önerileri EĞİTİM verisinin skor yüzdeliklerinden hesaplanır (test verisi
eşik seçiminde kullanılmaz); ölçüm Replay/eval ile yapılır. Hızlı kontrol için CSIC test dosyalarında AUC yazdırılır.
"""
import json
import sys
import time
from pathlib import Path

import numpy as np
import onnx
import onnxruntime as ort
import sklearn
from skl2onnx import to_onnx
from sklearn.ensemble import IsolationForest
from sklearn.metrics import roc_auc_score

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
sys.path.insert(0, str(HERE))
import csic  # noqa: E402
from features import FEATURE_VERSION, FEATURES, features, request  # noqa: E402

SEED = 42
PARAMS = dict(n_estimators=100, max_samples=256, contamination="auto", random_state=SEED)


def matrix(reqs):
    return np.array([features(m, request(u, b)) for m, u, b in reqs], dtype=np.float32)


def export(model, X, name, meta):
    out = HERE / "data/models"
    out.mkdir(parents=True, exist_ok=True)
    onx = to_onnx(model, X[:1], target_opset={"": 17, "ai.onnx.ml": 3})
    onx.doc_string = f"sentinel {name} feature_version={FEATURE_VERSION}"
    path = out / f"{name}.onnx"
    path.write_bytes(onx.SerializeToString())
    # ONNX skorları sklearn ile aynı mı (dışa aktarma hatası olmasın)
    sess = ort.InferenceSession(str(path))
    on = np.asarray(sess.run(None, {sess.get_inputs()[0].name: X[:2000]})[1]).ravel()
    diff = float(np.max(np.abs(on - model.decision_function(X[:2000]))))
    assert diff < 1e-5, f"ONNX skorları sklearn'den farklı: {diff}"
    import hashlib
    meta.update(onnxFile=path.name, onnxInput=sess.get_inputs()[0].name, onnxScoreOutput="scores",
                onnxSizeBytes=path.stat().st_size, onnxVsSklearnMaxDiff=diff,
                sha256=hashlib.sha256(path.read_bytes()).hexdigest())
    (out / f"{name}.json").write_text(json.dumps(meta, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"→ {path.relative_to(ROOT)} ({path.stat().st_size // 1024} KB), meta {name}.json, ONNX≈sklearn fark {diff:.1e}")


def train_csic():
    data = HERE / "data/csic_normalTrafficTraining.txt"
    if not data.exists():
        sys.exit("veri yok: ml/download.sh")
    t0 = time.time()
    train = csic.read(data)
    X = matrix(train)
    model = IsolationForest(**PARAMS).fit(X)
    s = model.decision_function(X)
    pct = {f"p{p}": float(np.percentile(s, p)) for p in (0.5, 1, 2, 5)}
    print(f"eğitim: {len(train)} istek, {time.time() - t0:.1f} sn; eğitim skor yüzdelikleri {pct}")

    ev = ROOT / "eval/data"
    if (ev / "csic_normalTrafficTest.txt").exists():
        n = matrix(csic.read(ev / "csic_normalTrafficTest.txt"))
        a = matrix(csic.read(ev / "csic_anomalousTrafficTest.txt"))
        sn, sa = model.decision_function(n), model.decision_function(a)
        y = np.r_[np.zeros(len(sn)), np.ones(len(sa))]
        auc = roc_auc_score(y, -np.r_[sn, sa])
        print(f"hızlı kontrol (CSIC test, {len(sn)} normal / {len(sa)} anormal): AUC {auc:.3f}")
        for k, thr in pct.items():
            print(f"  eşik {k}={thr:+.4f}: normalde alarm {np.mean(sn < thr):.1%}, anormalde yakalama {np.mean(sa < thr):.1%}")

    export(model, X, "csic-iforest", {
        "name": "csic-iforest", "featureVersion": FEATURE_VERSION, "features": FEATURES,
        "model": "IsolationForest", "params": {k: v for k, v in PARAMS.items()}, "sklearn": sklearn.__version__,
        "onnx": onnx.__version__, "trainedAt": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        "trainingData": "CSIC 2010 normalTrafficTraining (4TU ae5d2dd8, sha256 d3344377…)", "trainingRows": len(train),
        "score": "decision_function; negatif = anormal; anomali = skor < eşik",
        "thresholdPercentiles": pct,
    })


def read_vds(name):
    import csv as _csv
    with open(HERE / "data/vds" / f"{name}.tsv", encoding="utf-8", newline="") as f:
        return [(r["method"], r["url"], r["body"]) for r in _csv.DictReader(f, delimiter="\t", quoting=_csv.QUOTE_NONE,
                                                                           escapechar="\\")]


def train_vds():
    """Canlı model: VDS'in otomatik ayıklanmış normal trafiği (ml/vds_prep.py; son 30 gün testte, eğitimde yok)."""
    if not (HERE / "data/vds/train.tsv").exists():
        sys.exit("veri yok: ml/vds_prep.py")
    train = read_vds("train")
    X = matrix(train)
    model = IsolationForest(**PARAMS).fit(X)
    s = model.decision_function(X)
    pct = {f"p{p}": float(np.percentile(s, p)) for p in (0.5, 1, 2, 5)}
    print(f"eğitim: {len(train)} istek; eğitim skor yüzdelikleri {pct}")
    tn = matrix(read_vds("test_normal"))
    sn = model.decision_function(tn)
    for k, thr in pct.items():
        print(f"  eşik {k}={thr:+.4f}: son 30 günün temiz trafiğinde ({len(sn)}) alarm {np.mean(sn < thr):.2%}")
    export(model, X, "vds-iforest", {
        "name": "vds-iforest", "featureVersion": FEATURE_VERSION, "features": FEATURES,
        "model": "IsolationForest", "params": {k: v for k, v in PARAMS.items()}, "sklearn": sklearn.__version__,
        "onnx": onnx.__version__, "trainedAt": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        "trainingData": "VDS access log 2026-08-23..2026-11-24, otomatik ayıklanmış normal (ml/vds_prep.py)",
        "trainingRows": len(train), "score": "decision_function; negatif = anormal; anomali = skor < eşik",
        "thresholdPercentiles": pct,
    })


def train_combo(kind):
    """v2 (feature zenginleştirme): IF (20 feature) + site profili (3-gram, yol/parametre uzunluğu), birleşik skor.
    Eğitim verisi ikiye bölünür: profil 1. yarıdan; IF, z katsayıları ve eşik (birleşik skorun p99,9'u) 2. yarıdan."""
    import hashlib
    import random
    import profile as prof
    if kind == "csic":
        data = csic.read(HERE / "data/csic_normalTrafficTraining.txt")
        source = "CSIC 2010 normalTrafficTraining (4TU ae5d2dd8, sha256 d3344377…)"
    else:
        data = read_vds("train")
        source = "VDS access log 2026-08-23..2026-11-24, otomatik ayıklanmış normal (ml/vds_prep.py)"
    rng = random.Random(SEED)
    rng.shuffle(data)
    half = len(data) // 2
    p = prof.build(data[:half])
    fit = data[half:]
    X = matrix(fit)
    model = IsolationForest(**PARAMS).fit(X)
    if_scores = model.decision_function(X)
    S = np.array([prof.signals(p, m, u, b, sc) for (m, u, b), sc in zip(fit, if_scores)])
    p["signals"] = prof.SIGNALS
    p["z"] = {n: [float(S[:, i].mean()), float(S[:, i].std() or 1.0)] for i, n in enumerate(prof.SIGNALS)}
    comb = np.array([prof.combined(p, row)[0] for row in S])
    pct = {f"p{q}": float(np.percentile(comb, q)) for q in (99, 99.5, 99.9)}
    p["threshold"] = pct["p99.9"]
    name = f"{kind}-combo"
    out = HERE / "data/models"
    out.mkdir(parents=True, exist_ok=True)
    ppath = out / f"{name}-profile.json"
    ppath.write_text(json.dumps(p, separators=(",", ":")), encoding="utf-8")
    print(f"{kind} v2: profil {half} istek ({len(p['trigrams'])} 3-gram, {len(p['lengths'])} yol/parametre, "
          f"{ppath.stat().st_size // 1024} KB); IF {len(fit)} istek; eşik p99,9 = {p['threshold']:.4f}; yüzdelikler {pct}")
    export(model, X, name, {
        "name": name, "featureVersion": FEATURE_VERSION, "features": FEATURES, "model": "IsolationForest + site profili",
        "params": {k: v for k, v in PARAMS.items()}, "sklearn": sklearn.__version__, "onnx": onnx.__version__,
        "trainedAt": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()), "trainingData": source,
        "trainingRows": len(data), "scoreType": "combined-v1",
        "score": "max z(iforest, ngram_mean, ngram_unseen, length); anomali = skor > eşik",
        "threshold": p["threshold"], "thresholdPercentiles": pct,
        "profile": {"file": ppath.name, "sha256": hashlib.sha256(ppath.read_bytes()).hexdigest(),
                    "version": prof.PROFILE_VERSION},
    })


if __name__ == "__main__":
    which = sys.argv[1] if len(sys.argv) > 1 else "csic"
    {"csic": train_csic, "vds": train_vds, "csic-combo": lambda: train_combo("csic"),
     "vds-combo": lambda: train_combo("vds")}[which]()
