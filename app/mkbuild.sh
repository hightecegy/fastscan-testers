#!/usr/bin/env bash
set -euo pipefail
PROJ="${PROJ:-/tmp/proj/build455}"
OUT="${OUT:-/tmp/out/app.apk}"
VER="${VER:-1.0}"; CODE="${CODE:-1}"
export JAVA_HOME=/tmp/tc/jdk-17.0.21.1+2
export PATH="$JAVA_HOME/bin:$PATH"
BT=/tmp/tc/sdk/build-tools/34.0.0
AJ=/tmp/tc/sdk/platforms/android-35/android.jar
cd "$PROJ"
rm -rf build && mkdir -p build/res build/classes build/dex build/gen
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/base.apk -I "$AJ" --manifest AndroidManifest.xml build/res.zip \
  --java build/gen --min-sdk-version 26 --target-sdk-version 34 --version-code "$CODE" --version-name "$VER"
if [ -d assets ]; then zip -q -r build/base.apk assets; fi
if [ -d libs ]; then mkdir -p build/lib && cp -r libs/arm64-v8a build/lib/ 2>/dev/null || true; (cd build && zip -q -r base.apk lib); fi
find src build/gen -name '*.java' > build/sources.txt
JARS=""
for j in libs/*.jar; do [ -f "$j" ] && JARS="${JARS:+$JARS:}$j"; done
javac -J-Xmx700m -source 8 -target 8 -encoding UTF-8 -bootclasspath "$AJ" -classpath "$JARS" -d build/classes @build/sources.txt
"$BT/d8" --min-api 26 --lib "$AJ" --output build/dex $(echo "$JARS" | tr ":" " ") $(find build/classes -name '*.class')
(cd build/dex && zip -q ../base.apk classes.dex)
"$BT/zipalign" -f -p 4 build/base.apk build/aligned.apk
. ./signing.properties
mkdir -p "$(dirname "$OUT")"
"$BT/apksigner" sign --ks "$KS" --ks-key-alias "$alias" --ks-pass "pass:$storePassword" --key-pass "pass:$keyPassword" --out "$OUT" build/aligned.apk
"$BT/apksigner" verify "$OUT" && ls -la "$OUT"
