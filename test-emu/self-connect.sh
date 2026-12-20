#!/usr/bin/env bash
# Makes 127.0.0.1:5555 inside the emulator reach the emulator's own adbd, so an app can
# "self-connect" as it does on the real stick.
#
# Why this is needed: on the emulator (ro.kernel.qemu=1) adbd talks to the host over the qemu
# pipe only. `adb tcpip 5555` sets service.adb.tcp.port but nothing listens on TCP inside the
# guest. The emulator does expose adbd on the host at 127.0.0.1:<console port + 1>
# (5581 for emulator-5580) and accepts extra connections there, so an `adb reverse` rule
# (guest tcp:5555 -> host tcp:5581) gives the guest a real adbd endpoint on 127.0.0.1:5555.
#
# adbd on this image is secure (ro.adb.secure=1): a new client key triggers SystemUI's
# "Allow USB debugging?" dialog (UsbDebuggingActivity), so the on-TV Allow flow can be tested.
# The reverse rule lives in the host adb server; re-run this after an adb server or emulator
# restart.
# Usage: self-connect.sh [serial]   (default emulator-5580)
set -eu
SDK="${SDK:-/d/SDK/android}"
ADB="$SDK/platform-tools/adb"
SERIAL="${1:-emulator-5580}"
case "$SERIAL" in emulator-*) ;; *) echo "only for emulator serials" >&2; exit 2;; esac
HOSTPORT=$(( ${SERIAL#emulator-} + 1 ))
HERE="$(cd "$(dirname "$0")" && pwd)"
# SystemUI's UsbDebuggingActivity auto-denies the Allow prompt when service.adb.tcp.port is
# unset and USB is "disconnected" (always the case on the emulator). It is not persistent, so
# after every boot switch adbd to tcpip once. That restarts adbd, which unregisters the
# virtual remote, so re-register it if it was there.
if [ "$("$ADB" -s "$SERIAL" shell getprop service.adb.tcp.port | tr -d '\r')" != "5555" ]; then
  had_remote=0
  "$HERE/remote.sh" "$SERIAL" status | grep -q '^registered' && had_remote=1
  "$ADB" -s "$SERIAL" tcpip 5555
  sleep 3
  "$ADB" -s "$SERIAL" wait-for-device
  [ $had_remote = 1 ] && "$HERE/remote.sh" "$SERIAL" start
fi
"$ADB" -s "$SERIAL" reverse tcp:5555 "tcp:$HOSTPORT"
"$ADB" -s "$SERIAL" reverse --list
# Probe: send an adb CNXN from inside the guest; adbd answers with AUTH (or CNXN if trusted).
reply=$("$ADB" -s "$SERIAL" shell \
  "printf 'CNXN\001\000\000\001\000\000\004\000\007\000\000\000\062\002\000\000\274\261\247\261host::\000' | \
   (cat; sleep 2) | nc 127.0.0.1 5555 | head -c 4" 2>/dev/null || true)
echo "guest 127.0.0.1:5555 -> adbd replied: ${reply:-<nothing>}"
[ -n "$reply" ]
