package com.clipshot.receiver;

import android.util.Base64;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

/**
 * Minimal RFC 6455 WebSocket client (zero external dependencies) for ws://host:port/ws.
 */
public final class WsClient {
    public interface Listener {
        void onOpen();
        void onMessage(String text);
        void onClose(String reason);
    }

    private final String host;
    private final int port;
    private final String path;
    private final Listener listener;
    private final SecureRandom random = new SecureRandom();
    private volatile boolean closed = false;
    private volatile Socket socket;

    public WsClient(String host, int port, String path, Listener listener) {
        this.host = host;
        this.port = port;
        this.path = path;
        this.listener = listener;
    }

    public void runBlocking() {
        Socket s = null;
        try {
            s = new Socket();
            socket = s;
            s.connect(new InetSocketAddress(host, port), 5000);
            s.setSoTimeout(45000);
            s.setTcpNoDelay(true);

            OutputStream out = s.getOutputStream();
            InputStream in = new BufferedInputStream(s.getInputStream());

            byte[] keyBytes = new byte[16];
            random.nextBytes(keyBytes);
            String key = Base64.encodeToString(keyBytes, Base64.NO_WRAP);

            String req = "GET " + path + " HTTP/1.1\r\n"
                    + "Host: " + host + ":" + port + "\r\n"
                    + "Upgrade: websocket\r\n"
                    + "Connection: Upgrade\r\n"
                    + "Sec-WebSocket-Key: " + key + "\r\n"
                    + "Sec-WebSocket-Version: 13\r\n\r\n";
            out.write(req.getBytes(StandardCharsets.ISO_8859_1));
            out.flush();

            String statusLine = readLine(in);
            if (statusLine == null || !statusLine.contains("101")) {
                listener.onClose("握手失败: " + statusLine);
                return;
            }
            while (true) {
                String hdr = readLine(in);
                if (hdr == null || hdr.isEmpty()) break;
            }

            listener.onOpen();

            while (!closed) {
                int b0 = in.read();
                if (b0 < 0) break;
                int b1 = in.read();
                if (b1 < 0) break;

                int opcode = b0 & 0x0F;
                boolean masked = (b1 & 0x80) != 0;
                long len = b1 & 0x7F;
                if (len == 126) {
                    len = ((in.read() & 0xFF) << 8) | (in.read() & 0xFF);
                } else if (len == 127) {
                    len = 0;
                    for (int i = 0; i < 8; i++) {
                        len = (len << 8) | (in.read() & 0xFF);
                    }
                }
                if (len > 4 * 1024 * 1024) {
                    throw new IOException("Frame too large");
                }
                byte[] maskKey = null;
                if (masked) {
                    maskKey = new byte[4];
                    readFully(in, maskKey);
                }
                byte[] payload = new byte[(int) len];
                readFully(in, payload);
                if (masked && maskKey != null) {
                    for (int i = 0; i < payload.length; i++) {
                        payload[i] ^= maskKey[i & 3];
                    }
                }

                if (opcode == 0x8) { // close
                    break;
                } else if (opcode == 0x9) { // ping -> pong
                    sendFrame(out, 0xA, payload);
                } else if (opcode == 0x1) { // text
                    listener.onMessage(new String(payload, StandardCharsets.UTF_8));
                }
            }
            listener.onClose("连接断开");
        } catch (Exception e) {
            if (!closed) {
                listener.onClose(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            }
        } finally {
            closeQuietly(s);
        }
    }

    private synchronized void sendFrame(OutputStream out, int opcode, byte[] payload) throws IOException {
        ByteArrayOutputStream frame = new ByteArrayOutputStream();
        frame.write(0x80 | (opcode & 0x0F));
        byte[] mask = new byte[4];
        random.nextBytes(mask);
        if (payload.length < 126) {
            frame.write(0x80 | payload.length);
        } else {
            frame.write(0x80 | 126);
            frame.write((payload.length >> 8) & 0xFF);
            frame.write(payload.length & 0xFF);
        }
        frame.write(mask);
        for (int i = 0; i < payload.length; i++) {
            frame.write(payload[i] ^ mask[i & 3]);
        }
        out.write(frame.toByteArray());
        out.flush();
    }

    public void close() {
        closed = true;
        closeQuietly(socket);
    }

    private static void closeQuietly(Socket s) {
        if (s != null) {
            try {
                s.close();
            } catch (Exception ignored) {
            }
        }
    }

    private static void readFully(InputStream in, byte[] dst) throws IOException {
        int off = 0;
        while (off < dst.length) {
            int n = in.read(dst, off, dst.length - off);
            if (n < 0) throw new EOFException();
            off += n;
        }
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int prev = -1;
        while (true) {
            int c = in.read();
            if (c < 0) return bos.size() == 0 ? null : bos.toString("ISO-8859-1");
            if (c == '\n') {
                byte[] b = bos.toByteArray();
                int len = (prev == '\r' && b.length > 0) ? b.length - 1 : b.length;
                return new String(b, 0, len, StandardCharsets.ISO_8859_1);
            }
            bos.write(c);
            prev = c;
        }
    }
}
