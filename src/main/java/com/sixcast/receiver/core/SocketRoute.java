/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

import java.io.IOException;
import java.net.Socket;

/** Fall back only when a network-specific socket cannot be created/bound.
 * The fallback still obeys Android's default routing and VPN policies.
 */
public final class SocketRoute implements CarLifeSession.SocketFactory {
    private final CarLifeSession.SocketFactory preferred, fallback;
    private final Runnable onFallback;
    private boolean useFallback;

    public SocketRoute(CarLifeSession.SocketFactory preferred, CarLifeSession.SocketFactory fallback,
            Runnable onFallback) {
        this.preferred = preferred; this.fallback = fallback; this.onFallback = onFallback;
    }

    @Override public synchronized Socket create() throws IOException {
        if (useFallback) return fallback.create();
        try { return preferred.create(); }
        catch (IOException | SecurityException unavailable) {
            useFallback = true; onFallback.run();
            try { return fallback.create(); }
            catch (IOException failed) { failed.addSuppressed(unavailable); throw failed; }
        }
    }
}
