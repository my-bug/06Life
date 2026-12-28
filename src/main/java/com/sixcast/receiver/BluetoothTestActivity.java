/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.provider.Settings;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Collections;

public final class BluetoothTestActivity extends Activity {
    private final Handler main = new Handler();
    private final ArrayList<BluetoothDevice> peers = new ArrayList<>();
    private Spinner choice; private TextView state, log;
    private Button wait, connect, refresh;
    private final Runnable update = new Runnable() {
        @Override public void run() {
            state.setText(BluetoothAnchorService.status); log.setText(BluetoothAnchorService.report());
            boolean idle = !BluetoothAnchorService.active; wait.setEnabled(idle); connect.setEnabled(idle);
            choice.setEnabled(idle); refresh.setEnabled(idle); main.postDelayed(this, 1000);
        }
    };
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true); scroll.setBackgroundColor(0xff0c1420); setContentView(scroll);
        LinearLayout page = new LinearLayout(this); page.setOrientation(LinearLayout.VERTICAL);
        int pad = (int)(20 * getResources().getDisplayMetrics().density); page.setPadding(pad, pad, pad, pad); scroll.addView(page);
        text(page, "蓝牙连接测试", 25, 0xfff1f6fa);
        text(page, "用于检查手机车联的蓝牙前置条件。先在系统设置中配对，两端安装 06Life，或一端使用电脑助手。", 14, 0xffa6b8c9);
        text(page, "选择已配对设备", 16, 0xfff1f6fa);
        choice = new Spinner(this); page.addView(choice);
        refresh = button(page, "刷新已配对设备", this::refresh);
        button(page, "打开蓝牙设置", () -> startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));
        wait = button(page, "等待所选设备连接", () -> start(true));
        connect = button(page, "连接所选设备", () -> start(false));
        text(page, "一端点“等待”，另一端点“连接”。辅助连接可在后台保持 10 分钟，你可以切换到手机车联页面观察连接按钮。", 14, 0xffa6b8c9);
        state = text(page, "", 18, 0xff6deac7);
        button(page, "停止蓝牙测试", () -> startService(new Intent(this, BluetoothAnchorService.class).setAction(BluetoothAnchorService.STOP)));
        button(page, "复制测试记录", () -> {
            ((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("06Life 蓝牙测试", BluetoothAnchorService.report()));
            toast("测试记录已复制");
        });
        button(page, "返回 06Life", this::finish);
        text(page, "辅助连接成功后，仍需验证车联入口、无线投屏和授权。该测试不改变设备名称或车载通话功能。", 13, 0xffa6b8c9);
        log = text(page, "", 12, 0xffa6b8c9); log.setTextIsSelectable(true);
    }
    private boolean permission() {
        if (Build.VERSION.SDK_INT < 31 || checkCallingOrSelfPermission("android.permission.BLUETOOTH_CONNECT") == PackageManager.PERMISSION_GRANTED) return true;
        try { Activity.class.getMethod("requestPermissions", String[].class, int.class)
            .invoke(this, new Object[]{new String[]{"android.permission.BLUETOOTH_CONNECT"}, 604}); }
        catch (Exception error) { toast("请在应用权限中允许附近设备"); }
        return false;
    }
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        if (request == 604) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) refresh();
            else toast("需要附近设备权限才能测试蓝牙");
        }
    }
    private void refresh() {
        if (!permission()) return;
        String previous = getSharedPreferences("06cast", MODE_PRIVATE).getString("bt_test_peer", "");
        int old = choice.getSelectedItemPosition();
        if (old >= 0 && old < peers.size()) previous = peers.get(old).getAddress();
        peers.clear(); ArrayList<String> labels = new ArrayList<>();
        try {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null) { toast("这台设备没有可用的系统蓝牙接口"); }
            else if (!adapter.isEnabled()) { toast("请先在蓝牙设置中开启蓝牙"); }
            else {
                peers.addAll(adapter.getBondedDevices());
                Collections.sort(peers, (a,b) -> display(a).compareTo(display(b)));
                for (BluetoothDevice device : peers) labels.add(display(device));
            }
        } catch (SecurityException error) { toast("请允许附近设备权限"); }
        if (labels.isEmpty()) labels.add("尚无可选择的已配对设备");
        ArrayAdapter<String> items = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, labels);
        items.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item); choice.setAdapter(items);
        for (int i = 0; i < peers.size(); i++) if (previous.equals(peers.get(i).getAddress())) { choice.setSelection(i); break; }
    }
    private String display(BluetoothDevice device) {
        String name = device.getName(); String address = device.getAddress();
        return (name == null ? "未命名设备" : name) + "  · …" + address.substring(12);
    }
    private void start(boolean server) {
        if (!permission()) return;
        int selected = choice.getSelectedItemPosition();
        if (selected < 0 || selected >= peers.size()) { toast("请先完成系统蓝牙配对并刷新"); return; }
        getSharedPreferences("06cast", MODE_PRIVATE).edit().putString("bt_test_peer", peers.get(selected).getAddress()).apply();
        startService(new Intent(this, BluetoothAnchorService.class).setAction(BluetoothAnchorService.START)
            .putExtra("peer", peers.get(selected).getAddress()).putExtra("server", server));
    }
    private TextView text(LinearLayout page, String text, int size, int color) {
        TextView v = new TextView(this); v.setText(text); v.setTextSize(size); v.setTextColor(color);
        v.setPadding(0,12,0,12); page.addView(v); return v;
    }
    private Button button(LinearLayout page, String text, Runnable action) {
        Button b = new Button(this); b.setText(text); b.setAllCaps(false); page.addView(b); b.setOnClickListener(v -> action.run()); return b;
    }
    private void toast(String text) { Toast.makeText(this, text, Toast.LENGTH_LONG).show(); }
    @Override protected void onStart() { super.onStart(); refresh(); main.post(update); }
    @Override protected void onStop() { main.removeCallbacks(update); super.onStop(); }
}
