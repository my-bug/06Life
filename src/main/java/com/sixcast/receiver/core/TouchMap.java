/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

public final class TouchMap {
    private TouchMap() {}
    public static int coordinate(float value, int viewSize, int encodedSize) {
        if (viewSize <= 0 || encodedSize <= 0) return 0;
        return Math.max(0, Math.min(encodedSize - 1, (int) (value * encodedSize / viewSize)));
    }
}
