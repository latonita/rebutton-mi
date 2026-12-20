#!/bin/sh
# Builds rb-shell.jar (classes.dex with ShellMain) for testing ShellMain on a device without the app.
set -e
ROOT=$(cd "$(dirname "$0")/.." && (pwd -W 2>/dev/null || pwd))
OUT="$ROOT/test-adb/out"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:?set ANDROID_HOME or ANDROID_SDK_ROOT to the Android SDK}}"
PLATFORM="${PLATFORM:-$(ls "$SDK/platforms" | sort -V | tail -n 1)}"
BUILD_TOOLS="${BUILD_TOOLS:-$(ls "$SDK/build-tools" | sort -V | tail -n 1)}"
AJAR="$SDK/platforms/$PLATFORM/android.jar"
D8="$SDK/build-tools/$BUILD_TOOLS/d8"; [ -f "$D8" ] || D8="$D8.bat"
rm -rf "$OUT/classes" "$OUT/dex"; mkdir -p "$OUT/classes" "$OUT/dex"
javac --release 11 -cp "$AJAR" -d "$OUT/classes" "$ROOT"/src/net/latonita/rebuttonmi/shell/*.java
"$D8" --min-api 30 --lib "$AJAR" --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')
(cd "$OUT/dex" && rm -f ../rb-shell.jar && jar cf ../rb-shell.jar classes.dex)
echo "built $OUT/rb-shell.jar"
