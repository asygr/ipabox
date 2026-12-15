# IpaBox

[简体中文](README.zh-CN.md) | [English](README.md)

> **最新版本**：[`v0.14.0`](https://github.com/wkbin/IpaBox/releases/latest) · **交流 QQ 群**：`1078522768` · **开源协议**：`GPL-3.0-or-later`

**IpaBox** 是一个面向 Android（`arm64-v8a`）的 **iOS 应用容器**：让你无需面对一整套独立 iOS 桌面系统，直接在原生的 Android 应用管理界面（或带 IpaBox 角标与干净应用名称的 Android 桌面快捷方式）中导入、管理和直启未加密（decrypted）的 `.ipa` 应用。

---

## 功能与亮点

### 以应用为中心的容器体验
- **直启应用与防 iOS 桌面闪露门控（`v0.10.0`）**：点击已安装的 iOS 应用或桌面快捷方式时自动唤醒容器，展示带圆角图标与苹果风格菊花加载指示器的启动过渡界面；通过底层 `ASurfaceControl` 门控（`appRevealAllowed`）在目标应用就绪前严格隐藏系统桌面并拦截误触，切换应用时平滑移交单活跃会话并在后台温热驻留。
- **多任务槽位与容器内悬浮切换条（`v0.10.0`）**：内置独立多文档任务槽位（`Slot0`–`Slot7`），并在右侧可拖动悬浮控制条中显示实时帧率（FPS）、一键 **主页**、**停止** 以及 **已打开应用切换条**——当同时打开 2 个及以上 iOS 应用时，展开悬浮条即可**点击图标一键直切**或**长按关闭**后台应用槽位（不受部分厂商桌面折叠同包名最近任务卡片的影响）。
- **置顶分区、IPA 导出与深浅主题（`v0.12.0`）**：基于 Jetpack Compose Material 3 的紧凑 4 列应用网格与实时搜索，将用户置顶应用固定在顶部、所有系统与第三方 iOS 应用展示在底部并支持长按置顶/取消置顶；支持 **浅色 / 深色 / 跟随系统** 主题切换、纯净 `.ipa` 导出（支持系统分享或保存到手机本地，仅打包 `Payload/*.app` 不含个人账号与存档，完整保留 Unix 软链接与可执行权限）、查看版本与沙盒数据大小、清除数据、彻底卸载、添加到 Android 桌面快捷方式（内置 CgBI PNG 解码与 IpaBox 角标），以及可选展示常用内置 iOS 工具（**设置、Safari 浏览器、文件、照片、相机、备忘录、时钟、计算器、日历**）。
- **容器文件互通（`DocumentsProvider`）**：内置单应用沙盒文件管理器，支持向 iOS 应用沙盒导入或导出文件，并通过 Android 存储访问框架 `DocumentsProvider` 直接在系统文件管理器中浏览容器文件。
- **容器精简模式与分组设置页（`v0.14.0`）**：升级为可选开关的 **容器精简模式（`-lite6`）**（默认关闭、可选开启，保留关键系统服务与桌面小组件兼容性，并新增启动等待提示与超时保护），配合 Material 3 分组二级页面与一键 **停止容器释放内存** 入口。
- **应用内更新检查与安全重装系统（`v0.10.0`）**：支持进入主页自动检查或手动检查 GitHub Release 新版本（可在「设置」中开关）、一键清理容器临时与着色器缓存，以及通过 **设置 → 删除 / 重装 iOS 系统** 安全清空系统根目录与内部应用数据并释放空间（保留 IpaBox 设置与日志）。

### 灵活的应用与运行时安装
- **本地 `.ipa` 导入、软链接还原与钥匙串增强（`v0.14.0`）**：支持在主页导入或通过系统「分享 / 打开方式」直接安装 `.ipa`（支持批量分享 URI 去重 `#2052`），解压时安全还原 Unix 软链接并过滤 macOS `._*` 边车文件，流式头部预检解决大型 Mach-O 安装内存溢出；结合 `ipabox-daemon` 补签与 `ikernel` 运行时权限兜底，进一步完善应用登录与钥匙串兼容性。
- **链接 / OTA（`itms-services://`）安装**：支持 `itms-services://` 清单链接与 `.ipa` 直链安装，内置可选信任局域网自签名 HTTPS 证书（无需给手机安装系统 CA 证书）。
- **在线下载或本地 IPSW 初始化**：首次引导支持从苹果服务器拉取必要运行时组件（支持断点分块日志校验 `#1645` 与 206 范围校验 `#1646`），也支持直接选择本地 `iPhone 14` 原版 IPSW 导入，并在初始化阶段后台预构建应用注册库。

### GPU 加速、交互与硬件桥接
已同步上游 `tiann/iDroid` `main` `b0846d3`（含 `c25c600` 与 `#1802`、`#1812`、`#2124`、`#2125`、`#2147`、`#2153`、`#2155`）并合并高价值 Open PR（涵盖 `#2176`、`#2174`、`#2167`、`#2144`、`#2140`、`#2122`、`#2111`、`#2109`、`#2103`、`#2100`、`#2098`、`#2096`、`#2065`、`#2057`、`#2055`、`#2052`、`#2018`、`#1988`、`#1955`、`#1947`、`#1941`、`#1929`、`#1896`、`#1809`、`#1718`、`#1713`、`#1703`、`#1632`、`#1502`、`#1356`、`#1280`、`#1196`、`#371` 等）：
- **Vulkan GPU 调优、驱动切换与缓存优化（`v0.13.0`）**：合入 **ARM Mali / 天玑** 采样与扩展范围解码优化（`#1941`）、Adreno 双 subpass 延迟回退（`#1718`）、PVRTC 解码（`#1502`）、异步 `replaceRegion:`（`#1356`）、省略无内存 MSAA resolve 回写（`#1713`）、`VkFramebuffer` 复用缓存（`#1809`）、空闲期 Vulkan pipeline cache 小增量落盘（`#2096`）以及 `gpu-host` 大小核集群绑核调度（`#1929` / `hw.perflevel` `#1280`）；设置页新增 **GPU 驱动切换**（自动 / Turnip / 系统驱动，骁龙 7s Gen2 `SM6475` 默认优先 Turnip `#1703`）及 **Turnip GPU 四档模式**（安全禁用 UBWC / UBWC+标志提示 / 启用 UBWC / 系统内存回退）。
- **三档刷新率、分辨率缩放与点对点显示（`v0.13.0`）**：将刷新率控制升级为 **自动 / 60 Hz / 30 Hz** 三档，新增 **屏幕缩放（`320`–`520 pt`）**、**渲染画质（`2x / 3x / 自动`）** 与 **像素点对点（1:1）居中显示**（`#1896`），兼顾低负载省电与原生清晰度。
- **麦克风、定位桥接与私有域套接字通信（`v0.13.0`）**：新增受窗口焦点门控的 **麦克风桥接（`MicLink`）** 与 **定位桥接（`LocationLink`）**，以及 GPU 接管时释放 CPU staging 帧缓冲（`#2098`）、音频 EOF 排空（`#2055`）、私有 Unix Domain Socket 替代环回 TCP（`HostSocket`）、空闲进程 watcher futex 停放（`#2100`）、`unlink`/`rmdir` 父目录权限校验（`#2111`）和信号投递竞态修复（`#2103`）。
- **内置启动与崩溃诊断及日志轮转（`v0.13.0`）**：设置页新增「**启动与崩溃诊断**」二级页，支持每秒实时刷新内存、Android 温控状态、启动阶段耗时、采样 FPS 与 Android 屏幕刷新率（`#2109`），查看并分享最近一次客体异常摘要，以及扫描显示近期应用/扩展崩溃统计；日志导出改用轮转归档（`#2057`），确保分享后仍可安全读取。
- **系统交互与保活**：支持全面屏预测返回手势映射、顶部状态栏下拉防误触护栏、左右边缘手势排除，以及可选后台常驻保活前台服务。

### 开发者调试桥（Mac / PC 无需拉源码）
在任意已安装的 IpaBox 设置页开启 **开发者调试桥** 即可直接联调：
1. **浏览器网页控制台**：通过 USB 端口转发（`adb forward tcp:8765 tcp:8765`）打开 `http://127.0.0.1:8765`（或开启局域网 Wi-Fi 模式配合 16 位配对令牌访问），直接在浏览器中拖入 `.ipa` 安装、启动/管理应用和查看实时日志。
2. **命令行工具 `ipabox-dev`**：直接由手机端 APK 内置提供（`/tools/ipabox-dev`），支持一键从 Xcode 工程编译推送并实时查看日志。

---

## 运行要求

- **处理器**：`arm64-v8a`，必须支持 LSE 原子指令（`atomics`）；缺少 `paca`/`pacg`/`lrcpc`/`jscvt` 的设备会以软件模拟运行。
- **Linux 内核**：Linux `5.13+`，或已合入 PAC 密钥控制 `prctl` 向后移植的 Android `5.10` GKI 内核（无 PAuth 指令的 CPU 需 `5.10+`）。
- **内存**：建议 `8 GB` 及以上内存（约 `7 GB+` 可用内存）。
- **存储空间**：在线准备运行时需约 `50 GB` 可用空间；使用本地 IPSW 导入需约 `39 GB` 可用空间。
- **Android 12+ 后台限制**：需解除系统子进程数量（幽灵进程）限制（可在开发者选项或通过 ADB 关闭），否则后台守护进程容易被系统强杀。
- **应用格式**：仅支持未加密（已砸壳 / 自签名 / 开发者打包）的 `.ipa` 文件。
- **与 `tiann/iDroid` 共存说明**：IpaBox 包名为 `dev.ipabox.app`，可与 `tiann/iDroid`（`dev.idroid.panel`）同机共存安装，但请勿同时启动运行两个容器（两者共用本地环回端口 `127.0.0.1:27042` / `27043`）。

---

## 快速上手

1. 下载并安装最新的 `IpaBox` Release APK。
2. 首次打开按引导完成 **设备检测 → GPU 检测 → 后台子进程设置 → 运行时准备 → 首次后台初始化**。
3. 回到主页后点击 **导入安装 IPA**（或 **链接 / 扫码安装**）安装未加密的 `.ipa`。
4. 直接点击应用卡片即可启动运行，也可以点击 **添加到桌面** 生成 Android 桌面快捷方式。
5. 暂时不用时，可在主页或右侧悬浮控制条点击 **停止容器**，释放后台内存并将 Vulkan 管线缓存写回磁盘。

---

## 交流与反馈

- **交流 QQ 群**：**`1078522768`** — 也可直接在应用内通过 **设置 → 交流 QQ 群** 一键跳转加群（未安装 QQ 时会自动复制群号）。
- **问题反馈**：在 [GitHub Issues](https://github.com/wkbin/IpaBox/issues) 或 QQ 群反馈问题时，建议通过 **设置 → 分享诊断日志** 导出日志 ZIP（包含容器、GPU Host、初始化日志以及 IPv4 路由诊断摘要）。

---

## Mac / PC 开发者调试

在设置页开启 **开发者调试桥** 后，在电脑终端执行：

```bash
# 1. USB ADB 端口转发（推荐，无需令牌）
adb forward tcp:8765 tcp:8765

# 2. 直接从手机拉取 ipabox-dev CLI（也可直接浏览器打开 http://127.0.0.1:8765）
curl -fsSL http://127.0.0.1:8765/tools/ipabox-dev -o ~/.local/bin/ipabox-dev && chmod +x ~/.local/bin/ipabox-dev

# 3. 从 Xcode 工程编译安装并跟踪实时日志
ipabox-dev build-run --project MyApp.xcodeproj --scheme MyApp
ipabox-dev logs -f
```

也可以直接用 `curl` 推送 `.ipa` 并启动：

```bash
curl -X POST --data-binary @MyApp.ipa "http://127.0.0.1:8765/v1/install?launch=1"
```

> **Xcode Run Script 技巧**：在 Xcode 的 Build Phases 中添加如下脚本，可每次编译完自动装入 IpaBox 并拉起：
> ```bash
> if [ -x ~/.local/bin/ipabox-dev ] && [ -n "$TARGET_BUILD_DIR/$FULL_PRODUCT_NAME" ]; then
>   ~/.local/bin/ipabox-dev install "$TARGET_BUILD_DIR/$FULL_PRODUCT_NAME" --launch
> fi
> ```

---

## 已知限制

- **加密 App Store IPA**：带有 FairPlay 加密的应用无法直接运行，需先使用未加密（已砸壳）安装包。
- **部分应用网络兼容**：已启用宿主机 IPv4 默认路由与 DNS 同步（`NetworkLink` + `idroid-dns`），Safari / `NSURLSession` 类系统网络请求可正常工作，但部分使用自定义底层 C/C++ 网络栈或依赖上游尚未完善的内核接口的第三方应用仍可能受限。
- **系统固件声明**：本仓库与 APK 不包含任何 Apple 系统固件；所需运行文件均由用户在本地设备从 Apple 官方服务器或自带 IPSW 合法提取准备。

---

## 架构概览与源码构建

```text
├── app/                     # Android 主应用（Jetpack Compose Material 3 + 容器生命周期管理）
│   └── jni/                 # 零拷贝 SurfaceControl 显示与中继（libipaboxpanel.so / libipaboxrelay.so）
├── guest/ipabox-daemon/     # 运行在 iOS 侧的守护进程，负责无签名 IPA 安装、应用直启、退出/崩溃监听与卸载
├── tools/ipabox-dev         # 零第三方依赖的 Python 调试 CLI（由调试桥直接提供下载）
├── scripts/                 # 构建脚本（build-apk.ps1、build-native.sh、build-daemon.sh 等）
└── tests/                   # Mach-O 重签名与开发者调试桥自动化测试
```

1. **构建 Android JNI 原生库**（WSL / Linux + Android NDK r29）：
   ```bash
   ANDROID_NDK=/path/to/android-ndk-r29 bash scripts/build-native.sh
   ```
2. **构建 Android Release APK**（Windows PowerShell + Gradle + Android SDK build-tools + JDK/JBR）：
   ```powershell
   powershell -ExecutionPolicy Bypass -File scripts/build-apk.ps1 -BuildType release
   ```
   构建产物位于 `build/apk/IpaBox-v0.12.0-release.apk`（传入 `-BuildType debug` 可生成 `IpaBox-v0.12.0-debug.apk`）。
3. **构建 iOS 端守护进程**（`arm64e`，macOS Xcode iOS SDK 或 WSL Clang + `ld64.lld`）：
   ```bash
   bash scripts/build-daemon.sh
   ```
   GitHub Actions 工作流 [`.github/workflows/build.yml`](.github/workflows/build.yml) 也会在 `macos-latest` 与 `ubuntu-latest` 上自动构建与执行测试。

---

## 开源协议与致谢

IpaBox 基于 **GNU General Public License v3.0 or later** 开源发布（详见 [`LICENSE`](LICENSE)）。

本项目基于并致敬以下上游开源项目：
- **[tiann/iDroid](https://github.com/tiann/iDroid)**（`GPL-3.0-or-later`）— `ikernel`、`gpu-host`、`fwprep`、`iDroidAudio`、`CameraLink`、`display_link` 及核心引导框架。
- **[steelbrain/reims-vgpu](https://github.com/steelbrain/reims-vgpu)** 与 **[steelbrain/metal2vulkan](https://github.com/steelbrain/metal2vulkan)**（`GPL-2.0-or-later OR LGPL-3.0-or-later`）— Vulkan GPU 虚拟化与 Metal-to-Vulkan 渲染翻译。
- **Mesa Turnip** 与 **`libadrenotools`** — Adreno Vulkan 驱动回退支持。
- **`go-apfs`**（`Apache-2.0`）、**`lzfse-cgo`**（`MIT` / `BSD-3-Clause`）、**`go-plist`**（`BSD`）、**`golang-lru`**（`MPL-2.0`）。
