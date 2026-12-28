/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.wifi.p2p.WifiP2pDevice;
import android.net.wifi.p2p.WifiP2pGroup;
import android.net.wifi.p2p.WifiP2pInfo;
import android.net.wifi.p2p.WifiP2pManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import com.sixcast.receiver.core.BootstrapProtocol;
import com.sixcast.receiver.core.CarLifeSession;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.io.IOException;

/** A user-started, foreground-owned Wi-Fi Direct GO. All state lives on the main looper. */
final class WifiDirectOwner {
    interface Listener {
        void ready(BootstrapProtocol.Target target, CarLifeSession.SocketFactory sockets);
        void log(String message);
        void failed(String reason);
    }
    private final Context context;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private WifiP2pManager manager;
    private WifiP2pManager.Channel channel;
    private boolean registered, pending, owned, ready, finished;
    private volatile boolean closed;
    private String identity, interfaceName, deviceName;
    private Runnable afterClose;
    private long started;
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent intent) {
            if (closed) return;
            if (WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION.equals(intent.getAction())) {
                WifiP2pDevice device = intent.getParcelableExtra(WifiP2pManager.EXTRA_WIFI_P2P_DEVICE);
                if (device != null) deviceName = device.deviceName;
            }
            if (WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION.equals(intent.getAction())
                    && intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1) == WifiP2pManager.WIFI_P2P_STATE_DISABLED) {
                listener.failed("Wi-Fi Direct 已关闭，请检查 Wi-Fi 设置"); return;
            }
            inspect();
        }
    };
    WifiDirectOwner(Context context, Listener listener) { this.context = context; this.listener = listener; }
    void start() {
        started = SystemClock.elapsedRealtime();
        try {
            manager = (WifiP2pManager) context.getSystemService(Context.WIFI_P2P_SERVICE);
            if (manager == null) { listener.failed("这台设备没有系统 Wi-Fi Direct 接口"); return; }
            channel = manager.initialize(context, Looper.getMainLooper(), () -> {
                if (!closed) listener.failed("系统 Wi-Fi Direct 服务连接中断");
            });
            if (channel == null) { listener.failed("无法初始化 Wi-Fi Direct"); return; }
            IntentFilter filter = new IntentFilter();
            filter.addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION);
            filter.addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION);
            filter.addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION);
            context.registerReceiver(receiver, filter); registered = true;
            readDeviceName();
            manager.requestGroupInfo(channel, existing -> {
                if (closed) return;
                if (existing != null) { listener.failed("系统已有 Wi-Fi Direct 连接，请先在系统设置中结束该连接再重试"); return; }
                pending = true;
                try {
                    manager.createGroup(channel, new WifiP2pManager.ActionListener() {
                        @Override public void onSuccess() {
                            pending = false; owned = true;
                            if (closed) cleanup(); else inspect();
                        }
                        @Override public void onFailure(int reason) {
                            pending = false;
                            if (closed) finishClose(); else listener.failed("创建 Wi-Fi Direct 网络失败：" + reason(reason));
                        }
                    });
                } catch (RuntimeException error) { pending = false; listener.failed("系统未允许创建 Wi-Fi Direct 网络"); }
            });
            main.post(poll);
        } catch (RuntimeException error) { listener.failed("Wi-Fi Direct 初始化失败，请检查附近设备／位置信息权限"); }
    }
    private void readDeviceName() {
        if (Build.VERSION.SDK_INT < 29) return;
        try {
            Class<?> type = Class.forName("android.net.wifi.p2p.WifiP2pManager$DeviceInfoListener");
            Object callback = java.lang.reflect.Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
                if ("onDeviceInfoAvailable".equals(method.getName()) && !closed && args != null && args.length > 0 && args[0] instanceof WifiP2pDevice)
                    deviceName = ((WifiP2pDevice)args[0]).deviceName;
                return null;
            });
            WifiP2pManager.class.getMethod("requestDeviceInfo", WifiP2pManager.Channel.class, type).invoke(manager, channel, callback);
        } catch (Exception ignored) { /* API 22 group owner / system broadcast remains available. */ }
    }
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (closed) return;
            if (!ready && SystemClock.elapsedRealtime() - started > 25000) {
                listener.failed("Wi-Fi Direct 网络未就绪，请检查 Wi-Fi、位置开关及权限"); return;
            }
            inspect(); main.postDelayed(this, 1000);
        }
    };
    private void inspect() {
        if (closed || !owned || channel == null) return;
        try {
            manager.requestGroupInfo(channel, group -> {
                if (closed || !owned) return;
                if (group == null) { if (ready) listener.failed("本次 Wi-Fi Direct 网络已断开"); return; }
                String current = group.getNetworkName();
                if (current == null || current.isEmpty() || group.getInterface() == null || group.getInterface().isEmpty()) return;
                if (identity != null && (!identity.equals(current) || !interfaceName.equals(group.getInterface()))) {
                    owned = false; listener.failed("Wi-Fi Direct 网络已改变，停止本次引导"); return;
                }
                if (!group.isGroupOwner()) { owned = false; listener.failed("设备未成为 Wi-Fi Direct 网络创建端"); return; }
                identity = current; interfaceName = group.getInterface();
                if (ready) return;
                WifiP2pDevice owner = group.getOwner();
                String name = owner != null ? owner.deviceName : null;
                if (name == null || name.trim().isEmpty()) name = deviceName;
                if (name == null || name.trim().isEmpty()) return;
                final String actualName = name;
                manager.requestConnectionInfo(channel, info -> publish(group, actualName, info));
            });
        } catch (RuntimeException error) { if (!closed) listener.failed("读取 Wi-Fi Direct 状态被系统拒绝"); }
    }
    private void publish(WifiP2pGroup group, String name, WifiP2pInfo info) {
        if (closed || ready || !owned || !group.getNetworkName().equals(identity) || !group.getInterface().equals(interfaceName)
                || info == null || !info.groupFormed || !info.isGroupOwner
                || !(info.groupOwnerAddress instanceof Inet4Address)) return;
        try {
            NetworkInterface iface = NetworkInterface.getByName(group.getInterface());
            if (iface == null) return;
            InterfaceAddress own = null;
            for (InterfaceAddress candidate : iface.getInterfaceAddresses())
                if (candidate.getAddress().equals(info.groupOwnerAddress)) own = candidate;
            if (own == null) return;
            final InetAddress local = own.getAddress();
            BootstrapProtocol.Target target = new BootstrapProtocol.Target(name, local.getHostAddress(), own.getNetworkPrefixLength());
            CarLifeSession.SocketFactory sockets = route(group.getInterface(), local);
            ready = true;
            listener.log("Wi-Fi Direct 已创建：" + name + " · " + group.getInterface() + " · " + local.getHostAddress());
            listener.ready(target, sockets);
        } catch (Exception e) { listener.failed("无法取得 Wi-Fi Direct 的本机地址与专用路由"); }
    }
    private CarLifeSession.SocketFactory route(String iface, InetAddress local) {
        ConnectivityManager connectivity = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        Network network = null;
        if (connectivity != null) for (Network candidate : connectivity.getAllNetworks()) {
            LinkProperties properties = connectivity.getLinkProperties(candidate);
            if (properties != null && iface.equals(properties.getInterfaceName())) { network = candidate; break; }
        }
        final Network selected = network;
        listener.log(selected == null ? "投屏套接字绑定直连接口地址；不使用普通 Wi-Fi 专用路由" : "投屏套接字使用本次 Wi-Fi Direct 网络");
        return () -> {
            if (closed) throw new IOException("Wi-Fi Direct 已结束");
            Socket socket = selected == null ? new Socket() : selected.getSocketFactory().createSocket();
            try { socket.bind(new InetSocketAddress(local, 0)); return socket; }
            catch (Exception e) { try { socket.close(); } catch (IOException ignored) {} throw new IOException("无法绑定本次 Wi-Fi Direct 路由", e); }
        };
    }
    void close(Runnable done) {
        if (closed) { if (finished) done.run(); return; }
        closed = true; afterClose = done; main.removeCallbacks(poll);
        if (registered) { try { context.unregisterReceiver(receiver); } catch (RuntimeException ignored) {} registered = false; }
        // A late createGroup success still owns cleanup and must not leave an orphan GO.
        main.postDelayed(() -> {
            if (!finished) { listener.log("等待系统清理直连网络超时；重试前会检查已有网络"); finishClose(); }
        }, 10000);
        if (!pending) cleanup();
    }
    private void cleanup() {
        if (!owned || manager == null || channel == null) { finishClose(); return; }
        try {
            manager.requestGroupInfo(channel, group -> {
                if (group == null || (identity != null && (!identity.equals(group.getNetworkName())
                        || !interfaceName.equals(group.getInterface())))) { owned = false; finishClose(); return; }
                manager.removeGroup(channel, new WifiP2pManager.ActionListener() {
                    @Override public void onSuccess() { owned = false; listener.log("本次 Wi-Fi Direct 网络已移除"); finishClose(); }
                    @Override public void onFailure(int reason) { listener.log("系统未确认直连网络清理：" + reason(reason)); finishClose(); }
                });
            });
        } catch (RuntimeException e) { listener.log("系统未完成直连网络清理，请在 Wi-Fi Direct 设置中检查"); finishClose(); }
    }
    private void finishClose() {
        // Keep the channel until an outstanding createGroup callback has been handled.
        if (!pending && channel != null && Build.VERSION.SDK_INT >= 27) {
            try { channel.getClass().getMethod("close").invoke(channel); } catch (Exception ignored) {}
            channel = null;
        }
        if (finished) return;
        finished = true; main.removeCallbacksAndMessages(null);
        if (afterClose != null) { Runnable done = afterClose; afterClose = null; done.run(); }
    }
    private static String reason(int reason) {
        if (reason == WifiP2pManager.P2P_UNSUPPORTED) return "设备不支持";
        if (reason == WifiP2pManager.BUSY) return "系统忙或 Wi-Fi 未开启";
        return "系统错误 " + reason;
    }
}
