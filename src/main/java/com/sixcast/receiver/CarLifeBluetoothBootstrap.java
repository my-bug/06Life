/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import com.sixcast.receiver.core.BootstrapProtocol;
import com.sixcast.receiver.core.CarLifeSession;
import com.sixcast.receiver.core.Discovery;
import com.sixcast.receiver.core.Wire;
import java.io.IOException;
import java.io.OutputStream;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Car side: create a real GO, dial the selected bonded phone, exchange CarLife setup. */
final class CarLifeBluetoothBootstrap {
    interface Listener {
        void status(String title, String detail);
        void log(String text);
        void connect(String address, CarLifeSession.SocketFactory factory);
        void failed(String reason);
    }
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Listener listener;
    private final BluetoothDevice phone;
    private final WifiDirectOwner wifi;
    private final ExecutorService workers = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "06Life-bootstrap"); t.setDaemon(true); return t;
    });
    private final ArrayBlockingQueue<Wire.Frame> outgoing = new ArrayBlockingQueue<>(32);
    private final AtomicInteger queuedReads = new AtomicInteger();
    private final Object socketLock = new Object();
    private volatile boolean closed, connecting;
    private volatile BluetoothSocket socket;
    private volatile long writingSince;
    private BootstrapProtocol protocol;
    private Discovery discovery;
    private CarLifeSession.SocketFactory sockets;
    private BootstrapProtocol.Target target;
    CarLifeBluetoothBootstrap(Context context, BluetoothDevice phone, Listener listener) {
        this.phone = phone; this.listener = listener;
        wifi = new WifiDirectOwner(context, new WifiDirectOwner.Listener() {
            @Override public void ready(BootstrapProtocol.Target ready, CarLifeSession.SocketFactory factory) {
                if (closed) return;
                target = ready; sockets = factory;
                listener.status("正在连接手机的 CarLife 蓝牙服务", "请保持来源手机的 CarLife 连接页面在前台");
                workers.execute(CarLifeBluetoothBootstrap.this::dial);
            }
            @Override public void log(String text) { listener.log(text); }
            @Override public void failed(String reason) { fail(reason); }
        });
    }
    void start() {
        listener.status("正在创建 Wi-Fi Direct 网络", "仅处理所选已配对设备；可在后台继续等待连接");
        wifi.start(); main.post(watchdog);
    }
    private void dial() {
        String[] uuids = {BootstrapProtocol.CARLIFE_UUID, BootstrapProtocol.SPP_UUID};
        for (int index = 0; index < uuids.length && !closed; index++) {
            BluetoothSocket candidate = null;
            Runnable timeout = null;
            boolean linked = false;
            try {
                candidate = phone.createRfcommSocketToServiceRecord(UUID.fromString(uuids[index]));
                synchronized (socketLock) {
                    if (closed) { candidate.close(); return; }
                    socket = candidate; connecting = true;
                }
                BluetoothSocket attempt = candidate;
                timeout = () -> {
                    if (!closed && connecting && socket == attempt) {
                        listener.log("本次蓝牙服务连接超时"); closeSocket(attempt);
                    }
                };
                main.postDelayed(timeout, 12000);
                final String label = index == 0 ? "CarLife 专用服务" : "SPP 兼容服务";
                main.post(() -> { if (!closed) listener.log("主动连接来源手机的" + label); });
                candidate.connect(); connecting = false; main.removeCallbacks(timeout);
                if (closed) return;
                linked = true;
                final BluetoothSocket accepted = candidate;
                main.post(() -> connected(accepted));
                while (!closed) {
                    Wire.Frame frame = BootstrapProtocol.read(candidate.getInputStream());
                    if (queuedReads.incrementAndGet() > 64) { queuedReads.decrementAndGet(); throw new IOException("蓝牙消息过于密集"); }
                    main.post(() -> {
                        queuedReads.decrementAndGet();
                        if (closed || protocol == null) return;
                        try { protocol.receive(frame, now()); }
                        catch (IOException e) { fail(e.getMessage()); }
                    });
                }
                return;
            } catch (Exception e) {
                if (closed) return;
                if (linked) {
                    main.post(() -> {
                        if (!closed && protocol != null) {
                            if (e instanceof java.net.ProtocolException) fail(e.getMessage());
                            else protocol.transportClosed();
                        }
                    });
                    return;
                }
                final boolean last = index == uuids.length - 1;
                main.post(() -> {
                    if (closed) return;
                    if (last) fail("手机未接受 CarLife／SPP 蓝牙连接。请确认来源端已开放 CarLife 无线服务；配对成功不代表已开放该服务。");
                    else listener.log("专用服务未连接，尝试该手机的 SPP 兼容服务");
                });
            } finally {
                if (timeout != null) main.removeCallbacks(timeout);
                connecting = false;
                closeSocket(candidate);
                synchronized (socketLock) { if (socket == candidate) socket = null; }
            }
        }
    }
    private void connected(BluetoothSocket accepted) {
        if (closed) return;
        listener.status("蓝牙通道已连接", "等待来源手机发送 CarLife 无线引导请求");
        listener.log("CarLife RFCOMM 通道已建立；尚未完成无线引导");
        protocol = new BootstrapProtocol(new BootstrapProtocol.Listener() {
            @Override public void send(int type, byte[] body) {
                if (!outgoing.offer(new Wire.Frame(type, 0, body))) fail("CarLife 蓝牙发送队列已满");
                else listener.log("发送蓝牙消息 0x" + Integer.toHexString(type) + " · " + body.length + " 字节");
            }
            @Override public void status(String title, String detail) { if (!closed) listener.status(title, detail); }
            @Override public void log(String text) { listener.log(text); }
            @Override public void phoneAddress(String address) { if (!closed) listener.connect(address, sockets); }
            @Override public void failed(String reason) { fail(reason); }
        }, now());
        protocol.networkReady(target, now());
        discovery = new Discovery();
        discovery.start(new Discovery.Listener() {
            @Override public void found(String address) { main.post(() -> { if (!closed && protocol != null) protocol.announcement(address); }); }
            @Override public void note(String text) { main.post(() -> { if (!closed) listener.log(text); }); }
        });
        workers.execute(() -> {
            try {
                OutputStream output = accepted.getOutputStream();
                while (!closed) {
                    Wire.Frame frame = outgoing.take(); writingSince = now();
                    Wire.command(output, frame.type, frame.payload); writingSince = 0;
                }
            } catch (Exception e) {
                writingSince = 0;
                main.post(() -> { if (!closed && protocol != null) protocol.transportClosed(); });
            }
        });
    }
    private final Runnable watchdog = new Runnable() {
        @Override public void run() {
            if (closed) return;
            if (writingSince != 0 && now() - writingSince > 10000) { fail("CarLife 蓝牙发送超时"); return; }
            if (protocol != null) protocol.tick(now());
            if (!closed) main.postDelayed(this, 1000);
        }
    };
    private void fail(String reason) { if (!closed) listener.failed(reason); }
    void close(Runnable done) {
        if (closed) return;
        closed = true;
        if (protocol != null) protocol.close();
        if (discovery != null) discovery.close();
        main.removeCallbacksAndMessages(null);
        synchronized (socketLock) { closeSocket(socket); socket = null; }
        workers.shutdownNow(); outgoing.clear();
        wifi.close(done);
    }
    private static void closeSocket(BluetoothSocket value) { if (value != null) try { value.close(); } catch (IOException ignored) {} }
    private static long now() { return SystemClock.elapsedRealtime(); }
}
