/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Foreground discovery decisions; the owner serializes calls and supplies a monotonic clock. */
public final class AutoConnect {
    public static final long COLLECT_MS = 2000, FRESH_MS = 6500;
    private final LinkedHashMap<String, Long> peers = new LinkedHashMap<>();
    private boolean foreground, enabled, paused, busy, choose;
    private int failures;
    private long firstSeen, retryAfter, connectedAt = -1;

    public void enter(boolean enabled) { foreground = true; this.enabled = enabled; resume(); }
    public void available(boolean value) { foreground=value; if(!value)clear(); }
    public void leave() { foreground = false; busy = false; clear(); }
    public void enabled(boolean value) { enabled = value; resume(); }
    public void resume() { paused = false; busy = false; failures = 0; retryAfter = 0; connectedAt = -1; clear(); }
    public void pause() { paused = true; busy = false; clear(); }
    public boolean paused() { return paused; }
    public boolean choosing() { return choose; }
    public boolean enabled() { return enabled; }
    private void clear() { peers.clear(); firstSeen = 0; choose = false; }
    private void prune(long now) {
        Iterator<Map.Entry<String, Long>> entries = peers.entrySet().iterator();
        while (entries.hasNext()) if (now - entries.next().getValue() > FRESH_MS) entries.remove();
    }
    public void found(String host, long now) {
        if (!foreground || busy) return;
        prune(now);
        if (peers.isEmpty()) firstSeen = now;
        if (!peers.containsKey(host) && peers.size() >= 8) { choose = true; return; }
        peers.put(host, now);
        if (peers.size() > 1) choose = true;
    }
    public List<String> candidates(long now) { prune(now); return new ArrayList<>(peers.keySet()); }
    public String take(long now) {
        prune(now);
        if (!foreground || !enabled || paused || busy || choose || peers.size() != 1
                || now < retryAfter || now - firstSeen < COLLECT_MS) return null;
        String host = peers.keySet().iterator().next(); begin(); return host;
    }
    public void begin() { busy = true; connectedAt = -1; clear(); }
    public void connected(long now) { if (busy) connectedAt = now; }
    public void failed(long now, boolean retryable) {
        if (connectedAt >= 0 && now - connectedAt >= 15000) failures = 0;
        connectedAt = -1; busy = false; clear();
        if (!retryable || ++failures >= 3) { paused = true; return; }
        retryAfter = now + failures * 3000L;
    }
}
