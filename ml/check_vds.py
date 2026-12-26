"""v2 birleşik modelin VDS son 30 gündeki davranışı (Python; Java ile aynı hesap, SiteProfileTest).
Kullanım: check_vds.py <model adı> [eşik]   örn. check_vds.py vds-combo
test_normal: otomatik ayıklanmış temiz trafik → işaretlenen oranı = yanlış alarm.
test_suspicious: regex/ban/4xx-5xx ile şüpheli sayılan satırlar → işaretlenen oranı (etiketsiz; yalnız fikir verir).
Statik dosyalar (anomaly-http kuralındaki ön filtreyle aynı) ayrıca raporlanır."""
import json
import re
import sys
from pathlib import Path

import numpy as np
import onnxruntime as ort

sys.path.insert(0, str(Path(__file__).parent))
import profile as prof  # noqa: E402
from features import features, request  # noqa: E402
from train import read_vds  # noqa: E402

HERE = Path(__file__).parent
STATIC = re.compile(r"(?i)^(?![^?]*(\.\.|%2e))[^?]*(\.(css|js|mjs|map|png|jpe?g|gif|svg|webp|avif|ico|woff2?|ttf|eot)($|\?)|^/(wp-includes|_next/static)/)")


def main():
    name = sys.argv[1] if len(sys.argv) > 1 else "vds-combo"
    meta = json.loads((HERE / f"data/models/{name}.json").read_text())
    thr = float(sys.argv[2]) if len(sys.argv) > 2 else meta["threshold"]
    p = json.loads((HERE / f"data/models/{name}-profile.json").read_text())
    sess = ort.InferenceSession(str(HERE / f"data/models/{name}.onnx"))
    out = next(o.name for o in sess.get_outputs() if o.name == "scores")
    for split in ("test_normal", "test_suspicious"):
        rows = read_vds(split)
        X = np.array([features(m, request(u, b)) for m, u, b in rows], dtype=np.float32)
        sc = sess.run([out], {sess.get_inputs()[0].name: X})[0].ravel()
        flags, flags_ns, n_ns, by = 0, 0, 0, {}
        for (m, u, b), s in zip(rows, sc):
            c, sig = prof.combined(p, prof.signals(p, m, u, b, s))
            static = bool(STATIC.search(u))
            hit = c > thr
            flags += hit
            if not static:
                n_ns += 1
                flags_ns += hit
                if hit:
                    by[sig] = by.get(sig, 0) + 1
        print(f"{name} {split}: {len(rows)} satır, işaretlenen {flags} ({flags / len(rows):.2%}); "
              f"statik hariç {n_ns} satırda {flags_ns} ({flags_ns / max(n_ns, 1):.2%}); sinyal {by}")


if __name__ == "__main__":
    main()
