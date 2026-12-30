set -euo pipefail
mkdir -p model dl
if gh release download model -p final.zip -D dl --clobber; then
  python3 -m zipfile -e dl/final.zip dl
  cp dl/best4/brain.json dl/nnue.bin model/
  gzip -9 -c dl/best4/brain.flyb > model/brain.flyb.gz
else
  base=https://huggingface.co/cesp99/fly-chess/resolve/main/web
  curl -fL --retry 3 -o model/brain.json $base/brain.json
  curl -fL --retry 3 -o model/brain.flyb.gz $base/brain.flyb.gz
  : > model/nnue.bin
fi
