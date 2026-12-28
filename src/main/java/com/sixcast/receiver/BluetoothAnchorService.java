/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import com.sixcast.receiver.core.AnchorProtocol;
import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;

/** User-started, bounded Bluetooth bench link; independent of projection lifecycle. */
public final class BluetoothAnchorService extends Service {
    public static final String START = "com.sixcast.receiver.ANCHOR_START", STOP = "com.sixcast.receiver.ANCHOR_STOP";
    private static final String CHANNEL = "06cast_bluetooth_test";
    private static final int NOTIFICATION = 604;
    private static final ArrayDeque<String> LOG = new ArrayDeque<>();
    public static volatile String status = "尚未开始蓝牙测试";
    public static volatile boolean active;
    private final Handler main = new Handler();
    private volatile Attempt current;
    private PowerManager.WakeLock wakeLock;
    private boolean registered;

    public static synchronized String report() {
        StringBuilder out = new StringBuilder("06Life " + BuildConfig.VERSION_NAME + " 蓝牙辅助连接\n")
            .append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(" / Android ").append(Build.VERSION.RELEASE)
            .append('\n').append(status).append("\n\n");
        for (String line : LOG) out.append(line).append('\n');
        return out.toString();
    }
    private static synchronized void note(String text) {
        while (LOG.size() >= 160) LOG.removeFirst();
        LOG.addLast(new SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(new Date()) + "  " + text);
        Log.i("06Life-Bluetooth", text);
    }
    private final BroadcastReceiver events = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            Attempt a = current; if (a == null) return;
            BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            try {
                if (device != null && a.address.equals(device.getAddress())) {
                    String action = intent.getAction();
                    if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)) note("系统事件：所选设备的经典蓝牙链路已连接");
                    else if (BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(action)) note("系统事件：所选设备的经典蓝牙链路已断开");
                    else note("系统音频事件：" + (action.contains("a2dp") ? "媒体" : "通话")
                            + " state=" + intent.getIntExtra("android.bluetooth.profile.extra.STATE", -1));
                }
            } catch (SecurityException error) { finish(a, "蓝牙权限已撤销"); }
        }
    };
    @Override public void onCreate() {
        super.onCreate();
        IntentFilter filter = new IntentFilter();
        filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        filter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        filter.addAction("android.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED");
        filter.addAction("android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED");
        registerReceiver(events, filter); registered = true;
    }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || STOP.equals(intent.getAction())) { finish(current, "蓝牙测试已停止"); return START_NOT_STICKY; }
        if (!START.equals(intent.getAction())) { if (current == null) stopSelf(); return START_NOT_STICKY; }
        if (current != null) { note("已有测试正在运行，请先停止"); return START_NOT_STICKY; }
        try {
            String address = intent.getStringExtra("peer");
            if (!BluetoothAdapter.checkBluetoothAddress(address)) throw new IOException("请先选择已配对设备");
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null || !adapter.isEnabled()) throw new IOException("请先开启蓝牙");
            BluetoothDevice peer = adapter.getRemoteDevice(address);
            if (peer.getBondState() != BluetoothDevice.BOND_BONDED) throw new IOException("请先在系统蓝牙设置中配对");
            makeChannel();
            startForeground(NOTIFICATION, notification("正在建立蓝牙辅助连接"));
            Attempt a = new Attempt(adapter, peer, intent.getBooleanExtra("server", true));
            current = a; active = true;
            synchronized (BluetoothAnchorService.class) { LOG.clear(); }
            status = a.server ? "等待所选设备连接" : "正在连接所选设备";
            note("开始：" + (a.server ? "等待端" : "连接端") + " · " + peer.getName() + " · …" + address.substring(12));
            note("独立测试通道；保留系统蓝牙角色；最长运行 10 分钟");
            if (peer.getBluetoothClass() != null) note("对端设备类别：0x" + Integer.toHexString(peer.getBluetoothClass().getDeviceClass()));
            wakeLock = ((PowerManager)getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "06Life:BluetoothTest");
            wakeLock.acquire(600000);
            main.postDelayed(() -> { if (current == a) finish(a, "已完成 10 分钟测试，辅助连接已停止"); }, 600000);
            main.postDelayed(() -> { if (current == a && !a.connected) finish(a, a.server ? "等待超时，请确认另一端已启动" : "连接超时，请确认另一端已启动等待"); }, a.server ? 120000 : 30000);
            new Thread(a, "06Life-bt-anchor").start();
        } catch (Exception error) { finish(current, "无法启动：" + message(error)); }
        return START_NOT_STICKY;
    }
    private void makeChannel() throws Exception {
        if (Build.VERSION.SDK_INT < 26) return;
        Class<?> type = Class.forName("android.app.NotificationChannel");
        Object channel = type.getConstructor(String.class, CharSequence.class, int.class).newInstance(CHANNEL, "蓝牙连接测试", 2);
        NotificationManager.class.getMethod("createNotificationChannel", type).invoke(getSystemService(NOTIFICATION_SERVICE), channel);
    }
    private Notification notification(String text) throws Exception {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? 0x04000000 : 0);
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, BluetoothTestActivity.class), flags);
        PendingIntent stop = PendingIntent.getService(this, 0, new Intent(this, BluetoothAnchorService.class).setAction(STOP), flags);
        Notification.Builder builder = new Notification.Builder(this).setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("06Life 蓝牙测试").setContentText(text).setOngoing(true).setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止", stop);
        if (Build.VERSION.SDK_INT >= 26) Notification.Builder.class.getMethod("setChannelId", String.class).invoke(builder, CHANNEL);
        return builder.build();
    }
    private void changed(Attempt a, String text) {
        main.post(() -> {
            if (current != a || a.closed) return;
            status = text;
            try { ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).notify(NOTIFICATION, notification(text)); }
            catch (Exception error) { note("通知更新失败：" + message(error)); }
        });
    }
    private void finish(Attempt expected, String reason) {
        if (current != expected) return;
        current = null; active = false; main.removeCallbacksAndMessages(null);
        if (expected != null) expected.close();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release(); wakeLock = null;
        status = reason; note(reason); stopForeground(true); stopSelf();
    }
    private final class Attempt implements Runnable {
        final BluetoothAdapter adapter; final BluetoothDevice peer; final String address; final boolean server;
        final Object sendLock = new Object();
        BluetoothServerSocket listener; BluetoothSocket socket;
        volatile boolean closed, connected, ready;
        volatile int acknowledgements, pending;
        volatile long lastAck, linkedAt;
        int sequence;
        Attempt(BluetoothAdapter adapter, BluetoothDevice peer, boolean server) {
            this.adapter = adapter; this.peer = peer; this.address = peer.getAddress(); this.server = server;
        }
        synchronized void publish(BluetoothServerSocket value) throws IOException {
            if (closed) { value.close(); throw new IOException("已停止"); } listener = value;
        }
        synchronized void publish(BluetoothSocket value) throws IOException {
            if (closed) { value.close(); throw new IOException("已停止"); } socket = value;
        }
        synchronized void close() {
            if (closed) return; closed = true;
            quietClose(socket); quietClose(listener);
        }
        @Override public void run() {
            try {
                UUID uuid = UUID.fromString(AnchorProtocol.UUID);
                if (server) {
                    BluetoothServerSocket serverSocket = adapter.listenUsingRfcommWithServiceRecord("06Life Bluetooth Test", uuid);
                    publish(serverSocket);
                    while (!closed) {
                        BluetoothSocket candidate = serverSocket.accept();
                        if (!address.equals(candidate.getRemoteDevice().getAddress())) { candidate.close(); note("忽略非所选设备的测试请求"); continue; }
                        publish(candidate); break;
                    }
                    quietClose(serverSocket);
                } else { publish(peer.createRfcommSocketToServiceRecord(uuid)); socket.connect(); }
                if (closed) return;
                connected = true; linkedAt = SystemClock.elapsedRealtime(); lastAck = linkedAt;
                note("RFCOMM 已连接；等待对端测试握手"); changed(this, "蓝牙已连接，正在确认对端");
                send(AnchorProtocol.HELLO, 0);
                new Thread(this::heartbeat, "06Life-bt-heartbeat").start();
                while (!closed) {
                    AnchorProtocol.Frame frame = AnchorProtocol.read(socket.getInputStream());
                    if (frame.type == AnchorProtocol.HELLO) {
                        if (ready) throw new IOException("重复测试握手");
                        ready = true; note("测试握手完成；可切换到手机车联页面"); changed(this, "辅助连接已建立，等待回执");
                    } else if (!ready) throw new IOException("对端尚未完成测试握手");
                    else if (frame.type == AnchorProtocol.PING) send(AnchorProtocol.PONG, frame.sequence);
                    else if (frame.sequence == pending && pending != 0) {
                        pending = 0; lastAck = SystemClock.elapsedRealtime(); acknowledgements++;
                        long seconds = (lastAck - linkedAt) / 1000;
                        note("回执 " + acknowledgements + " · 已连接 " + seconds + " 秒");
                        changed(this, "辅助连接正常 · " + seconds + " 秒 · 回执 " + acknowledgements);
                    }
                }
            } catch (Exception error) { if (!closed) main.post(() -> finish(this, "辅助连接已结束：" + message(error))); }
            finally { close(); }
        }
        void send(int type, int seq) throws IOException {
            synchronized (sendLock) {
                if (closed) throw new IOException("连接已停止");
                OutputStream out = socket.getOutputStream(); AnchorProtocol.write(out, type, seq);
            }
        }
        void heartbeat() {
            try {
                while (!closed) {
                    long now = SystemClock.elapsedRealtime();
                    if ((!ready && now - linkedAt > 10000) || (ready && now - lastAck > 15000))
                        throw new IOException(ready ? "15 秒未收到回执" : "对端未完成 06Life 测试握手");
                    if (ready && pending == 0) { int next = ++sequence; pending = next; send(AnchorProtocol.PING, next); }
                    Thread.sleep(3000);
                }
            } catch (Exception error) { if (!closed) main.post(() -> finish(this, "辅助连接已结束：" + message(error))); }
        }
    }
    private static void quietClose(Closeable resource) { if (resource != null) try { resource.close(); } catch (IOException ignored) {} }
    private static String message(Exception error) { String text = error.getMessage(); return text == null ? error.getClass().getSimpleName() : text; }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public void onDestroy() {
        Attempt a = current; current = null; active = false; if (a != null) { a.close(); status = "蓝牙服务已停止"; note(status); }
        main.removeCallbacksAndMessages(null);
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        if (registered) unregisterReceiver(events);
        super.onDestroy();
    }
}
