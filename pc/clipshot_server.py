#!/usr/bin/env python3
"""ClipShot PC Server: watches Windows clipboard images and pushes them to Huawei MatePad."""

from __future__ import annotations

import argparse
import asyncio
import hashlib
import io
import json
import os
import queue
import socket
import subprocess
import sys
import threading
import time
import urllib.parse
from dataclasses import dataclass, asdict
from datetime import datetime
from http import HTTPStatus
from pathlib import Path
from typing import Optional

from PIL import Image, ImageGrab
from websockets.asyncio.server import ServerConnection, serve
from websockets.datastructures import Headers
from websockets.http11 import Request, Response

DEFAULT_PORT = 18765
SUPPORTED_IMAGE_EXTS = {".png", ".jpg", ".jpeg", ".webp", ".bmp", ".gif"}


@dataclass
class ImageMeta:
    id: int
    hash: str
    width: int
    height: int
    size: int
    timestamp: str
    source: str

    def to_ws_payload(self) -> str:
        data = asdict(self)
        data["type"] = "image"
        return json.dumps(data, ensure_ascii=False)


class ClipboardStore:
    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._seq = 0
        self._meta: Optional[ImageMeta] = None
        self._png_bytes: Optional[bytes] = None
        self._version_event = threading.Event()

    def update_image(self, png_bytes: bytes, width: int, height: int, source: str) -> Optional[ImageMeta]:
        digest = hashlib.sha256(png_bytes).hexdigest()
        with self._lock:
            if self._meta and self._meta.hash == digest:
                return None
            self._seq += 1
            meta = ImageMeta(
                id=self._seq,
                hash=digest,
                width=width,
                height=height,
                size=len(png_bytes),
                timestamp=datetime.now().strftime("%Y-%m-%d %H:%M:%S"),
                source=source,
            )
            self._meta = meta
            self._png_bytes = png_bytes
            self._version_event.set()
            self._version_event.clear()
            return meta

    def get_latest(self) -> tuple[Optional[ImageMeta], Optional[bytes]]:
        with self._lock:
            return self._meta, self._png_bytes


def get_local_ips() -> list[tuple[str, str]]:
    ips: list[tuple[str, str]] = []
    seen = set()
    try:
        hostname = socket.gethostname()
        for info in socket.getaddrinfo(hostname, None, socket.AF_INET):
            ip = info[4][0]
            if ip.startswith("127.") or ip.startswith("169.254.") or ip in seen:
                continue
            seen.add(ip)
            label = "Tailscale" if ip.startswith("100.") else "LAN"
            ips.append((label, ip))
    except OSError:
        pass
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            s.connect(("8.8.8.8", 80))
            ip = s.getsockname()[0]
            if ip not in seen and not ip.startswith("127."):
                ips.insert(0, ("WLAN/Primary", ip))
    except OSError:
        pass
    return ips


def image_to_png_bytes(img: Image.Image) -> tuple[bytes, int, int]:
    if img.mode not in ("RGB", "RGBA"):
        if "A" in img.getbands() or img.mode == "P":
            img = img.convert("RGBA")
        else:
            img = img.convert("RGB")
    buf = io.BytesIO()
    img.save(buf, format="PNG", optimize=False)
    return buf.getvalue(), img.width, img.height


def grab_clipboard_image() -> Optional[tuple[bytes, int, int, str]]:
    try:
        content = ImageGrab.grabclipboard()
    except Exception:
        return None
    if content is None:
        return None
    if isinstance(content, Image.Image):
        png_bytes, w, h = image_to_png_bytes(content)
        return png_bytes, w, h, "clipboard_bitmap"
    if isinstance(content, list) and content:
        first = content[0]
        if isinstance(first, str):
            p = Path(first)
            if p.is_file() and p.suffix.lower() in SUPPORTED_IMAGE_EXTS:
                try:
                    with Image.open(p) as im:
                        png_bytes, w, h = image_to_png_bytes(im)
                        return png_bytes, w, h, f"file:{p.name}"
                except Exception:
                    return None
    return None


def make_html_page(port: int, meta: Optional[ImageMeta], ips: list[tuple[str, str]], clients: int) -> bytes:
    ip_items = "".join(
        f"<li><strong>{label}</strong>: <code>{ip}:{port}</code></li>" for label, ip in ips
    )
    if meta:
        preview = (
            f"<p>最新截图: #{meta.id} | {meta.width}x{meta.height} | "
            f"{meta.size // 1024} KB | {meta.timestamp} ({meta.source})</p>"
            f'<img src="/api/latest.png?t={meta.id}" style="max-width:100%;border:1px solid #ddd;border-radius:8px;" />'
        )
    else:
        preview = "<p>暂无截图。请在电脑上截图（如 Win+Shift+S）或复制图片。</p>"

    html = f"""<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>ClipShot 服务端</title>
<style>
  body {{ font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif; max-width: 720px; margin: 24px auto; padding: 0 16px; color: #222; }}
  .card {{ background: #f8f9fa; border: 1px solid #e5e7eb; border-radius: 12px; padding: 16px; margin-bottom: 16px; }}
  code {{ background: #e9ecef; padding: 2px 6px; border-radius: 4px; }}
</style>
</head>
<body>
  <h2>ClipShot 剪贴板图片服务</h2>
  <div class="card">
    <p>已连接平板客户端: <strong>{clients}</strong></p>
    <ul>
      <li><strong>USB (adb reverse)</strong>: <code>127.0.0.1:{port}</code></li>
      {ip_items}
    </ul>
  </div>
  <div class="card">
    {preview}
  </div>
</body>
</html>"""
    return html.encode("utf-8")


def build_response(status: HTTPStatus, content_type: str, body: bytes) -> Response:
    headers = Headers(
        [
            ("Content-Type", content_type),
            ("Content-Length", str(len(body))),
            ("Cache-Control", "no-store"),
            ("Access-Control-Allow-Origin", "*"),
        ]
    )
    return Response(int(status), status.phrase, headers, body)


class ClipShotServer:
    def __init__(self, port: int = DEFAULT_PORT, poll_interval: float = 0.4, on_event=None) -> None:
        self.port = port
        self.poll_interval = poll_interval
        self.on_event = on_event
        self.store = ClipboardStore()
        self.auto_watch = True
        self._stop_flag = threading.Event()
        self._clients: set[ServerConnection] = set()
        self._loop: Optional[asyncio.AbstractEventLoop] = None
        self._ws_notify_event: Optional[asyncio.Event] = None
        self._thread: Optional[threading.Thread] = None
        self._watch_thread: Optional[threading.Thread] = None

    def _emit(self, kind: str, data=None) -> None:
        if self.on_event:
            try:
                self.on_event(kind, data)
            except Exception:
                pass

    def client_count(self) -> int:
        return len(self._clients)

    def push_bytes(self, png_bytes: bytes, width: int, height: int, source: str) -> Optional[ImageMeta]:
        meta = self.store.update_image(png_bytes, width, height, source)
        if meta is not None:
            self._schedule_broadcast(meta)
            self._emit("image", meta)
        return meta

    def force_push_clipboard(self) -> tuple[bool, str]:
        result = grab_clipboard_image()
        if result is None:
            return False, "当前剪贴板没有图片"
        png_bytes, w, h, src = result
        meta = self.store.update_image(png_bytes, w, h, src)
        if meta is None:
            meta, _ = self.store.get_latest()
            if meta is not None:
                self._schedule_broadcast(meta)
                self._emit("image", meta)
                return True, f"已重新推送 #{meta.id} ({meta.width}x{meta.height})"
            return False, "推送失败"
        self._schedule_broadcast(meta)
        self._emit("image", meta)
        return True, f"已推送 #{meta.id} ({meta.width}x{meta.height})"

    def _schedule_broadcast(self, meta: ImageMeta) -> None:
        loop = self._loop
        if loop and not loop.is_closed():
            asyncio.run_coroutine_threadsafe(self._broadcast(meta), loop)

    async def _broadcast(self, meta: ImageMeta) -> None:
        if self._ws_notify_event is not None:
            self._ws_notify_event.set()
            self._ws_notify_event.clear()
        if not self._clients:
            return
        payload = meta.to_ws_payload()
        stale: list[ServerConnection] = []
        for ws in list(self._clients):
            try:
                await ws.send(payload)
            except Exception:
                stale.append(ws)
        for ws in stale:
            self._clients.discard(ws)
        if stale:
            self._emit("clients", len(self._clients))

    async def _process_request(self, connection: ServerConnection, request: Request) -> Optional[Response]:
        parsed = urllib.parse.urlparse(request.path)
        path = parsed.path

        if path == "/ws":
            return None  # upgrade to WebSocket

        if path == "/" or path == "/index.html":
            meta, _ = self.store.get_latest()
            body = make_html_page(self.port, meta, get_local_ips(), len(self._clients))
            return build_response(HTTPStatus.OK, "text/html; charset=utf-8", body)

        if path == "/api/info":
            meta, _ = self.store.get_latest()
            payload = {
                "app": "ClipShot",
                "version": "1.0",
                "port": self.port,
                "clients": len(self._clients),
                "ips": [{"label": lbl, "ip": ip} for lbl, ip in get_local_ips()],
                "latest": asdict(meta) if meta else None,
            }
            return build_response(
                HTTPStatus.OK,
                "application/json; charset=utf-8",
                json.dumps(payload, ensure_ascii=False).encode("utf-8"),
            )

        if path == "/api/latest":
            meta, _ = self.store.get_latest()
            if meta is None:
                return build_response(
                    HTTPStatus.NOT_FOUND,
                    "application/json; charset=utf-8",
                    b'{"error":"no_image"}',
                )
            return build_response(
                HTTPStatus.OK,
                "application/json; charset=utf-8",
                json.dumps(asdict(meta), ensure_ascii=False).encode("utf-8"),
            )

        if path == "/api/latest.png":
            meta, png_bytes = self.store.get_latest()
            if meta is None or png_bytes is None:
                return build_response(
                    HTTPStatus.NOT_FOUND,
                    "application/json; charset=utf-8",
                    b'{"error":"no_image"}',
                )
            headers = Headers(
                [
                    ("Content-Type", "image/png"),
                    ("Content-Length", str(len(png_bytes))),
                    ("Cache-Control", "no-store"),
                    ("Access-Control-Allow-Origin", "*"),
                    ("X-ClipShot-Hash", meta.hash),
                    ("X-ClipShot-Id", str(meta.id)),
                    ("X-ClipShot-Width", str(meta.width)),
                    ("X-ClipShot-Height", str(meta.height)),
                ]
            )
            return Response(int(HTTPStatus.OK), HTTPStatus.OK.phrase, headers, png_bytes)

        if path == "/api/events":
            qs = urllib.parse.parse_qs(parsed.query)
            since = (qs.get("since") or [""])[0]
            try:
                timeout = float((qs.get("timeout") or ["20"])[0])
                timeout = max(1.0, min(timeout, 30.0))
            except ValueError:
                timeout = 20.0

            meta, _ = self.store.get_latest()
            if meta is not None and meta.hash != since:
                return build_response(
                    HTTPStatus.OK,
                    "application/json; charset=utf-8",
                    json.dumps(asdict(meta), ensure_ascii=False).encode("utf-8"),
                )
            if self._ws_notify_event is not None:
                try:
                    await asyncio.wait_for(self._ws_notify_event.wait(), timeout=timeout)
                except asyncio.TimeoutError:
                    return build_response(HTTPStatus.NO_CONTENT, "text/plain", b"")
            meta, _ = self.store.get_latest()
            if meta is not None and meta.hash != since:
                return build_response(
                    HTTPStatus.OK,
                    "application/json; charset=utf-8",
                    json.dumps(asdict(meta), ensure_ascii=False).encode("utf-8"),
                )
            return build_response(HTTPStatus.NO_CONTENT, "text/plain", b"")

        if path == "/api/ping":
            return build_response(HTTPStatus.OK, "text/plain; charset=utf-8", b"pong")

        return build_response(HTTPStatus.NOT_FOUND, "text/plain; charset=utf-8", b"Not Found")

    async def _ws_handler(self, ws: ServerConnection) -> None:
        self._clients.add(ws)
        self._emit("clients", len(self._clients))
        try:
            await ws.send(json.dumps({"type": "hello", "server": "ClipShot/1.0"}))
            meta, _ = self.store.get_latest()
            if meta is not None:
                await ws.send(meta.to_ws_payload())
            async for message in ws:
                if isinstance(message, str) and message == "ping":
                    await ws.send('{"type":"pong"}')
        except Exception:
            pass
        finally:
            self._clients.discard(ws)
            self._emit("clients", len(self._clients))

    async def _run_async(self) -> None:
        self._ws_notify_event = asyncio.Event()
        async with serve(
            self._ws_handler,
            "0.0.0.0",
            self.port,
            process_request=self._process_request,
            ping_interval=15,
            ping_timeout=15,
            max_size=2 * 1024 * 1024,
        ):
            self._emit("started", self.port)
            while not self._stop_flag.is_set():
                await asyncio.sleep(0.25)

    def _run_server_thread(self) -> None:
        self._loop = asyncio.new_event_loop()
        asyncio.set_event_loop(self._loop)
        try:
            self._loop.run_until_complete(self._run_async())
        except Exception as exc:
            self._emit("error", str(exc))
        finally:
            self._loop.close()

    def _watch_clipboard(self) -> None:
        # Seed existing clipboard image hash so startup does not re-send stale image unexpectedly
        initial = grab_clipboard_image()
        if initial is not None:
            png_bytes, w, h, src = initial
            self.store.update_image(png_bytes, w, h, src)
            meta, _ = self.store.get_latest()
            if meta:
                self._emit("image", meta)

        while not self._stop_flag.is_set():
            if self.auto_watch:
                result = grab_clipboard_image()
                if result is not None:
                    png_bytes, w, h, src = result
                    meta = self.store.update_image(png_bytes, w, h, src)
                    if meta is not None:
                        self._schedule_broadcast(meta)
                        self._emit("image", meta)
            time.sleep(self.poll_interval)

    def start(self) -> None:
        self._stop_flag.clear()
        self._thread = threading.Thread(target=self._run_server_thread, daemon=True)
        self._watch_thread = threading.Thread(target=self._watch_clipboard, daemon=True)
        self._thread.start()
        self._watch_thread.start()

    def stop(self) -> None:
        self._stop_flag.set()


def setup_adb_reverse(port: int) -> tuple[bool, str]:
    try:
        res = subprocess.run(
            ["adb", "devices"],
            capture_output=True,
            text=True,
            timeout=5,
        )
        lines = [ln.strip() for ln in res.stdout.splitlines()[1:] if ln.strip()]
        online = [ln for ln in lines if ln.endswith("\tdevice") or " device" in ln]
        if not online:
            return False, "未检测到已开启 USB 调试的平板"
        rev = subprocess.run(
            ["adb", "reverse", f"tcp:{port}", f"tcp:{port}"],
            capture_output=True,
            text=True,
            timeout=5,
        )
        if rev.returncode == 0:
            return True, f"USB 通道已建立：127.0.0.1:{port}"
        return False, f"adb reverse 失败：{rev.stderr.strip()}"
    except FileNotFoundError:
        return False, "未找到 adb 命令"
    except Exception as exc:
        return False, f"执行失败：{exc}"


def run_gui(port: int) -> None:
    import tkinter as tk
    from tkinter import ttk
    from PIL import ImageTk

    try:
        import qrcode
    except ImportError:
        qrcode = None

    events: queue.Queue = queue.Queue()
    server = ClipShotServer(port=port, on_event=lambda k, d: events.put((k, d)))
    server.start()

    root = tk.Tk()
    root.title(f"ClipShot 电脑端 (端口 {port})")
    root.geometry("560x540")
    root.resizable(False, False)

    status_var = tk.StringVar(value=f"服务启动中... 端口 {port}")
    clients_var = tk.StringVar(value="已连接平板: 0")
    image_var = tk.StringVar(value="等待截图（如 Win+Shift+S）或复制图片...")
    usb_var = tk.StringVar(value="USB 通道: 未建立")
    auto_var = tk.BooleanVar(value=True)

    main = ttk.Frame(root, padding=14)
    main.pack(fill=tk.BOTH, expand=True)

    ttk.Label(main, text="ClipShot — 电脑截图秒传华为平板", font=("Microsoft YaHei UI", 13, "bold")).pack(anchor="w")
    ttk.Label(main, textvariable=status_var).pack(anchor="w", pady=(6, 2))
    ttk.Label(main, textvariable=clients_var).pack(anchor="w", pady=(0, 6))

    addr_frame = ttk.LabelFrame(main, text="平板连接地址", padding=8)
    addr_frame.pack(fill=tk.X, pady=4)
    ips = get_local_ips()
    ttk.Label(addr_frame, text=f"USB 数据线 (adb reverse):  127.0.0.1:{port}").pack(anchor="w")
    for lbl, ip in ips:
        ttk.Label(addr_frame, text=f"{lbl}:  {ip}:{port}").pack(anchor="w")

    btn_frame = ttk.Frame(main)
    btn_frame.pack(fill=tk.X, pady=8)

    def on_toggle_auto() -> None:
        server.auto_watch = auto_var.get()

    ttk.Checkbutton(btn_frame, text="自动监听剪贴板图片", variable=auto_var, command=on_toggle_auto).pack(side=tk.LEFT)

    def on_manual_push() -> None:
        ok, msg = server.force_push_clipboard()
        status_var.set(msg)

    def on_usb_reverse() -> None:
        ok, msg = setup_adb_reverse(port)
        usb_var.set(msg)
        status_var.set(msg)

    ttk.Button(btn_frame, text="推送当前图片", command=on_manual_push).pack(side=tk.RIGHT, padx=(6, 0))
    ttk.Button(btn_frame, text="连接 USB 通道", command=on_usb_reverse).pack(side=tk.RIGHT)

    ttk.Label(main, textvariable=usb_var, foreground="#555").pack(anchor="w", pady=(0, 6))

    content_frame = ttk.Frame(main)
    content_frame.pack(fill=tk.BOTH, expand=True)

    preview_frame = ttk.LabelFrame(content_frame, text="最新截图预览", padding=8)
    preview_frame.pack(side=tk.LEFT, fill=tk.BOTH, expand=True, padx=(0, 8))
    ttk.Label(preview_frame, textvariable=image_var, wraplength=290).pack(anchor="w")
    preview_label = ttk.Label(preview_frame)
    preview_label.pack(expand=True, pady=6)

    qr_frame = ttk.LabelFrame(content_frame, text="扫码打开预览页", padding=8)
    qr_frame.pack(side=tk.RIGHT, fill=tk.Y)
    qr_label = ttk.Label(qr_frame)
    qr_label.pack()
    primary_ip = ips[0][1] if ips else "127.0.0.1"
    qr_url = f"http://{primary_ip}:{port}/"
    ttk.Label(qr_frame, text=f"{primary_ip}:{port}", font=("Consolas", 9)).pack(pady=(4, 0))

    if qrcode is not None:
        qr_img = qrcode.make(qr_url).resize((160, 160), Image.Resampling.NEAREST)
        qr_photo = ImageTk.PhotoImage(qr_img)
        qr_label.configure(image=qr_photo)
        qr_label.image = qr_photo  # type: ignore[attr-defined]

    def poll_events() -> None:
        try:
            while True:
                kind, data = events.get_nowait()
                if kind == "started":
                    status_var.set(f"运行中（监听 0.0.0.0:{data}），截图后将自动推送")
                elif kind == "error":
                    status_var.set(f"服务异常: {data}")
                elif kind == "clients":
                    clients_var.set(f"已连接平板: {data}")
                elif kind == "image" and isinstance(data, ImageMeta):
                    image_var.set(
                        f"#{data.id} | {data.width}x{data.height} | {data.size // 1024} KB | {data.timestamp}"
                    )
                    _, png_bytes = server.store.get_latest()
                    if png_bytes:
                        im = Image.open(io.BytesIO(png_bytes))
                        im.thumbnail((290, 210))
                        photo = ImageTk.PhotoImage(im)
                        preview_label.configure(image=photo)
                        preview_label.image = photo  # type: ignore[attr-defined]
        except queue.Empty:
            pass
        root.after(150, poll_events)

    def on_close() -> None:
        server.stop()
        root.destroy()

    root.protocol("WM_DELETE_WINDOW", on_close)
    poll_events()
    root.mainloop()


def run_headless(port: int) -> None:
    def log_event(kind: str, data) -> None:
        if kind == "started":
            ips = ", ".join(f"{lbl}={ip}:{data}" for lbl, ip in get_local_ips())
            print(f"[ClipShot] 服务已启动: USB=127.0.0.1:{data}, {ips}", flush=True)
        elif kind == "clients":
            print(f"[ClipShot] 当前连接平板数: {data}", flush=True)
        elif kind == "image":
            print(
                f"[ClipShot] 已捕获图片 #{data.id}: {data.width}x{data.height}, {data.size // 1024} KB ({data.source})",
                flush=True,
            )
        elif kind == "error":
            print(f"[ClipShot] 错误: {data}", flush=True)

    server = ClipShotServer(port=port, on_event=log_event)
    server.start()
    try:
        while True:
            time.sleep(1)
    except KeyboardInterrupt:
        print("\n[ClipShot] 正在停止...", flush=True)
        server.stop()


def main() -> None:
    parser = argparse.ArgumentParser(description="ClipShot PC clipboard image server")
    parser.add_argument("--port", type=int, default=DEFAULT_PORT, help="Listen port (default 18765)")
    parser.add_argument("--headless", action="store_true", help="Run without tkinter GUI")
    args = parser.parse_args()

    if args.headless:
        run_headless(args.port)
    else:
        run_gui(args.port)


if __name__ == "__main__":
    main()
