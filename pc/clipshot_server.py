#!/usr/bin/env python3
"""ClipShot PC Server: watches Windows clipboard images and pushes them over Bluetooth RFCOMM."""

from __future__ import annotations

import argparse
import hashlib
import io
import json
import os
import queue
import socket
import sys
import tempfile
import threading
import time
from dataclasses import asdict, dataclass
from datetime import datetime
from pathlib import Path
from typing import Any, Optional

from PIL import Image, ImageGrab

# Allow running both as "python pc/clipshot_server.py" and as module import
sys.path.insert(0, str(Path(__file__).resolve().parent))
from bluetooth_server import (
    DEFAULT_BLUETOOTH_CHANNEL,
    FRAME_JSON,
    BluetoothPeer,
    BluetoothServer,
    find_available_channel,
    get_bluetooth_address,
)

APP_NAME = "ClipShot"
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

    def to_message(self) -> dict[str, Any]:
        data = asdict(self)
        data["type"] = "image_meta"
        return data


def get_config_path() -> Path:
    local_app_data = os.environ.get("LOCALAPPDATA")
    base = Path(local_app_data) / APP_NAME if local_app_data else Path.home() / ".local" / "share" / APP_NAME
    return base / "desktop.json"


def load_bluetooth_channel(bt_address: str, preferred: int = DEFAULT_BLUETOOTH_CHANNEL) -> int:
    path = get_config_path()
    saved: dict[str, Any] = {}
    try:
        raw = json.loads(path.read_text(encoding="utf-8"))
        if isinstance(raw, dict):
            saved = raw
    except (FileNotFoundError, OSError, json.JSONDecodeError):
        pass

    channel = saved.get("bluetooth_channel", preferred)
    try:
        channel = int(channel)
        if not 1 <= channel <= 30:
            channel = preferred
    except (TypeError, ValueError):
        channel = preferred

    if bt_address and "bluetooth_channel" not in saved:
        found = find_available_channel(bt_address, preferred)
        if found is not None:
            channel = found

    if bt_address:
        try:
            path.parent.mkdir(parents=True, exist_ok=True)
            with tempfile.NamedTemporaryFile(
                mode="w",
                encoding="utf-8",
                dir=path.parent,
                prefix="desktop.",
                suffix=".tmp",
                delete=False,
            ) as tmp:
                tmp_path = Path(tmp.name)
                json.dump(
                    {
                        "bluetooth_address": bt_address,
                        "bluetooth_channel": channel,
                        "device_name": socket.gethostname(),
                    },
                    tmp,
                    ensure_ascii=False,
                    indent=2,
                )
            os.replace(tmp_path, path)
        except OSError:
            pass
    return channel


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


class ClipShotBluetoothApp:
    def __init__(self, channel: Optional[int] = None, poll_interval: float = 0.4, on_event=None) -> None:
        self.poll_interval = poll_interval
        self.on_event = on_event
        self.hostname = socket.gethostname()
        self.bt_address = get_bluetooth_address() or ""
        self.channel = channel if channel is not None else load_bluetooth_channel(self.bt_address)
        self.store = ClipboardStore()
        self.auto_watch = True
        self._stop_flag = threading.Event()
        self._peers: set[BluetoothPeer] = set()
        self._peers_lock = threading.Lock()
        self._watch_thread: Optional[threading.Thread] = None
        self._bt_server: Optional[BluetoothServer] = None

    def _emit(self, kind: str, data=None) -> None:
        if self.on_event:
            try:
                self.on_event(kind, data)
            except Exception:
                pass

    def peer_count(self) -> int:
        with self._peers_lock:
            return len(self._peers)

    def _handle_peer(self, peer: BluetoothPeer) -> None:
        with self._peers_lock:
            self._peers.add(peer)
            count = len(self._peers)
        self._emit("clients", count)

        try:
            peer.send_json(
                {
                    "type": "hello",
                    "server": "ClipShot/2.0",
                    "name": self.hostname,
                    "channel": self.channel,
                }
            )
            # Push latest screenshot on connect if available
            meta, png_bytes = self.store.get_latest()
            if meta is not None and png_bytes is not None:
                peer.send_image(meta.to_message(), png_bytes)

            while not self._stop_flag.is_set():
                frame_type, payload = peer.recv_frame()
                if frame_type != FRAME_JSON:
                    continue
                try:
                    msg = json.loads(payload.decode("utf-8"))
                except Exception:
                    continue
                kind = msg.get("type")
                if kind == "ping":
                    peer.send_json({"type": "pong"})
                elif kind == "pull_latest":
                    meta, png_bytes = self.store.get_latest()
                    if meta is not None and png_bytes is not None:
                        peer.send_image(meta.to_message(), png_bytes)
                    else:
                        peer.send_json({"type": "no_image", "message": "电脑端暂无截图"})
        except (ConnectionError, OSError, ValueError):
            pass
        finally:
            with self._peers_lock:
                self._peers.discard(peer)
                count = len(self._peers)
            self._emit("clients", count)

    def broadcast_image(self, meta: ImageMeta, png_bytes: bytes) -> int:
        with self._peers_lock:
            peers = list(self._peers)
        sent = 0
        stale: list[BluetoothPeer] = []
        msg = meta.to_message()
        for peer in peers:
            try:
                peer.send_image(msg, png_bytes)
                sent += 1
            except (OSError, ConnectionError):
                stale.append(peer)
        if stale:
            with self._peers_lock:
                for p in stale:
                    self._peers.discard(p)
                count = len(self._peers)
            for p in stale:
                p.close()
            self._emit("clients", count)
        return sent

    def push_bytes(self, png_bytes: bytes, width: int, height: int, source: str) -> Optional[ImageMeta]:
        meta = self.store.update_image(png_bytes, width, height, source)
        if meta is not None:
            threading.Thread(target=self.broadcast_image, args=(meta, png_bytes), daemon=True).start()
            self._emit("image", meta)
        return meta

    def force_push_clipboard(self) -> tuple[bool, str]:
        result = grab_clipboard_image()
        if result is None:
            return False, "当前剪贴板没有图片"
        png_bytes, w, h, src = result
        meta = self.store.update_image(png_bytes, w, h, src)
        if meta is None:
            meta, png_bytes = self.store.get_latest()
        if meta is None or png_bytes is None:
            return False, "推送失败"
        sent = self.broadcast_image(meta, png_bytes)
        self._emit("image", meta)
        if sent > 0:
            return True, f"已通过蓝牙推送 #{meta.id} ({meta.width} × {meta.height})"
        return True, f"已捕获 #{meta.id}，等待平板蓝牙连接"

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
                        self.broadcast_image(meta, png_bytes)
                        self._emit("image", meta)
            time.sleep(self.poll_interval)

    def start(self) -> None:
        self._stop_flag.clear()
        self._bt_server = BluetoothServer(
            self.bt_address,
            self.channel,
            self._handle_peer,
            on_ready=lambda ch: self._emit("started", ch),
            on_error=lambda err: self._emit("error", err),
        )
        self._bt_server.start()
        self._watch_thread = threading.Thread(target=self._watch_clipboard, name="clipshot-watch", daemon=True)
        self._watch_thread.start()

    def stop(self) -> None:
        self._stop_flag.set()
        if self._bt_server is not None:
            self._bt_server.stop()


def run_gui(channel: Optional[int]) -> None:
    import ctypes
    import tkinter as tk
    from PIL import ImageTk

    try:
        ctypes.windll.shcore.SetProcessDpiAwareness(1)
    except Exception:
        pass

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
    app = ClipShotBluetoothApp(channel=channel, on_event=lambda k, d: events.put((k, d)))
    app.start()

    root = tk.Tk()
    root.title("ClipShot — 蓝牙截图同步")
    root.configure(bg=BG_PAGE)
    root.geometry("820x540")
    root.minsize(740, 480)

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

    def make_btn(parent, text, command, bg=ACCENT, fg="#FFFFFF"):
        return tk.Button(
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
            pady=9,
        )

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
        text="蓝牙直连 · 电脑截图秒传平板剪贴板",
        bg=BG_PAGE,
        fg=TEXT_MUTED,
        font=(FONT, 9),
    ).pack(anchor="w")

    pill_label = tk.Label(
        header,
        text="● 等待平板蓝牙连接",
        bg=SLATE_SOFT,
        fg=TEXT_SECONDARY,
        font=(FONT, 9, "bold"),
        padx=14,
        pady=6,
    )
    pill_label.pack(side=tk.RIGHT, anchor="center")

    # 2-column body
    body = tk.Frame(outer, bg=BG_PAGE)
    body.pack(fill=tk.BOTH, expand=True)
    body.columnconfigure(0, weight=5, uniform="col")
    body.columnconfigure(1, weight=6, uniform="col")
    body.rowconfigure(0, weight=1)

    left = tk.Frame(body, bg=BG_PAGE)
    left.grid(row=0, column=0, sticky="nsew", padx=(0, 10))

    right = tk.Frame(body, bg=BG_PAGE)
    right.grid(row=0, column=1, sticky="nsew", padx=(10, 0))

    # Left Card 1: Bluetooth Info
    bt_card = make_card(left)
    bt_card.pack(fill=tk.X, pady=(0, 14))
    tk.Label(bt_card, text="本机蓝牙服务", bg=BG_CARD, fg=TEXT_PRIMARY, font=(FONT, 11, "bold")).pack(anchor="w", pady=(0, 10))

    info_rows = [
        ("电脑名称", app.hostname),
        ("蓝牙地址", app.bt_address or "未检测到"),
        ("RFCOMM 通道", str(app.channel)),
    ]
    for lbl, val in info_rows:
        r = tk.Frame(bt_card, bg=BG_CARD)
        r.pack(fill=tk.X, pady=4)
        tk.Label(r, text=lbl, bg=BG_CARD, fg=TEXT_MUTED, font=(FONT, 9), width=11, anchor="w").pack(side=tk.LEFT)
        tk.Label(
            r,
            text=val,
            bg=SLATE_SOFT,
            fg=TEXT_PRIMARY,
            font=("Consolas", 10),
            padx=10,
            pady=4,
            anchor="w",
        ).pack(side=tk.LEFT, fill=tk.X, expand=True)

    # Left Card 2: Controls
    ctrl_card = make_card(left)
    ctrl_card.pack(fill=tk.X, pady=(0, 14))
    tk.Label(ctrl_card, text="快捷控制", bg=BG_CARD, fg=TEXT_PRIMARY, font=(FONT, 11, "bold")).pack(anchor="w", pady=(0, 8))

    auto_var = tk.BooleanVar(value=True)
    tk.Checkbutton(
        ctrl_card,
        text="自动监听 Windows 剪贴板图片",
        variable=auto_var,
        command=lambda: setattr(app, "auto_watch", auto_var.get()),
        bg=BG_CARD,
        fg=TEXT_PRIMARY,
        activebackground=BG_CARD,
        selectcolor=BG_CARD,
        font=(FONT, 9),
    ).pack(anchor="w", pady=(0, 10))

    def on_manual_push() -> None:
        _, msg = app.force_push_clipboard()
        status_label.configure(text=msg)

    make_btn(ctrl_card, "立即通过蓝牙推送当前图片", on_manual_push, bg=ACCENT, fg="#FFFFFF").pack(fill=tk.X)

    status_label = tk.Label(
        ctrl_card,
        text="正在启动蓝牙监听...",
        bg=BG_CARD,
        fg=TEXT_MUTED,
        font=(FONT, 8),
        anchor="w",
        wraplength=300,
    )
    status_label.pack(fill=tk.X, pady=(10, 0))

    # Left Card 3: Pairing guide
    guide_card = make_card(left, padx=18, pady=14)
    guide_card.pack(fill=tk.BOTH, expand=True)
    tk.Label(guide_card, text="首次配对步骤", bg=BG_CARD, fg=TEXT_PRIMARY, font=(FONT, 10, "bold")).pack(anchor="w", pady=(0, 6))
    tk.Label(
        guide_card,
        text=(
            "1. 在 Windows 与平板的系统设置中完成经典蓝牙配对\n"
            "2. 打开平板端 ClipShot，选择这台电脑（后续自动重连）\n"
            "3. 电脑按 Win + Shift + S 截图，享做笔记长按「粘贴」"
        ),
        bg=BG_CARD,
        fg=TEXT_SECONDARY,
        font=(FONT, 8),
        justify="left",
        wraplength=310,
    ).pack(anchor="w")

    # Right Card: Large Preview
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
        text="按 Win + Shift + S 截图\n图片将通过蓝牙无损发送到平板剪贴板",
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
                    status_label.configure(text=f"蓝牙监听中 · RFCOMM 通道 {data}")
                elif kind == "error":
                    status_label.configure(text=f"蓝牙异常：{data}")
                    pill_label.configure(text="● 蓝牙未就绪", bg="#FEF2F2", fg="#DC2626")
                elif kind == "clients":
                    if data > 0:
                        pill_label.configure(text=f"● 蓝牙已连接 {data} 台平板", bg=EMERALD_SOFT, fg=EMERALD)
                    else:
                        pill_label.configure(text="● 等待平板蓝牙连接", bg=SLATE_SOFT, fg=TEXT_SECONDARY)
                elif kind == "image" and isinstance(data, ImageMeta):
                    meta_label.configure(text=f"{data.width}×{data.height} · {data.size // 1024}KB")
                    _, png_bytes = app.store.get_latest()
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
        app.stop()
        root.destroy()

    root.protocol("WM_DELETE_WINDOW", on_close)
    poll_events()
    root.mainloop()


def run_headless(channel: Optional[int]) -> None:
    def log_event(kind: str, data) -> None:
        if kind == "started":
            print(
                f"[ClipShot BT] 蓝牙监听已启动: {app.hostname} ({app.bt_address}) 通道 {data}",
                flush=True,
            )
        elif kind == "clients":
            print(f"[ClipShot BT] 当前已连接平板数: {data}", flush=True)
        elif kind == "image":
            print(
                f"[ClipShot BT] 已捕获图片 #{data.id}: {data.width}x{data.height}, {data.size // 1024} KB ({data.source})",
                flush=True,
            )
        elif kind == "error":
            print(f"[ClipShot BT] 错误: {data}", flush=True)

    app = ClipShotBluetoothApp(channel=channel, on_event=log_event)
    app.start()
    try:
        while True:
            time.sleep(1)
    except KeyboardInterrupt:
        print("\n[ClipShot BT] 正在停止...", flush=True)
        app.stop()


def main() -> None:
    parser = argparse.ArgumentParser(description="ClipShot PC Bluetooth RFCOMM server")
    parser.add_argument("--channel", type=int, default=None, help="RFCOMM channel (default 12)")
    parser.add_argument("--headless", action="store_true", help="Run without tkinter GUI")
    args = parser.parse_args()

    if args.headless:
        run_headless(args.channel)
    else:
        run_gui(args.channel)


if __name__ == "__main__":
    main()
