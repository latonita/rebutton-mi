#!/bin/sh
# Compiles net.latonita.rebuttonmi.adb + AdbTest for the desktop JVM and runs it.
#   sh run-jvm-test.sh offline
#   sh run-jvm-test.sh device <tv-ip> 5555 /data/local/tmp/rb-shell.jar
set -e
ROOT=$(cd "$(dirname "$0")/.." && (pwd -W 2>/dev/null || pwd))
OUT="$ROOT/test-adb/out/jvm"
rm -rf "$OUT"; mkdir -p "$OUT"
javac --release 11 -d "$OUT" "$ROOT"/src/net/latonita/rebuttonmi/adb/*.java "$ROOT"/test-adb/AdbTest.java
java -cp "$OUT" AdbTest "$@"
