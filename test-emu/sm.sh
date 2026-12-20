#!/usr/bin/env bash
# Runs the app's shell helper on the emulator: sm.sh <serial> list|layouts|...
set -eu
SERIAL="$1"; shift
export MSYS_NO_PATHCONV=1
ADB="${SDK:-/d/SDK/android}/platform-tools/adb"
APK=$("$ADB" -s "$SERIAL" shell pm path net.latonita.rebuttonmi | tr -d '\r' | sed 's/^package://')
"$ADB" -s "$SERIAL" shell "CLASSPATH=$APK app_process /system/bin net.latonita.rebuttonmi.shell.ShellMain $*"
