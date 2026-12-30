<div align="center">

<img src="docs/assets/logo.png" width="128" height="128" alt="IpaBox Logo" />

# IpaBox

**Run decrypted iOS & iPadOS `.ipa` apps directly on Android (`arm64-v8a`) with an Apple HIG launcher.**

[![Release](https://img.shields.io/badge/release-v0.39.0-007AFF?style=flat-square&logo=github)](https://github.com/wkbin/IpaBox/releases/latest)
[![Beta](https://img.shields.io/badge/channel-rolling%20beta-5856D6?style=flat-square)](https://github.com/wkbin/IpaBox/releases/tag/beta)
[![Platform](https://img.shields.io/badge/platform-Android%20arm64--v8a-34C759?style=flat-square&logo=android&logoColor=white)](https://github.com/wkbin/IpaBox/releases/latest)
[![License](https://img.shields.io/badge/license-GPL--3.0--or--later-8E8E93?style=flat-square)](LICENSE)
[![QQ Group](https://img.shields.io/badge/QQ%20Group-1078522768-30B0C7?style=flat-square)](#community--feedback)

[English](README.md) · [简体中文](README.zh-CN.md)

</div>

## Screenshots

<div align="center">
<table>
  <tr>
    <td align="center"><img src="docs/assets/screenshot-apps.png" width="210" alt="Apps Launcher" /><br /><sub><b>Apps Launcher</b></sub></td>
    <td align="center"><img src="docs/assets/screenshot-store.png" width="210" alt="IPA Repo Store" /><br /><sub><b>IPA Repo Store</b></sub></td>
    <td align="center"><img src="docs/assets/screenshot-toolbox.png" width="210" alt="Toolbox" /><br /><sub><b>Toolbox</b></sub></td>
    <td align="center"><img src="docs/assets/screenshot-settings.png" width="210" alt="Settings" /><br /><sub><b>Settings</b></sub></td>
  </tr>
</table>
</div>

## Features

- **Apple HIG Interface & Tablet Adaptation**: Native iOS 18-inspired Compose launcher with Light/Dark mode, classic tab bar plus optional **Floating Liquid Glass** capsule, A–Z quick-jump index, customizable grid/icon-only layout, favorites & app hiding, and **Tablet Landscape / iPadOS Sidebar** adaptation.
- **Direct Launch, Smart Back & Fast Lite Mode**: Launch iOS/iPadOS apps directly from IpaBox or Android Home Screen shortcuts with separate Recents cards, swipe-to-kill sync, floating quick-switcher controls, 9-step Smart Android Back gesture bridging, and optional **Fast Lite Mode** (`ipa-board` lightweight ~36-daemon host + native Android permission dialogs, automatically falling back to full `SpringBoard` when Tweaks, CarPlay, or iPadOS is active).
- **Dual-Mode Firmware Setup & IPA Repo Store**: Choose **Standard Full Setup (Recommended)** for full offline use and maximum compatibility, **1.5 GB Streamed Setup** (`Lazy Store`, ~`3.2 GB` free space), or **Local IPSW On-Demand Extraction**; import decrypted `.ipa` files, install via `itms-services://` OTA links, or browse built-in/custom AltStore/ESign JSON repositories with incremental single-app LaunchServices registration.
- **iPhone & iPadOS Dual-Container & Device Spoofing**: Run separate iPhone and iPadOS containers; simulate iPhone/iPad device models (with `sysctl`, DeviceTree `/product`, and `MobileGestalt` cache sync) and customize device serial/identity.
- **Clipboard Sync, Toolbox & File Sharing**: **Android ↔ iOS bidirectional clipboard sync** for plain text & URLs, built-in Sileo/Irisin & tweak injection management (`RootHide` / `Rootless`), virtual GPS location, container file manager, direct iOS Photos import, Android `DocumentsProvider` integration, optional read-only Android shared folder, and **per-app diagnostic log recording**.
- **Vulkan GPU Acceleration & Hardware Bridges**: Metal-to-Vulkan rendering (`Auto / Turnip / PanVK / System`) with Mali-G925/Dimensity & Adreno Turnip optimizations, shader precompilation, hardware video decode, 120 Hz frame pacing, cutout mask, plus Float32 audio, mic (echo cancellation), GPU/virtual camera, Bluetooth, torch, proxy sync, location, and RichTap/system haptics bridges.
- **Developer Debug Bridge**: Built-in Web Console (`http://127.0.0.1:8765`) and `ipabox-dev` CLI for installing apps and streaming logs from Mac/Linux/Windows.

## Requirements

- **CPU**: `arm64-v8a` with LSE `atomics`
- **Kernel**: Linux `5.13+` (or Android `5.10+` GKI)
- **RAM**: `6 GB+` required (`8 GB+` recommended)
- **Storage**: ~`50 GB` online / ~`39 GB` local IPSW for **Standard Full Setup** (recommended), or ~`3.2 GB` free space for `1.5 GB` **Streamed Setup** / local lazy extraction
- **Android 12+**: Disable the phantom process limit in Developer Options / ADB so container daemons stay alive
- **Apps**: Decrypted `.ipa` files only (FairPlay-encrypted App Store `.ipa` packages are not supported)
- **Coexistence**: Uses package ID `dev.ipabox.app` cleanly alongside `tiann/iDroid`, though only one container should run at a time

## Quick Start

1. Install the latest APK from [Releases](https://github.com/wkbin/IpaBox/releases/latest).
2. Complete the first-run Setup Wizard and choose **Standard Full Setup** (recommended) or **1.5 GB Streamed Setup**.
3. Tap **+** / **Import .ipa** (or **Install from URL / OTA**) to add a decrypted `.ipa`.
4. Tap an app to launch it, or pin it to your Android Home Screen.

## Developer Debugging

Enable **Developer Debug Bridge** in **Toolbox** or **Settings**, then run:

```bash
adb forward tcp:8765 tcp:8765
curl -fsSL http://127.0.0.1:8765/tools/ipabox-dev -o ~/.local/bin/ipabox-dev && chmod +x ~/.local/bin/ipabox-dev
ipabox-dev build-run --project MyApp.xcodeproj --scheme MyApp
ipabox-dev logs -f
```

## Community & Feedback

- **QQ Group**: `1078522768` (or tap **Settings → Community QQ Group** inside the app)
- **Bug Reports**: Open an issue on [GitHub Issues](https://github.com/wkbin/IpaBox/issues) with a diagnostic log ZIP exported from **Toolbox → Share Diagnostic Logs**.

## Building from Source

- **Android JNI libs**: `ANDROID_NDK=/path/to/android-ndk-r29 bash scripts/build-native.sh`
- **Guest runtime dylibs & `IPABoard.app`**: `ANDROID_NDK=/path/to/android-ndk-r29 bash scripts/build-guest-opt.sh`
- **Release APK**: `powershell -ExecutionPolicy Bypass -File scripts/build-apk.ps1 -BuildType release`
- **Guest daemon (`arm64e`)**: `bash scripts/build-daemon.sh`

## License & Credits

Licensed under **GPL-3.0-or-later** ([`LICENSE`](LICENSE)).
- Built upon **[tiann/iDroid](https://github.com/tiann/iDroid)**, **[steelbrain/reims-vgpu](https://github.com/steelbrain/reims-vgpu)**, **[steelbrain/metal2vulkan](https://github.com/steelbrain/metal2vulkan)**, and **Mesa Turnip / PanVK**.
- Special thanks and reference credit to **[Ma7moud3ly/IpaEngine](https://github.com/Ma7moud3ly/IpaEngine)** for its pioneering implementations of on-demand streamed firmware (`Lazy Store`), the lightweight `ipa-board` single-app scene host, Android back-gesture bridging, incremental LaunchServices registration, and guest runtime slimming.
