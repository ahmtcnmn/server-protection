#!/usr/bin/env python3
"""SqliEval.java çıktısından SQLi tespit metriklerini hesaplar (Madde 16.3).

İki mod:
  anında     yalnız SQL_INJECTION + block + eşik 1 kurallar (tek istekte ban; bugün sqli-strong)
  eşikli     tüm SQL_INJECTION + block kurallar (sqli-comment gibi eşikli olanlar dahil; aynı IP'den
             eşik kadar istek gelirse ban). Tek istekli bir sette üst sınır gibi okunmalı.
Pozitif = sqli; negatif = benign. 'other' (XSS/cmdi/path traversal) ve 'info' (CSIC anomalous) ayrı raporlanır.

Test bölümü kilitlidir: yalnız --split test açıkça verilince hesaplanır. 16.1 sırasında yalnız dev kullanılır.
Dev bölümünde kaçırılan ve yanlış alarm veren örnekler data/results/ altına yazılır (16.1 için çalışma listesi).
"""
import argparse
import collections
import csv
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
DATA = HERE / "data"


def load(set_path, out_path):
    rules, hits = {}, collections.defaultdict(list)
    with open(out_path, encoding="utf-8") as f:
        for line in f:
            p = line.rstrip("\n").split("\t")
            if p[0] == "#RULE":
                rules[p[1]] = {"eventType": p[2], "mode": p[3], "threshold": int(p[4])}
            elif p[1] not in ("NONE", "PARSE_ERROR"):
                hits[p[0]].append((p[1], p[2] if len(p) > 2 else ""))
            elif p[1] == "PARSE_ERROR":
                hits[p[0]].append(("PARSE_ERROR", ""))
    with open(set_path, encoding="utf-8", newline="") as f:
        rows = list(csv.DictReader(f, delimiter="\t", quoting=csv.QUOTE_NONE))
    return rules, hits, rows


def prf(tp, fp, fn):
    p = tp / (tp + fp) if tp + fp else 0.0
    r = tp / (tp + fn) if tp + fn else 0.0
    f1 = 2 * p * r / (p + r) if p + r else 0.0
    return p, r, f1


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--split", default="dev", choices=["dev", "test", "task2"])
    ap.add_argument("--set", default=str(DATA / "sqli_set.tsv"))
    ap.add_argument("--out", default=str(DATA / "results" / "sqli_eval_out.tsv"))
    args = ap.parse_args()

    rules, hits, rows = load(args.set, args.out)
    sqli_rules = {n for n, r in rules.items() if r["eventType"] == "SQL_INJECTION" and r["mode"] == "BLOCK"}
    instant = {n for n in sqli_rules if rules[n]["threshold"] == 1}
    modes = {"anında": instant, "eşikli": sqli_rules}

    rows = [r for r in rows if r["split"] == args.split]
    parse_errors = sum(1 for r in rows if any(h[0] == "PARSE_ERROR" for h in hits.get(r["id"], [])))

    print(f"Bölüm: {args.split}  ({len(rows)} satır, ayrışmayan {parse_errors})")
    print("Kurallar: anında = " + ", ".join(sorted(instant)) + " | eşikli = " + ", ".join(sorted(sqli_rules)))
    print()
    print(f"{'mod':8} {'TP':>6} {'FP':>6} {'FN':>6} {'TN':>7} {'P':>6} {'R':>6} {'F1':>6}")
    flagged = {}
    for mode, names in modes.items():
        flagged[mode] = {r["id"] for r in rows if any(h[0] in names for h in hits.get(r["id"], []))}
        tp = sum(1 for r in rows if r["label"] == "sqli" and r["id"] in flagged[mode])
        fn = sum(1 for r in rows if r["label"] == "sqli" and r["id"] not in flagged[mode])
        fp = sum(1 for r in rows if r["label"] == "benign" and r["id"] in flagged[mode])
        tn = sum(1 for r in rows if r["label"] == "benign" and r["id"] not in flagged[mode])
        p, rc, f1 = prf(tp, fp, fn)
        print(f"{mode:8} {tp:6} {fp:6} {fn:6} {tn:7} {p:6.3f} {rc:6.3f} {f1:6.3f}")

    print()
    print("Kaynak bazında işaretlenen (anında / eşikli / toplam):")
    by_src = collections.defaultdict(list)
    for r in rows:
        by_src[(r["label"], r["source"])].append(r["id"])
    for (label, src), ids in sorted(by_src.items()):
        a = sum(1 for i in ids if i in flagged["anında"])
        e = sum(1 for i in ids if i in flagged["eşikli"])
        print(f"  {label:6} {src:26} {a:6} / {e:6} / {len(ids):6}  ({100 * e / len(ids):5.1f}%)")

    if args.split == "dev":
        res = DATA / "results"
        res.mkdir(exist_ok=True)
        with open(res / "dev_missed_sqli.tsv", "w", encoding="utf-8") as f:
            f.write("id\tsource\teşikli_yakaladı\turl\n")
            for r in rows:
                if r["label"] == "sqli" and r["id"] not in flagged["anında"]:
                    f.write(f"{r['id']}\t{r['source']}\t{r['id'] in flagged['eşikli']}\t{r['url']}\n")
        with open(res / "dev_false_positives.tsv", "w", encoding="utf-8") as f:
            f.write("id\tsource\tkural\tdesen\turl\n")
            for r in rows:
                if r["label"] in ("benign", "other") and r["id"] in flagged["eşikli"]:
                    for rule, pat in hits[r["id"]]:
                        f.write(f"{r['id']}\t{r['source']}\t{rule}\t{pat}\t{r['url']}\n")
        print()
        print(f"Çalışma listeleri: {res / 'dev_missed_sqli.tsv'}, {res / 'dev_false_positives.tsv'}")


if __name__ == "__main__":
    sys.exit(main())
