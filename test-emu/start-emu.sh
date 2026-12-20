#!/usr/bin/env bash
# Boots the Android TV test emulator (AVD rebutton_tv_30) headless, in the background,
# on a fixed console port so the serial is always emulator-$PORT (default emulator-5580).
# Waits for sys.boot_completed. Does nothing if that serial is already online.
# Usage: start-emu.sh [port]          (env: SDK, AVD, EMU_GPU)
set -u
SDK="${SDK:-/d/SDK/android}"
AVD="${AVD:-rebutton_tv_30}"
PORT="${1:-5580}"
SERIAL="emulator-$PORT"
ADB="$SDK/platform-tools/adb"
LOG="$(dirname "$0")/emulator-$PORT.log"

if "$ADB" -s "$SERIAL" get-state 2>/dev/null | grep -q device; then
  echo "$SERIAL already running"
else
  echo "Starting $AVD as $SERIAL (log: $LOG)"
  nohup "$SDK/emulator/emulator" -avd "$AVD" -port "$PORT" \
    -no-window -no-audio -no-boot-anim -no-snapshot-save \
    -gpu "${EMU_GPU:-swiftshader_indirect}" -accel on >"$LOG" 2>&1 &
fi

for i in $(seq 1 180); do
  if [ "$("$ADB" -s "$SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; then
    echo "$SERIAL booted"
    exit 0
  fi
  sleep 2
done
echo "$SERIAL did not finish booting; see $LOG" >&2
exit 1
