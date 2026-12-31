set -euo pipefail
mkdir -p model dl
if gh release download model -p final.zip -D dl --clobber; then
  python3 -m zipfile -e dl/final.zip dl
  python3 -m pip install -q numpy || python3 -m pip install -q --break-system-packages numpy
  python3 pack.py dl/best4 model
  cp dl/nnue.bin model/
else
  base=https://huggingface.co/cesp99/fly-chess/resolve/main/web
  curl -fL --retry 3 -o model/brain.json $base/brain.json
  curl -fL --retry 3 -o model/brain.flyb.gz $base/brain.flyb.gz
  : > model/nnue.bin
fi
