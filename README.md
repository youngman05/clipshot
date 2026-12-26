<div align="center">

# 📸 ClipShot

**电脑截图经蓝牙自动写入平板剪贴板，在享做笔记中长按即可粘贴**

[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](./LICENSE)
[![Platform](https://img.shields.io/badge/Platform-Android%2FHarmonyOS_%2B_Windows-informational.svg)](#%EF%B8%8F-从源码运行与构建)
[![Transport](https://img.shields.io/badge/Bluetooth-Classic_RFCOMM-0082FC?logo=bluetooth&logoColor=white)](./protocol.md)
[![Stack](https://img.shields.io/badge/Stack-Java_%7C_Python-2563EB?logo=python&logoColor=white)](#%F0%9F%93%81-工程结构)
[![Version](https://img.shields.io/badge/Version-2.0.0-059669.svg)](./CHANGELOG.md)

</div>

在 Windows 上按 `Win + Shift + S` 截图（或复制任意图片）后，ClipShot 会通过 **Bluetooth Classic RFCOMM** 把无损 PNG 自动推送到平板并写入**系统剪贴板**；切到**享做笔记**等手写笔记软件，长按画布点「粘贴」即可插入。

无需微信文件传输助手中转、无需插 USB 数据线、无需同一 Wi-Fi，也不申请 `INTERNET` 权限。

## ✨ 核心特性

- **🔵 纯蓝牙自动直连**：系统配对一次后，打开 App 或重开蓝牙自动连接；默认 RFCOMM 通道 `12`，避免与 [JustSayIt](https://github.com/youngman05/JustSayIt) 的通道 `10` 冲突。
- **🖼️ 二进制帧无损传图**：5 字节帧头（`[1B type][4B length]`）直传原始 PNG 字节，无 base64 体积膨胀，课件文字保持锐利。
- **💻 智能置顶电脑设备**：已配对蓝牙列表自动识别并置顶「电脑」类设备，支持查看全部已配对设备与一键重连。
- **⚡ 笔记软件深度友好**：
  - 私有 `FileProvider` URI 与「相册兼容 URI」双模式（单图覆盖写入，不刷屏相册）。
  - 可选桌面悬浮球「拉图」、下拉控制中心快捷磁贴「同步截图」。
  - 通知栏快捷按钮 + 一键引导省电白名单与悬浮窗权限。
- **🪶 极简零重依赖**：电脑端仅依赖 `Pillow`（使用 Python 标准库原生 `AF_BTH` Socket）；平板端纯原生 Java + Android SDK 构建，无 Gradle / AndroidX 包袱，APK 仅约 **45 KB**。

## 📱 平板端界面

适配华为 MatePad Air 等平板横屏 3:2 比例的双栏布局，展示蓝牙连接状态、已配对设备列表、实时截图预览与三步引导卡片（窄屏/分屏自动切换单栏）。

<p align="center">
  <img src="docs/images/tablet-home.jpg" alt="ClipShot 平板端主界面：蓝牙自动连接、已配对设备列表、截图预览与偏好设置" width="760">
</p>

## 🔗 首次连接与使用

1. **系统蓝牙配对**：在 Windows「设置 → 蓝牙和其他设备」与平板「设置 → 蓝牙」中完成一次经典蓝牙配对。
2. **启动电脑端**：双击根目录 `start_clipshot.bat`，等待顶部状态显示蓝牙监听中（默认通道 `12`）。
3. **打开平板端**：打开 **ClipShot**，授予「蓝牙 / 附近设备」权限；在左侧列表中点击你的电脑（若已开启自动探测也会自动连上）。
4. **开始摘抄**：在电脑上按 `Win + Shift + S` 截图，平板轻震提示后，在享做笔记中长按画布点「粘贴」即可。

> **提示**：可在「偏好与权限」中按需开启 **悬浮球「拉图」**（在笔记画布上方一键拉取最新截图）或 **相册兼容 URI 模式**（兼容不支持私有 URI 的应用）。

## 🛠️ 从源码运行与构建

### 🖥️ Windows 桌面端

需要 Windows、可用蓝牙适配器，以及包含 Tkinter 的 Python 3.10+：

```powershell
python -m pip install pillow
python pc/clipshot_server.py
```

也可以直接双击根目录的 `start_clipshot.bat`，或创建无控制台黑框的桌面快捷方式：

```powershell
powershell -ExecutionPolicy Bypass -File pc\install-desktop-shortcut.ps1
# 如需同时加入开机自启，附加 -AutoStart 参数
powershell -ExecutionPolicy Bypass -File pc\install-desktop-shortcut.ps1 -AutoStart
```

或使用无界面后台模式：

```powershell
python pc/clipshot_server.py --headless
```

### 📱 Android / HarmonyOS 平板端

需要 JDK 11+ 与 Android SDK（`platforms/android-35`、`build-tools/35.0.0`），无需 Gradle 或 Android Studio 同步：

```powershell
powershell -ExecutionPolicy Bypass -File android\build_apk.ps1
adb install -r ClipShot.apk
```

构建产物位于仓库根目录 `ClipShot.apk`（已加入 `.gitignore`，不提交进 Git 历史）。

### 🧪 快速自检

```powershell
python -c "import sys; sys.path.insert(0, 'pc'); import bluetooth_server as bs; print(bs.get_bluetooth_address())"
```

## 🔧 排查连接问题

- **列表里看不到电脑**：先确认两端已完成**系统经典蓝牙配对**；列表默认只展示前 4 个并置顶电脑设备，可点击「查看全部已配对设备」。
- **一直显示「正在连接 / 自动重试」**：确认电脑端 ClipShot 正在运行，且两端显示的 **RFCOMM 通道号一致**（默认为 `12`，点击平板右上角「通道 12」胶囊可修改）。
- **后台偶尔被杀**：在平板「偏好与权限」中确认 **省电白名单** 显示为绿色 `✓`。
- **享做笔记无法粘贴图片**：开启 **相册兼容 URI 模式** 后重新截图再试。

电脑端配置位于 `%LOCALAPPDATA%\ClipShot\desktop.json`。

## 📁 工程结构

```text
clipshot/
├── pc/
│   ├── bluetooth_server.py     # Windows AF_BTH RFCOMM 二进制帧服务端
│   ├── clipshot_server.py      # 剪贴板监听 + 蓝牙广播 + Tkinter 桌面 GUI
│   ├── clipshot.ico            # 桌面快捷方式图标
│   └── install-desktop-shortcut.ps1 # 创建桌面快捷方式（可选开机自启）
├── android/
│   ├── AndroidManifest.xml
│   ├── build_apk.ps1           # 无 Gradle 一键编译签名脚本 (aapt2 + javac + d8)
│   ├── res/                    # 圆角矢量图标、单色通知图标与主题
│   └── src/com/clipshot/receiver/
│       ├── BtClient.java       # Classic Bluetooth RFCOMM 固定通道客户端
│       ├── ClipSyncService.java# 自动连接/重连前台服务 + 悬浮球
│       ├── ClipWriter.java     # PNG 校验 + 写入系统剪贴板
│       ├── ClipFileProvider.java
│       ├── ClipTileService.java
│       ├── MainActivity.java   # 双栏响应式 UI + 自定义 ToggleView
│       └── Prefs.java
├── docs/images/
│   └── tablet-home.jpg         # 平板端实机界面预览
├── protocol.md                 # 蓝牙二进制帧通信协议
├── CHANGELOG.md                # 版本变更记录
└── start_clipshot.bat          # 电脑端启动入口
```

## 🙏 参考项目

本项目的蓝牙 Classic RFCOMM 固定通道直连方案与 README 结构参考了 [JustSayIt](https://github.com/youngman05/JustSayIt)（MIT，Copyright © youngman05）。

## 📄 开源协议

本项目基于 [MIT License](./LICENSE) 开源。
