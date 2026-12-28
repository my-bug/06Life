/* SPDX-License-Identifier: Apache-2.0
 * Compile-only signatures of the public Android API 28 HID device interface.
 * https://developer.android.com/reference/android/bluetooth/BluetoothHidDevice
 * This file is never packaged in the APK; the device provides these classes.
 */
package android.bluetooth;
import java.util.List;
import java.util.concurrent.Executor;
public final class BluetoothHidDevice implements BluetoothProfile {
    public boolean registerApp(BluetoothHidDeviceAppSdpSettings sdp, BluetoothHidDeviceAppQosSettings inQos,
            BluetoothHidDeviceAppQosSettings outQos, Executor executor, Callback callback) { throw new UnsupportedOperationException(); }
    public boolean unregisterApp() { throw new UnsupportedOperationException(); }
    public boolean connect(BluetoothDevice device) { throw new UnsupportedOperationException(); }
    public boolean disconnect(BluetoothDevice device) { throw new UnsupportedOperationException(); }
    public boolean reportError(BluetoothDevice device, byte error) { throw new UnsupportedOperationException(); }
    public boolean replyReport(BluetoothDevice device, byte type, byte id, byte[] data) { throw new UnsupportedOperationException(); }
    public int getConnectionState(BluetoothDevice device) { throw new UnsupportedOperationException(); }
    public List<BluetoothDevice> getConnectedDevices() { throw new UnsupportedOperationException(); }
    public List<BluetoothDevice> getDevicesMatchingConnectionStates(int[] states) { throw new UnsupportedOperationException(); }
    public abstract static class Callback {
        public void onAppStatusChanged(BluetoothDevice pluggedDevice, boolean registered) {}
        public void onConnectionStateChanged(BluetoothDevice device, int state) {}
        public void onGetReport(BluetoothDevice device, byte type, byte id, int bufferSize) {}
        public void onSetReport(BluetoothDevice device, byte type, byte id, byte[] data) {}
        public void onVirtualCableUnplug(BluetoothDevice device) {}
    }
}
