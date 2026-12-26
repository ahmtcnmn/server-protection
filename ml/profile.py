"""Site profili ve birleşik skor (Madde 11, feature zenginleştirme v2). Java karşılığı: engine/.../ml/SiteProfile.java —
İKİSİ BİREBİR AYNI OLMALI (engine'deki SiteProfileTest altın dosyayla doğrular).

Profil yalnız normal trafikten öğrenilir:
  - karakter 3-gram sıklıkları (isteğin bayt dizisi: request() + decode())
  - şablonlanmış yol + parametre adı başına değer uzunluğu ortalaması ve varyansı (Kruegel & Vigna, uzunluk modeli)
Dört sinyal (hepsi büyük = anormal):
  iforest      : -IF skoru (ONNX 'scores' = sklearn decision_function)
  ngram_mean   : -ortalama log((sayı+1)/(toplam+sözlük))
  ngram_unseen : eğitimde hiç görülmemiş 3-gram oranı
  length       : max_param -ln(min(1, varyans / (uzunluk-ortalama)^2))   (Chebyshev üst sınırı; sapma 0 → 0)
Birleşik skor = sinyallerin z-skorlarının en büyüğü (z katsayıları eğitimin ayrılmış yarısından). Anomali = skor > eşik.
Yol şablonlama: sayı, 8+ hex, uuid ve 20+ karakterlik token parçaları {x} olur (/vehicles/8 → /vehicles/{x}).
"""
import collections
import math
import re

import numpy as np

from features import decode, request

PROFILE_VERSION = 1
# Budama (5d, denendi ve REDDEDİLDİ): bu sayıdan az görülen 3-gram'lar ve yol+parametre çiftleri profile girmez.
# Amaç gizlilikti (tek ziyaretçiden gelen nadir 3-gram'lar). VDS'te minCount 2 ve 3, normal isteklerin "görülmemiş"
# oranını büyütüp ngram_unseen sinyalini etkisiz bıraktı (şüpheli trafikte işaretleme %31 → %0,03). Bu yüzden 1;
# site profili sunucuya ait veri sayılır ve public repoya konmaz (bkz. RoadMap Madde 11, 5d).
MIN_COUNT = 1
SIGNALS = ["iforest", "ngram_mean", "ngram_unseen", "length"]
SEG = re.compile(r"^(\d+|[0-9a-fA-F]{8,}|[0-9a-fA-F-]{36}|[A-Za-z0-9_-]{20,})$", re.ASCII)


def template(path: str) -> str:
    return "/".join("{x}" if SEG.match(s) else s for s in path.split("/"))


def split(req: str):
    """(şablonlanmış yol, [(parametre adı, değer baytları)]) — sorgu ve gövde birleşik (request())."""
    raw = req.encode("utf-8")
    path, _, qs = raw.partition(b"?")
    params = []
    for part in qs.split(b"&"):
        if not part:
            continue
        k, _, v = part.partition(b"=")
        params.append((decode(k).decode("latin-1"), decode(v)))
    return template(decode(path).decode("latin-1")), params


def build(reqs, min_count=MIN_COUNT):
    """reqs: [(method, url, body)] → profil sözlüğü (z ve eşik sonra eklenir)."""
    tri = collections.Counter()
    lengths = collections.defaultdict(list)
    for _m, u, b in reqs:
        r = request(u, b)
        d = decode(r.encode("utf-8"))
        for i in range(len(d) - 2):
            tri[d[i:i + 3].hex()] += 1
        path, params = split(r)
        for k, v in params:
            lengths[path + "\t" + k].append(len(v))
    tri = {k: v for k, v in tri.items() if v >= min_count}
    total = sum(tri.values())
    return {
        "version": PROFILE_VERSION,
        "total": total,
        "vocab": len(tri) + 1,
        "minCount": min_count,
        "trigrams": dict(sorted(tri.items())),
        "lengths": {k: [float(np.mean(v)), float(np.var(v))] for k, v in sorted(lengths.items()) if len(v) >= min_count},
    }


def signals(p, method, url, body, if_score):
    r = request(url, body)
    d = decode(r.encode("utf-8"))
    tri, denom = p["trigrams"], p["total"] + p["vocab"]
    if len(d) < 3:
        ng_mean, ng_unseen = 0.0, 0.0
    else:
        lps, unseen = [], 0
        for i in range(len(d) - 2):
            c = tri.get(d[i:i + 3].hex(), 0)
            unseen += c == 0
            lps.append(math.log((c + 1) / denom))
        ng_mean, ng_unseen = -sum(lps) / len(lps), unseen / len(lps)
    path, params = split(r)
    length = 0.0
    for k, v in params:
        st = p["lengths"].get(path + "\t" + k)
        if st is None:
            continue
        mean, var = st
        dev = (len(v) - mean) ** 2
        prob = 1.0 if dev == 0 else min(1.0, var / dev)
        length = max(length, -math.log(max(prob, 1e-9)))
    return [-float(if_score), ng_mean, ng_unseen, length]


def combined(p, sig):
    """En büyük z-skor ve onu veren sinyalin adı."""
    best, name = -math.inf, ""
    for s, n in zip(sig, SIGNALS):
        mu, sd = p["z"][n]
        z = (s - mu) / sd
        if z > best:
            best, name = z, n
    return best, name
