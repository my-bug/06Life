/* SPDX-License-Identifier: Apache-2.0 */
package android.bluetooth;
import android.content.Context;
public final class BluetoothAdapter {
    public static BluetoothAdapter instance;
    public boolean enabled = true, proxyAccepted = true;
    public int proxyRequests, proxyCloses;
    public BluetoothProfile.ServiceListener listener;
    public static BluetoothAdapter getDefaultAdapter() { return instance; }
    public boolean isEnabled() { return enabled; }
    public boolean getProfileProxy(Context context, BluetoothProfile.ServiceListener listener, int profile) {
        if (profile != 19) throw new AssertionError("Only HID Device is allowed");
        this.listener = listener; proxyRequests++; return proxyAccepted;
    }
    public void closeProfileProxy(int profile, BluetoothProfile proxy) { proxyCloses++; }
}
