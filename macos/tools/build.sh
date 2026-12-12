#!/bin/bash
# Budowa VideoSaver macOS (universal: Apple Silicon + Intel) na Linuksie.
# Wymaga: node_modules (npm install), bin/ z binarkami, staging/universal/bin,
# assets/icon.icns, tools/bin/lipo (llvm-lipo), opcjonalnie rcodesign w /tmp/rcodesign.
set -e
cd "$(dirname "$0")/.."
mkdir -p "$HOME/workspace/.tmp-videosaver" && export TMPDIR="$HOME/workspace/.tmp-videosaver"

echo "== testy logiki =="
node tests/logic.test.js
for f in src/main.js src/preload.js src/logic.js src/renderer/app.js tools/package.js; do
  node --check "$f"
done
echo "node --check OK"

echo "== pakowanie universal =="
node tools/package.js

APP="dist/universal/VideoSaver.app"
echo "== podpis ad-hoc (rcodesign) =="
if [ -x /tmp/rcodesign/rcodesign ]; then
  /tmp/rcodesign/rcodesign sign "$APP"
  /tmp/rcodesign/rcodesign print-signature-info "$APP/Contents/MacOS/VideoSaver" | head -30 || true
else
  echo "BRAK rcodesign — paczka NIEPODPISANA"
fi

echo "== ZIP (symlinki zachowane) =="
rm -f dist/VideoSaver-mac-universal.zip dist/VideoSaver-mac-universal.zip.sha256
(cd dist/universal && zip -ryq ../VideoSaver-mac-universal.zip VideoSaver.app)
(cd dist && sha256sum VideoSaver-mac-universal.zip > VideoSaver-mac-universal.zip.sha256)
ls -l dist/VideoSaver-mac-universal.zip
cat dist/VideoSaver-mac-universal.zip.sha256
