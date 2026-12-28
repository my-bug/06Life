/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Passive legacy CarLife LAN discovery. Never scans the network or changes Wi-Fi settings. */
public final class Discovery implements AutoCloseable {
    public interface Listener { void found(String host); void note(String text); }
    private volatile boolean running;
    private final DatagramSocket[] sockets = new DatagramSocket[2];
    private final int[] ports;
    public Discovery() { this(7999, 8999); }
    public Discovery(int firstPort, int secondPort) {
        if (firstPort < 1 || firstPort > 65535 || secondPort < 1 || secondPort > 65535 || firstPort == secondPort)
            throw new IllegalArgumentException("发现端口无效");
        ports = new int[]{firstPort, secondPort};
    }
    public static boolean isAnnouncement(byte[] data, int size) {
        if (data == null || size <= 0 || size > 1024 || size > data.length) return false;
        String value = new String(data, 0, size, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
        return value.contains("carlife");
    }
    public static InetAddress parseAddress(String host) throws Exception {
        String[] parts = host.trim().split("\\.", -1);
        if (parts.length != 4) throw new IllegalArgumentException("请输入手机的 IPv4 地址，例如 192.168.43.1");
        byte[] bytes = new byte[4];
        for (int i = 0; i < 4; i++) {
            if (!parts[i].matches("[0-9]{1,3}")) throw new IllegalArgumentException("手机地址格式不正确");
            int n = Integer.parseInt(parts[i]); if (n > 255) throw new IllegalArgumentException("手机地址格式不正确");
            bytes[i] = (byte) n;
        }
        InetAddress address = InetAddress.getByAddress(bytes);
        if (address.isAnyLocalAddress() || address.isMulticastAddress() || (bytes[0] & 255) == 255)
            throw new IllegalArgumentException("请输入手机的单播地址");
        return address;
    }
    public synchronized void start(final Listener listener) {
        if (running) return;
        running = true;
        for (int i = 0; i < ports.length; i++) {
            final int slot = i;
            try {
                DatagramSocket socket = new DatagramSocket(null);
                socket.setReuseAddress(true); socket.setBroadcast(true);
                socket.bind(new InetSocketAddress(ports[i])); sockets[i] = socket;
                Thread thread = new Thread(() -> {
                    byte[] buffer = new byte[1025];
                    while (running) {
                        try {
                            DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                            socket.receive(packet);
                            if (running && packet.getAddress() instanceof Inet4Address
                                    && isAnnouncement(buffer, packet.getLength())) listener.found(packet.getAddress().getHostAddress());
                        } catch (Exception e) {
                            if (running) listener.note("无线发现已停止，可改用手动连接（" + ports[slot] + "）");
                            break;
                        }
                    }
                }, "06Life-discovery-" + ports[i]);
                thread.setDaemon(true); thread.start();
            } catch (Exception e) { listener.note("发现端口 " + ports[i] + " 不可用，可手动填写手机地址"); }
        }
    }
    @Override public synchronized void close() {
        running = false;
        for (int i = 0; i < sockets.length; i++) if (sockets[i] != null) { sockets[i].close(); sockets[i] = null; }
    }
}
