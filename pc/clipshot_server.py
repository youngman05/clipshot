#!/usr/bin/env python3
"""ClipShot PC Server: watches Windows clipboard images and pushes them to Android/HarmonyOS tablets."""

from __future__ import annotations

import argparse
import asyncio
import hashlib
import io
import json
import queue
import socket
import subprocess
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
DISCOVERY_PORT = 18766
DISCOVERY_QUERY = b"CLIPSHOT_DISCOVER"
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
            label = "Tailscale" if ip.startswith("100.") else "局域网"
            ips.append((label, ip))
    except OSError:
        pass
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            s.connect(("8.8.8.8", 80))
            ip = s.getsockname()[0]
            if ip not in seen and not ip.startswith("127."):
                ips.insert(0, ("局域网", ip))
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
        f'<div class="addr-row"><span class="label">{label}</span><code>{ip}:{port}</code></div>'
        for label, ip in ips
    )
    if meta:
        preview = (
            f'<div class="meta">#{meta.id} · {meta.width} × {meta.height} · '
            f"{meta.size // 1024} KB · {meta.timestamp}</div>"
            f'<img src="/api/latest.png?t={meta.id}" alt="latest" />'
        )
    else:
        preview = '<div class="empty">暂无截图。请在电脑上按 Win + Shift + S 截图或复制图片。</div>'

    badge_cls = "pill ok" if clients > 0 else "pill"
    badge_text = f"已连接 {clients} 台平板" if clients > 0 else "等待平板连接"

    html = f"""<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>ClipShot 服务端</title>
<style>
  * {{ box-sizing: border-box; }}
  body {{ font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", "Microsoft YaHei UI", sans-serif;
          background: #F2F4F8; color: #0F172A; margin: 0; padding: 28px 16px; }}
  .wrap {{ max-width: 780px; margin: 0 auto; }}
  .header {{ display: flex; justify-content: space-between; align-items: center; margin-bottom: 18px; }}
  h1 {{ margin: 0; font-size: 24px; letter-spacing: -0.02em; }}
  .sub {{ margin: 2px 0 0; color: #64748B; font-size: 13px; }}
  .pill {{ padding: 6px 14px; border-radius: 999px; font-size: 12px; font-weight: 600;
           background: #F1F5F9; color: #475569; }}
  .pill.ok {{ background: #ECFDF5; color: #059669; }}
  .card {{ background: #FFFFFF; border: 1px solid #E5E9F2; border-radius: 16px;
           padding: 18px 20px; margin-bottom: 16px; box-shadow: 0 1px 3px rgba(15,23,42,0.03); }}
  .card h2 {{ margin: 0 0 12px; font-size: 15px; }}
  .addr-row {{ display: flex; justify-content: space-between; align-items: center;
               padding: 8px 0; border-bottom: 1px solid #F1F5F9; font-size: 14px; }}
  .addr-row:last-child {{ border-bottom: 0; }}
  .label {{ color: #64748B; }}
  code {{ background: #F1F5F9; color: #0F172A; padding: 4px 10px; border-radius: 8px;
          font-family: ui-monospace, Consolas, monospace; font-size: 13px; }}
  .meta {{ color: #64748B; font-size: 12px; margin-bottom: 12px; }}
  img {{ display: block; max-width: 100%; border-radius: 12px; border: 1px solid #E5E9F2; }}
  .empty {{ padding: 36px 16px; text-align: center; color: #64748B; background: #F8FAFC;
            border-radius: 12px; font-size: 13px; }}
</style>
</head>
<body>
  <div class="wrap">
    <div class="header">
      <div>
        <h1>ClipShot</h1>
        <p class="sub">电脑截图秒传平板剪贴板</p>
      </div>
      <span class="{badge_cls}">{badge_text}</span>
    </div>
    <div class="card">
      <h2>连接地址</h2>
      <div class="addr-row"><span class="label">USB 数据线 (adb reverse)</span><code>127.0.0.1:{port}</code></div>
      {ip_items}
    </div>
    <div class="card">
      <h2>最新截图</h2>
      {preview}
    </div>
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
        self._discovery_thread: Optional[threading.Thread] = None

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
                return True, f"已重新推送 #{meta.id} ({meta.width} × {meta.height})"
            return False, "推送失败"
        self._schedule_broadcast(meta)
        self._emit("image", meta)
        return True, f"已推送 #{meta.id} ({meta.width} × {meta.height})"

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
            return None

        if path in ("/", "/index.html"):
            meta, _ = self.store.get_latest()
            body = make_html_page(self.port, meta, get_local_ips(), len(self._clients))
            return build_response(HTTPStatus.OK, "text/html; charset=utf-8", body)

        if path == "/api/info":
            meta, _ = self.store.get_latest()
            payload = {
                "app": "ClipShot",
                "version": "1.1",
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
                return build_response(HTTPStatus.NOT_FOUND, "application/json; charset=utf-8", b'{"error":"no_image"}')
            return build_response(
                HTTPStatus.OK,
                "application/json; charset=utf-8",
                json.dumps(asdict(meta), ensure_ascii=False).encode("utf-8"),
            )

        if path == "/api/latest.png":
            meta, png_bytes = self.store.get_latest()
            if meta is None or png_bytes is None:
                return build_response(HTTPStatus.NOT_FOUND, "application/json; charset=utf-8", b'{"error":"no_image"}')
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
                timeout = max(1.0, min(float((qs.get("timeout") or ["20"])[0]), 30.0))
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
            await ws.send(json.dumps({"type": "hello", "server": "ClipShot/1.1"}))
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

    def _run_discovery_responder(self) -> None:
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        sock.settimeout(1.0)
        try:
            sock.bind(("0.0.0.0", DISCOVERY_PORT))
        except OSError:
            sock.close()
            return
        hostname = socket.gethostname()
        reply = f"CLIPSHOT_HERE:{self.port}:{hostname}".encode("utf-8")
        try:
            while not self._stop_flag.is_set():
                try:
                    data, addr = sock.recvfrom(256)
                except socket.timeout:
                    continue
                except OSError:
                    break
                if data.strip() == DISCOVERY_QUERY:
                    try:
                        sock.sendto(reply, addr)
                    except OSError:
                        pass
        finally:
            sock.close()

    def _watch_clipboard(self) -> None:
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
        self._discovery_thread = threading.Thread(target=self._run_discovery_responder, daemon=True)
        self._thread.start()
        self._watch_thread.start()
        self._discovery_thread.start()

    def stop(self) -> None:
        self._stop_flag.set()


def setup_adb_reverse(port: int) -> tuple[bool, str]:
    try:
        res = subprocess.run(["adb", "devices"], capture_output=True, text=True, timeout=5)
        lines = [ln.strip() for ln in res.stdout.splitlines()[1:] if ln.strip()]
        online = [ln for ln in lines if ln.endswith("\tdevice") or " device" in ln]
        if not online:
            return False, "未检测到已开启 USB 调试的平板"
        rev = subprocess.run(["adb", "reverse", f"tcp:{port}", f"tcp:{port}"], capture_output=True, text=True, timeout=5)
        if rev.returncode == 0:
            return True, f"USB 通道已建立 (127.0.0.1:{port})"
        return False, f"adb reverse 失败：{rev.stderr.strip()}"
    except FileNotFoundError:
        return False, "未找到 adb 命令"
    except Exception as exc:
        return False, f"执行失败：{exc}"


def run_gui(port: int) -> None:
    import ctypes
    import tkinter as tk
    from PIL import ImageTk

    try:
        ctypes.windll.shcore.SetProcessDpiAwareness(1)
    except Exception:
        pass

    try:
        import qrcode
    except ImportError:
        qrcode = None

    BG_PAGE = "#F2F4F8"
    BG_CARD = "#FFFFFF"
    BORDER = "#E5E9F2"
    TEXT_PRIMARY = "#0F172A"
    TEXT_SECONDARY = "#475569"
    TEXT_MUTED = "#64748B"
    ACCENT = "#2563EB"
    ACCENT_SOFT = "#EFF6FF"
    EMERALD = "#059669"
    EMERALD_SOFT = "#ECFDF5"
    SLATE_SOFT = "#F1F5F9"
    FONT = "Microsoft YaHei UI"

    events: queue.Queue = queue.Queue()
    server = ClipShotServer(port=port, on_event=lambda k, d: events.put((k, d)))
    server.start()

    root = tk.Tk()
    root.title("ClipShot")
    root.configure(bg=BG_PAGE)
    root.geometry("820x560")
    root.minsize(740, 500)

    def make_card(parent, padx=18, pady=16):
        return tk.Frame(
            parent,
            bg=BG_CARD,
            highlightbackground=BORDER,
            highlightthickness=1,
            bd=0,
            padx=padx,
            pady=pady,
        )

    def make_btn(parent, text, command, bg=ACCENT, fg="#FFFFFF", border=None):
        btn = tk.Button(
            parent,
            text=text,
            command=command,
            bg=bg,
            fg=fg,
            activebackground=bg,
            activeforeground=fg,
            relief=tk.FLAT,
            bd=0,
            cursor="hand2",
            font=(FONT, 9, "bold"),
            padx=14,
            pady=8,
            highlightthickness=1 if border else 0,
            highlightbackground=border if border else bg,
        )
        return btn

    outer = tk.Frame(root, bg=BG_PAGE, padx=22, pady=18)
    outer.pack(fill=tk.BOTH, expand=True)

    # Header
    header = tk.Frame(outer, bg=BG_PAGE)
    header.pack(fill=tk.X, pady=(0, 14))

    title_box = tk.Frame(header, bg=BG_PAGE)
    title_box.pack(side=tk.LEFT)
    tk.Label(title_box, text="ClipShot", bg=BG_PAGE, fg=TEXT_PRIMARY, font=(FONT, 17, "bold")).pack(anchor="w")
    tk.Label(
        title_box,
        text="电脑截图秒传平板剪贴板 · 支持局域网自动发现",
        bg=BG_PAGE,
        fg=TEXT_MUTED,
        font=(FONT, 9),
    ).pack(anchor="w")

    pill_label = tk.Label(
        header,
        text="● 等待平板连接",
        bg=SLATE_SOFT,
        fg=TEXT_SECONDARY,
        font=(FONT, 9, "bold"),
        padx=14,
        pady=6,
    )
    pill_label.pack(side=tk.RIGHT, anchor="center")

    # Body 2 columns
    body = tk.Frame(outer, bg=BG_PAGE)
    body.pack(fill=tk.BOTH, expand=True)
    body.columnconfigure(0, weight=5, uniform="col")
    body.columnconfigure(1, weight=6, uniform="col")
    body.rowconfigure(0, weight=1)

    left = tk.Frame(body, bg=BG_PAGE)
    left.grid(row=0, column=0, sticky="nsew", padx=(0, 10))

    right = tk.Frame(body, bg=BG_PAGE)
    right.grid(row=0, column=1, sticky="nsew", padx=(10, 0))

    # Left Card 1: Connection
    addr_card = make_card(left)
    addr_card.pack(fill=tk.X, pady=(0, 14))
    tk.Label(addr_card, text="平板连接地址", bg=BG_CARD, fg=TEXT_PRIMARY, font=(FONT, 11, "bold")).pack(anchor="w", pady=(0, 8))

    ips = get_local_ips()
    rows = [("USB 直连", f"127.0.0.1:{port}")] + [(lbl, f"{ip}:{port}") for lbl, ip in ips]

    def copy_text(val: str) -> None:
        root.clipboard_clear()
        root.clipboard_append(val)
        status_label.configure(text=f"已复制地址: {val}")

    for idx, (lbl, addr) in enumerate(rows):
        row = tk.Frame(addr_card, bg=BG_CARD)
        row.pack(fill=tk.X, pady=3)
        tk.Label(row, text=lbl, bg=BG_CARD, fg=TEXT_MUTED, font=(FONT, 9), width=10, anchor="w").pack(side=tk.LEFT)
        tk.Label(
            row,
            text=addr,
            bg=SLATE_SOFT,
            fg=TEXT_PRIMARY,
            font=("Consolas", 10),
            padx=10,
            pady=4,
            anchor="w",
        ).pack(side=tk.LEFT, fill=tk.X, expand=True, padx=(4, 6))
        make_btn(row, "复制", lambda a=addr: copy_text(a), bg=ACCENT_SOFT, fg=ACCENT).pack(side=tk.RIGHT)

    ctrl_card = make_card(left)
    ctrl_card.pack(fill=tk.X, pady=(0, 14))
    tk.Label(ctrl_card, text="快捷控制", bg=BG_CARD, fg=TEXT_PRIMARY, font=(FONT, 11, "bold")).pack(anchor="w", pady=(0, 8))

    auto_var = tk.BooleanVar(value=True)
    tk.Checkbutton(
        ctrl_card,
        text="自动监听 Windows 剪贴板图片",
        variable=auto_var,
        command=lambda: setattr(server, "auto_watch", auto_var.get()),
        bg=BG_CARD,
        fg=TEXT_PRIMARY,
        activebackground=BG_CARD,
        selectcolor=BG_CARD,
        font=(FONT, 9),
    ).pack(anchor="w", pady=(0, 8))

    btn_bar = tk.Frame(ctrl_card, bg=BG_CARD)
    btn_bar.pack(fill=tk.X)

    def on_manual_push() -> None:
        _, msg = server.force_push_clipboard()
        status_label.configure(text=msg)

    def on_usb_reverse() -> None:
        _, msg = setup_adb_reverse(port)
        status_label.configure(text=msg)

    make_btn(btn_bar, "立即推送当前图片", on_manual_push, bg=ACCENT, fg="#FFFFFF").pack(side=tk.LEFT, fill=tk.X, expand=True, padx=(0, 6))
    make_btn(btn_bar, "建立 USB 通道", on_usb_reverse, bg=EMERALD_SOFT, fg=EMERALD).pack(side=tk.RIGHT)

    status_label = tk.Label(ctrl_card, text="服务启动中...", bg=BG_CARD, fg=TEXT_MUTED, font=(FONT, 8), anchor="w", wraplength=300)
    status_label.pack(fill=tk.X, pady=(8, 0))

    # Left Card 3: QR
    qr_card = make_card(left, padx=16, pady=12)
    qr_card.pack(fill=tk.BOTH, expand=True)
    qr_row = tk.Frame(qr_card, bg=BG_CARD)
    qr_row.pack(fill=tk.BOTH, expand=True)

    qr_img_label = tk.Label(qr_row, bg=BG_CARD)
    qr_img_label.pack(side=tk.LEFT, padx=(0, 14))
    qr_info = tk.Frame(qr_row, bg=BG_CARD)
    qr_info.pack(side=tk.LEFT, fill=tk.BOTH, expand=True)
    tk.Label(qr_info, text="手机 / 平板预览", bg=BG_CARD, fg=TEXT_PRIMARY, font=(FONT, 10, "bold")).pack(anchor="w", pady=(8, 4))
    primary_ip = ips[0][1] if ips else "127.0.0.1"
    qr_url = f"http://{primary_ip}:{port}/"
    tk.Label(qr_info, text="扫码打开网页版预览页，\n或在平板 App 点「自动发现」。", bg=BG_CARD, fg=TEXT_MUTED, font=(FONT, 8), justify="left").pack(anchor="w")
    tk.Label(qr_info, text=qr_url, bg=BG_CARD, fg=ACCENT, font=("Consolas", 8)).pack(anchor="w", pady=(6, 0))

    if qrcode is not None:
        qr_img = qrcode.make(qr_url).resize((106, 106), Image.Resampling.NEAREST)
        qr_photo = ImageTk.PhotoImage(qr_img)
        qr_img_label.configure(image=qr_photo)
        qr_img_label.image = qr_photo  # type: ignore[attr-defined]

    # Right Card: Large Screenshot Preview
    prev_card = make_card(right)
    prev_card.pack(fill=tk.BOTH, expand=True)

    prev_head = tk.Frame(prev_card, bg=BG_CARD)
    prev_head.pack(fill=tk.X, pady=(0, 10))
    tk.Label(prev_head, text="最新截图预览", bg=BG_CARD, fg=TEXT_PRIMARY, font=(FONT, 11, "bold")).pack(side=tk.LEFT)
    meta_label = tk.Label(prev_head, text="等待截图", bg=SLATE_SOFT, fg=TEXT_SECONDARY, font=("Consolas", 8), padx=8, pady=3)
    meta_label.pack(side=tk.RIGHT)

    preview_box = tk.Frame(prev_card, bg=SLATE_SOFT, highlightbackground=BORDER, highlightthickness=1)
    preview_box.pack(fill=tk.BOTH, expand=True)
    preview_label = tk.Label(
        preview_box,
        text="按 Win + Shift + S 截图\n图片将自动显示在这里并同步到平板",
        bg=SLATE_SOFT,
        fg=TEXT_MUTED,
        font=(FONT, 9),
        justify="center",
    )
    preview_label.pack(fill=tk.BOTH, expand=True, padx=10, pady=10)

    def poll_events() -> None:
        try:
            while True:
                kind, data = events.get_nowait()
                if kind == "started":
                    status_label.configure(text=f"运行中 · 端口 {data} · UDP 自动发现 {DISCOVERY_PORT}")
                elif kind == "error":
                    status_label.configure(text=f"服务异常: {data}")
                elif kind == "clients":
                    if data > 0:
                        pill_label.configure(text=f"● 已连接 {data} 台平板", bg=EMERALD_SOFT, fg=EMERALD)
                    else:
                        pill_label.configure(text="● 等待平板连接", bg=SLATE_SOFT, fg=TEXT_SECONDARY)
                elif kind == "image" and isinstance(data, ImageMeta):
                    meta_label.configure(text=f"{data.width}×{data.height} · {data.size // 1024}KB")
                    _, png_bytes = server.store.get_latest()
                    if png_bytes:
                        im = Image.open(io.BytesIO(png_bytes))
                        im.thumbnail((390, 390), Image.Resampling.LANCZOS)
                        photo = ImageTk.PhotoImage(im)
                        preview_label.configure(image=photo, text="")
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
            print(f"[ClipShot] 服务已启动: USB=127.0.0.1:{data}, {ips} (UDP 发现端口 {DISCOVERY_PORT})", flush=True)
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
