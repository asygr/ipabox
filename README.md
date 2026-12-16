# IpaBox

[English](README.md) | [简体中文](README.zh-CN.md)

> **Latest Release**: [`v0.15.0`](https://github.com/wkbin/IpaBox/releases/latest) · **QQ Group**: `1078522768` · **License**: `GPL-3.0-or-later`

**IpaBox** is an app-centric iOS `.ipa` container for Android (`arm64-v8a`) that lets you import, manage, and launch decrypted iOS apps directly from a Material 3 launcher or Android Home Screen shortcuts.

## Features

- **Direct Launch & Independent Task Stacks**: Launch iOS apps straight from IpaBox or Home Screen shortcuts with separate Android Recents cards, floating quick-switcher controls, and automatic task-stack sync on in-iOS app switches.
- **Flexible Installation**: Import local decrypted `.ipa` files, share `.ipa` archives into IpaBox, or install via `itms-services://` OTA links; supports online runtime download or local IPSW setup.
- **Per-App Settings & Management**: Configure per-app display zoom, refresh rate cap, and fast app switching; pin favorites, search, export clean `.ipa` packages, inspect/clear sandbox data, or uninstall completely.
- **File Sharing**: Built-in container file manager, Android `DocumentsProvider` integration, and an optional read-only Android shared folder.
- **Vulkan GPU Acceleration & Tuning**: Metal-to-Vulkan rendering with selectable GPU drivers (`Auto / Turnip / System`), Turnip modes, hardware video decode, Container Lite Mode, Safe Mode, audio/mic/camera/location/haptics bridges, and launch/crash diagnostics.
- **Developer Debug Bridge**: Built-in Web Console (`http://127.0.0.1:8765`) and `ipabox-dev` CLI for installing apps and streaming logs from Mac/Linux/Windows.

## Requirements

- **CPU**: `arm64-v8a` with LSE `atomics`
- **Kernel**: Linux `5.13+` (or Android `5.10+` GKI)
- **RAM / Storage**: `8 GB+` RAM recommended; ~`50 GB` free storage (~`39 GB` with local IPSW)
- **Android 12+**: Disable the phantom process limit in Developer Options / ADB so container daemons stay alive
- **Apps**: Decrypted `.ipa` files only (FairPlay-encrypted App Store `.ipa` packages are not supported)
- **Coexistence**: Uses package ID `dev.ipabox.app` cleanly alongside `tiann/iDroid`, though only one container should run at a time

## Quick Start

1. Install the latest APK from [Releases](https://github.com/wkbin/IpaBox/releases/latest).
2. Complete the first-run Setup Wizard and runtime initialization.
3. Tap **Import IPA** (or **Install from URL / OTA**) to add a decrypted `.ipa`.
4. Tap an app to launch it, or pin it to your Android Home Screen.

## Developer Debugging

Enable **Developer Debug Bridge** in **Settings**, then run:

```bash
adb forward tcp:8765 tcp:8765
curl -fsSL http://127.0.0.1:8765/tools/ipabox-dev -o ~/.local/bin/ipabox-dev && chmod +x ~/.local/bin/ipabox-dev
ipabox-dev build-run --project MyApp.xcodeproj --scheme MyApp
ipabox-dev logs -f
```

## Community & Feedback

- **QQ Group**: `1078522768` (or tap **Settings → QQ Group** inside the app)
- **Bug Reports**: Open an issue on [GitHub Issues](https://github.com/wkbin/IpaBox/issues) with a diagnostic log ZIP exported from **Settings → Share logs**.

## Building from Source

- **Android JNI libs**: `ANDROID_NDK=/path/to/android-ndk-r29 bash scripts/build-native.sh`
- **Release APK**: `powershell -ExecutionPolicy Bypass -File scripts/build-apk.ps1 -BuildType release`
- **Guest daemon (`arm64e`)**: `bash scripts/build-daemon.sh`

## License & Credits

Licensed under **GPL-3.0-or-later** ([`LICENSE`](LICENSE)). Built upon **[tiann/iDroid](https://github.com/tiann/iDroid)**, **[steelbrain/reims-vgpu](https://github.com/steelbrain/reims-vgpu)**, **[steelbrain/metal2vulkan](https://github.com/steelbrain/metal2vulkan)**, and **Mesa Turnip**.
