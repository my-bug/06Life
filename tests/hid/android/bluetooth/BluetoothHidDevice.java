/* SPDX-License-Identifier: Apache-2.0 */
package android.bluetooth;
import java.util.*;
import java.util.concurrent.Executor;
/** Controllable public HID API: command acceptance and connection callbacks are independent. */
public final class BluetoothHidDevice implements BluetoothProfile {
    public final Map<BluetoothDevice, Integer> states = new LinkedHashMap<>();
    public final List<BluetoothDevice> connects = new ArrayList<>(), disconnects = new ArrayList<>();
    public boolean registerAccepted = true, connectAccepted = true, disconnectAccepted = true;
    public boolean omitActiveList;
    public Integer disconnectState;
    public RuntimeException queryError;
    public int registrations, unregistrations, replies, errors;
    public byte[] lastReport;
    public Executor executor;
    public Callback callback;
    public boolean registerApp(BluetoothHidDeviceAppSdpSettings sdp, BluetoothHidDeviceAppQosSettings inQos,
            BluetoothHidDeviceAppQosSettings outQos, Executor executor, Callback callback) {
        registrations++; this.executor = executor; this.callback = callback; return registerAccepted;
    }
    public boolean unregisterApp() { unregistrations++; return true; }
    public boolean connect(BluetoothDevice device) { connects.add(device); return connectAccepted; }
    public boolean disconnect(BluetoothDevice device) {
        disconnects.add(device);
        if (disconnectState != null) states.put(device, disconnectState);
        return disconnectAccepted;
    }
    public boolean reportError(BluetoothDevice device, byte error) { errors++; return true; }
    public boolean replyReport(BluetoothDevice device, byte type, byte id, byte[] data) {
        replies++; lastReport = data.clone(); return true;
    }
    public int getConnectionState(BluetoothDevice device) {
        if (queryError != null) throw queryError;
        return states.getOrDefault(device, STATE_DISCONNECTED);
    }
    public List<BluetoothDevice> getDevicesMatchingConnectionStates(int[] requested) {
        if (queryError != null) throw queryError;
        List<BluetoothDevice> result = new ArrayList<>();
        if (!omitActiveList) for (Map.Entry<BluetoothDevice, Integer> item : states.entrySet())
            for (int state : requested) if (state == item.getValue()) { result.add(item.getKey()); break; }
        return result;
    }
    public void app(BluetoothDevice plugged, boolean registered) {
        executor.execute(() -> callback.onAppStatusChanged(plugged, registered));
    }
    public void event(BluetoothDevice device, int state) {
        states.put(device, state);
        executor.execute(() -> callback.onConnectionStateChanged(device, state));
    }
    public abstract static class Callback {
        public void onAppStatusChanged(BluetoothDevice pluggedDevice, boolean registered) {}
        public void onConnectionStateChanged(BluetoothDevice device, int state) {}
        public void onGetReport(BluetoothDevice device, byte type, byte id, int bufferSize) {}
        public void onSetReport(BluetoothDevice device, byte type, byte id, byte[] data) {}
        public void onVirtualCableUnplug(BluetoothDevice device) {}
    }
}
