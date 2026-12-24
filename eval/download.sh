#!/bin/bash
# Değerlendirme verilerini eval/data/ altına indirir ve SHA-256 ile doğrular (Madde 16.3).
# Veri dosyaları repoya girmez (.gitignore); bu script aynı dosyaları her seferinde aynı içerikle getirir.
#
#   HttpParamsDataset (MIT, github.com/Morzeux/HttpParamsDataset, commit 926670a): HTTP parametre değerleri;
#     10.852 SQLi (sqlmap), 19.304 normal (CSIC 2010'dan), 532 XSS, 89 cmdi, 290 path traversal.
#   CSIC 2010 (4TU.ResearchData paketi ae5d2dd8…, MIT; resmi site erişilemiyor): normalTrafficTest ve
#     anomalousTrafficTest. normalTrafficTraining bilerek indirilmez: Madde 11'de ML eğitimine ayrıldı,
#     ölçüm verisiyle karışmasın.
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p data

fetch() {
  local name=$1 url=$2 sha=$3
  if [ -f "data/$name" ] && [ "$(shasum -a 256 "data/$name" | cut -d' ' -f1)" = "$sha" ]; then
    echo "var: $name"; return
  fi
  echo "indiriliyor: $name"
  curl -fsSL -m 600 -o "data/$name.part" "$url"
  local got; got=$(shasum -a 256 "data/$name.part" | cut -d' ' -f1)
  if [ "$got" != "$sha" ]; then
    echo "HATA: $name checksum uyuşmuyor (beklenen $sha, gelen $got)" >&2
    rm -f "data/$name.part"; exit 1
  fi
  mv "data/$name.part" "data/$name"
}

fetch httpparams_payload_full.csv \
  https://raw.githubusercontent.com/Morzeux/HttpParamsDataset/926670a710283f87c05b554680facf3f9530548c/payload_full.csv \
  a4e62ba13435ad3dd583c5790db2175629020fc41c56e1b26baa02a9ae45f03d
fetch csic_normalTrafficTest.txt \
  https://data.4tu.nl/file/ae5d2dd8-20c7-46ec-a1da-d97a8122343f/0abfc6dd-0cfb-441f-bfa3-5d818b25679a \
  f4526669566789be7fd99f79e1bc2989ab39e74ab7ed5d667621fe23dce4ea6f
fetch csic_anomalousTrafficTest.txt \
  https://data.4tu.nl/file/ae5d2dd8-20c7-46ec-a1da-d97a8122343f/1a178129-55ba-4085-8e58-026e1f9539e7 \
  ec77d784966896330869c5b596ede6a716101c14b5f139144915bb10822a03e1
echo "tamam"
