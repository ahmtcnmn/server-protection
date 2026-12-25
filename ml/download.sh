#!/bin/bash
# ML eğitim verisini ml/data/ altına indirir ve doğrular (Madde 11). Veri repoya girmez (.gitignore).
#   CSIC 2010 normalTrafficTraining (4TU.ResearchData paketi ae5d2dd8…, MIT): yalnız ML eğitimi için ayrıldı;
#   eval/ ölçümünde hiç kullanılmaz (eğitim ve ölçüm verisi karışmasın). Ölçüm dosyaları eval/download.sh'ta.
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p data
name=csic_normalTrafficTraining.txt
sha=d3344377d4721b03b906ca232ab44bfd81b9c1356f967ec9d348532ec420f000
if [ -f "data/$name" ] && [ "$(shasum -a 256 "data/$name" | cut -d' ' -f1)" = "$sha" ]; then
  echo "var: $name"; exit 0
fi
curl -fsSL -m 600 -o "data/$name.part" \
  https://data.4tu.nl/file/ae5d2dd8-20c7-46ec-a1da-d97a8122343f/4fcaf99f-d140-4061-ac6c-609069062239
got=$(shasum -a 256 "data/$name.part" | cut -d' ' -f1)
[ "$got" = "$sha" ] || { echo "HATA: $name checksum uyuşmuyor ($got)" >&2; rm -f "data/$name.part"; exit 1; }
mv "data/$name.part" "data/$name"
echo "tamam: $name"
