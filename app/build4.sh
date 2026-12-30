#!/usr/bin/env bash
set -euo pipefail
cd /tmp/old
export JAVA_HOME=/tmp/tc/jdk-17.0.21.1+2
export PATH="$JAVA_HOME/bin:$PATH"
BT=/tmp/tc/sdk/build-tools/android-14
AJ=/tmp/tc/sdk/platforms/android-35/android.jar
OUT="${OUT:-/tmp/old/out/Scanak.apk}"
VER="${VER:-1.3}"; CODE="${CODE:-4}"
rm -rf build && mkdir -p build/res build/classes build/dex build/gen
# اختبارات قاعدة الأرقام — البيلد بيفشل لو أي حالة وقعت
mkdir -p build/tests
cp src/com/mahmoud/scanak/NumPick.java src/com/mahmoud/scanak/DecNames.java tests/NumPickTest.java build/tests/
( cd build/tests && "$JAVA_HOME/bin/javac" -encoding UTF-8 -cp "" -d . NumPick.java DecNames.java NumPickTest.java \
  && "$JAVA_HOME/bin/java" -Dfile.encoding=UTF-8 -cp . NumPickTest )
cp src/com/mahmoud/scanak/PageQa.java src/com/mahmoud/scanak/Deskew.java tests/QaTest.java build/tests/
( cd build/tests && "$JAVA_HOME/bin/javac" -encoding UTF-8 -d . PageQa.java Deskew.java QaTest.java \
  && "$JAVA_HOME/bin/java" -Dfile.encoding=UTF-8 -cp . com.mahmoud.scanak.QaTest )
cp src/com/mahmoud/scanak/NumPick.java src/com/mahmoud/scanak/DecNames.java tests/NameTest.java build/tests/
( cd build/tests && "$JAVA_HOME/bin/javac" -encoding UTF-8 -d . NumPick.java DecNames.java NameTest.java \
  && "$JAVA_HOME/bin/java" -Dfile.encoding=UTF-8 -cp . com.mahmoud.scanak.NameTest )
cp src/com/mahmoud/scanak/CaptureFsm.java src/com/mahmoud/scanak/PageDiff.java tests/CaptureFsmTest.java build/tests/
( cd build/tests && "$JAVA_HOME/bin/javac" -encoding UTF-8 -d . CaptureFsm.java PageDiff.java CaptureFsmTest.java \
  && "$JAVA_HOME/bin/java" -Dfile.encoding=UTF-8 -cp . com.mahmoud.scanak.CaptureFsmTest )
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/base.apk -I "$AJ" --manifest AndroidManifest.xml build/res.zip \
  --java build/gen --min-sdk-version 26 --target-sdk-version 34 --version-code "$CODE" --version-name "$VER"
if [ -d assets ]; then (cd /tmp/old && zip -q -r build/base.apk assets); fi
if [ -d libs ]; then
  mkdir -p build/lib
  cp -r libs/arm64-v8a build/lib/ 2>/dev/null || true
  (cd build && zip -q -r base.apk lib)
fi
find src build/gen -name '*.java' > build/sources.txt
JARS=""
for j in libs/*.jar; do [ -f "$j" ] && JARS="${JARS:+$JARS:}$j"; done
javac -J-Xmx900m -source 8 -target 8 -encoding UTF-8 -bootclasspath "$AJ" -classpath "$JARS" -d build/classes @build/sources.txt
"$BT/d8" --min-api 26 --lib "$AJ" --output build/dex $(echo "$JARS" | tr ":" " ") $(find build/classes -name '*.class')
(cd build/dex && zip -q ../base.apk classes.dex)
"$BT/zipalign" -f -p 4 build/base.apk build/aligned.apk
. ./signing.properties
mkdir -p "$(dirname "$OUT")"
"$BT/apksigner" sign --ks scanak.keystore --ks-key-alias "$alias" --ks-pass "pass:$storePassword" --key-pass "pass:$keyPassword" --out "$OUT" build/aligned.apk
"$BT/apksigner" verify "$OUT" && ls -la "$OUT"
