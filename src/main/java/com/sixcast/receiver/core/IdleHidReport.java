/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

/** One consumer-control input report. It always represents all controls released. */
public final class IdleHidReport {
    private IdleHidReport() {}
    public static byte[] descriptor() {
        return new byte[]{0x05,0x0c,0x09,0x01,(byte)0xa1,0x01,(byte)0x85,0x01,
            0x15,0x00,0x25,0x01,0x09,(byte)0xcd,0x75,0x01,(byte)0x95,0x01,(byte)0x81,0x02,
            0x75,0x07,(byte)0x95,0x01,(byte)0x81,0x03,(byte)0xc0};
    }
    public static byte error(int type, int id, int bufferSize) {
        if (type != 1) return 3;
        if (id != 1) return 2;
        if (bufferSize < 0 || bufferSize > 1) return 4;
        return 0;
    }
    public static byte[] released() { return new byte[]{0}; }
}
