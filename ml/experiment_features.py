"""Feature zenginleştirme deneyi (Madde 11, araştırma önerisi): YALNIZ Python, YALNIZ CSIC dev bölümü.

Karşılaştırılan feature setleri (hepsi yalnız normal trafikten öğrenir):
  A  base   : bugünkü 20 sayısal feature (features.py)
  B  +ngram : karakter 3-gram nadirliği (eğitimdeki 3-gram sıklıklarına göre ortalama log-olasılık, görülmemiş 3-gram oranı,
              en nadir 3-gram'ın log-olasılığı)
  C  +prof  : Kruegel & Vigna tarzı yol/parametre profili (uzunluk sapması, karakter dağılımı sapması, bilinmeyen parametre
              adı, bilinmeyen yol, az değerli parametrede görülmemiş değer)
  D  +ikisi
Sızıntı önlemi: CSIC normalTrafficTraining ikiye bölünür; profiller/n-gram tablosu 1. yarıdan, Isolation Forest ve eşik
2. yarıdan. Ölçüm eval_csic.py ile aynı dev bölümünde (tohum 163); test bölümüne dokunulmaz.

Kullanım: ml/.venv/bin/python ml/experiment_features.py
"""
import collections
import math
import random
import sys
from pathlib import Path
from urllib.parse import unquote_to_bytes

import numpy as np
from sklearn.ensemble import IsolationForest
from sklearn.metrics import roc_auc_score

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
sys.path.insert(0, str(HERE))
import csic  # noqa: E402
from features import decode, features, request  # noqa: E402

SEED = 42


def split_params(req: str):
    """(yol, [(ad, değer baytları)]) — sorgu + gövde birleşik (request())."""
    raw = req.encode("utf-8")
    path, _, qs = raw.partition(b"?")
    params = []
    for part in qs.split(b"&"):
        if not part:
            continue
        k, _, v = part.partition(b"=")
        params.append((decode(k).decode("latin-1"), decode(v)))
    return decode(path).decode("latin-1"), params


class Profile:
    def __init__(self, reqs):
        self.tri = collections.Counter()
        self.total = 0
        self.paths = collections.Counter()
        self.lengths = collections.defaultdict(list)
        self.chars = collections.defaultdict(collections.Counter)
        self.values = collections.defaultdict(collections.Counter)
        self.names = collections.defaultdict(set)
        for m, u, b in reqs:
            r = request(u, b)
            d = decode(r.encode("utf-8"))
            for i in range(len(d) - 2):
                self.tri[d[i:i + 3]] += 1
                self.total += 1
            path, params = split_params(r)
            self.paths[path] += 1
            for k, v in params:
                key = (path, k)
                self.names[path].add(k)
                self.lengths[key].append(len(v))
                self.chars[key].update(v)
                self.values[key][v] += 1
        self.vocab = len(self.tri) + 1
        self.len_stats = {k: (float(np.mean(v)), float(np.var(v))) for k, v in self.lengths.items()}
        # Kruegel-Vigna 'idealized character distribution': karakter frekanslarının azalan sıralı dağılımı
        self.icd = {}
        for k, c in self.chars.items():
            freqs = sorted(c.values(), reverse=True)
            tot = sum(freqs)
            self.icd[k] = np.array([f / tot for f in freqs[:10]] + [0.0] * max(0, 10 - len(freqs)))

    def ngram(self, d: bytes):
        if len(d) < 3:
            return [0.0, 0.0, 0.0]
        lps, unseen = [], 0
        for i in range(len(d) - 2):
            c = self.tri.get(d[i:i + 3], 0)
            unseen += c == 0
            lps.append(math.log((c + 1) / (self.total + self.vocab)))
        return [float(np.mean(lps)), unseen / len(lps), float(min(lps))]

    def prof(self, r: str):
        path, params = split_params(r)
        unknown_path = 0.0 if path in self.paths else 1.0
        unknown_names = sum(1 for k, _ in params if k not in self.names.get(path, ()))
        len_anom, chi_max, unseen_enum = 0.0, 0.0, 0.0
        for k, v in params:
            key = (path, k)
            if key in self.len_stats:
                mean, var = self.len_stats[key]
                dev = (len(v) - mean) ** 2
                p = 1.0 if dev == 0 else min(1.0, var / dev)  # Chebyshev üst sınırı
                len_anom = max(len_anom, -math.log(max(p, 1e-9)))
                if v:
                    c = collections.Counter(v)
                    freqs = sorted(c.values(), reverse=True)
                    obs = np.array([f / len(v) for f in freqs[:10]] + [0.0] * max(0, 10 - len(freqs)))
                    exp = self.icd[key] * len(v)
                    chi = float(np.sum((obs * len(v) - exp) ** 2 / np.maximum(exp, 1e-9)))
                    chi_max = max(chi_max, math.log1p(chi))
                vals = self.values[key]
                if len(vals) <= 10 and sum(vals.values()) >= 20 and v not in vals:  # numaralandırma benzeri parametre
                    unseen_enum = 1.0
        return [unknown_path, float(unknown_names), len_anom, chi_max, unseen_enum]


def matrix(reqs, prof, which):
    rows = []
    for m, u, b in reqs:
        r = request(u, b)
        f = list(features(m, r))
        if "ngram" in which:
            f += prof.ngram(decode(r.encode("utf-8")))
        if "prof" in which:
            f += prof.prof(r)
        rows.append(f)
    return np.array(rows, dtype=np.float32)


def dev_rows():
    rows = [(m, u, b, "normal") for m, u, b in csic.read(ROOT / "eval/data/csic_normalTrafficTest.txt")]
    rows += [(m, u, b, "attack") for m, u, b in csic.read(ROOT / "eval/data/csic_anomalousTrafficTest.txt")]
    rng = random.Random(163)
    out = []
    for label in ("normal", "attack"):
        group = [r for r in rows if r[3] == label]
        rng.shuffle(group)
        out += group[:round(len(group) * 0.30)]
    return out


def main():
    train = csic.read(HERE / "data/csic_normalTrafficTraining.txt")
    rng = random.Random(SEED)
    rng.shuffle(train)
    half = len(train) // 2
    prof = Profile(train[:half])
    fit = train[half:]
    dev = dev_rows()
    y = np.array([1 if r[3] == "attack" else 0 for r in dev])
    dev_reqs = [(m, u, b) for m, u, b, _ in dev]
    print(f"profil: {half} istek, {len(prof.tri)} farklı 3-gram, {len(prof.paths)} yol, {len(prof.len_stats)} (yol, parametre)")
    print(f"IF eğitimi: {len(fit)} istek | dev: {len(dev)} ({y.sum()} saldırı)")
    print(f"{'set':10} {'boyut':>5} {'AUC':>6} | eşik p1 (eğitimden): {'dev FP':>7} {'yakalama':>9} | dev FP=%1'de yakalama")
    for name, which in [("A base", ()), ("B +ngram", ("ngram",)), ("C +prof", ("prof",)), ("D +ikisi", ("ngram", "prof"))]:
        Xf, Xd = matrix(fit, prof, which), matrix(dev_reqs, prof, which)
        m = IsolationForest(n_estimators=100, max_samples=256, random_state=SEED).fit(Xf)
        thr = np.percentile(m.decision_function(Xf), 1)
        s = m.decision_function(Xd)
        auc = roc_auc_score(y, -s)
        fp = np.mean(s[y == 0] < thr)
        rec = np.mean(s[y == 1] < thr)
        oracle = np.percentile(s[y == 0], 1)
        rec1 = np.mean(s[y == 1] < oracle)
        print(f"{name:10} {Xf.shape[1]:5} {auc:6.3f} | {fp:16.2%} {rec:9.1%} | {rec1:8.1%}")


if __name__ == "__main__":
    main()
