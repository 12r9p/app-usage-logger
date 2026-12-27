#!/bin/bash
# GradleなしでAPKをビルドする。ANDROID_HOMEとJAVA_HOMEが必要。
set -euo pipefail
SDK="${ANDROID_HOME:?ANDROID_HOMEを設定してください}"
if [ -n "${JAVA_HOME:-}" ]; then export PATH="$JAVA_HOME/bin:$PATH"; fi
BT="$SDK/build-tools/34.0.0"
PROJ="$(cd "$(dirname "$0")" && pwd)"
OUT="${1:-/tmp/android-build-manual}"
rm -rf "$OUT"; mkdir -p "$OUT/gen" "$OUT/classes"
"$BT/aapt2" compile --dir "$PROJ/app/src/main/res" -o "$OUT/compiled.zip"
"$BT/aapt2" link -o "$OUT/unsigned.apk" -I "$SDK/platforms/android-31/android.jar" \
  --manifest "$PROJ/app/src/main/AndroidManifest.xml" --java "$OUT/gen" \
  --version-code "$(date +%s)" --version-name "$(TZ=Asia/Tokyo date +%Y%m%d.%H%M)" \
  "$OUT/compiled.zip"
find "$PROJ/app/src/main/java" "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
"${JAVA_HOME:+$JAVA_HOME/bin/}javac" -encoding UTF-8 -cp "$SDK/platforms/android-31/android.jar" -d "$OUT/classes" @"$OUT/sources.txt"
(cd "$OUT/classes" && "$BT/d8" --lib "$SDK/platforms/android-31/android.jar" --output "$OUT" $(find . -name '*.class'))
python3 -c "import zipfile;z=zipfile.ZipFile('$OUT/unsigned.apk','a');z.write('$OUT/classes.dex','classes.dex');z.close()"
"$BT/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
KEYSTORE="${KEYSTORE:-$OUT/debug.keystore}"
if [ ! -f "$KEYSTORE" ]; then
  "${JAVA_HOME:+$JAVA_HOME/bin/}keytool" -genkeypair -keystore "$KEYSTORE" -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --out "$OUT/app-debug.apk" "$OUT/aligned.apk"
"$BT/apksigner" verify "$OUT/app-debug.apk"
echo "APK: $OUT/app-debug.apk"
