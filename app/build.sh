#!/usr/bin/env bash
# بناء Scanak يدويًا: aapt2 -> javac -> d8 -> zipalign -> apksigner
# يحتاج JDK 17 و Android SDK (platforms;android-34 + build-tools;34.0.0)
set -euo pipefail
cd "$(dirname "$0")"

JDK="${JDK:-$HOME/workspace/jdk}"
SDK="${SDK:-$HOME/workspace/android-sdk}"
BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
OUT="${OUT:-$HOME/workspace/your_files/scanak-apk/Scanak.apk}"
export JAVA_HOME="$JDK"
export PATH="$JDK/bin:$PATH"

# بيانات التوقيع من signing.properties (لا تُرفع على GitHub أبدًا)
if [ ! -f signing.properties ]; then
  PASS="$(head -c 18 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 20)"
  cat > signing.properties <<EOF
alias=scanak
storePassword=$PASS
keyPassword=$PASS
EOF
  echo "اتولدت signing.properties جديدة — احفظها في مكان خاص."
fi
# shellcheck disable=SC1091
. ./signing.properties

if [ ! -f scanak.keystore ]; then
  keytool -genkeypair -keystore scanak.keystore -alias "$alias" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$storePassword" -keypass "$keyPassword" \
    -dname "CN=Mahmoud, OU=Scanak, O=Mahmoud, L=Cairo, C=EG"
fi

rm -rf build && mkdir -p build/res build/classes build/dex
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/base.apk -I "$ANDROID_JAR" \
  --manifest AndroidManifest.xml build/res.zip \
  --java build/gen --min-sdk-version 26 --target-sdk-version 34 \
  --version-code 3 --version-name 1.2

find src build/gen -name '*.java' > build/sources.txt
javac -J-Xmx512m -source 8 -target 8 -encoding UTF-8 \
  -bootclasspath "$ANDROID_JAR" -d build/classes @build/sources.txt

"$BT/d8" --min-api 26 --lib "$ANDROID_JAR" --output build/dex \
  $(find build/classes -name '*.class')

cd build/dex && zip -q ../base.apk classes.dex && cd ../..
"$BT/zipalign" -f -p 4 build/base.apk build/aligned.apk
mkdir -p "$(dirname "$OUT")"
"$BT/apksigner" sign --ks scanak.keystore --ks-key-alias "$alias" \
  --ks-pass "pass:$storePassword" --key-pass "pass:$keyPassword" \
  --out "$OUT" build/aligned.apk
"$BT/apksigner" verify --verbose "$OUT"
echo "تم: $OUT"
