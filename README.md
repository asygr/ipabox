# IpaBox

[English](README.md) | [简体中文](README.zh-CN.md)

> **Latest Release**: [`v0.14.0`](https://github.com/wkbin/IpaBox/releases/latest) · **QQ Group / 交流 QQ 群**: `1078522768` · **License**: `GPL-3.0-or-later`

**IpaBox** is an iOS app container for Android (`arm64-v8a`) that lets you import, manage, and launch decrypted `.ipa` apps directly from a native Android Material 3 launcher or Android Home Screen shortcuts (with the IpaBox badge and clean app name), without living inside a virtual iOS home screen.

---

## Features & Highlights

### App-Centric Container Experience
- **Direct App Launch & Zero-Desktop-Leak Gating (`v0.10.0`)**: Tapping an installed iOS app (or its Android Home Screen shortcut) automatically boots the container if in standby, shows an Apple-style rounded-icon and activity-spinner launch overlay, enforces native `ASurfaceControl` reveal gating (`appRevealAllowed`) to prevent iOS Home Screen flash-through and stray touches during launch, and cleanly hands off the single active session when switching apps while keeping the container warm in the background.
- **Multi-Task Slots & In-App Floating App Switcher (`v0.10.0`)**: Dedicated multi-document task slots (`Slot0`–`Slot7`) combined with a draggable right-edge floating control bar showing live FPS, **Home**, **Stop**, and a **Running Apps Switcher** strip whenever 2+ iOS apps are open (tap an icon to switch directly, long-press an inactive chip to close its slot — works reliably even on OEM launchers that collapse same-package Recents cards).
- **Pinned Apps, IPA Export & Themes (`v0.12.0`)**: Compact 4-column Material 3 launcher grid separating pinned user/favorite apps at the top and all iOS apps at the bottom (long-press to pin/unpin), instant search, **Light / Dark / Follow System** theme switching, clean `.ipa` export (Share or Save `Payload/*.app` excluding account/save data while preserving Unix symlinks and executable permissions), per-app version and sandbox data inspection, clear data, full uninstall (removing bundle/data containers and disabling pinned shortcuts), Home Screen shortcuts (CgBI PNG decoding with the IpaBox badge), and optional built-in iOS tools (**Settings, Safari, Files, Photos, Camera, Notes, Clock, Calculator, and Calendar**).
- **Container File Sharing (`DocumentsProvider`)**: Built-in per-app file manager for importing/exporting files between Android and iOS app sandboxes, plus an Android Storage Access Framework `DocumentsProvider` accessible from system file managers.
- **Container Lite Mode & Grouped Settings (`v0.14.0`)**: Optional **Container Lite Mode** (`-lite6` daemon & wallpaper pruning, opt-in / off by default while keeping critical system daemons & widgets functional alongside boot-wait hints & timeout protection), compact grouped Material 3 secondary settings subpages, and one-tap **Shut down container** to reclaim full memory.
- **In-App Updates & Safe System Reset (`v0.10.0`)**: Automatic and manual GitHub Release update checks (toggleable in Settings), container cache cleanup, and **Settings → Delete / Reinstall iOS system** to safely wipe iOS firmware, apps, and data and reclaim storage while preserving IpaBox settings and logs.

### Flexible App & Runtime Installation
- **Local `.ipa` Import, Symlink Preservation & Keychain Fix (`v0.14.0`)**: Import decrypted `.ipa` archives from the launcher or open/share `.ipa` files directly into IpaBox (with `ACTION_SEND_MULTIPLE` URI deduplication `#2052`), restoring ZIP Unix symlinks safely, filtering macOS `._` AppleDouble sidecars (`#1657`), checking `.app`/`Info.plist` completeness before publishing, and streaming header pre-checks in `ipabox-daemon` for large Mach-O executables. Includes a two-layer Keychain `-34018` fix (`ipabox-daemon` XML+DER entitlements on install + `ikernel` runtime synthesis).
- **URL / OTA (`itms-services://`) Installer**: Install apps via `itms-services://` manifest URLs or direct `.ipa` links, with optional trust for self-signed / LAN HTTPS certificates (no Android system CA installation required).
- **Online Firmware Setup or Local IPSW**: Download the base runtime components (with torn-chunk log recovery `#1645` and HTTP 206 range validation `#1646`) during the first-run wizard or import a local iPhone IPSW directly, followed by a background first-boot initialization step that pre-builds the app registry.

### GPU Acceleration, Input & Hardware Bridges
Synced with upstream `tiann/iDroid` `main` `b0846d3` (`c25c600` + `#1802`, `#1812`, `#2124`, `#2125`, `#2147`, `#2153`, `#2155`) and merged open PRs (including `#2176`, `#2174`, `#2167`, `#2144`, `#2140`, `#2122`, `#2111`, `#2109`, `#2103`, `#2100`, `#2098`, `#2096`, `#2065`, `#2057`, `#2055`, `#2052`, `#2018`, `#1988`, `#1955`, `#1947`, `#1941`, `#1929`, `#1896`, `#1809`, `#1718`, `#1713`, `#1703`, `#1632`, `#1502`, `#1356`, `#1280`, `#1196`, `#371`):
- **Vulkan GPU Rendering & Tunable Driver Stack (`v0.13.0`)**: Translates Metal to Vulkan (`reims-vgpu` + `metal2vulkan`) with **Mali-G925 / Immortalis / Dimensity** extended-range decode & sampling optimizations (`#1941`), Adreno two-subpass own-input defer (`#1718`), PVRTC decode (`#1502`), async `replaceRegion:` (`#1356`), memoryless MSAA resolve store elision (`#1713`), cached `VkFramebuffer` objects (`#1809`), idle pipeline cache checkpoint (`#2096`), `gpu-host` big.LITTLE cluster planner (`#1929` & `hw.perflevel` `#1280`), per-boot **GPU Driver** selector (`Auto / Turnip / System` with Adreno 710 `SM6475` preference `#1703`), and 4 **Turnip GPU Modes** (`Safe / UBWC+Hint / UBWC / Sysmem`).
- **Hardware Video Decode, Memory & SoC Compatibility (`v0.13.0`)**: Opt-in MediaCodec **H.264 / HEVC (Main & Main 10)** hardware decoding, CPU staging `frameBuffer` release on GPU handoff (`#2098`), private Unix domain sockets (`HostSocket` isolating `panel` / `audio` / `battery` / `wifi` links), `futex`-parked process watchers (`#2100`), parent-dir permission enforcement on `unlink`/`rmdir` (`#2111`), pre-PID signal guard (`#2103`), and `TASK_DYLD_INFO` (`#1196`).
- **3-Mode Refresh Rate, Display Scaling & Pixel-Perfect (`v0.13.0`)**: Choose **Auto / 60 Hz / 30 Hz** refresh limits, configurable logical **Display Zoom** (`320`–`520 pt`), **Render Quality** (`2x / 3x / Auto`), and **1:1 Pixel-Perfect display** (`#1896`) alongside 120 Hz ADPF pacing, prioritized touch framing (`PanelOutbox`), and Android keyboard forwarding.
- **Audio, Mic, Location, Haptics & Camera (`v0.13.0`)**: Added **Microphone (`MicLink`)** toggle with `RECORD_AUDIO` focus gating and **Location (`LocationLink`)** bridge alongside clean EOF audio drain (`#2055`), Darwin POSIX AIO media streaming, Camera2 front/back bridge with optional camera toggle, haptic feedback, and motion sensors.
- **Diagnostics, Crash Summary & Networking (`v0.13.0`)**: Built-in **Boot & Crash Diagnostics** (live RAM, Android thermal status, boot phase timings, FPS & Android display Hz `#2109`, last guest failure summary, and grouped `ikernel.log` crash counts), rotated ZIP log sharing (`#2057`), Wi-Fi bridge (`WifiLink`), Private DNS adherence, and on-demand iCloud / `dmd` (`#2088`) / `locationd` (`#2083`) support.
- **Navigation & System**: Android predictive-back swipe mapped to iOS back navigation, top status-bar swipe guard (preventing Android notification pulls from opening iOS Control Center), side-edge gesture exclusion, and optional persistent keep-alive foreground service.

### Developer Debug Bridge (Mac / PC)
Enable **Developer Debug Bridge** in **Settings** inside any installed APK — no local source checkout required on the user's computer:
1. **Browser Web Console**: Forward port `8765` over USB (`adb forward tcp:8765 tcp:8765`) and open `http://127.0.0.1:8765` (or enable LAN mode with the 16-character pairing token) to drag-and-drop `.ipa` files, launch/manage apps, and watch live logs.
2. **Mac / Linux CLI (`ipabox-dev`)**: Served directly from the installed phone APK at `/tools/ipabox-dev`.

---

## Requirements

- **CPU**: `arm64-v8a` with LSE `atomics` (`paca`/`pacg`/`lrcpc`/`jscvt` supported in hardware or emulated in software where needed).
- **Linux Kernel**: Linux `5.13+`, or Android `5.10` GKI with the PAC key-control `prctl` backport (`5.10+` on non-PAuth CPUs).
- **Memory**: `8 GB` RAM or higher recommended (`7 GB+` usable).
- **Storage**: ~`50 GB` free storage for online setup (~`39 GB` when using a local IPSW).
- **Android 12+ Background Process Limit**: Disable the phantom process limit in Developer Options or via ADB so container daemons stay alive.
- **IPA Compatibility**: Only **decrypted** (unencrypted App Store dumps or self-built / ad-hoc) `.ipa` packages are supported.
- **Coexistence with `tiann/iDroid`**: IpaBox uses package ID `dev.ipabox.app` and can be installed side by side with `tiann/iDroid` (`dev.idroid.panel`), but do not run both containers at the same time (they share loopback guest ports `127.0.0.1:27042` / `27043`).

---

## Quick Start

1. Install the latest `IpaBox` release APK on your Android device.
2. Complete the guided **Setup Wizard** (Device Check → GPU Check → Background Process Limit → Runtime Firmware Setup → First-Boot Initialization).
3. Tap **Import IPA** (or **Install from URL / OTA**) on the home screen to install a decrypted `.ipa`.
4. Tap an app card to launch it directly, or tap **Pin to Home** to add an Android Home Screen shortcut.
5. When finished, tap **Stop Container** on the home screen (or inside the floating control bar) to free memory and flush the Vulkan shader cache.

---

## Community & Feedback

- **QQ Group**: **`1078522768`** — also accessible directly in-app via **Settings → QQ Group** (one-tap jump into QQ, or automatic clipboard copy if QQ is not installed).
- **Bug Reports**: When reporting issues on [GitHub Issues](https://github.com/wkbin/IpaBox/issues) or in the QQ group, please attach a diagnostic ZIP exported from **Settings → Share logs** (includes container, GPU host, setup logs, and IPv4 default route summary).

---

## Developer Debugging from Mac / PC

With **Developer Debug Bridge** enabled in Settings:

```bash
# 1. USB debugging via ADB forward (recommended)
adb forward tcp:8765 tcp:8765

# 2. Download the CLI directly from your phone (or open http://127.0.0.1:8765 in a browser)
curl -fsSL http://127.0.0.1:8765/tools/ipabox-dev -o ~/.local/bin/ipabox-dev && chmod +x ~/.local/bin/ipabox-dev

# 3. Build & run an Xcode project on IpaBox and tail live logs
ipabox-dev build-run --project MyApp.xcodeproj --scheme MyApp
ipabox-dev logs -f
```

Direct `curl` upload also works from any machine:

```bash
curl -X POST --data-binary @MyApp.ipa "http://127.0.0.1:8765/v1/install?launch=1"
```

> **Xcode Run Script tip**: Add a post-build script phase:
> ```bash
> if [ -x ~/.local/bin/ipabox-dev ] && [ -n "$TARGET_BUILD_DIR/$FULL_PRODUCT_NAME" ]; then
>   ~/.local/bin/ipabox-dev install "$TARGET_BUILD_DIR/$FULL_PRODUCT_NAME" --launch
> fi
> ```

---

## Known Limitations

- **Encrypted App Store IPAs**: FairPlay-encrypted `.ipa` binaries cannot run; apps must be decrypted first.
- **Networking in Certain Apps**: Host IPv4 default route and DNS sync (`NetworkLink` + `idroid-dns`) is enabled for `NSURLSession` and Safari traffic, while some apps using custom C/C++ networking stacks or depending on missing upstream kernel hooks may still hit compatibility limitations.
- **Firmware**: IpaBox contains no Apple firmware; required system files are prepared on-device from Apple's official servers or a user-supplied IPSW.

---

## Architecture & Building from Source

```text
├── app/                     # Android app (Jetpack Compose Material 3 + Java container runtime)
│   └── jni/                 # Zero-copy SurfaceControl panel & display relay (libipaboxpanel.so / libipaboxrelay.so)
├── guest/ipabox-daemon/     # iOS guest daemon for IPA install, direct app launch, exit/crash state & uninstall
├── tools/ipabox-dev         # Zero-dependency Python CLI served by DevBridgeServer
├── scripts/                 # Build scripts (build-apk.ps1, build-native.sh, build-daemon.sh, etc.)
└── tests/                   # Mach-O codesign & Developer Debug Bridge integration tests
```

1. **Native Android JNI libraries** (WSL / Linux + Android NDK r29):
   ```bash
   ANDROID_NDK=/path/to/android-ndk-r29 bash scripts/build-native.sh
   ```
2. **Android Release APK** (Windows PowerShell + Gradle + Android SDK build-tools + JDK/JBR):
   ```powershell
   powershell -ExecutionPolicy Bypass -File scripts/build-apk.ps1 -BuildType release
   ```
   Output: `build/apk/IpaBox-v0.12.0-release.apk` (pass `-BuildType debug` for `IpaBox-v0.12.0-debug.apk`).
3. **iOS Guest Daemon** (`arm64e`, macOS Xcode iOS SDK or WSL Clang + `ld64.lld`):
   ```bash
   bash scripts/build-daemon.sh
   ```
   GitHub Actions workflow [`.github/workflows/build.yml`](.github/workflows/build.yml) builds `ipabox-daemon` (`macos-latest`) and runs unit tests (`ubuntu-latest`).

---

## License & Credits

IpaBox is free software licensed under the **GNU General Public License v3.0 or later** ([`LICENSE`](LICENSE)).

Built upon and honoring upstream open-source projects:
- **[tiann/iDroid](https://github.com/tiann/iDroid)** (`GPL-3.0-or-later`) — `ikernel`, `gpu-host`, `fwprep`, `iDroidAudio`, `CameraLink`, `display_link`, Android setup & firmware pipeline.
- **[steelbrain/reims-vgpu](https://github.com/steelbrain/reims-vgpu)** & **[steelbrain/metal2vulkan](https://github.com/steelbrain/metal2vulkan)** (`GPL-2.0-or-later OR LGPL-3.0-or-later`) — Vulkan GPU virtualization & Metal-to-Vulkan translation.
- **Mesa Turnip** & **`libadrenotools`** — Adreno Vulkan driver fallback support.
- **`go-apfs`** (`Apache-2.0`), **`lzfse-cgo`** (`MIT` / `BSD-3-Clause`), **`go-plist`** (`BSD`), **`golang-lru`** (`MPL-2.0`).
