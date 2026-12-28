/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

/** Inspect the leading Annex B NAL units before the first slice in a video access unit. */
public final class AvcPacket {
    public final boolean picture, idr, annexB, multipleSets;
    public final byte[] sps, pps;

    private AvcPacket(boolean picture, boolean idr, boolean annexB, byte[] sps, byte[] pps, boolean multipleSets) {
        this.picture = picture; this.idr = idr; this.annexB = annexB; this.sps = sps; this.pps = pps; this.multipleSets = multipleSets;
    }

    public static AvcPacket inspect(byte[] data) {
        int start = prefix(data, 0, Math.min(data.length, 32));
        if (start < 0) return new AvcPacket(true, false, false, null, null, false);
        byte[] sps = null, pps = null;
        boolean multiple = false;
        while (start >= 0) {
            int nal = start + (data[start + 2] == 1 ? 3 : 4);
            if (nal >= data.length) break;
            int type = data[nal] & 31;
            if (type >= 1 && type <= 5) return new AvcPacket(true, type == 5, true, sps, pps, multiple);
            int next = prefix(data, nal + 1, data.length);
            int end = next < 0 ? data.length : next;
            if (type == 7 || type == 8) {
                if (end - start > 8192) multiple = true;
                else {
                    byte[] copy = new byte[4 + end - nal];
                    copy[3] = 1;
                    System.arraycopy(data, nal, copy, 4, end - nal);
                    if (type == 7) { multiple |= sps != null; sps = copy; }
                    else { multiple |= pps != null; pps = copy; }
                }
            }
            start = next;
        }
        return new AvcPacket(false, false, true, sps, pps, multiple);
    }

    private static int prefix(byte[] data, int from, int to) {
        for (int i = from; i + 3 < to; i++) {
            if (data[i] == 0 && data[i + 1] == 0 &&
                (data[i + 2] == 1 || (data[i + 2] == 0 && i + 4 < to && data[i + 3] == 1))) return i;
        }
        return -1;
    }
}
