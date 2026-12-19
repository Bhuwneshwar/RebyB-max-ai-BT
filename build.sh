#!/usr/bin/env bash
set -euo pipefail

# Build & test helper for Termux + Ubuntu proot-distro.
# Usage:
#   ./build.sh              # Build debug APK and export RebyB-Vokey.apk
#   ./build.sh --offline    # Build debug APK offline
#   ./build.sh test         # Run JVM unit tests (testDebugUnitTest)
#   ./build.sh release      # Build release APK and export RebyB-Vokey.apk

SCRIPT_PATH="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/$(basename "${BASH_SOURCE[0]}")"

# Re-enter inside Ubuntu proot when invoked from Termux.
if [ ! -d "/root/android-sdk" ]; then
  if ! command -v proot-distro >/dev/null 2>&1; then
    echo "Error: proot-distro not found and /root/android-sdk is missing." >&2
    exit 1
  fi
  PROOT_SCRIPT="${SCRIPT_PATH/\/data\/user\/0\//\/data\/data\/}"
  exec proot-distro login ubuntu --shared-tmp -- /usr/bin/env -i \
    HOME=/root \
    TERM="${TERM:-xterm-256color}" \
    LANG=C.UTF-8 \
    LC_ALL=C.UTF-8 \
    PATH="/root/android-sdk/cmdline-tools/latest/bin:/root/android-sdk/platform-tools:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin" \
    JAVA_HOME="/usr/lib/jvm/java-21-openjdk-arm64" \
    ANDROID_HOME="/root/android-sdk" \
    ANDROID_SDK_ROOT="/root/android-sdk" \
    /bin/bash "$PROOT_SCRIPT" "$@"
fi

TASK="assembleDebug"
EXTRA_FLAGS=()

for arg in "$@"; do
  case "$arg" in
    release|assembleRelease)
      TASK="assembleRelease"
      ;;
    debug|assembleDebug)
      TASK="assembleDebug"
      ;;
    test|testDebugUnitTest)
      TASK="testDebugUnitTest"
      ;;
    *)
      EXTRA_FLAGS+=("$arg")
      ;;
  esac
done

PROJECT_DIR="$(dirname "$SCRIPT_PATH")"
APKSIGNER_BIN="/root/android-sdk/build-tools/36.0.0/apksigner"

export JAVA_HOME="/usr/lib/jvm/java-21-openjdk-arm64"
export ANDROID_HOME="/root/android-sdk"
export ANDROID_SDK_ROOT="/root/android-sdk"

cd "$PROJECT_DIR"

SHERPA_AAR="$PROJECT_DIR/app/libs/sherpa-onnx-2.0.4.aar"
if [ ! -f "$SHERPA_AAR" ]; then
  echo "Downloading sherpa-onnx-2.0.4.aar..."
  mkdir -p "$PROJECT_DIR/app/libs"
  curl -fL "https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar" -o "$SHERPA_AAR"
fi

echo "Running $TASK in $PROJECT_DIR ..."
./gradlew "$TASK" --no-daemon --console=plain ${EXTRA_FLAGS[@]+"${EXTRA_FLAGS[@]}"}

if [ "$TASK" = "assembleDebug" ]; then
  APK_PATH="$PROJECT_DIR/app/build/outputs/apk/debug/app-debug.apk"
  if [ -f "$APK_PATH" ]; then
    "$APKSIGNER_BIN" verify "$APK_PATH"
    cp "$APK_PATH" "$PROJECT_DIR/RebyB-Vokey.apk"
    echo "APK ready & verified: $APK_PATH"
    echo "Copy exported: $PROJECT_DIR/RebyB-Vokey.apk"
  fi
elif [ "$TASK" = "assembleRelease" ]; then
  APK_PATH="$PROJECT_DIR/app/build/outputs/apk/release/app-release.apk"
  if [ -f "$APK_PATH" ]; then
    "$APKSIGNER_BIN" verify "$APK_PATH"
    cp "$APK_PATH" "$PROJECT_DIR/RebyB-Vokey.apk"
    echo "Release APK ready & verified: $APK_PATH"
    echo "Copy exported: $PROJECT_DIR/RebyB-Vokey.apk"
  fi
fi
