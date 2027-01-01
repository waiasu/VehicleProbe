#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_JAR:?Path to android.jar required}"
: "${BUILD_TOOLS:?Path to Android build-tools directory required}"
: "${KEYSTORE:?Path to signing keystore required}"
: "${KEYSTORE_PASS:?Signing keystore password required}"
: "${KEY_ALIAS:=vehicleprobe}"
export KEYSTORE_PASS
rm -rf build/classes build/dex
mkdir -p build/compiled build/classes build/dex
rm -f build/unsigned.apk build/aligned.apk build/VehicleProbe.apk
"$BUILD_TOOLS/aapt2" compile --dir app/src/main/res -o build/compiled/resources.zip
"$BUILD_TOOLS/aapt2" link -I "$ANDROID_JAR" --manifest app/src/main/AndroidManifest.xml -A app/src/main/assets -o build/unsigned.apk build/compiled/resources.zip
find app/src/main/java -name '*.java' > build/sources.txt
if [[ -n "${ECJ_JAR:-}" ]]; then
  java -jar "$ECJ_JAR" -1.8 -proc:none -encoding UTF-8 -classpath "$ANDROID_JAR" -d build/classes @build/sources.txt
else
  javac --release 8 -encoding UTF-8 -classpath "$ANDROID_JAR" -d build/classes @build/sources.txt
fi
rm -f build/classes.jar
(cd build/classes && zip -qr ../classes.jar .)
"$BUILD_TOOLS/d8" --min-api 31 --lib "$ANDROID_JAR" --output build/dex build/classes.jar
(cd build/dex && zip -q ../unsigned.apk classes.dex)
"$BUILD_TOOLS/zipalign" -f 4 build/unsigned.apk build/aligned.apk
"$BUILD_TOOLS/apksigner" sign --ks "$KEYSTORE" --ks-key-alias "$KEY_ALIAS" --ks-pass env:KEYSTORE_PASS --key-pass env:KEYSTORE_PASS --out build/VehicleProbe.apk build/aligned.apk
"$BUILD_TOOLS/apksigner" verify --verbose build/VehicleProbe.apk
