# IpaBox

[简体中文](README.zh-CN.md) | [English](README.md)

> **最新版本**：[`v0.16.0`](https://github.com/wkbin/IpaBox/releases/latest) · **交流 QQ 群**：`1078522768` · **开源协议**：`GPL-3.0-or-later`

**IpaBox** 是一个以应用为中心的 Android（`arm64-v8a`）iOS `.ipa` 容器，支持在原生 Material 3 启动器或 Android 桌面快捷方式中直接导入、管理和启动未加密（已砸壳）的 iOS 应用。

## 核心特性

- **直启应用与独立任务栈**：点击应用或桌面快捷方式即可直启目标 iOS 应用，支持 Android 多任务独立卡片、悬浮切换条以及 iOS 内部跨应用跳转时自动同步对应任务栈。
- **灵活安装与初始化**：支持本地导入或系统分享安装 `.ipa`、通过 `itms-services://` OTA 链接安装，以及在线下载或本地 IPSW 初始化运行时。
- **单应用独立设置与管理**：支持按应用单独配置显示缩放、刷新率上限与快速切换；支持置顶分区、搜索、导出纯净 `.ipa`、清理沙盒数据与彻底卸载。
- **文件互通**：内置应用沙盒文件管理、Android `DocumentsProvider` 系统文件选择器接入，以及可选的只读安卓共享目录。
- **Vulkan GPU 加速与系统桥接**：支持 `自动 / Turnip / 系统驱动` 切换、硬件视频解码、容器精简模式、安全模式重启、麦克风/相机/定位/触感桥接与启动分段诊断。
- **开发者调试桥**：内置网页控制台（`http://127.0.0.1:8765`）与 `ipabox-dev` 命令行工具，支持通过 ADB 或局域网装包与实时查看日志。

## 运行要求

- **处理器**：`arm64-v8a`（需支持 LSE 原子指令）
- **Linux 内核**：`5.13+`（或 Android `5.10+` GKI 内核）
- **内存与存储**：建议 `8 GB+` 内存；在线准备需约 `50 GB` 可用空间（本地 IPSW 约 `39 GB`）
- **Android 12+**：建议关闭开发者选项中的“停用子进程限制”，避免容器后台被系统杀掉
- **应用格式**：仅支持未加密（已砸壳 / 自签名 / 开发者打包）的 `.ipa` 文件（不支持带 FairPlay 加密的 App Store 包）
- **共存说明**：使用包名 `dev.ipabox.app`，可与 `tiann/iDroid` 同机安装，但请勿同时运行两个容器

## 快速上手

1. 前往 [Releases](https://github.com/wkbin/IpaBox/releases/latest) 下载并安装最新 APK。
2. 首次打开按向导完成环境检测与运行时初始化。
3. 在主页点击 **导入安装 IPA**（或 **链接安装**）添加未加密 `.ipa`。
4. 点击应用图标直接启动，或添加到 Android 桌面快捷方式。

## 开发者调试

在 **设置** 中开启 **开发者调试桥** 后，可在电脑端联调：

```bash
adb forward tcp:8765 tcp:8765
curl -fsSL http://127.0.0.1:8765/tools/ipabox-dev -o ~/.local/bin/ipabox-dev && chmod +x ~/.local/bin/ipabox-dev
ipabox-dev build-run --project MyApp.xcodeproj --scheme MyApp
ipabox-dev logs -f
```

## 交流与反馈

- **交流 QQ 群**：`1078522768`（也可在应用内通过 **设置 → 交流 QQ 群** 一键跳转）
- **问题反馈**：在 [GitHub Issues](https://github.com/wkbin/IpaBox/issues) 或 QQ 群反馈时，请通过 **设置 → 分享诊断日志** 导出日志压缩包。

## 源码构建

- **Android JNI 原生库**：`ANDROID_NDK=/path/to/android-ndk-r29 bash scripts/build-native.sh`
- **Release APK**：`powershell -ExecutionPolicy Bypass -File scripts/build-apk.ps1 -BuildType release`
- **Guest 守护进程（`arm64e`）**：`bash scripts/build-daemon.sh`

## 开源协议与致谢

基于 **GPL-3.0-or-later** 开源（[`LICENSE`](LICENSE)）。感谢 **[tiann/iDroid](https://github.com/tiann/iDroid)**、**[steelbrain/reims-vgpu](https://github.com/steelbrain/reims-vgpu)**、**[steelbrain/metal2vulkan](https://github.com/steelbrain/metal2vulkan)** 与 **Mesa Turnip**。
