#!/usr/bin/env bash
# UI helper for the emulator: ui.sh <serial> shot <name> | dump | key <KEYCODE>...
set -eu
SERIAL="$1"; shift
export MSYS_NO_PATHCONV=1
ADB="${SDK:-/d/SDK/android}/platform-tools/adb"
HERE="$(cd "$(dirname "$0")" && pwd)"
case "$1" in
  shot) mkdir -p "$HERE/shots"; "$ADB" -s "$SERIAL" exec-out screencap -p > "$HERE/shots/$2.png"; echo "$HERE/shots/$2.png" ;;
  dump) "$ADB" -s "$SERIAL" shell "uiautomator dump /data/local/tmp/ui.xml >/dev/null && cat /data/local/tmp/ui.xml" | \
          tr '<' '\n' | grep -E 'text="[^"]+"|focused="true"|selected="true"' | \
          sed -E 's/.*text="([^"]*)".*/\0\t"\1"/' | awk -F'\t' '{m=""; if ($1 ~ /focused="true"/) m=m" <FOCUSED>"; if ($1 ~ /selected="true"/) m=m" <SELECTED>"; t=($2==""?"(no text)":$2); if ($1 ~ /text="[^"]+"/ || m!="") print t m}' ;;
  key) shift; for k in "$@"; do "$ADB" -s "$SERIAL" shell input keyevent "$k"; sleep 0.4; done ;;
esac
