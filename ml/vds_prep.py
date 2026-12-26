"""VDS loglarından eğitim ve test verisi (Madde 11 adım 5a). ETİKET GEREKTİRMEZ: saldırılar otomatik ayıklanır.

Girdi: eval/data/sentinel-logs/*.log (VDS'ten alınan access log'lar; IP içerir, repoya girmez).
Adımlar:
  1. Log'lar zamana göre tek akışta birleşir (ml/data/vds/all.log).
  2. Agent Replay (repo rules/) → banlanacak IP'ler (simüle banlar dahil).
  3. SqliEval (engine + rules/) → her satırın takıldığı kurallar.
  4. Ayıklama ("şüpheli"): kurala takılan satır, Replay'de banlanan ya da herhangi bir kurala bir kez takılmış IP'nin
     TÜM istekleri, 4xx/5xx yanıtlar. Kalan = "temiz normal".
  5. Zamana göre bölme: son 30 gün test, öncesi eğitim (gerçekte de model geçmişle eğitilip geleceğe uygulanır).
     Tek IP eğitimi domine etmesin diye eğitimde IP başına en fazla 300 istek.
Çıktı: ml/data/vds/{train,test_normal,test_suspicious}.tsv (zaman, ip, metod, url, gövde, durum, ua) — IP'ler
yerel dosyada kalır; dışarı gönderilen her şey mask.py'den geçer.
"""
import collections
import csv
import datetime as dt
import glob
import json
import re
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
OUT = HERE / "data/vds"
JAR = ROOT / "agent/target/agent-0.0.1-SNAPSHOT.jar"
M2 = Path.home() / ".m2/repository"
ENGINE = M2 / "com/ahmtcnmn/sentinel-engine/0.0.1-SNAPSHOT/sentinel-engine-0.0.1-SNAPSHOT.jar"
SNAKE = M2 / "org/yaml/snakeyaml/2.6/snakeyaml-2.6.jar"
TEST_DAYS = 30
PER_IP_CAP = 300

LINE = re.compile(r'^(?P<ip>\S+) \S+ \S* \[(?P<t>[^\]]+)\] "(?P<m>[A-Z]+) (?P<u>(?:[^"\\ ]|\\.| (?!HTTP/))*)'
                  r'(?: HTTP/[\d.]+)?" (?P<s>\d{3}) \S+(?: "(?P<ref>(?:[^"\\]|\\.)*)" "(?P<ua>(?:[^"\\]|\\.)*)")?'
                  r'(?: "(?P<body>(?:[^"\\]|\\.)*)")?')


def merge():
    rows = []
    for name in sorted(glob.glob(str(ROOT / "eval/data/sentinel-logs/*.log"))):
        for i, l in enumerate(Path(name).read_bytes().decode("utf-8", "replace").splitlines()):
            m = re.search(r"\[(\d\d/\w{3}/\d{4}:\d\d:\d\d:\d\d [+-]\d{4})\]", l)
            t = dt.datetime.strptime(m.group(1), "%d/%b/%Y:%H:%M:%S %z") if m else None
            rows.append((t or dt.datetime.min.replace(tzinfo=dt.timezone.utc), name, i, l))
    rows.sort(key=lambda r: (r[0], r[1], r[2]))
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / "all.log").write_text("\n".join(r[3] for r in rows) + "\n", encoding="utf-8")
    return [r[3] for r in rows]


def replay_bans():
    report = OUT / "replay.json"
    subprocess.run(["java", "-jar", str(JAR), "--replay", str(OUT / "all.log"), "--rules", str(ROOT / "rules"),
                    "--ban-duration", "1h", "--report", str(report)], check=True, capture_output=True)
    return {b["ip"] for b in json.loads(report.read_text(encoding="utf-8"))["bans"]}


def rule_hits(parsed):
    """SqliEval ile her satırın takıldığı kurallar (tüm detector'lar; satır sırası = id)."""
    tsv = OUT / "lines.tsv"
    with open(tsv, "w", encoding="utf-8") as f:
        f.write("id\tsplit\tlabel\tsource\turl\n")
        for i, p in enumerate(parsed, 1):
            f.write(f"{i}\tx\tx\tvds\t{p['u'] if p else '/'}\n")
    out = OUT / "hits.tsv"
    subprocess.run(["java", "-cp", f"{ENGINE}:{SNAKE}", str(ROOT / "eval/SqliEval.java"), str(ROOT / "rules"),
                    str(tsv), str(out)], check=True, capture_output=True)
    hits = collections.defaultdict(set)
    for l in open(out, encoding="utf-8"):
        c = l.rstrip("\n").split("\t")
        if c[0] != "#RULE" and len(c) > 1 and c[1] not in ("NONE", "PARSE_ERROR"):
            hits[int(c[0])].add(c[1])
    return hits


def unesc(s):
    return re.sub(r"\\(.)", r"\1", s or "")


def main():
    lines = merge()
    parsed = []
    for l in lines:
        m = LINE.match(l)
        parsed.append(m.groupdict() if m else None)
    banned = replay_bans()
    hits = rule_hits(parsed)
    flagged_ips = banned | {parsed[i - 1]["ip"] for i in hits if parsed[i - 1]}

    times = [dt.datetime.strptime(p["t"], "%d/%b/%Y:%H:%M:%S %z") for p in parsed if p]
    cut = max(times) - dt.timedelta(days=TEST_DAYS)
    stats = collections.Counter()
    per_ip = collections.Counter()
    files = {k: open(OUT / f"{k}.tsv", "w", encoding="utf-8", newline="") for k in ("train", "test_normal", "test_suspicious")}
    writers = {k: csv.writer(f, delimiter="\t", quoting=csv.QUOTE_NONE, escapechar="\\") for k, f in files.items()}
    for w in writers.values():
        w.writerow(["time", "ip", "method", "url", "body", "status", "ua", "rules"])
    for i, p in enumerate(parsed, 1):
        if not p:
            stats["ayrışmayan"] += 1
            continue
        t = dt.datetime.strptime(p["t"], "%d/%b/%Y:%H:%M:%S %z")
        st = int(p["s"])
        rules = ",".join(sorted(hits.get(i, ())))
        suspicious = bool(rules) or p["ip"] in flagged_ips or st >= 400
        body = unesc(p.get("body"))
        row = [t.isoformat(), p["ip"], p["m"], unesc(p["u"]), "" if body in ("", "-") else body, st,
               unesc(p.get("ua")), rules]
        if t >= cut:
            writers["test_suspicious" if suspicious else "test_normal"].writerow(row)
            stats["test_suspicious" if suspicious else "test_normal"] += 1
        elif not suspicious:
            per_ip[p["ip"]] += 1
            if per_ip[p["ip"]] <= PER_IP_CAP:
                writers["train"].writerow(row)
                stats["train"] += 1
            else:
                stats["train_cap_dışı"] += 1
        else:
            stats["eğitimden_ayıklanan"] += 1
    for f in files.values():
        f.close()
    print(f"satır {len(lines)} | banlanan IP {len(banned)} | kurala takılan satır {len(hits)} | şüpheli IP {len(flagged_ips)}")
    print(f"test başlangıcı {cut.date()} | {dict(stats)}")
    print(f"eğitimdeki farklı IP: {len(per_ip)}")


if __name__ == "__main__":
    sys.exit(main())
