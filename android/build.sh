#!/usr/bin/env bash
# Yohaku YOHAKU — build without Gradle.
#
# Environment:
#   ANDROID_SDK_ROOT (or ANDROID_HOME)  Android SDK root
#   JAVA_HOME                          JDK 17
#   ANDROID_BUILD_TOOLS_VERSION        default: 35.0.0
#   ANDROID_PLATFORM_VERSION           default: 35
#   YOHKAU_KEYSTORE / YOHKAU_KS_PASS  optional: path and password of your release keystore
#   YOHKAU_KEY_ALIAS                  optional: default: yohaku
#   YOHKAU_KEY_PASS                   optional: defaults to YOHKAU_KS_PASS
#   PYTHON                            optional: python3 / python executable
#   YOHKAU_ASSETS_DIR                 optional: directory containing app assets (default: android/assets)
#   YOHKAU_ABIS                       optional: comma-separated ABIs, default: arm64-v8a,armeabi-v7a
#
# Outputs:
#   build/Yohaku.apk            when a keystore is supplied
#   build/Yohaku-unsigned.apk   when no keystore is supplied
#
# This source tree intentionally omits the character art, Live2D model,
# ASR/TTS models and other binary assets. Add the assets you have permission
# to use under android/assets/ before building a usable app.

set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
EXE=""
CP_SEP=":"
case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*)
    ROOT="$(cd "$(dirname "$0")" && pwd -W)"
    EXE=".exe"
    CP_SEP=";"
    ;;
esac

SDK_ROOT="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
if [ -z "$SDK_ROOT" ]; then
  echo "ANDROID_SDK_ROOT is not set. Point it at an Android SDK with platform and build-tools installed." >&2
  exit 1
fi
if [ -z "${JAVA_HOME:-}" ]; then
  echo "JAVA_HOME is not set. JDK 17 is required." >&2
  exit 1
fi

BUILD_TOOLS_VERSION="${ANDROID_BUILD_TOOLS_VERSION:-35.0.0}"
PLATFORM_VERSION="${ANDROID_PLATFORM_VERSION:-35}"
BT="$SDK_ROOT/build-tools/$BUILD_TOOLS_VERSION"
PLATFORM="$SDK_ROOT/platforms/android-$PLATFORM_VERSION/android.jar"
JAVA="$JAVA_HOME/bin"

if [ -n "${PYTHON:-}" ]; then
  PY="$PYTHON"
elif command -v python3 >/dev/null 2>&1 && python3 --version >/dev/null 2>&1; then
  PY="python3"
elif command -v python >/dev/null 2>&1 && python --version >/dev/null 2>&1; then
  PY="python"
else
  echo "Python 3 was not found. Set PYTHON to a Python 3 executable." >&2
  exit 1
fi

for f in "$BT/aapt2$EXE" "$BT/zipalign$EXE" "$JAVA/javac$EXE" "$JAVA/java$EXE" "$PLATFORM"; do
  if [ ! -e "$f" ]; then
    echo "Missing required tool/file: $f" >&2
    exit 1
  fi
done

OUT="$ROOT/build"
APP="Yohaku"
VER_CODE=236
VER_NAME=0.3.222
ASSETS="${YOHKAU_ASSETS_DIR:-$ROOT/assets}"
# Release builds ship arm64 + 32-bit ARM; append x86/x86_64 only for emulator builds.
ABIS="${YOHKAU_ABIS:-arm64-v8a,armeabi-v7a}"
export YOHKAU_ABIS="$ABIS"
LIBXRAY_AAR="$ROOT/third_party/libxray/android/libxray-android/aar"
SHERPA_DIR="$ROOT/third_party/sherpa-onnx"
SHERPA_CLASSES="$SHERPA_DIR/classes.jar"
KOTLIN_JAR="$SHERPA_DIR/kotlin-stdlib.jar"
EDGE_DIR="$ROOT/third_party/edge-tts"
EDGE_WS="$EDGE_DIR/Java-WebSocket-1.6.0.jar"
SLF4J_JAR="$EDGE_DIR/slf4j-api-2.0.16.jar"

"$PY" -c 'import shutil,sys; shutil.rmtree(sys.argv[1], ignore_errors=True)' "$OUT" || true
rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/dex"

if [ ! -d "$ASSETS" ]; then
  echo "Note: assets directory is missing; the APK will not contain skins, models or media."
fi

echo "[1/6] Compiling resources"
"$BT/aapt2$EXE" compile --dir "$ROOT/res" -o "$OUT/res.zip"

echo "[2/6] Linking APK"
"$BT/aapt2$EXE" link \
  -o "$OUT/base.apk" \
  -I "$PLATFORM" \
  --manifest "$ROOT/AndroidManifest.xml" \
  "$OUT/res.zip" \
  --min-sdk-version 31 \
  --target-sdk-version 35 \
  --version-code "$VER_CODE" \
  --version-name "$VER_NAME"

echo "[3/6] Compiling Java"
CP="$PLATFORM${CP_SEP}$LIBXRAY_AAR/classes.jar${CP_SEP}$SHERPA_CLASSES${CP_SEP}$KOTLIN_JAR${CP_SEP}$EDGE_WS${CP_SEP}$SLF4J_JAR"
mapfile -t SRC < <(find "$ROOT/src" -name '*.java' -print)
"$JAVA/javac$EXE" -encoding UTF-8 -source 8 -target 8 -Xlint:all,-options \
  -classpath "$CP" \
  -d "$OUT/classes" \
  "${SRC[@]}"

echo "[3a/6] Static check: empty catches"
"$PY" "$ROOT/tools/check_empty_catches.py" "$ROOT/src"

if [ -d "$ROOT/tests" ]; then
  echo "[3b/6] Pure Java logic tests"
  mkdir -p "$OUT/test-classes"
  mapfile -t TEST_SRC < <(find "$ROOT/tests" -name '*.java' -print)
  if [ "${#TEST_SRC[@]}" -gt 0 ]; then
    "$JAVA/javac$EXE" -encoding UTF-8 -classpath "$OUT/classes" -d "$OUT/test-classes" "${TEST_SRC[@]}"
    "$JAVA/java$EXE" -cp "$OUT/classes${CP_SEP}$OUT/test-classes" com.yohaku.launcher.EndpointPolicyTest
    "$JAVA/java$EXE" -cp "$OUT/classes${CP_SEP}$OUT/test-classes" com.yohaku.launcher.HttpRangeTest
    "$JAVA/java$EXE" -cp "$OUT/classes${CP_SEP}$OUT/test-classes" com.yohaku.launcher.LocalSendCryptoTest
    "$JAVA/java$EXE" -cp "$OUT/classes${CP_SEP}$OUT/test-classes" com.yohaku.launcher.UpdateVersionTest
  fi
fi

echo "[4/6] Converting classes with d8"
mkdir -p "$OUT/dex"
mapfile -t CLASSES < <(find "$OUT/classes" -name '*.class' -print)
"$JAVA/java$EXE" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 \
  --lib "$PLATFORM" --min-api 31 \
  --output "$OUT/dex" \
  "$LIBXRAY_AAR/classes.jar" \
  "$SHERPA_CLASSES" \
  "$KOTLIN_JAR" \
  "$EDGE_WS" \
  "$SLF4J_JAR" \
  "${CLASSES[@]}"

echo "[5/6] Packaging classes.dex and assets"
"$PY" - "$OUT/base.apk" "$OUT/dex" "$ASSETS" <<'PY'
import sys, zipfile, os, glob
apk, dex_dir, assets_root = sys.argv[1], sys.argv[2], sys.argv[3]
with zipfile.ZipFile(apk, "a", zipfile.ZIP_DEFLATED) as z:
    for dex in sorted(glob.glob(os.path.join(dex_dir, "classes*.dex"))):
        z.write(dex, os.path.basename(dex))
    skip_assets = {"assets/zzz/index.music_v2.draft.html", "assets/zzz/index.tabfix.draft.html"}
    if os.path.isdir(assets_root):
        for base, dirs, files in os.walk(assets_root):
            for f in files:
                full = os.path.join(base, f)
                rel = os.path.relpath(full, os.path.dirname(assets_root)).replace("\\", "/")
                if rel in skip_assets:
                    continue
                if f.lower().endswith(".mp4"):
                    z.write(full, rel, compress_type=zipfile.ZIP_STORED)
                else:
                    z.write(full, rel)
    root = os.path.dirname(assets_root)
    abis = [a.strip() for a in os.environ.get("YOHKAU_ABIS", "arm64-v8a,armeabi-v7a").split(",") if a.strip()]
    libs = os.path.join(root, "third_party", "libxray", "android", "libxray-android", "aar", "jni")
    for abi in abis:
        so = os.path.join(libs, abi, "libgojni.so")
        if os.path.isfile(so):
            z.write(so, "lib/%s/libgojni.so" % abi)
    xray_license = os.path.join(root, "third_party", "libxray", "android", "libxray-android", "LICENSE")
    if os.path.isfile(xray_license):
        z.write(xray_license, "assets/xray/LICENSE")
    xray_core_license = os.path.join(root, "third_party", "libxray", "android", "libxray-android", "LICENSE-Xray-core")
    if os.path.isfile(xray_core_license):
        z.write(xray_core_license, "assets/xray/LICENSE-Xray-core")
    sherpa_jni = os.path.join(root, "third_party", "sherpa-onnx", "jni")
    for abi in abis:
        so = os.path.join(sherpa_jni, abi, "libsherpa-onnx-jni.so")
        if os.path.isfile(so):
            z.write(so, "lib/%s/libsherpa-onnx-jni.so" % abi)
        elif abi != "x86":
            raise SystemExit("missing sherpa jni for %s" % abi)
    for name in ("LICENSE-sherpa-onnx.txt", "NOTICE-matcha-tts.txt"):
        p = os.path.join(root, "third_party", "sherpa-onnx", name)
        if os.path.isfile(p):
            z.write(p, "assets/sherpa-onnx/" + name)
PY

echo "[6/6] Aligning APK"
"$BT/zipalign$EXE" -f -p 4 "$OUT/base.apk" "$OUT/aligned.apk"

if [ -z "${YOHKAU_KEYSTORE:-}" ] || [ -z "${YOHKAU_KS_PASS:-}" ]; then
  cp "$OUT/aligned.apk" "$OUT/$APP-unsigned.apk"
  echo "No signing keystore configured; wrote $OUT/$APP-unsigned.apk (release builds need your own key)."
  echo "Set YOHKAU_KEYSTORE and YOHKAU_KS_PASS to sign automatically."
  exit 0
fi

if [ ! -f "$YOHKAU_KEYSTORE" ]; then
  echo "YOHKAU_KEYSTORE does not exist: $YOHKAU_KEYSTORE" >&2
  exit 1
fi

export YOHKAU_KS_PASS
export YOHKAU_KEY_PASS="${YOHKAU_KEY_PASS:-$YOHKAU_KS_PASS}"
echo "[sign] Signing APK"
"$JAVA/java$EXE" -jar "$BT/lib/apksigner.jar" sign \
  --ks "$YOHKAU_KEYSTORE" \
  --ks-key-alias "${YOHKAU_KEY_ALIAS:-yohaku}" \
  --ks-pass "env:YOHKAU_KS_PASS" \
  --key-pass "env:YOHKAU_KEY_PASS" \
  --out "$OUT/$APP.apk" "$OUT/aligned.apk"

"$JAVA/java$EXE" -jar "$BT/lib/apksigner.jar" verify "$OUT/$APP.apk" > /dev/null
echo "DONE: $OUT/$APP.apk"
