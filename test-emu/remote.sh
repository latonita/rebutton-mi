#!/usr/bin/env bash
# Virtual "Xiaomi RC" remote for the test emulator.
#
# Registers a uhid device through Android's own /system/bin/hid (runs as shell, no root):
#   name "Xiaomi RC Consumer Control", bus Bluetooth (0x0005), vendor 0x2717, product 0x32b9,
# with a Consumer Control (page 0x0C) report descriptor. The kernel's hid-input driver turns the
# reports into real evdev key events, so keyboard-layout overlays (.kcm "map key <scancode> ...")
# assigned to this input device apply, unlike `input keyevent`.
#
#   key        HID usage      evdev scancode
#   netflix    0x0C/0x008E    KEY_VIDEOPHONE 416   (Media Select Video Phone)
#   prime      0x0C/0x00B0    KEY_PLAY       207
#   mi         0x0C/0x0196    KEY_WWW        150   (AL Internet Browser)
#   home       0x0C/0x0223    KEY_HOMEPAGE   172
#   back       0x0C/0x0224    KEY_BACK       158
#   menu       0x0C/0x0040    KEY_MENU       139
#   ok         0x0C/0x0041    KEY_SELECT     353
#   up/down/left/right 0x0C/0x0042..0x0045  KEY_UP/DOWN/LEFT/RIGHT
#   volup/voldown/mute 0x0C/0x00E9/0x00EA/0x00E2
#   playpause  0x0C/0x00CD    KEY_PLAYPAUSE  164
#   power      0x0C/0x0030    KEY_POWER      116   (puts the emulator to sleep; not in "all")
#
# The device is kept registered by a small daemon on the device (`tail -f cmds | hid -`), so
# its InputDevice, and any keyboard layout set on it, persist between presses.
#
# Usage:
#   remote.sh <serial> start                 register the device (no-op if already registered)
#   remote.sh <serial> stop                  unregister it
#   remote.sh <serial> status                show registration, descriptor and key layout files
#   remote.sh <serial> netflix|prime|mi|all|<key>... [--long]
#                                            press keys (starts the device first if needed).
#                                            --long holds each key for 1.5 s instead of 80 ms.
#
# Correct order for overlay tests:
#   1. remote.sh <serial> start              (device now exists, InputManager knows it)
#   2. apply the layout (e.g. the app's ShellMain `setall 2717 <layout>`); it only touches
#      devices present at that moment
#   3. remote.sh <serial> netflix ...
# The descriptor is stable across stop/start (it is derived from vendor, product and the
# uniq string "Id: 1"), so a layout stored for it is re-applied on the next start as well.
set -u
SERIAL="${1:-}"; shift || true
[ -n "$SERIAL" ] || { sed -n '2,40p' "$0"; exit 2; }
SDK="${SDK:-/d/SDK/android}"
ADB="$SDK/platform-tools/adb"
export MSYS_NO_PATHCONV=1
DIR=/data/local/tmp/xrc
NAME="Xiaomi RC Consumer Control"

# Report descriptor: Consumer Control application, report ID 1, one 8-bit array slot whose
# value (1..16) selects an entry of the explicit usage list below.
DESC='0x05,0x0c,0x09,0x01,0xa1,0x01,0x85,0x01,0x15,0x01,0x25,0x10,0x75,0x08,0x95,0x01,
0x09,0x8e,0x09,0xb0,0x0a,0x96,0x01,0x0a,0x23,0x02,0x0a,0x24,0x02,0x09,0x40,0x09,0x41,
0x09,0x42,0x09,0x43,0x09,0x44,0x09,0x45,0x09,0xe9,0x09,0xea,0x09,0xe2,0x09,0x30,0x09,0xcd,
0x81,0x00,0xc0'
REGISTER="{\"id\":1,\"command\":\"register\",\"name\":\"$NAME\",\"vid\":0x2717,\"pid\":0x32b9,\"bus\":\"bluetooth\",\"descriptor\":[$(echo $DESC | tr -d ' \n')]}"

index_of() {
  case "$1" in
    netflix) echo 1;; prime) echo 2;; mi) echo 3;; home) echo 4;; back) echo 5;;
    menu) echo 6;; ok|select) echo 7;; up) echo 8;; down) echo 9;; left) echo 10;;
    right) echo 11;; volup) echo 12;; voldown) echo 13;; mute) echo 14;; power) echo 15;;
    playpause) echo 16;; *) echo "";;
  esac
}

sh_dev() { "$ADB" -s "$SERIAL" shell "$@"; }

registered() { sh_dev "getevent -i 2>/dev/null" | grep -q "\"$NAME\""; }

start() {
  if registered; then return 0; fi
  sh_dev "mkdir -p $DIR && cd $DIR && echo '$REGISTER' > cmds && \
    setsid sh -c 'tail -n +1 -f cmds | hid - > hid.log 2>&1' < /dev/null > /dev/null 2>&1 &"
  for _ in $(seq 1 20); do
    if registered; then
      sleep 1   # let InputManager pick the device up
      echo "registered \"$NAME\" on $SERIAL"
      return 0
    fi
    sleep 0.5
  done
  echo "registration failed; hid.log:" >&2; sh_dev "cat $DIR/hid.log" >&2; return 1
}

stop() {
  # [t]/[H] keep the patterns from matching this shell's own command line.
  sh_dev "pkill -f '[t]ail -n \\+1 -f cmds'; pkill -f '[c]om.android.commands.hid.Hid -\$'; true"
  sleep 0.5
  if registered; then echo "still registered" >&2; return 1; fi
  echo "unregistered"
}

status() {
  if registered; then echo "registered"; else echo "not registered"; return 0; fi
  sh_dev "dumpsys input" | tr -d '\r' | grep -A12 ": $NAME\$" | \
    grep -E "$NAME|Path|Descriptor|UniqueId|Identifier|KeyLayoutFile|KeyCharacterMapFile|Overlay"
}

press() {
  local hold="$1"; shift
  local lines=""
  for k in "$@"; do
    local i; i=$(index_of "$k")
    [ -n "$i" ] || { echo "unknown key: $k" >&2; return 2; }
    lines="$lines{\"id\":1,\"command\":\"report\",\"report\":[0x01,$i]}
{\"id\":1,\"command\":\"delay\",\"duration\":$hold}
{\"id\":1,\"command\":\"report\",\"report\":[0x01,0x00]}
{\"id\":1,\"command\":\"delay\",\"duration\":300}
"
  done
  start || return 1
  printf '%s' "$lines" | sh_dev "cat >> $DIR/cmds"
  echo "pressed: $*"
}

cmd="${1:-}"; [ $# -gt 0 ] && shift
case "$cmd" in
  start) start ;;
  stop) stop ;;
  status) status ;;
  "") echo "missing command" >&2; exit 2 ;;
  *)
    hold=80; keys=()
    for a in "$cmd" "$@"; do
      case "$a" in
        --long) hold=1500 ;;
        all) keys+=(netflix prime mi) ;;
        *) keys+=("$a") ;;
      esac
    done
    press "$hold" "${keys[@]}"
    ;;
esac
