/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

/** Codec picture identity is local. Sender timing is advisory and may be only in seconds. */
public final class VideoFrameClock {
    public static final long UNKNOWN = -1;
    private static final int MIN_MILLIS_STEP = 4, MAX_MILLIS_STEP = 10_000;
    private long epochNs = Long.MIN_VALUE, lastCodecUs = -1;

    public long codecTimeUs(long arrivalNs) {
        if (epochNs == Long.MIN_VALUE) epochNs = arrivalNs;
        lastCodecUs = Math.max(lastCodecUs + 1, (arrivalNs - epochNs) / 1000);
        return lastCodecUs;
    }

    /** Receive-thread clock. Repeated and seconds-only headers cannot pace the display. */
    public static final class Sender {
        private long previous, elapsedMillis;
        private int validRun;
        private boolean coarse;
        private int lastGap;

        public long observe(long stamp) {
            lastGap = 0;
            int delta = (int) (stamp - previous); // Includes unsigned 32-bit wrap.
            boolean valid = previous != 0 && stamp != 0 && delta >= MIN_MILLIS_STEP && delta <= MAX_MILLIS_STEP;
            previous = stamp;
            if (!valid) {
                if (stamp != 0 && delta == 1) coarse = true;
                validRun = 0;
                elapsedMillis = 0;
                return UNKNOWN;
            }
            if (coarse && ++validRun < 3) return UNKNOWN;
            coarse = false;
            elapsedMillis += delta;
            lastGap = delta;
            return elapsedMillis * 1000;
        }

        public int gapMillis() { return lastGap; }
        public boolean coarse() { return coarse; }
    }
}
