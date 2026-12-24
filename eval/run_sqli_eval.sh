#!/bin/bash
# SQLi değerlendirmesini baştan sona çalıştırır (Madde 16.3):
#   veri yoksa indir → seti kur → engine ile repodaki rules/'u çalıştır → raporla.
# Kullanım: ./run_sqli_eval.sh [dev|test|task2]   (varsayılan dev; test kilitli bölümdür, yalnız en sonda)
# Engine değiştiyse önce: cd engine && ./mvnw -q install
set -euo pipefail
cd "$(dirname "$0")"
split=${1:-dev}

./download.sh >/dev/null
task2=~/Desktop/WorkSpace/Tasks/Task2/veri/istekler.tsv
if [ -f "$task2" ]; then python3 -I build_sqli_set.py --task2 "$task2" >/dev/null; else python3 -I build_sqli_set.py >/dev/null; fi

m2=~/.m2/repository
engine=$m2/com/ahmtcnmn/sentinel-engine/0.0.1-SNAPSHOT/sentinel-engine-0.0.1-SNAPSHOT.jar
snake=$(ls $m2/org/yaml/snakeyaml/2.6/snakeyaml-2.6.jar)
[ -f "$engine" ] || { echo "engine jar yok: cd engine && ./mvnw -q install" >&2; exit 1; }

mkdir -p data/results
java -cp "$engine:$snake" SqliEval.java ../rules data/sqli_set.tsv data/results/sqli_eval_out.tsv
python3 -I report.py --split "$split"
