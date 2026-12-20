# 📡 ClipShot 通信协议

两端仅使用 **Bluetooth Classic RFCOMM** 直连，不依赖 Wi-Fi、USB 或中心服务器。

## 帧格式

所有数据均采用 compact 5 字节二进制长度前缀帧：

```text
+------------------+----------------------------+------------------+
| frame_type (1B)  | payload_length (4B, BE)    | payload (N B)    |
+------------------+----------------------------+------------------+
```

| `frame_type` | 含义 | 上限 |
| :---: | --- | --- |
| `0x01` | UTF-8 JSON 控制与元数据消息 | 64 KiB |
| `0x02` | 原始无损 PNG 图片字节流 | 20 MiB |

默认 RFCOMM 通道为 **`12`**（避免与 [JustSayIt](https://github.com/youngman05/JustSayIt) 的默认通道 `10` 冲突）。Windows 监听固定通道但不注册 SDP UUID，Android 端通过反射调用 `BluetoothDevice.createRfcommSocket(channel)` 直连。

## 消息类型（`0x01`）

### 握手（PC → 平板）

```json
{"type": "hello", "server": "ClipShot/2.0", "name": "DESKTOP", "channel": 12}
```

### 心跳（双向）

平板每 15 秒发送一次，连续 40 秒未收到 `pong` 自动断线重连：

```json
{"type": "ping"}
{"type": "pong"}
```

### 图片推送（PC → 平板）

电脑端先发一条 `image_meta` JSON 帧，紧接着原子发送一帧 `0x02` 原始 PNG 数据：

```json
{
  "type": "image_meta",
  "id": 1,
  "hash": "<sha256>",
  "width": 1594,
  "height": 900,
  "size": 113664,
  "timestamp": "2026-12-20 19:33:12",
  "source": "clipboard_bitmap"
}
```

### 手动拉取（平板 → PC）

```json
{"type": "pull_latest"}
```

若电脑端暂无截图，返回：

```json
{"type": "no_image", "message": "电脑端暂无截图"}
```
