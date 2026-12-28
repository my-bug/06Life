/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import com.sixcast.receiver.core.CarLifeSession;
import com.sixcast.receiver.core.TouchGesture;

final class ProjectionTouch {
    // Android assigns at most 32 pointer IDs. The wire adapter tracks its first two contacts.
    private final int[] ids = new int[32];
    private final float[] xs = new float[32], ys = new float[32];
    private final TouchGesture gesture = new TouchGesture();
    private CarLifeSession owner;
    private int width, height;
    private boolean firstMove;
    private long sampleNs;
    private static final long HISTORY_AGE_MS = 24;
    private static final int HISTORY_LIMIT = 3;
    private Runnable onSwipe;

    private final TouchGesture.Sink send = event -> {
        if (owner == null) return;
        int action = event.action();
        if (action == MotionEvent.ACTION_DOWN) firstMove = true;
        if (action == MotionEvent.ACTION_MOVE && firstMove) {
            firstMove = false;
            if (onSwipe != null) onSwipe.run();
        }
        owner.touch(event, width, height, sampleNs);
    };

    void onSwipe(Runnable callback) { onSwipe = callback; }

    void event(CarLifeSession session, View view, MotionEvent event) {
        int newWidth = view.getWidth(), newHeight = view.getHeight();
        if (owner != session || width != newWidth || height != newHeight) cancel();
        if (session == null || newWidth <= 0 || newHeight <= 0) return;
        if (owner == null) {
            if (event.getActionMasked() != MotionEvent.ACTION_DOWN) return;
            owner = session;
            width = newWidth;
            height = newHeight;
        }
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) view.requestUnbufferedDispatch(event);
        int count = Math.min(event.getPointerCount(), ids.length);
        for (int i = 0; i < count; i++) ids[i] = event.getPointerId(i);
        long nowMs = SystemClock.uptimeMillis();
        long nowNs = System.nanoTime();
        if (action == MotionEvent.ACTION_MOVE) {
            int history = event.getHistorySize();
            for (int h = Math.max(0, history - HISTORY_LIMIT); h < history; h++) {
                long age = Math.max(0, nowMs - event.getHistoricalEventTime(h));
                if (age > HISTORY_AGE_MS) continue;
                for (int i = 0; i < count; i++) {
                    xs[i] = event.getHistoricalX(i, h);
                    ys[i] = event.getHistoricalY(i, h);
                }
                sampleNs = nowNs - age * 1_000_000L;
                gesture.event(action, 0, ids, xs, ys, count, send);
            }
        }
        for (int i = 0; i < count; i++) {
            xs[i] = event.getX(i);
            ys[i] = event.getY(i);
        }
        sampleNs = nowNs - Math.max(0, nowMs - event.getEventTime()) * 1_000_000L;
        gesture.event(action, event.getActionIndex(), ids, xs, ys, count, send);
    }

    void cancel() {
        sampleNs = System.nanoTime();
        gesture.cancel(send);
        owner = null;
    }
}
