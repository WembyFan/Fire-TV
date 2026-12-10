# Fire-TV
Fire TV home screen and phone remote: Glass Dock replaces the Fire TV launcher and debloats the stick, and Glass Remote (Android) controls it over Wi-Fi ADB with a remote, touchpad, keyboard, app launcher, Send to TV, sleep timer and backup. No PC needed.

## Glass Dock + Glass Remote

A cleaner Fire TV, set up and controlled from your phone.

- **Glass Dock** (TV): a glass-style home screen that replaces Amazon's launcher, with
  pinned websites, a website viewer with an on-screen pointer, weather and a screensaver.
- **Glass Remote** (Android phone): connects to the TV over Wi-Fi ADB and does the rest.

## Glass Remote features
- Remote with D-pad, media keys and volume, plus a touchpad mode
- Keyboard: type into any text box on the TV
- Apps: open any TV app from the phone
- Send to TV: share a link from any app. YouTube, Netflix and Disney+ links open in their
  own apps; other sites open in Glass Dock or get pinned to Home
- Power: sleep, wake, and a sleep timer that runs on the TV
- Notification remote and Quick Settings tiles, so you don't have to open the app
- One-tap TV setup: installs Glass Dock, disables Amazon system updates, ads, telemetry
  and extras, and leaves Netflix, Disney+ and YouTube unrestricted
- Back up and restore Glass Dock's settings

## Requirements
- A Fire TV running Fire OS (e.g. Fire TV Stick 4K / 4K Max). Vega OS models (Fire TV Stick
  4K Select, 2026 Stick HD) don't allow sideloading or ADB, so this won't work on them.
- ADB Debugging turned on (Settings › My Fire TV › Developer Options)
- An Android 8.0+ phone on the same Wi-Fi

## Install
Download the install kit from this repo's **Releases** page, then follow
[`GlassDock-install-kit/INSTALL.txt`](GlassDock-install-kit/INSTALL.txt): install from the
phone (recommended) or from a PC with the included scripts.

## Repo layout
| Folder | What it is |
|---|---|
| `GlassDock/` | The TV launcher (Android TV / Fire TV app) |
| `GlassRemote/` | The phone app. It bundles Glass Dock's APK so it can install it on the TV |
| `GlassDock-install-kit/` | Install guide and PC install scripts. APKs are in Releases |

## Building
Needs JDK 21 and the Android SDK. Build Glass Dock first, because Glass Remote bundles it:

```
cd GlassDock
./gradlew assembleRelease -PversionName=1.3.0-custom.4
cd ../GlassRemote
./gradlew test assembleRelease
```

APKs come out in `app/build/outputs/apk/release/` in each project. Release builds are
signed with the debug key, which is fine for sideloading.

## Credits
Glass Dock is based on [leolion3/GlassDock](https://github.com/leolion3/GlassDock)
(MIT License, © 2026 Leonard Haddad | IsraTech). Its license is kept in
[`GlassDock/LICENSE`](GlassDock/LICENSE).
