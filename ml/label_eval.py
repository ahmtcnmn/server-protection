"""Yapay zekâ etiketlerinin değerlendirmesi (Madde 11 adım 5b).

1) CSIC sınavı: etiketleyicinin cevapları (csic_labels.json) gerçek etiketlerle (csic_truth.json) karşılaştırılır:
   doğruluk, saldırıda precision/recall, normal istekleri yanlışlıkla 'attack' deme oranı, 'unsure' oranı.
2) VDS adayları: vds-iforest'ın işaretleyip regex'in yakalamadığı isteklerin etiket dağılımı (ML'in yeni
   bulduklarının kaçı saldırı) ve temiz trafikteki alarmların (olası yanlış alarm) etiketleri.
"""
import collections
import json
from pathlib import Path

D = Path(__file__).resolve().parent / "data/label"


def load(name):
    return json.loads((D / name).read_text(encoding="utf-8"))


def csic():
    truth = {int(k): v for k, v in load("csic_truth.json").items()}
    labels = {x["id"]: x for x in load("csic_labels.json")}
    missing = set(truth) - set(labels)
    cm = collections.Counter()
    for i, t in truth.items():
        p = labels.get(i, {}).get("label", "unsure")
        cm[(t, p)] += 1
    tp, fn_ = cm[("attack", "attack")], cm[("attack", "normal")]
    fp, tn = cm[("normal", "attack")], cm[("normal", "normal")]
    unsure = cm[("attack", "unsure")] + cm[("normal", "unsure")]
    decided = tp + fn_ + fp + tn
    prec = tp / (tp + fp) if tp + fp else 0
    rec = tp / (tp + cm[("attack", "normal")] + cm[("attack", "unsure")])
    print(f"CSIC sınavı ({len(truth)} istek; eksik cevap {len(missing)}):")
    print(f"  karışıklık: {dict(cm)}")
    print(f"  karar verilenlerde doğruluk {(tp + tn) / decided:.1%} ({decided} istek) | 'unsure' {unsure}")
    print(f"  saldırı: precision {prec:.1%}, recall {rec:.1%} (unsure kaçırılmış sayılır)")
    print(f"  normal isteğe 'attack' deme: {fp}/{cm[('normal', 'attack')] + cm[('normal', 'normal')] + cm[('normal', 'unsure')]}")
    wrong = [(i, truth[i], labels[i]) for i in truth if i in labels and labels[i]["label"] not in ("unsure", truth[i])]
    items = {x["id"]: x for x in load("csic_items.json")}
    print("  yanlış örnekler (ilk 8):")
    for i, t, l in wrong[:8]:
        print(f"    gerçek {t:6} → {l['label']:6} ({l.get('type')}) {items[i]['method']} {items[i]['url'][:80]} "
              f"{('| ' + items[i]['body'][:40]) if items[i]['body'] else ''} — {l.get('reason')}")


def vds():
    groups = {int(k): v for k, v in load("vds_groups.json").items()}
    labels = {x["id"]: x for x in load("vds_labels.json")}
    items = {x["id"]: x for x in load("vds_items.json")}
    by = collections.Counter((groups[i]["group"], labels.get(i, {}).get("label", "yok")) for i in groups)
    types = collections.Counter(labels[i].get("type") for i in labels if labels[i]["label"] == "attack")
    print(f"\nVDS adayları ({len(groups)} tekil istek; ML işaretledi, regex yakalamadı):")
    print(f"  grup × etiket: {dict(by)}")
    print(f"  saldırı türleri: {dict(types)}")
    for g in ("test_normal", "test_suspicious"):
        print(f"  [{g}]")
        for i in sorted(groups, key=lambda k: groups[k]["score"]):
            if groups[i]["group"] != g:
                continue
            l = labels.get(i, {})
            x = items[i]
            print(f"    {l.get('label', '?'):6} {str(l.get('type')):12} skor {groups[i]['score']:+.3f} {x['method']} {x['status']} "
                  f"{x['url'][:70]} — {l.get('reason', '')}")


if __name__ == "__main__":
    csic()
    vds()
