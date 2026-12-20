package com.clipshot.receiver;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;

/**
 * Classic Bluetooth RFCOMM binary-framed client matching pc/bluetooth_server.py.
 *
 * Uses reflection createRfcommSocket(channel) (same proven strategy as JustSayIt)
 * because Windows AF_BTH listeners bind a fixed RFCOMM channel without SDP UUID.
 *
 * Frame format:
 *   [1 byte type] [4 bytes big-endian uint32 length] [payload]
 */
public final class BtClient {
    public static final int FRAME_JSON = 0x01;
    public static final int FRAME_IMAGE_PNG = 0x02;

    private static final int MAX_JSON_BYTES = 64 * 1024;
    private static final int MAX_IMAGE_BYTES = 20 * 1024 * 1024;

    public interface Listener {
        void onOpen();
        void onJson(String jsonText);
        void onImage(byte[] pngBytes);
        void onClose(String reason);
    }

    private final BluetoothAdapter adapter;
    private final String address;
    private final int channel;
    private final Listener listener;
    private final Object writeLock = new Object();

    private volatile boolean closed = false;
    private volatile BluetoothSocket socket;
    private volatile DataOutputStream outStream;

    public BtClient(BluetoothAdapter adapter, String address, int channel, Listener listener) {
        this.adapter = adapter;
        this.address = address;
        this.channel = channel;
        this.listener = listener;
    }

    @SuppressWarnings({"MissingPermission", "DiscouragedPrivateApi"})
    private BluetoothSocket createFixedChannelSocket(BluetoothDevice device, int ch) throws IOException {
        try {
            Method m = device.getClass().getMethod("createRfcommSocket", int.class);
            return (BluetoothSocket) m.invoke(device, ch);
        } catch (ReflectiveOperationException e) {
            throw new IOException("此系统不支持固定 RFCOMM 通道连接", e);
        }
    }

    @SuppressWarnings("MissingPermission")
    public void runBlocking() {
        BluetoothSocket s = null;
        try {
            if (adapter == null) {
                listener.onClose("设备不支持蓝牙");
                return;
            }
            if (!adapter.isEnabled()) {
                listener.onClose("平板蓝牙未开启");
                return;
            }
            BluetoothDevice device = adapter.getRemoteDevice(address);
            try {
                adapter.cancelDiscovery();
            } catch (Exception ignored) {
            }

            s = createFixedChannelSocket(device, channel);
            socket = s;
            s.connect();
            if (closed) {
                closeQuietly(s);
                return;
            }

            outStream = new DataOutputStream(s.getOutputStream());
            DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
            listener.onOpen();

            while (!closed) {
                int frameType;
                try {
                    frameType = in.readUnsignedByte();
                } catch (EOFException e) {
                    break;
                }
                int length = in.readInt();
                if (length < 0) {
                    throw new IOException("无效帧长度");
                }
                int limit = (frameType == FRAME_JSON) ? MAX_JSON_BYTES : MAX_IMAGE_BYTES;
                if (length > limit) {
                    throw new IOException("数据帧过大: " + length);
                }
                byte[] payload = new byte[length];
                in.readFully(payload);

                if (frameType == FRAME_JSON) {
                    listener.onJson(new String(payload, StandardCharsets.UTF_8));
                } else if (frameType == FRAME_IMAGE_PNG) {
                    listener.onImage(payload);
                }
            }
            listener.onClose("连接断开");
        } catch (Exception e) {
            if (!closed) {
                String msg = e.getMessage();
                listener.onClose((msg == null || msg.isEmpty()) ? e.getClass().getSimpleName() : msg);
            }
        } finally {
            outStream = null;
            socket = null;
            closeQuietly(s);
        }
    }

    public boolean sendJson(String json) {
        DataOutputStream out = outStream;
        if (closed || out == null) return false;
        byte[] payload = json.getBytes(StandardCharsets.UTF_8);
        synchronized (writeLock) {
            try {
                out.writeByte(FRAME_JSON);
                out.writeInt(payload.length);
                out.write(payload);
                out.flush();
                return true;
            } catch (IOException e) {
                return false;
            }
        }
    }

    public void close() {
        closed = true;
        closeQuietly(socket);
    }

    private static void closeQuietly(BluetoothSocket s) {
        if (s != null) {
            try {
                s.close();
            } catch (Exception ignored) {
            }
        }
    }
}
