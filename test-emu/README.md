# Emulator test bench

Android TV 11 (API 30) emulator for testing Rebutton without the real stick.
All commands take the emulator serial explicitly (`emulator-5580`); never run adb without `-s`.

| File | Purpose |
|---|---|
| `start-emu.sh [port]` | Boots AVD `rebutton_tv_30` (image `system-images;android-30;android-tv;x86`, device `tv_1080p`) headless on console port 5580, so the serial is `emulator-5580`, and waits for `sys.boot_completed`. |
| `remote.sh <serial> ...` | Virtual Xiaomi remote: a uhid device registered through `/system/bin/hid` that emits real evdev scancodes. |
| `self-connect.sh [serial]` | Makes `127.0.0.1:5555` inside the guest reach the emulator's own adbd. |
| `targets/build.ps1 [-Install -Device emulator-5580]` | Builds and installs the stub launch targets `test.target.one` and `test.target.two`. |

## Image facts
- Fingerprint `google/sdk_google_atv_x86/generic_x86:11/RTU1.221129.002/9351025:user/dev-keys`. This is a user build with no root, and `ro.adb.secure=1`.
- The shell user is in group `uhid`, so `hid` works without root.

## Virtual remote
The device is named `Xiaomi RC Consumer Control`, with bus 0x0005 (Bluetooth), vendor 0x2717 and product 0x32b9. It uses a Consumer Control report descriptor (page 0x0C).

| key | HID usage | evdev |
|---|---|---|
| netflix | 0x0C/0x008E Media Select Video Phone | KEY_VIDEOPHONE 416 |
| prime | 0x0C/0x00B0 Play | KEY_PLAY 207 |
| mi | 0x0C/0x0196 AL Internet Browser | KEY_WWW 150 |

The device also has these keys: home, back, menu, ok, up, down, left, right, volup, voldown, mute, playpause and power. Their usages are listed in the header of `remote.sh`.

```
./remote.sh emulator-5580 start      # register; stays registered until stop
./remote.sh emulator-5580 status     # descriptor, KeyLayoutFile, overlay flag
./remote.sh emulator-5580 netflix    # or prime | mi | all | <key>... [--long]
./remote.sh emulator-5580 stop
```

Order for overlay tests:
1. Run `remote.sh <serial> start`.
2. Apply the layout, for example with the app's `setall 2717 <layout>`. It only affects devices that exist at that moment.
3. Press the keys.

The descriptor is stable across stop/start: `2be57708642179301304400486b2267edd3c80cd`. It is derived from the vendor, the product, and the uniq string `Id: 1` that `hid` sets from the JSON id. Keep that id at 1.

`dumpsys input` shows these files for the device:
- `KeyLayoutFile: /system/usr/keylayout/Generic.kl`
- `KeyCharacterMapFile: /system/usr/keychars/Generic.kcm`

The daemon runs in adbd's cgroup. Any adbd restart (`adb tcpip`, `adb usb`, `adb root`, or an adb authorization reset) kills it and unregisters the device. If that happens, run `start` again.

There is no `Vendor_2717_Product_32b9.kl` on the emulator. Generic.kl maps 207 to MEDIA_PLAY and 150 to EXPLORER. It has **no entry for 416**, so the framework drops a Netflix press unless an overlay `map key 416 ...` is applied.

## Self-connect (127.0.0.1:5555 inside the guest)
On the emulator (`ro.kernel.qemu=1`), adbd uses the qemu pipe only. After `adb tcpip 5555`, nothing listens on TCP inside the guest, and the serial stays `emulator-5580`.

`self-connect.sh` adds `adb reverse tcp:5555 tcp:5581`. Port 5581 is the emulator's adbd port on the host, and it accepts extra connections. With that rule, an adb client in the guest that connects to 127.0.0.1:5555 talks to the real adbd.

After a reboot, run `self-connect.sh` again before any app connect. Three things on the emulator need it:
- The reverse rule is gone after a reboot.
- `service.adb.tcp.port` is reset after a reboot. While it is unset, SystemUI's UsbDebuggingActivity sees "USB disconnected" and **denies the prompt instantly**, so the app waits about 60 s and then shows "Can't reach the debugger". The script runs `adb tcpip 5555` when needed and re-registers the remote.
- "Always allow" is not persisted on this image. system_server gets EACCES writing `/data/misc/adb/adb_keys`, so every app connect shows the dialog again.

Other helpers in this folder:
- `sm.sh <serial> list|layouts|...` runs the app's ShellMain.
- `ui.sh <serial> shot <name>|dump|key <KEYCODE>...` takes screenshots, dumps the UI text with focus and selection, and sends keys.

A new key gets `AUTH` back, and SystemUI shows "Allow USB debugging?" (`com.android.systemui/.usb.UsbDebuggingActivity`). Re-run the script after an adb server or emulator restart.
