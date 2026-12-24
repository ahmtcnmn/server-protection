#!/usr/bin/env python3
"""SQLi değerlendirme setini kurar (Madde 16.3): data/sqli_set.tsv

Her satır access log'da görüneceği gibi bir istek yoludur (URL-encode edilmiş). Sütunlar:
  id  split  label  source  url
label:
  sqli    SQL injection (HttpParamsDataset sqli; Task 2 'saldiri')
  benign  normal istek (HttpParamsDataset norm, CSIC normalTrafficTest, Task 2 'normal')
  other   SQLi olmayan saldırı (HttpParamsDataset xss/cmdi/path-traversal): SQLi kuralına takılmamalı,
          ama takılırsa yanlış alarm sayılmaz, ayrıca raporlanır
  info    CSIC anomalousTrafficTest: türü etiketsiz saldırılar, yalnız bilgi için (metriklere girmez)
split:
  dev     %30: kural düzeltmeleri (16.1) yalnız buna bakılarak yapılır
  test    %70: kilitli, yalnız en sonda bir kez ölçülür (report.py --split test)
  task2   Task 2'nin elle yazılmış 30+30 seti (süreklilik için; --task2 verilirse)
Bölme sabit tohumla, label+source katmanlarına göre yapılır; aynı girdiyle her seferinde aynı set çıkar.
Aynı URL bir kaynakta birden fazla geçiyorsa bir kez alınır.
"""
import argparse
import csv
import random
import sys
from pathlib import Path
from urllib.parse import quote

HERE = Path(__file__).resolve().parent
DATA = HERE / "data"
SEED = 163
DEV_RATIO = 0.30
# HttpParamsDataset yalnız parametre değeri verir; gerçekçi bir istek yolunun içine konur.
PARAM_TEMPLATE = "/index.php?id={}"


def httpparams():
    rows = []
    with open(DATA / "httpparams_payload_full.csv", encoding="utf-8", errors="replace", newline="") as f:
        for r in csv.DictReader(f):
            t = r["attack_type"]
            label = "sqli" if t == "sqli" else "benign" if t == "norm" else "other"
            # Tarayıcı ve sqlmap değeri URL-encode ederek gönderir; Agent kuralları urlDecode ile çözer.
            rows.append((label, f"httpparams-{t}", PARAM_TEMPLATE.format(quote(r["payload"], safe=""))))
    return rows


def csic(name, label, source):
    """CSIC dosyasındaki her isteğin istek satırındaki yol (host'suz). POST gövdesi alınmaz:
    nginx access log'una yalnız istek satırı düşer ve SQLi kuralları yalnız url alanına bakar."""
    rows = []
    with open(DATA / name, encoding="latin-1") as f:
        for line in f:
            parts = line.rstrip("\r\n").split(" ")
            if len(parts) >= 3 and parts[0] in ("GET", "POST", "PUT") and parts[-1].startswith("HTTP/"):
                url = " ".join(parts[1:-1]).replace("http://localhost:8080", "", 1)
                rows.append((label, source, url))
    return rows


def task2(path):
    rows = []
    for line in Path(path).read_text(encoding="utf-8").splitlines():
        if not line or line.startswith("#"):
            continue
        label, _desc, url = line.split("\t")
        rows.append(("sqli" if label == "saldiri" else "benign", "task2", url))
    return rows


def dedupe(rows):
    seen, out = set(), []
    for r in rows:
        key = (r[1], r[2])
        if key not in seen:
            seen.add(key)
            out.append(r)
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--task2", help="Task 2 istekler.tsv yolu (isteğe bağlı)")
    args = ap.parse_args()

    for name in ("httpparams_payload_full.csv", "csic_normalTrafficTest.txt", "csic_anomalousTrafficTest.txt"):
        if not (DATA / name).exists():
            sys.exit(f"{name} yok: önce ./download.sh")

    base = dedupe(httpparams()
                  + csic("csic_normalTrafficTest.txt", "benign", "csic-normal")
                  + csic("csic_anomalousTrafficTest.txt", "info", "csic-anomalous"))

    rng = random.Random(SEED)
    strata = {}
    for r in base:
        strata.setdefault((r[0], r[1]), []).append(r)
    out = []
    for key in sorted(strata):
        group = strata[key]
        rng.shuffle(group)
        n_dev = round(len(group) * DEV_RATIO)
        out += [("dev",) + r for r in group[:n_dev]] + [("test",) + r for r in group[n_dev:]]
    if args.task2:
        out += [("task2",) + r for r in task2(args.task2)]

    with open(DATA / "sqli_set.tsv", "w", encoding="utf-8", newline="") as f:
        f.write("id\tsplit\tlabel\tsource\turl\n")
        for i, (split, label, source, url) in enumerate(out, 1):
            f.write(f"{i}\t{split}\t{label}\t{source}\t{url}\n")

    counts = {}
    for split, label, source, _ in out:
        counts[(split, label, source)] = counts.get((split, label, source), 0) + 1
    print(f"{len(out)} satır → {DATA / 'sqli_set.tsv'}")
    for k in sorted(counts):
        print("  " + "\t".join(k) + f"\t{counts[k]}")


if __name__ == "__main__":
    main()
