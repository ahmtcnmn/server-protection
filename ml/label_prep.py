"""Yapay zekâ etiketleyicisine gidecek paketler (Madde 11 adım 5b). Hepsi mask.py'den geçer; IP/UA yok.

csic_items.json : CSIC test dosyalarından etiketi bilinen 100 normal + 100 saldırı (doğruluk sınavı);
                  gerçek etiketler csic_truth.json'da (etiketleyiciye GİTMEZ).
vds_items.json  : VDS son 30 gün, vds-iforest'ın eşik p1 altında skor verdiği VE hiçbir regex kuralına takılmayan
                  istekler (ML'in "yeni bulduğu" adaylar); grup bilgisi vds_groups.json'da (gitmez).
"""
import csv
import json
import random
import sys
from pathlib import Path

import numpy as np
import onnxruntime as ort

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
sys.path.insert(0, str(HERE))
import csic  # noqa: E402
from features import features, request  # noqa: E402
from mask import mask_body, mask_url  # noqa: E402

OUT = HERE / "data/label"
SEED = 7


def item(i, method, url, body, status):
    return {"id": i, "method": method, "url": mask_url(url), "body": mask_body(body), "status": status}


def csic_pack():
    rng = random.Random(SEED)
    normal = rng.sample(csic.read(ROOT / "eval/data/csic_normalTrafficTest.txt"), 100)
    attack = rng.sample(csic.read(ROOT / "eval/data/csic_anomalousTrafficTest.txt"), 100)
    rows = [(r, "normal") for r in normal] + [(r, "attack") for r in attack]
    rng.shuffle(rows)
    items, truth = [], {}
    for i, ((m, u, b), lab) in enumerate(rows, 1):
        items.append(item(i, m, u, b, 200))
        truth[i] = lab
    return items, truth


def vds_pack():
    meta = json.loads((HERE / "data/models/vds-iforest.json").read_text(encoding="utf-8"))
    thr = meta["thresholdPercentiles"]["p1"]
    sess = ort.InferenceSession(str(HERE / "data/models/vds-iforest.onnx"))
    cands = []
    for group in ("test_normal", "test_suspicious"):
        with open(HERE / f"data/vds/{group}.tsv", encoding="utf-8", newline="") as f:
            rows = [r for r in csv.DictReader(f, delimiter="\t", quoting=csv.QUOTE_NONE, escapechar="\\") if not r["rules"]]
        X = np.array([features(r["method"], request(r["url"], r["body"])) for r in rows], dtype=np.float32)
        s = np.asarray(sess.run(None, {sess.get_inputs()[0].name: X})[1]).ravel()
        for r, sc in zip(rows, s):
            if sc < thr:
                cands.append((group, float(sc), r))
    seen, items, groups = set(), [], {}
    rng = random.Random(SEED)
    rng.shuffle(cands)
    cands.sort(key=lambda c: c[0] != "test_normal")  # önce temiz trafikteki alarmlar (olası yanlış alarm)
    for group, sc, r in cands:
        key = (r["method"], mask_url(r["url"]))
        if key in seen:
            continue
        seen.add(key)
        i = len(items) + 1
        items.append(item(i, r["method"], r["url"], r["body"], int(r["status"])))
        groups[i] = {"group": group, "score": round(sc, 4)}
        if len(items) >= 150:
            break
    return items, groups, thr, len(cands)


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    items, truth = csic_pack()
    (OUT / "csic_items.json").write_text(json.dumps(items, ensure_ascii=False, indent=0), encoding="utf-8")
    (OUT / "csic_truth.json").write_text(json.dumps(truth), encoding="utf-8")
    vitems, groups, thr, n = vds_pack()
    (OUT / "vds_items.json").write_text(json.dumps(vitems, ensure_ascii=False, indent=0), encoding="utf-8")
    (OUT / "vds_groups.json").write_text(json.dumps(groups), encoding="utf-8")
    g = {}
    for v in groups.values():
        g[v["group"]] = g.get(v["group"], 0) + 1
    print(f"CSIC sınav paketi: {len(items)} | VDS adayları: eşik p1={thr:+.4f}, kurala takılmayan ve işaretlenen {n} istek, "
          f"tekilleştirilmiş paket {len(vitems)} {g}")


if __name__ == "__main__":
    main()
