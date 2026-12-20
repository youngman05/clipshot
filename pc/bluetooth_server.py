"""Bluetooth Classic RFCOMM binary-framed transport for ClipShot.

Inspired by JustSayIt's Windows AF_BTH/RFCOMM listener, upgraded with a compact
5-byte binary frame header so lossless PNG screenshots stream directly without
base64 overhead or line-length limits.

Frame format:
    [1 byte frame_type] [4 bytes big-endian uint32 payload_length] [payload]

Frame types:
    0x01 (FRAME_JSON)       UTF-8 JSON control/metadata message (<= 64 KiB)
    0x02 (FRAME_IMAGE_PNG)  Raw PNG bytes (<= 20 MiB)
"""

from __future__ import annotations

import csv
import json
import logging
import socket
import struct
import subprocess
import threading
from collections.abc import Callable
from typing import Any

AF_BTH = getattr(socket, "AF_BTH", 32)
SOCK_STREAM = socket.SOCK_STREAM
BTHPROTO_RFCOMM = getattr(socket, "BTHPROTO_RFCOMM", 3)

FRAME_JSON = 0x01
FRAME_IMAGE_PNG = 0x02

MAX_JSON_BYTES = 64 * 1024
MAX_IMAGE_BYTES = 20 * 1024 * 1024
HEADER_STRUCT = struct.Struct("!BI")
SEND_CHUNK_SIZE = 16 * 1024
DEFAULT_BLUETOOTH_CHANNEL = 12


def get_bluetooth_address() -> str | None:
    """Return the local Bluetooth radio MAC address reported by Windows."""
    try:
        completed = subprocess.run(
            ["getmac", "/v", "/fo", "csv", "/nh"],
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=4,
            check=False,
        )
    except (OSError, subprocess.SubprocessError):
        return None

    for row in csv.reader(completed.stdout.splitlines()):
        if len(row) < 3:
            continue
        adapter_text = " ".join(row[:2]).lower()
        raw_address = row[2].strip().replace("-", ":")
        if ("bluetooth" not in adapter_text and "蓝牙" not in adapter_text) or raw_address.count(":") != 5:
            continue
        parts = raw_address.split(":")
        if all(
            len(part) == 2 and all(ch in "0123456789abcdefABCDEF" for ch in part)
            for part in parts
        ):
            return raw_address.upper()
    return None


def find_available_channel(address: str, preferred: int = DEFAULT_BLUETOOTH_CHANNEL) -> int | None:
    """Find an RFCOMM channel that this Windows Bluetooth radio can bind."""
    if not 1 <= preferred <= 30:
        preferred = DEFAULT_BLUETOOTH_CHANNEL
    channels = [*range(preferred, 31), *range(1, preferred)]
    for channel in channels:
        listener: socket.socket | None = None
        try:
            listener = socket.socket(AF_BTH, SOCK_STREAM, BTHPROTO_RFCOMM)
            listener.bind((address, channel))
            return channel
        except OSError:
            continue
        finally:
            if listener is not None:
                try:
                    listener.close()
                except OSError:
                    pass
    return None


def _close_socket(sock: socket.socket) -> None:
    """Unblock any pending read before closing a Bluetooth socket."""
    try:
        sock.shutdown(socket.SHUT_RDWR)
    except (AttributeError, OSError):
        pass
    try:
        sock.close()
    except OSError:
        pass


def _recv_exact(sock: socket.socket, count: int) -> bytes:
    buf = bytearray()
    while len(buf) < count:
        chunk = sock.recv(count - len(buf))
        if not chunk:
            raise ConnectionError("Bluetooth peer closed")
        buf.extend(chunk)
    return bytes(buf)


class BluetoothPeer:
    """Thread-safe binary-framed peer backed by a Windows AF_BTH RFCOMM socket."""

    def __init__(self, connection: socket.socket, remote_address: object | None = None) -> None:
        self._conn = connection
        self._send_lock = threading.Lock()
        # Do NOT call getpeername() on accepted Windows AF_BTH sockets — it can
        # raise "getsockaddrlen: unknown BT protocol". Use accept()'s remote addr.
        self.remote_address = remote_address

    def recv_frame(self) -> tuple[int, bytes]:
        header = _recv_exact(self._conn, HEADER_STRUCT.size)
        frame_type, length = HEADER_STRUCT.unpack(header)
        limit = MAX_JSON_BYTES if frame_type == FRAME_JSON else MAX_IMAGE_BYTES
        if length > limit:
            raise ValueError(f"Frame payload too large: {length} bytes (type={frame_type})")
        payload = _recv_exact(self._conn, length) if length > 0 else b""
        return frame_type, payload

    def send_frame(self, frame_type: int, payload: bytes) -> None:
        header = HEADER_STRUCT.pack(frame_type, len(payload))
        with self._send_lock:
            self._conn.sendall(header)
            view = memoryview(payload)
            offset = 0
            total = len(payload)
            while offset < total:
                end = min(offset + SEND_CHUNK_SIZE, total)
                self._conn.sendall(view[offset:end])
                offset = end

    def send_json(self, obj: dict[str, Any]) -> None:
        payload = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_frame(FRAME_JSON, payload)

    def send_image(self, meta: dict[str, Any], png_bytes: bytes) -> None:
        """Atomically send image metadata JSON followed by raw PNG bytes."""
        meta_bytes = json.dumps(meta, ensure_ascii=False).encode("utf-8")
        meta_header = HEADER_STRUCT.pack(FRAME_JSON, len(meta_bytes))
        img_header = HEADER_STRUCT.pack(FRAME_IMAGE_PNG, len(png_bytes))
        with self._send_lock:
            self._conn.sendall(meta_header)
            self._conn.sendall(meta_bytes)
            self._conn.sendall(img_header)
            view = memoryview(png_bytes)
            offset = 0
            total = len(png_bytes)
            while offset < total:
                end = min(offset + SEND_CHUNK_SIZE, total)
                self._conn.sendall(view[offset:end])
                offset = end

    def close(self) -> None:
        _close_socket(self._conn)


class BluetoothServer:
    """Thread-hosted Classic Bluetooth RFCOMM listener on Windows."""

    def __init__(
        self,
        address: str,
        channel: int,
        on_peer: Callable[[BluetoothPeer], None],
        *,
        on_ready: Callable[[int], None] | None = None,
        on_error: Callable[[str], None] | None = None,
    ) -> None:
        self.address = address
        self.channel = channel
        self.on_peer = on_peer
        self._on_ready = on_ready or (lambda _ch: None)
        self._on_error = on_error or (lambda _msg: None)
        self._stop_event = threading.Event()
        self._thread: threading.Thread | None = None
        self._listener: socket.socket | None = None
        self._connections: set[socket.socket] = set()
        self._lock = threading.Lock()

    def start(self) -> None:
        if not self.address:
            self._on_error("未检测到电脑蓝牙适配器，请先开启蓝牙")
            return
        if self._thread and self._thread.is_alive():
            return
        self._stop_event.clear()
        self._thread = threading.Thread(
            target=self._run_loop, name="clipshot-bt-accept", daemon=True
        )
        self._thread.start()

    def stop(self) -> None:
        self._stop_event.set()
        listener = self._listener
        self._listener = None
        if listener is not None:
            _close_socket(listener)
        with self._lock:
            conns = list(self._connections)
            self._connections.clear()
        for c in conns:
            _close_socket(c)
        if self._thread and self._thread.is_alive():
            self._thread.join(timeout=2)

    def _run_loop(self) -> None:
        listener: socket.socket | None = None
        try:
            listener = socket.socket(AF_BTH, SOCK_STREAM, BTHPROTO_RFCOMM)
            listener.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            listener.bind((self.address, self.channel))
            listener.listen(4)
            self._listener = listener
            logging.info("Bluetooth RFCOMM listening on %s channel %s", self.address, self.channel)
            self._on_ready(self.channel)

            while not self._stop_event.is_set():
                try:
                    conn, remote = listener.accept()
                except OSError:
                    if not self._stop_event.is_set():
                        self._on_error("蓝牙监听已中断，请确认电脑蓝牙处于开启状态")
                    break
                with self._lock:
                    if self._stop_event.is_set():
                        _close_socket(conn)
                        break
                    self._connections.add(conn)
                threading.Thread(
                    target=self._serve_peer,
                    args=(conn, remote),
                    name="clipshot-bt-peer",
                    daemon=True,
                ).start()
        except OSError as exc:
            if not self._stop_event.is_set():
                self._on_error(f"蓝牙 RFCOMM 监听失败（通道 {self.channel}）：{exc}")
        finally:
            self._listener = None
            if listener is not None:
                try:
                    listener.close()
                except OSError:
                    pass

    def _serve_peer(self, conn: socket.socket, remote: object | None) -> None:
        peer = BluetoothPeer(conn, remote)
        try:
            self.on_peer(peer)
        except Exception:
            if not self._stop_event.is_set():
                logging.exception("Bluetooth peer error")
        finally:
            with self._lock:
                self._connections.discard(conn)
            peer.close()
