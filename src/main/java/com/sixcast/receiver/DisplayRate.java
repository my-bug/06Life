/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

import android.app.Activity;
import android.os.Build;
import android.view.Surface;
import android.view.Window;
import android.view.WindowManager;
import java.lang.reflect.Method;

/** Activity-scoped refresh preference. The compositor chooses the actual mode. */
final class DisplayRate {
    private Surface current;
    private Window requestedWindow;
    private float previous, legacyRate;
    private int fps;

    void update(Activity activity, Surface target, int wantedFps, boolean carHint) {
        if (target == null || !target.isValid()) { target = null; wantedFps = 0; }
        if (Build.VERSION.SDK_INT >= 30) {
            if (current == target && fps == wantedFps) return;
            if (current != target) hint(current, 0);
            hint(target, wantedFps);
            current = target;
            fps = wantedFps;
            return;
        }
        Window window = activity.getWindow();
        boolean prefer = carHint && wantedFps == 60;
        if (prefer && requestedWindow == window) return;
        restore();
        if (!prefer) return;
        try {
            float rate = 0;
            for (float available : activity.getWindowManager().getDefaultDisplay().getSupportedRefreshRates()) {
                if (available >= 59f && available <= 61f &&
                        (rate == 0 || Math.abs(available - 60f) < Math.abs(rate - 60f))) rate = available;
            }
            if (rate == 0) return;
            WindowManager.LayoutParams params = window.getAttributes();
            previous = params.preferredRefreshRate;
            legacyRate = rate;
            params.preferredRefreshRate = rate;
            window.setAttributes(params);
            requestedWindow = window;
        } catch (RuntimeException ignored) { }
    }

    private void restore() {
        Window window = requestedWindow;
        requestedWindow = null;
        if (window == null) return;
        try {
            WindowManager.LayoutParams params = window.getAttributes();
            if (params.preferredRefreshRate != legacyRate) return;
            params.preferredRefreshRate = previous;
            window.setAttributes(params);
        } catch (RuntimeException ignored) { }
    }

    private static void hint(Surface surface, int fps) {
        if (surface == null || !surface.isValid() || Api30.SET_RATE == null) return;
        try { Api30.SET_RATE.invoke(surface, (float) fps, 1); }
        catch (ReflectiveOperationException | RuntimeException ignored) { }
    }
    private static final class Api30 {
        static final Method SET_RATE = find();
        private static Method find() {
            try { return Surface.class.getMethod("setFrameRate", float.class, int.class); }
            catch (NoSuchMethodException | SecurityException error) { return null; }
        }
    }
}
