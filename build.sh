#!/data/data/com.termux/files/usr/bin/bash
set -e

PROJ="/data/user/0/ai.antigem/files/home/projects/dev-quick-toggles"
BUILD="$PROJ/build"
ANDROID_JAR="/data/user/0/ai.antigem/files/home/projects/vivo-perf-engine/libs/android.jar"
LIBS="$PROJ/libs"
SHIZUKU_JARS="$LIBS/shizuku-api.jar:$LIBS/shizuku-provider.jar:$LIBS/shizuku-aidl.jar:$LIBS/shizuku-shared.jar:$LIBS/hiddenapibypass.jar"
KEYSTORE="$PROJ/debug.keystore"

rm -rf "$BUILD"
mkdir -p "$BUILD/gen" "$BUILD/classes" "$BUILD/dex"

echo "[1/5] Compiling resources with aapt2..."
aapt2 compile --dir "$PROJ/res" -o "$BUILD/res.zip"

echo "[2/5] Linking APK and generating R.java..."
aapt2 link \
  -I "$ANDROID_JAR" \
  --manifest "$PROJ/AndroidManifest.xml" \
  --java "$BUILD/gen" \
  --min-sdk-version 26 \
  --target-sdk-version 34 \
  -o "$BUILD/unsigned.apk" \
  "$BUILD/res.zip"

echo "[3/5] Compiling Java sources..."
find "$BUILD/gen" "$PROJ/src" -name "*.java" > "$BUILD/sources.txt"
javac -encoding UTF-8 -source 11 -target 11 \
  -cp "$ANDROID_JAR:$SHIZUKU_JARS" \
  -d "$BUILD/classes" @"$BUILD/sources.txt"

echo "[4/5] Converting classes and Shizuku libs to DEX with d8..."
find "$BUILD/classes" -name "*.class" > "$BUILD/classes.txt"
d8 --lib "$ANDROID_JAR" --min-api 26 --output "$BUILD/dex" \
  $(cat "$BUILD/classes.txt") \
  "$LIBS/shizuku-api.jar" \
  "$LIBS/shizuku-provider.jar" \
  "$LIBS/shizuku-aidl.jar" \
  "$LIBS/shizuku-shared.jar" \
  "$LIBS/hiddenapibypass.jar"

echo "[5/5] Packaging classes.dex and signing APK..."
python3 -c "
import zipfile
with zipfile.ZipFile('$BUILD/unsigned.apk', 'a', zipfile.ZIP_DEFLATED) as zf:
    zf.write('$BUILD/dex/classes.dex', 'classes.dex')
"

if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -v -keystore "$KEYSTORE" -storepass devquick2026 -keypass devquick2026 \
    -alias devquick -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=DevQuick, OU=Tools, O=DevQuick, L=CN, ST=CN, C=CN"
fi

apksigner sign --ks "$KEYSTORE" --ks-pass pass:devquick2026 --key-pass pass:devquick2026 \
  --ks-key-alias devquick --out "$BUILD/DevQuick.apk" "$BUILD/unsigned.apk"

apksigner verify --print-certs "$BUILD/DevQuick.apk"
ls -lh "$BUILD/DevQuick.apk"
