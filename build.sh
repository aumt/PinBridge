#!/bin/sh
# Build PinBridge APK (debug | release).
#
# Usage:   ./build.sh [debug|release] [build]      (default: debug)
#          ./build.sh all                        build both variants
#
# Dependencies (override with environment variables):
#   ANDROID_SDK        default /opt/android-sdk
#   STARFLOW_SDK_JAR   Starflow (AstraFlow) island SDK classes.jar
#                      default /root/pinbridge/sdk_x/classes.jar
#   KOTLIN_STDLIB_JAR  default /root/pinbridge/libs/kotlin-stdlib.jar
#   XP_API_JAR         Xposed API 82 jar, default /root/pinhook/libs/api-82.jar
set -e

ROOT=$(cd "$(dirname "$0")" && pwd)
cd "$ROOT"

VERSION_NAME="1.0.1"
VERSION_CODE=2

SDK="${ANDROID_SDK:-/opt/android-sdk}"
BT="$SDK/build-tools/36.0.0"
AJ="$SDK/platforms/android-36/android.jar"
SDKJAR="${STARFLOW_SDK_JAR:-/root/pinbridge/sdk_x/classes.jar}"
KOTLIN="${KOTLIN_STDLIB_JAR:-/root/pinbridge/libs/kotlin-stdlib.jar}"
XP="${XP_API_JAR:-/root/pinhook/libs/api-82.jar}"

for f in "$AJ" "$SDKJAR" "$KOTLIN" "$XP"; do
    [ -f "$f" ] || { echo "missing dependency: $f" >&2; exit 1; }
done

build_one() {
    VARIANT="$1"
    case "$VARIANT" in
        debug)   DEBUG=true;  NAME="$VERSION_NAME-debug" ;;
        release) DEBUG=false; NAME="$VERSION_NAME" ;;
        *) echo "usage: $0 debug|release|all" >&2; exit 1 ;;
    esac

    echo "==> building $VARIANT ($NAME, $VERSION_CODE)"
    rm -rf build/classes build/dex build/res.zip build/base.apk build/unsigned.apk "dist/PinBridge-$NAME.apk"
    mkdir -p build/classes build/dex dist

    cat > src/com/ds/pinbridge/BuildConfig.java <<EOF
package com.ds.pinbridge;

public final class BuildConfig {
    public static final boolean DEBUG = $DEBUG;
    public static final String VERSION_NAME = "$NAME";
    public static final int VERSION_CODE = $VERSION_CODE;
}
EOF

    javac -source 11 -target 11 -encoding UTF-8 \
        -classpath "$AJ:$SDKJAR:$KOTLIN:$XP" \
        -d build/classes $(find src -name '*.java')
    find build/classes -name '*.class' > build/classlist.txt
    "$BT/d8" --lib "$AJ" --lib "$XP" --min-api 26 --output build/dex \
        $(cat build/classlist.txt) "$SDKJAR" "$KOTLIN"
    "$BT/aapt2" compile --dir res -o build/res.zip
    "$BT/aapt2" link -o build/base.apk -I "$AJ" \
        --manifest AndroidManifest.xml -A assets build/res.zip \
        --min-sdk-version 26 --target-sdk-version 36 \
        --version-code "$VERSION_CODE" --version-name "$NAME"

    python3 - <<PY
import os, shutil, zipfile
shutil.copy("build/base.apk", "build/unsigned.apk")
with zipfile.ZipFile("build/unsigned.apk", "a") as z:
    for f in sorted(os.listdir("build/dex")):
        if f.endswith(".dex"):
            z.write(os.path.join("build/dex", f), f)
PY

    KS="$ROOT/keystore.jks"
    if [ ! -f "$KS" ]; then
        keytool -genkeypair -keystore "$KS" -storepass android -keypass android \
            -alias pinbridge -keyalg RSA -keysize 2048 -validity 10000 \
            -dname "CN=PinBridge" >/dev/null 2>&1
    fi

    OUT="dist/PinBridge-$NAME.apk"
    "$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
        --out "$OUT" build/unsigned.apk
    "$BT/apksigner" verify "$OUT"
    echo "OK: $OUT"
}

case "${1:-debug}" in
    all) build_one debug; build_one release ;;
    *) build_one "${1:-debug}" ;;
esac
