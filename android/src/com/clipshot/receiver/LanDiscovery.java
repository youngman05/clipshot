package com.clipshot.receiver;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;

/**
 * Broadcasts UDP discovery packet on LAN to find a running ClipShot PC server.
 */
public final class LanDiscovery {
    public static final int DISCOVERY_PORT = 18766;
    private static final String QUERY = "CLIPSHOT_DISCOVER";
    private static final String REPLY_PREFIX = "CLIPSHOT_HERE:";

    private LanDiscovery() {}

    public static final class FoundServer {
        public final String addr;
        public final String hostname;

        public FoundServer(String addr, String hostname) {
            this.addr = addr;
            this.hostname = hostname;
        }
    }

    public static FoundServer discover(int timeoutMs) {
        DatagramSocket socket = null;
        try {
            socket = new DatagramSocket();
            socket.setBroadcast(true);
            socket.setSoTimeout(timeoutMs);

            byte[] req = QUERY.getBytes(StandardCharsets.UTF_8);
            DatagramPacket packet = new DatagramPacket(
                    req, req.length, InetAddress.getByName("255.255.255.255"), DISCOVERY_PORT);
            socket.send(packet);

            byte[] buf = new byte[256];
            DatagramPacket resp = new DatagramPacket(buf, buf.length);
            socket.receive(resp);

            String text = new String(resp.getData(), resp.getOffset(), resp.getLength(), StandardCharsets.UTF_8).trim();
            if (text.startsWith(REPLY_PREFIX)) {
                String rest = text.substring(REPLY_PREFIX.length());
                String[] parts = rest.split(":", 2);
                String port = (parts.length > 0 && !parts[0].isEmpty()) ? parts[0] : "18765";
                String host = (parts.length > 1) ? parts[1] : "";
                String ip = resp.getAddress().getHostAddress();
                return new FoundServer(ip + ":" + port, host);
            }
            return null;
        } catch (SocketTimeoutException e) {
            return null;
        } catch (Exception e) {
            return null;
        } finally {
            if (socket != null) socket.close();
        }
    }
}
