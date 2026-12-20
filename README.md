# RebuttonMi

Reassign the **Netflix**, **Prime Video** and **Mi / PatchWall** buttons on a Xiaomi TV remote: open any app you choose, do nothing, or make PatchWall a **Play / Pause** button.

Useful when you don't use them. Ordinary key remappers can't catch these buttons, because Xiaomi's system intercepts them first. RebuttonMi installs a small key layout for the remote that renames the buttons before that happens.

Made for the **Xiaomi TV Stick**. No root and no PC needed.

<p align="center"><img src="images/4k-remote.jpg" alt="Xiaomi TV Stick 4K remote with the PatchWall (four squares), Netflix and Prime Video buttons" width="400"></p>

The buttons RebuttonMi reassigns: **PatchWall** (the four-squares button), **Netflix** and **Prime Video**.

## Tested on

| | |
|---|---|
| Device | Xiaomi TV Stick 4K (MiTV-AYFR0), Android TV 11 |
| Remote | Xiaomi XMRM-M2 (Bluetooth, buttons: Netflix, Prime Video, Mi / PatchWall) |
| Emulator | Android TV 11 (API 30), with a virtual remote that sends the same key codes |

Other Xiaomi Android TV devices (Mi Box, Xiaomi TVs) on Android 11+ will probably work, but haven't been tested yet.

## What you can assign

| Button | Options |
|---|---|
| Netflix | any installed app, or nothing |
| Prime Video | any installed app, or nothing |
| Mi / PatchWall | any installed app, nothing, or Play / Pause |

The app also has layouts for buttons found on other Xiaomi remotes (YouTube, Live TV, Hotstar; on Russian remotes ivi, Okko, Kinopoisk and Rutube), but none of those remotes have been tested.

## Install

1. Install the APK from [Releases](../../releases) on the TV.
2. Turn on **Developer options → USB debugging** (on the Xiaomi TV Stick this also enables debugging over the network).
3. Open RebuttonMi, press **Connect**, then **Allow**, and follow the setup.

The setting survives reboots, and USB debugging can be turned off afterwards.

**Security note:** while USB debugging is on, any app on the TV, and any device on your home network, can ask for debug access. In the Allow dialog, check that the key fingerprint matches the one RebuttonMi shows, and turn it off when setup is done.

## Build

`./build.sh` or `build.ps1`; see [docs/CI.md](docs/CI.md).

## Supported buttons and codes

In theory, any Xiaomi remote that sends these Linux scancodes is supported. Only the rows marked ✓ have been tested on real hardware.

| Button | Scancode(s) | Xiaomi default keycode | RebuttonMi maps it to | Layout | Tested |
|---|---|---|---|---|---|
| Netflix | 416, 240 | `BUTTON_6` | `CALCULATOR` → your app | global, Russia | ✓ |
| Prime Video | 207 | `BUTTON_7` | `CALENDAR` → your app | global, Russia | ✓ |
| Mi / PatchWall | 150, 580 | `BUTTON_5` | `CONTACTS` → your app, or `MEDIA_PLAY_PAUSE` | global (Russia: Play / Pause only) | ✓ |
| YouTube | 425, 393 | `BUTTON_3` (393) | `ENVELOPE` → your app | global | |
| Live TV | 399 | `BUTTON_4` | `MUSIC` → your app | global | |
| Hotstar | 421 | `BUTTON_15` | `EXPLORER` → your app | global | |
| ivi | 433 | `BUTTON_12` | `CONTACTS` → your app | Russia | |
| Okko | 152 | `BUTTON_13` | `ENVELOPE` → your app | Russia | |
| Kinopoisk | 579 | `BUTTON_14` | `MUSIC` → your app | Russia | |
| Rutube | 426 | | `EXPLORER` → your app | Russia | |

Remotes are matched by Bluetooth vendor `0x2717` (Xiaomi) and a device name starting with "Xiaomi RC". The layouts are in [`res/raw/`](res/raw).

## License

[MIT](LICENSE)

RebuttonMi is an independent project. It is not affiliated with or endorsed by Xiaomi, Netflix or Amazon; their names are used only to identify the remote's buttons.
