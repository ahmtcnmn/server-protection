"""Tez ölçümü (Madde 11 adım 4): CSIC 2010 test isteklerinde regex ile regex + ML karşılaştırması, Agent Replay'iyle.

- Veri: CSIC normalTrafficTest + anomalousTrafficTest (eval/download.sh), POST gövdeleri dahil. Her istek canlıdaki
  gövdeli log biçiminde (sentinel_body, escape=json) bir nginx satırı olur; etiket normal/attack.
- Bölme: sabit tohumla %30 dev / %70 test (etiket katmanlı). Eşik seçimi YALNIZ dev; test bir kez.
- Her satıra ayrı IP: bir ban diğer satırları engellemesin (satır bazında tespit ölçülür).
- Çalıştırmalar: (1) repo rules/ (regex); (2) rules/ + csic-iforest modeli + 'anomaly-eval' kuralı (block, eşik 1,
  kovasız: tespit gücü ölçülür; kova canlıda politika katmanıdır). Eşik adayları EĞİTİM skor yüzdelikleri
  (ml/data/models/csic-iforest.json thresholdPercentiles).

Kullanım:
  ml/.venv/bin/python ml/eval_csic.py dev            # eşik adaylarını dev'de karşılaştırır
  ml/.venv/bin/python ml/eval_csic.py test p1        # seçilen eşikle test bölümü (bir kez)
"""
import json
import random
import shutil
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
sys.path.insert(0, str(HERE))
import csic  # noqa: E402

SEED = 163
DEV_RATIO = 0.30
WORK = HERE / "data/eval"
JAR = ROOT / "agent/target/agent-0.0.1-SNAPSHOT.jar"
MODELS = HERE / "data/models"


def esc(s: str) -> str:
    return s.replace("\\", "\\\\").replace('"', '\\"')


def build_split(split: str):
    rows = [(m, u, b, "normal") for m, u, b in csic.read(ROOT / "eval/data/csic_normalTrafficTest.txt")]
    rows += [(m, u, b, "attack") for m, u, b in csic.read(ROOT / "eval/data/csic_anomalousTrafficTest.txt")]
    rng = random.Random(SEED)
    out = []
    for label in ("normal", "attack"):
        group = [r for r in rows if r[3] == label]
        rng.shuffle(group)
        n_dev = round(len(group) * DEV_RATIO)
        out += group[:n_dev] if split == "dev" else group[n_dev:]
    rng.shuffle(out)
    WORK.mkdir(parents=True, exist_ok=True)
    log, lab = WORK / f"{split}.log", WORK / f"{split}.labels"
    with open(log, "w", encoding="utf-8") as f, open(lab, "w", encoding="utf-8") as g:
        for i, (m, u, b, label) in enumerate(out, 1):
            ip = f"10.{(i >> 16) & 255}.{(i >> 8) & 255}.{i & 255}"
            hh, mm, ss = (i // 3600) % 24, (i // 60) % 60, i % 60
            f.write(f'{ip} - - [24/Dec/2026:{hh:02d}:{mm:02d}:{ss:02d} +0000] "{m} {esc(u)} HTTP/1.1" 200 512 '
                    f'"-" "Mozilla/5.0" "{esc(b) if b else "-"}"\n')
            g.write(f"{i}\t{label}\n")
    return log, lab, sum(1 for r in out if r[3] == "attack"), len(out)


def rules_dir(name: str, model=None, threshold=None) -> Path:
    d = WORK / name
    if d.exists():
        shutil.rmtree(d)
    shutil.copytree(ROOT / "rules", d, ignore=shutil.ignore_patterns("tests"))
    if model is not None:
        (d / "models").mkdir(exist_ok=True)
        for f in MODELS.glob(f"{model}*"):
            if f.name in (f"{model}.onnx", f"{model}.json", f"{model}-profile.json"):
                shutil.copy(f, d / "models" / f.name)
        (d / "detectors/anomaly-eval.yaml").write_text(
            "name: anomaly-eval\ndescription: ölçüm (kovasız)\neventType: ANOMALY\nseverity: 3\n"
            "parsers: [nginx-access-body, nginx-access]\n"
            f"model: {{ name: {model}, threshold: {threshold!r} }}\n"
            "action: { mode: block, threshold: 1, window: 60s }\n", encoding="utf-8")
    return d


def replay(log: Path, lab: Path, rules: Path) -> dict:
    report = WORK / f"report-{rules.name}-{log.stem}.json"
    p = subprocess.run(["java", "-jar", str(JAR), "--replay", str(log), "--labels", str(lab), "--rules", str(rules),
                        "--report", str(report)], capture_output=True, text=True)
    if p.returncode != 0:
        sys.exit(p.stdout + p.stderr)
    r = json.loads(report.read_text(encoding="utf-8"))
    if any(s.startswith("MODEL:") for s in r.get("parseErrorSamples", [])):
        sys.exit("model yüklenemedi: " + str(r["parseErrorSamples"]))
    return r


def row(name, r, total_attack, total):
    t = r["labeled"]["threshold"]
    fpr = t["fp"] / max(1, t["fp"] + t["tn"])
    print(f"  {name:28} TP {t['tp']:6} FP {t['fp']:5} FN {t['fn']:6} | P {t['precision']:.3f} R {t['recall']:.3f} "
          f"F1 {t['f1']:.3f} | yanlış alarm oranı {fpr:.2%}")
    return t


def main():
    """Karşılaştırma: regex | regex + v1 (csic-iforest, eşik p1) | regex + v2 (csic-combo, birleşik skor; dev'de p99,5
    ve p99,9, testte yalnız p99,9 = eğitimde seçilen). Kullanım: eval_csic.py dev | eval_csic.py test"""
    split = sys.argv[1] if len(sys.argv) > 1 else "dev"
    if not JAR.exists():
        sys.exit("Agent jar yok: cd agent && ./mvnw -q package -DskipTests")
    v1 = json.loads((MODELS / "csic-iforest.json").read_text(encoding="utf-8"))["thresholdPercentiles"]
    v2 = json.loads((MODELS / "csic-combo.json").read_text(encoding="utf-8"))["thresholdPercentiles"]
    log, lab, n_attack, n = build_split(split)
    print(f"CSIC {split}: {n} istek ({n_attack} saldırı, {n - n_attack} normal)")
    base = row("regex (rules/)", replay(log, lab, rules_dir("regex")), n_attack, n)
    runs = [("v1", "csic-iforest", "p1", v1["p1"])]
    runs += [("v2", "csic-combo", k, v2[k]) for k in (("p99.5", "p99.9") if split == "dev" else ("p99.9",))]
    for tag, model, k, thr in runs:
        r = replay(log, lab, rules_dir(f"{tag}-{k}", model, round(thr, 6)))
        t = row(f"regex + {tag} (eşik {k}={thr:+.4f})", r, n_attack, n)
        print(f"      ML'in kattığı: +{t['tp'] - base['tp']} saldırı (+{(t['tp'] - base['tp']) / n_attack:.1%} yakalama), "
              f"+{t['fp'] - base['fp']} yanlış alarm")


if __name__ == "__main__":
    main()
