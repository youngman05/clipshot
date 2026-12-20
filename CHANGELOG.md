# Changelog

## 2.0.0 — 2026-12-20

- 🔄 **切换为纯蓝牙自动直连**：参考 [JustSayIt](https://github.com/youngman05/JustSayIt) 架构，改用 Windows `AF_BTH` / Classic Bluetooth RFCOMM 固定通道（默认 `12`）与二进制帧协议直传无损 PNG 截图。
- 🗑️ 移除 USB `adb reverse` 脚本、LAN HTTP/WebSocket 与 UDP 自动发现代码，平板端不再申请 `INTERNET` 权限。
- 🤖 **智能设备排序与自动重连**：已配对列表自动置顶「电脑」类设备；开启 App 或重开系统蓝牙时自动重连。
- 🎨 重做平板端与电脑端 UI：双栏响应式布局、圆角图标、状态胶囊、自定义动画开关 `ToggleView` 与权限状态指示。
- 📚 补齐 `protocol.md`、`CHANGELOG.md`、README 徽章与平板端预览图。

## 1.0.0 — 2026-12-20

- ✨ 初始开源版本：实现 Windows 剪贴板图片监听、无 Gradle 原生 Java Android APK 构建与享做笔记粘贴链路验证。
