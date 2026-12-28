/* SPDX-License-Identifier: Apache-2.0 */
package android.bluetooth;
public final class BluetoothDevice {
    public static final int BOND_BONDED = 12;
    private final String address;
    public int bondState = BOND_BONDED;
    public BluetoothDevice(String address) { this.address = address; }
    public int getBondState() { return bondState; }
    @Override public boolean equals(Object other) {
        return other instanceof BluetoothDevice && address.equals(((BluetoothDevice)other).address);
    }
    @Override public int hashCode() { return address.hashCode(); }
}
