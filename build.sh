#!/data/user/0/ai.antigem/files/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
MAIN="$ROOT/app/src/main"
BUILD="$ROOT/build"
DIST="$ROOT/dist"
SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/sdk}}"
SDK_JAR="${SDK_JAR:-$SDK_ROOT/platforms/android-30/android.jar}"
BUILD_TOOLS_VERSION="${BUILD_TOOLS_VERSION:-34.0.0}"
KEYSTORE="$ROOT/keystore/notes.keystore"
APK_NAME="daftari-notes-1.5.0.apk"
STORE_PASS="notesdebug"

if ! command -v aapt >/dev/null 2>&1 && [ -d "$SDK_ROOT/build-tools/$BUILD_TOOLS_VERSION" ]; then
    export PATH="$SDK_ROOT/build-tools/$BUILD_TOOLS_VERSION:$PATH"
fi

if [ ! -f "$SDK_JAR" ] && [ -f "$HOME/sdk/android-30/android.jar" ]; then
    SDK_JAR="$HOME/sdk/android-30/android.jar"
fi

for tool in javac d8 aapt zipalign apksigner keytool; do
    command -v "$tool" >/dev/null 2>&1 || { echo "missing tool: $tool"; exit 1; }
done
[ -f "$SDK_JAR" ] || { echo "missing android.jar: $SDK_JAR"; exit 1; }
rm -rf "$BUILD"
mkdir -p "$BUILD/classes" "$BUILD/dex" "$BUILD/gen" "$DIST" "$ROOT/keystore"
aapt package -f -J "$BUILD/gen" --custom-package com.antigem.notes \
    -M "$MAIN/AndroidManifest.xml" -S "$MAIN/res" -I "$SDK_JAR" -F "$BUILD/resources.apk"
{ find "$MAIN/java" -name '*.java'; find "$BUILD/gen" -name '*.java'; } | sort > "$BUILD/sources.txt"
javac -encoding UTF-8 -source 8 -target 8 -classpath "$SDK_JAR" -d "$BUILD/classes" @"$BUILD/sources.txt"
find "$BUILD/classes" -name '*.class' | sort > "$BUILD/classes.txt"
d8 --min-api 21 --lib "$SDK_JAR" --output "$BUILD/dex" @"$BUILD/classes.txt"
aapt package -f -M "$MAIN/AndroidManifest.xml" -S "$MAIN/res" -I "$SDK_JAR" -F "$BUILD/unsigned.apk"
(cd "$BUILD/dex" && aapt add "$BUILD/unsigned.apk" classes.dex >/dev/null)
zipalign -f 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"
if [ ! -f "$KEYSTORE" ]; then
    keytool -genkeypair -keystore "$KEYSTORE" -storepass "$STORE_PASS" -keypass "$STORE_PASS" \
        -alias daftari -keyalg RSA -keysize 2048 -validity 10000 \
        -dname "CN=Daftari Notes, O=AntiGem, C=YE" >/dev/null
fi
apksigner sign --ks "$KEYSTORE" --ks-pass "pass:$STORE_PASS" --key-pass "pass:$STORE_PASS" \
    --ks-key-alias daftari --v1-signing-enabled true --v2-signing-enabled true \
    --out "$DIST/$APK_NAME" "$BUILD/aligned.apk"
apksigner verify --verbose "$DIST/$APK_NAME"
echo "APK: $DIST/$APK_NAME"
