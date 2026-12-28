/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHidDevice;
import android.bluetooth.BluetoothHidDeviceAppSdpSettings;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import com.sixcast.receiver.core.IdleHidReport;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Loaded only on API 28+. Standard HID connection; never sends input events. */
final class HidProfileLinkApi28 implements BluetoothProfileLink, BluetoothProfile.ServiceListener {
    private static final int HID_DEVICE = 19;
    private static final int[] ACTIVE_STATES = {BluetoothProfile.STATE_CONNECTING,
            BluetoothProfile.STATE_CONNECTED, BluetoothProfile.STATE_DISCONNECTING};
    private final Context context;
    private final BluetoothAdapter adapter;
    private final BluetoothDevice peer;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<BluetoothDevice> releasing = new HashSet<>();
    private BluetoothHidDevice hid;
    private BluetoothDevice pluggedHost;
    private boolean closed, started, registrationRequested, registered, connected, connectRequested, peerOwned;
    private String lastStatus;
    private long connectedAt;
    private boolean confirmationOffered, waitingForPhone;
    private final Runnable recheck = this::reconcile;
    private final Runnable timeout = () -> finish(waitingForPhone
            ? "等待手机确认超时，请在手机蓝牙设置中连接本接收设备后重试"
            : releasing.isEmpty()
            ? "辅助蓝牙连接未完成，请确认所选手机及其连接提示后重试"
            : "旧辅助蓝牙连接尚未结束，请在原手机关闭该连接后重试");

    HidProfileLinkApi28(Context context, BluetoothDevice peer, Listener listener) {
        this.context = context.getApplicationContext(); this.peer = peer; this.listener = listener;
        this.adapter = BluetoothAdapter.getDefaultAdapter();
    }
    @Override public void start() {
        if (closed || started) return;
        started = true;
        try {
            if (adapter == null || !adapter.isEnabled() || peer.getBondState() != BluetoothDevice.BOND_BONDED) {
                finish("请先开启蓝牙，并在系统中配对来源手机"); return;
            }
            status("正在准备标准蓝牙连接");
            main.postDelayed(timeout, 30000);
            if (!adapter.getProfileProxy(context, this, HID_DEVICE)) finish("此系统没有开放蓝牙输入设备接口");
        } catch (RuntimeException e) { Log.w("06LifeProfile", "Bluetooth operation failed", e); finish("蓝牙辅助连接失败：" + e.getClass().getSimpleName()); }
    }
    @Override public void onServiceConnected(int profile, BluetoothProfile proxy) {
        main.post(() -> {
            if (closed || profile != HID_DEVICE || hid != null) {
                if (adapter != null && proxy != hid) adapter.closeProfileProxy(profile, proxy);
                return;
            }
            hid = (BluetoothHidDevice) proxy;
            try {
                BluetoothHidDeviceAppSdpSettings sdp = new BluetoothHidDeviceAppSdpSettings(
                    "06Life Connection", "06Life idle connection", "06Life", (byte)0, IdleHidReport.descriptor());
                registrationRequested = hid.registerApp(sdp, null, null, task -> main.post(task), callback);
                if (!registrationRequested) finish("系统没有接受辅助连接注册，可能已有其他应用占用");
            } catch (RuntimeException e) { Log.w("06LifeProfile", "Bluetooth operation failed", e); finish("蓝牙服务注册失败：" + e.getClass().getSimpleName()); }
        });
    }
    @Override public void onServiceDisconnected(int profile) {
        main.post(() -> { if (!closed && profile == HID_DEVICE) finish("系统蓝牙服务已断开"); });
    }
    private boolean selected(BluetoothDevice device) { return device != null && peer.equals(device); }
    private void status(String message) {
        if (!message.equals(lastStatus)) { lastStatus = message; listener.status(message); }
    }
    private void established() {
        peerOwned = true;
        if (!connected) connectedAt = SystemClock.elapsedRealtime();
        connected = true; waitingForPhone = false;
        main.removeCallbacks(timeout); main.removeCallbacks(recheck);
        status("标准蓝牙连接已建立；现在可检查来源手机的 CarLife 连接按钮");
    }
    private void awaitPhoneConfirmation() {
        connected = peerOwned = false;
        waitingForPhone = confirmationOffered = true;
        // Retain SDP so the phone can discover/enable its input-device profile and initiate locally.
        // Do not retry outbound connects: the host has explicitly closed this attempt.
        connectRequested = true;
        main.removeCallbacks(timeout);
        main.postDelayed(timeout, 120000);
        status("辅助连接刚建立即断开；已保留辅助模式 2 分钟，请在手机蓝牙设置中连接本接收设备");
        reconcile();
    }
    /** A virtual cable can outlive its radio connection. Only live HID states block a switch. */
    private void reconcile() {
        main.removeCallbacks(recheck);
        if (closed || !registered || hid == null || connected) return;
        try {
            Set<BluetoothDevice> candidates = new HashSet<>(releasing);
            if (pluggedHost != null) candidates.add(pluggedHost);
            List<BluetoothDevice> active = hid.getDevicesMatchingConnectionStates(ACTIVE_STATES);
            if (active != null) candidates.addAll(active);
            for (BluetoothDevice device : candidates) {
                if (device == null || selected(device)) continue;
                int state = hid.getConnectionState(device);
                if (state == BluetoothProfile.STATE_DISCONNECTED) {
                    releasing.remove(device);
                    continue;
                }
                boolean first = releasing.add(device);
                status("正在结束旧辅助蓝牙连接，随后连接所选手机");
                // Only this registered HID app's link is touched; pairings and other profiles remain.
                if (state != BluetoothProfile.STATE_DISCONNECTING && first && !hid.disconnect(device)) {
                    int after = hid.getConnectionState(device);
                    if (after == BluetoothProfile.STATE_DISCONNECTED) releasing.remove(device);
                    else if (after != BluetoothProfile.STATE_DISCONNECTING) {
                        finish("旧辅助蓝牙连接未能释放，请在原手机关闭该连接后重试"); return;
                    }
                }
            }
            if (releasing.isEmpty()) {
                int state = hid.getConnectionState(peer);
                if (state == BluetoothProfile.STATE_CONNECTED) established();
                else if (state == BluetoothProfile.STATE_CONNECTING) {
                    peerOwned = connectRequested = true;
                    status("正在连接所选手机；如出现输入设备提示，请确认");
                } else if (state == BluetoothProfile.STATE_DISCONNECTING) {
                    status("正在等待所选手机的旧辅助连接结束");
                } else if (!connectRequested) {
                    status("正在连接所选手机；如出现输入设备提示，请确认");
                    connectRequested = true;
                    peerOwned = hid.connect(peer);
                    if (!peerOwned) { finish("系统未能发起辅助蓝牙连接，请确认手机已配对后重试"); return; }
                }
            }
        } catch (RuntimeException e) {
            Log.w("06LifeProfile", "Bluetooth connection reconciliation failed", e);
            finish("辅助蓝牙连接失败：" + e.getClass().getSimpleName());
        }
        // Some vendor stacks omit a transition callback. Poll only during the bounded setup window.
        if (!closed && !connected) main.postDelayed(recheck, 500);
    }
    private final BluetoothHidDevice.Callback callback = new BluetoothHidDevice.Callback() {
        @Override public void onAppStatusChanged(BluetoothDevice plugged, boolean ready) {
            if (closed) return;
            registered = ready;
            if (!ready) { finish("标准蓝牙连接注册已结束"); return; }
            pluggedHost = plugged;
            reconcile();
        }
        @Override public void onConnectionStateChanged(BluetoothDevice device, int state) {
            if (closed || !registered || device == null) return;
            if (selected(device)) {
                if (state == BluetoothProfile.STATE_CONNECTED) { established(); return; }
                if (state == BluetoothProfile.STATE_DISCONNECTED && connected) {
                    if (!confirmationOffered && SystemClock.elapsedRealtime() - connectedAt <= 5000)
                        awaitPhoneConfirmation();
                    else finish("来源手机已断开辅助蓝牙连接");
                    return;
                }
            } else if (state != BluetoothProfile.STATE_DISCONNECTED) pluggedHost = device;
            reconcile();
        }
        @Override public void onGetReport(BluetoothDevice device, byte type, byte id, int size) {
            if (closed || !registered || !selected(device)) return;
            try {
                byte error = IdleHidReport.error(type & 255, id & 255, size);
                if (error != 0) hid.reportError(device, error);
                else hid.replyReport(device, type, id, IdleHidReport.released());
            } catch (RuntimeException e) { Log.w("06LifeProfile", "Bluetooth operation failed", e); finish("辅助蓝牙状态回应失败"); }
        }
        @Override public void onSetReport(BluetoothDevice device, byte type, byte id, byte[] data) {
            if (closed || !registered || !selected(device)) return;
            try { hid.reportError(device, (byte)3); }
            catch (RuntimeException e) { Log.w("06LifeProfile", "Bluetooth operation failed", e); finish("辅助蓝牙请求结束"); }
        }
        @Override public void onVirtualCableUnplug(BluetoothDevice device) {
            if (!closed && selected(device)) finish("来源手机已结束辅助连接");
        }
    };
    private void finish(String message) {
        if (closed) return;
        close(); listener.ended(message);
    }
    @Override public void close() {
        if (closed) return;
        closed = true; main.removeCallbacks(timeout); main.removeCallbacks(recheck);
        BluetoothHidDevice owned = hid; hid = null;
        if (owned != null) {
            try { if (registered && peerOwned) owned.disconnect(peer); } catch (RuntimeException ignored) {}
            try { if (registrationRequested) owned.unregisterApp(); } catch (RuntimeException ignored) {}
            try { adapter.closeProfileProxy(HID_DEVICE, owned); } catch (RuntimeException ignored) {}
        }
        releasing.clear(); pluggedHost = null;
        registered = registrationRequested = connected = peerOwned = waitingForPhone = false;
    }
}
