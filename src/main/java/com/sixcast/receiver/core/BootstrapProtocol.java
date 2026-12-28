/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;

/** CarLife wireless setup, independent of Bluetooth and Android lifecycle.
 * Message layout: ft-app CarWirelessSetup at 9df53be; see docs/蓝牙引导.md.
 * Caller serializes events; times are monotonic milliseconds. No diagnostic HELLO/PING.
 */
public final class BootstrapProtocol implements AutoCloseable {
    public static final String CARLIFE_UUID = "a45bc7e5-bb50-4949-9de1-f78299cf6d78";
    public static final String SPP_UUID = "00001101-0000-1000-8000-00805f9b34fb";
    public static final int INFO_REQUEST = 0x100001, INFO = 0x108002;
    public static final int TARGET_REQUEST = 0x100004, TARGET = 0x108005;
    public static final int IP_REQUEST = 0x108006, IP = 0x100007, MD_STATUS = 0x100008;
    public interface Listener {
        void send(int type, byte[] body);
        void status(String title, String detail);
        void log(String message);
        void phoneAddress(String address);
        void failed(String reason);
    }
    public static final class Target {
        public final String name, localAddress;
        public final int prefix;
        private final int local, mask;
        public Target(String name, String localAddress, int prefix) {
            if (name == null || name.trim().isEmpty() || name.length() > 128 || prefix < 8 || prefix > 30)
                throw new IllegalArgumentException("Wi-Fi Direct 网络信息不完整");
            this.name = name; this.localAddress = localAddress; this.prefix = prefix;
            local = ipv4(localAddress); mask = -1 << (32 - prefix);
            if ((local & ~mask) == 0 || (local & ~mask) == ~mask)
                throw new IllegalArgumentException("Wi-Fi Direct 本机地址无效");
        }
        public boolean accepts(String address) {
            try {
                int remote = ipv4(address), host = remote & ~mask;
                return remote != local && (remote & mask) == (local & mask) && host != 0 && host != ~mask;
            } catch (IllegalArgumentException e) { return false; }
        }
        private static int ipv4(String address) {
            try {
                if (address == null || !address.equals(address.trim())) throw new IllegalArgumentException();
                InetAddress parsed = Discovery.parseAddress(address);
                if (!(parsed instanceof Inet4Address) || parsed.isLoopbackAddress() || parsed.isLinkLocalAddress())
                    throw new IllegalArgumentException();
                byte[] b = parsed.getAddress();
                int first = b[0] & 255;
                if (first == 0 || first >= 224) throw new IllegalArgumentException();
                return (first << 24) | ((b[1]&255) << 16) | ((b[2]&255) << 8) | (b[3]&255);
            } catch (Exception e) { throw new IllegalArgumentException("需要有效的 Wi-Fi Direct IPv4 地址"); }
        }
    }
    private final Listener listener;
    private final long started;
    private Target target;
    private boolean closed, requested, targetSent, delivered, bluetooth = true, spoke;
    private long lastIpRequest;
    private int unknown;
    public BootstrapProtocol(Listener listener, long now) { this.listener = listener; started = now; }
    public void networkReady(Target value, long now) {
        if (closed) return;
        if (target != null) throw new IllegalStateException("每次引导只使用一个 Wi-Fi Direct 网络");
        target = value;
        if (requested) sendTarget(now);
    }
    public void receive(Wire.Frame frame, long now) throws IOException {
        if (closed || !bluetooth) return;
        switch (frame.type) {
            case INFO_REQUEST:
                spoke = true;
                // Observed wire values, NOT a claim about GO readiness or 5 GHz.
                listener.send(INFO, new Proto.Builder().number(1, 3).number(2, 1).build());
                if (!delivered && !targetSent) listener.status("已收到 CarLife 蓝牙请求", "等待来源手机索取无线网络信息");
                break;
            case TARGET_REQUEST:
                spoke = true; requested = true;
                if (target != null) sendTarget(now);
                else listener.status("正在准备直连网络", "收到网络请求，等待系统返回实际网络信息");
                break;
            case IP:
                if (delivered) return;
                if (!targetSent) throw new IOException("来源手机在网络信息交换前发送了地址");
                String address = Proto.parse(frame.payload).text(1);
                if (address.isEmpty()) { listener.log("来源手机尚未取得直连地址，继续等待"); return; }
                if (!target.accepts(address)) throw new IOException("来源手机返回的地址不属于本次 Wi-Fi Direct 网络");
                accept(address, "蓝牙"); break;
            case MD_STATUS:
                listener.log("CarLife 手机无线状态码：" + Proto.parse(frame.payload).number(1, -1)); break;
            default:
                if (++unknown <= 8) listener.log("未处理的 CarLife 蓝牙消息 0x" + Integer.toHexString(frame.type)
                        + " · " + frame.payload.length + " 字节");
        }
    }
    private void sendTarget(long now) {
        if (!bluetooth || closed) return;
        // PBC peer-name path. Unknown targetInfo/scanRecord/p2pNetInfo formats stay empty.
        listener.send(TARGET, new Proto.Builder().text(1, target.name).text(2, "").text(3, "").text(4, "").build());
        if (!targetSent) {
            targetSent = true;
            listener.status("已发送直连网络信息", "请在来源手机确认连接；如出现 Wi-Fi Direct 邀请，请允许");
        }
        if (!delivered) requestIp(now);
    }
    private void requestIp(long now) {
        lastIpRequest = now; listener.send(IP_REQUEST, Wire.EMPTY);
    }
    /** LAN announcements are usable only after target exchange and only on this owned subnet. */
    public void announcement(String address) {
        if (!closed && !delivered && targetSent && target.accepts(address)) accept(address, "直连网络广播");
    }
    private void accept(String address, String source) {
        delivered = true;
        listener.log("通过" + source + "取得手机直连地址；接下来验证投屏通道与身份");
        listener.phoneAddress(address);
    }
    public void transportClosed() {
        if (closed || !bluetooth) return;
        bluetooth = false;
        if (delivered) listener.log("蓝牙引导通道已结束，保持现有投屏网络");
        else if (targetSent) listener.status("等待手机加入直连网络", "蓝牙已结束，继续等待该直连网络中的 CarLife 广播");
        else fail("蓝牙在无线网络信息交换前断开");
    }
    public void tick(long now) {
        if (closed || delivered) return;
        if (!spoke && now - started >= 15000) { fail("蓝牙已连接，但手机没有发送 CarLife 引导请求"); return; }
        if (now - started >= 90000) { fail(targetSent ? "已发送无线信息，但 90 秒内未取得手机的直连地址" : "CarLife 无线信息交换超时"); return; }
        if (bluetooth && targetSent && now - lastIpRequest >= 4000) requestIp(now);
    }
    private void fail(String reason) { if (!closed) { closed = true; listener.failed(reason); } }
    @Override public void close() { closed = true; }
    /** RFCOMM is a byte stream: exact-length reads handle splitting/coalescing, with a 4 KiB bound. */
    public static Wire.Frame read(InputStream input) throws IOException {
        DataInputStream in = new DataInputStream(input);
        int length = in.readUnsignedShort(), reserved = in.readUnsignedShort(), type = in.readInt();
        if (reserved != 0 || length > 4096) throw new java.net.ProtocolException("CarLife 蓝牙报文头无效");
        byte[] payload = new byte[length]; in.readFully(payload);
        return new Wire.Frame(type, 0, payload);
    }
}
