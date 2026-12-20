# ClipShot

电脑截图秒传平板剪贴板的极简开源工具，专为在平板上用**享做笔记**等手写笔记软件做摘抄设计。

在 Windows 上按 `Win + Shift + S` 截图（或复制任意图片）后，图片会通过局域网 Wi-Fi 或 USB 通道实时推送到平板并写入**系统剪贴板**；打开笔记软件，长按画布点击「粘贴」即可插入。

## 特性

- **零第三方依赖 Android 端**：纯原生 Java + Android SDK 构建，安装包仅几十 KB。
- **实时 WebSocket 推送**：电脑端监听剪贴板变化后自动转 PNG、去重并推送。
- **多通道支持**：支持局域网 Wi-Fi（**UDP 一键自动发现**）、Tailscale、USB 数据线（`adb reverse`）。
- **平板原生响应式 UI**：宽屏自动双栏布局、实时连接状态灯、自定义开关与圆角截图预览卡片。
- **笔记软件友好**：
  - 支持私有 `FileProvider` URI 与「相册兼容 URI」双模式（单图覆盖，不刷屏相册）。
  - 可选桌面悬浮球「拉图」，无需切出笔记软件。
  - 下拉控制中心快捷磁贴「同步截图」。
  - 通知栏快捷操作按钮 + 一键引导省电白名单。

## 项目结构

```text
clipshot/
├── pc/
│   └── clipshot_server.py      # Windows 剪贴板监听 + HTTP/WebSocket 服务端 + GUI
├── android/
│   ├── AndroidManifest.xml
│   ├── build_apk.ps1           # 无 Gradle 一键编译签名脚本 (aapt2 + javac + d8)
│   ├── res/
│   └── src/com/clipshot/receiver/
├── start_clipshot.bat          # 启动电脑端 GUI 服务
└── start_usb_bridge.bat        # 建立 USB adb reverse 端口转发
```

## 快速开始

### 1. 电脑端

需要 Python 3.10+ 及 `Pillow`、`websockets`（可选 `qrcode` 显示二维码）：

```bash
pip install pillow websockets qrcode
```

双击 `start_clipshot.bat`，或命令行运行：

```bash
python pc/clipshot_server.py
# 无界面后台模式
python pc/clipshot_server.py --headless
```

### 2. 平板端（编译 APK）

需已安装 Android SDK（含 `build-tools/35.0.0`、`platforms/android-35`）与 JDK 11+：

```powershell
powershell -ExecutionPolicy Bypass -File android\build_apk.ps1
adb install -r ClipShot.apk
```

### 3. 使用

1. 在平板打开 **ClipShot**，填入电脑端显示的局域网地址（或 USB 模式下使用 `127.0.0.1:18765` 并运行 `start_usb_bridge.bat`）。
2. 点击「启动后台接收」，建议同时开启「关闭省电限制」。
3. 电脑上截图，回到享做笔记长按画布点「粘贴」即可。

## License

MIT
