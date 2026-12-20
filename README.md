# ClipShot

**纯蓝牙直连**的 Windows 截图秒传平板剪贴板工具，专为在平板上使用**享做笔记**等手写笔记软件做摘抄设计。

蓝牙传输方案参考了 [JustSayIt](https://github.com/youngman05/JustSayIt) 的 Windows `AF_BTH` / Classic Bluetooth RFCOMM 固定通道直连架构，并升级为二进制长度前缀帧协议以无损传输 PNG 截图。

在 Windows 上按 `Win + Shift + S` 截图（或复制任意图片）后，图片通过蓝牙自动推送到平板并写入**系统剪贴板**；切到享做笔记，长按画布点击「粘贴」即可插入。

## 特性

- **纯蓝牙自动连接**：无需 USB 数据线、无需同一 Wi-Fi、无需公网/局域网 IP。系统配对一次后，打开 App 或重开蓝牙自动重连。
- **二进制帧无损传图**：5 字节帧头（`[1B type][4B length]`）直传原始 PNG 字节，无 base64 膨胀。
- **零重依赖**：
  - 电脑端仅依赖 `Pillow`（标准库原生 `AF_BTH` 蓝牙 Socket，无需 `pybluez`）。
  - 平板端纯原生 Java + Android SDK 构建，无 Gradle/AndroidX 包袱，安装包仅 ~40 KB，不需要 `INTERNET` 权限。
- **默认 RFCOMM 通道 12**：避免与 `JustSayIt` 默认通道 `10` 冲突。
- **笔记软件友好**：
  - 私有 `FileProvider` URI 与「相册兼容 URI」双模式（单图覆盖，不刷屏相册）。
  - 可选桌面悬浮球「拉图」、下拉控制中心快捷磁贴「同步截图」。
  - 响应式平板双栏 UI，实时状态胶囊、自定义滑动开关与权限状态指示。

## 项目结构

```text
clipshot/
├── pc/
│   ├── bluetooth_server.py     # Windows AF_BTH RFCOMM 二进制帧服务端
│   └── clipshot_server.py      # 剪贴板监听 + 蓝牙广播 + 桌面 GUI
├── android/
│   ├── AndroidManifest.xml
│   ├── build_apk.ps1           # 无 Gradle 一键编译签名脚本 (aapt2 + javac + d8)
│   ├── res/
│   └── src/com/clipshot/receiver/
│       ├── BtClient.java       # Classic Bluetooth RFCOMM 固定通道客户端
│       ├── ClipSyncService.java# 自动连接/重连前台服务 + 悬浮球
│       ├── ClipWriter.java     # PNG 校验 + 写入系统剪贴板
│       ├── ClipFileProvider.java
│       ├── ClipTileService.java
│       ├── MainActivity.java
│       └── Prefs.java
└── start_clipshot.bat          # 启动电脑端蓝牙服务 GUI
```

## 快速开始

### 1. 首次系统蓝牙配对

在 **Windows 设置 → 蓝牙和其他设备** 与 **平板系统设置 → 蓝牙** 中完成一次经典蓝牙配对。

### 2. 启动电脑端

仅需 Python 3.10+ 和 `Pillow`：

```bash
pip install pillow
```

双击 `start_clipshot.bat`，或运行：

```bash
python pc/clipshot_server.py
# 无界面后台模式
python pc/clipshot_server.py --headless
```

### 3. 编译并安装平板端

```powershell
powershell -ExecutionPolicy Bypass -File android\build_apk.ps1
adb install -r ClipShot.apk
```

### 4. 使用

1. 打开平板端 **ClipShot**，授予「蓝牙 / 附近设备」权限。
2. 点击已配对列表中的电脑（或直接等 App 自动探测连接），后续打开 App 或重开蓝牙都会自动重连。
3. 电脑按 `Win + Shift + S` 截图，平板轻震提示后，在享做笔记长按画布点「粘贴」即可。

## License

MIT
