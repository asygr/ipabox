<div align="center">

<img src="docs/assets/logo.png" width="128" height="128" alt="IpaBox Logo" />

# IpaBox

**在 Android（`arm64-v8a`）上直接导入并启动未加密 iOS / iPadOS `.ipa` 应用的 Apple HIG 风格容器。**

[![正式版](https://img.shields.io/badge/release-v0.40.1-007AFF?style=flat-square&logo=github)](https://github.com/wkbin/IpaBox/releases/latest)
[![预览版](https://img.shields.io/badge/channel-rolling%20beta-5856D6?style=flat-square)](https://github.com/wkbin/IpaBox/releases/tag/beta)
[![平台](https://img.shields.io/badge/platform-Android%20arm64--v8a-34C759?style=flat-square&logo=android&logoColor=white)](https://github.com/wkbin/IpaBox/releases/latest)
[![开源协议](https://img.shields.io/badge/license-GPL--3.0--or--later-8E8E93?style=flat-square)](LICENSE)
[![交流 QQ 群](https://img.shields.io/badge/QQ%20群-1078522768-30B0C7?style=flat-square)](#交流与反馈)

[简体中文](README.zh-CN.md) · [English](README.md)

</div>

## 界面预览

<div align="center">
<table>
  <tr>
    <td align="center"><img src="docs/assets/zh/screenshot-apps.png" width="210" alt="应用主页" /><br /><sub><b>应用主页</b></sub></td>
    <td align="center"><img src="docs/assets/zh/screenshot-store.png" width="210" alt="软件源商店" /><br /><sub><b>软件源商店</b></sub></td>
    <td align="center"><img src="docs/assets/zh/screenshot-toolbox.png" width="210" alt="工具箱" /><br /><sub><b>工具箱</b></sub></td>
    <td align="center"><img src="docs/assets/zh/screenshot-settings.png" width="210" alt="设置" /><br /><sub><b>设置</b></sub></td>
  </tr>
</table>
</div>

## 核心特性

- **Apple HIG 界面与平板横屏适配**：原生 Compose 打造 iOS 18 风格启动器，支持浅色/深色外观、经典底栏与可选 **悬浮液态玻璃胶囊**、A–Z 首字母索引、自定义网格列数/纯图标模式、隐藏与置顶分区，以及 **平板横屏 iPadOS 侧边栏** 自适应布局。
- **直启应用、智能返回与极速精简模式**：点击应用或桌面快捷方式即可直启目标 iOS/iPadOS 应用，支持 Android 多任务独立卡片、划掉卡片同步终止应用、悬浮切换条、9 级 Android 智能返回手势桥接，以及可选的 **极速精简模式**（以轻量宿主 `ipa-board` 替代桌面并仅保留约 36 个核心服务 + 原生权限弹窗，开启插件注入、CarPlay 或切换 iPad 时自动保留完整桌面）。
- **双模式固件安装与软件源商店**：默认推荐 **标准完整安装（原版）** 获得离线体验与最佳兼容性；同时提供约 `1.5 GB` 下载（仅需 `3.2 GB` 空间）的 **极速流式安装（`Lazy Store`）** 与 **本地 IPSW 离线按需提取**；支持导入未加密 `.ipa`、`itms-services://` OTA 安装、内置/自定义 AltStore / ESign JSON 软件源与单应用增量注册提速。
- **iPhone / iPadOS 双容器与机型伪装**：支持独立运行 iPhone 与 iPadOS 双容器；支持模拟多种 iPhone / iPad 机型（同步 `sysctl`、DeviceTree `/product` 与 `MobileGestalt` 缓存）并自定义设备序列号与标识。
- **剪贴板互通、工具箱与文件共享**：支持 **Android ↔ iOS 双向文本与链接剪贴板互通**；内置工具箱，集成 Sileo / Irisin 与插件注入管理（`RootHide` / `Rootless`）、虚拟 GPS 定位、应用沙盒文件管理、直接导入 iOS 相册、Android `DocumentsProvider` 接入、可选的只读安卓共享目录，以及 **应用级诊断日志录制**。
- **Vulkan GPU 加速与系统桥接**：支持 `自动 / Turnip / PanVK / 系统驱动` 切换、Mali-G925 / 天玑与 Adreno Turnip 优化、着色器预编译、硬件视频解码、120 Hz 帧率调度、挖孔遮罩，以及 Float32 音频、麦克风（回声消除）、GPU/虚拟相机、蓝牙、手电筒、代理同步、定位与 RichTap/系统触感桥接。
- **开发者调试桥**：内置网页控制台（`http://127.0.0.1:8765`）与 `ipabox-dev` 命令行工具，支持通过 ADB 或局域网装包与实时查看日志。

## 运行要求

- **处理器**：`arm64-v8a`（需支持 LSE 原子指令）
- **Linux 内核**：`5.13+`（或 Android `5.10+` GKI 内核）
- **内存**：最低 `6 GB+` 内存（建议 `8 GB+`）
- **存储空间**：**标准完整安装**（推荐）在线准备需约 `50 GB`（本地 IPSW 约 `39 GB`）；**极速流式安装** 或本地 IPSW 按需提取仅需约 `3.2 GB` 可用空间
- **Android 12+**：建议关闭开发者选项中的“停用子进程限制”，避免容器后台被系统杀掉
- **应用格式**：仅支持未加密（已砸壳 / 自签名 / 开发者打包）的 `.ipa` 文件（不支持带 FairPlay 加密的 App Store 包）
- **共存说明**：使用包名 `dev.ipabox.app`，可与 `tiann/iDroid` 同机安装，但请勿同时运行两个容器

## 快速上手

1. 前往 [Releases](https://github.com/wkbin/IpaBox/releases/latest) 下载并安装最新 APK。
2. 首次打开按向导完成环境检测，并选择 **标准完整安装（推荐）** 或 **极速流式安装（1.5 GB）**。
3. 在主页点击 **+** / **导入安装 IPA**（或 **链接安装**）添加未加密 `.ipa`。
4. 点击应用图标直接启动，或添加到 Android 桌面快捷方式。

## 开发者调试

在 **工具箱** 或 **设置** 中开启 **开发者调试桥** 后，可在电脑端联调：

```bash
adb forward tcp:8765 tcp:8765
curl -fsSL http://127.0.0.1:8765/tools/ipabox-dev -o ~/.local/bin/ipabox-dev && chmod +x ~/.local/bin/ipabox-dev
ipabox-dev build-run --project MyApp.xcodeproj --scheme MyApp
ipabox-dev logs -f
```

## 交流与反馈

- **交流 QQ 群**：`1078522768`（也可在应用内通过 **设置 → 交流 QQ 群** 一键跳转）
- **问题反馈**：在 [GitHub Issues](https://github.com/wkbin/IpaBox/issues) 或 QQ 群反馈时，请通过 **工具箱 → 分享诊断日志** 导出日志压缩包。

## 源码构建

- **Android JNI 原生库**：`ANDROID_NDK=/path/to/android-ndk-r29 bash scripts/build-native.sh`
- **Guest 注入库与 `IPABoard.app`**：`ANDROID_NDK=/path/to/android-ndk-r29 bash scripts/build-guest-opt.sh`
- **Release APK**：`powershell -ExecutionPolicy Bypass -File scripts/build-apk.ps1 -BuildType release`
- **Guest 守护进程（`arm64e`）**：`bash scripts/build-daemon.sh`

## 开源协议与致谢

基于 **GPL-3.0-or-later** 开源（[`LICENSE`](LICENSE)）。
- 底层基于 **[tiann/iDroid](https://github.com/tiann/iDroid)**、**[steelbrain/reims-vgpu](https://github.com/steelbrain/reims-vgpu)**、**[steelbrain/metal2vulkan](https://github.com/steelbrain/metal2vulkan)** 与 **Mesa Turnip / PanVK** 构建。
- 特别鸣谢与参考 **[Ma7moud3ly/IpaEngine](https://github.com/Ma7moud3ly/IpaEngine)** 在按需流式固件（`Lazy Store`）、轻量单应用宿主（`ipa-board`）、Android 返回手势桥接、LaunchServices 单应用增量注册及运行时精简方向上的优秀设计与开源实现。
