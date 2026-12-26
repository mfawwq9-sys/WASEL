#!/usr/bin/env bash
# واصل — manual APK build, reusing BUDDY CODE toolchain (no Gradle)
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
TOOLS="$HOME/workspace/buddy-code/tools"
export JAVA_HOME="$TOOLS/jdk"
export ANDROID_HOME="$TOOLS/android-sdk"
export PATH="$JAVA_HOME/bin:$PATH"
BT="$ANDROID_HOME/build-tools/34.0.0"
ANDROID_JAR="$ANDROID_HOME/platforms/android-34/android.jar"
APP="$ROOT/app/src/main"
BUILD="$ROOT/build"
OUT_DIR="$HOME/workspace/your_files/wasel"
mkdir -p "$BUILD/compiled" "$BUILD/classes" "$BUILD/dex" "$OUT_DIR"

echo "== compile resources =="
"$BT/aapt2" compile --dir "$APP/res" -o "$BUILD/compiled/res.zip"

echo "== link =="
"$BT/aapt2" link \
  -o "$BUILD/unsigned.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$APP/AndroidManifest.xml" \
  -A "$APP/assets" \
  --min-sdk-version 24 --target-sdk-version 34 \
  --version-code 7 --version-name 4.0 \
  "$BUILD/compiled/res.zip"

echo "== javac =="
"$JAVA_HOME/bin/javac" -source 17 -target 17 -encoding UTF-8 \
  -cp "$ANDROID_JAR" -d "$BUILD/classes" \
  $(find "$APP/java" -name '*.java')

echo "== d8 =="
"$BT/d8" --lib "$ANDROID_JAR" --min-api 24 --output "$BUILD/dex" \
  $(find "$BUILD/classes" -name '*.class')

echo "== package dex =="
cd "$BUILD/dex" && zip -q "$BUILD/unsigned.apk" classes.dex && cd "$ROOT"

echo "== zipalign =="
"$BT/zipalign" -f 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"

echo "== sign (debug key, generated locally) =="
KEYSTORE="$ROOT/debug.keystore"
if [ ! -f "$KEYSTORE" ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$KEYSTORE" -storepass android \
    -alias wasel -keypass android -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=WASEL, O=Personal, C=SD"
fi
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --out "$OUT_DIR/WASEL-v4.0.apk" "$BUILD/aligned.apk"

echo "== verify =="
"$BT/apksigner" verify --verbose "$OUT_DIR/WASEL-v4.0.apk"
"$BT/aapt2" dump badging "$OUT_DIR/WASEL-v4.0.apk" | grep -E "package:|sdkVersion:|targetSdkVersion:|application-label:" || true
ls -lh "$OUT_DIR/WASEL-v4.0.apk"
echo "DONE: $OUT_DIR/WASEL-v4.0.apk"
