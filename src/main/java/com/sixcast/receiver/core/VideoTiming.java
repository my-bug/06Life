/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

import java.util.Locale;

/** Aggregates at most one fixed histogram per stage, without per-frame logs or allocations. */
public final class VideoTiming {
    public enum Stage { SOURCE, RECEIVED, INPUT, DECODED, SUBMITTED, TEXTURE, SWAPPED, QUEUE, SWAP_TIME, RECEIVER_WORK, DECODER_WAIT, BACKPRESSURE, RELEASE_TIME }
    private static final Stage[] STAGES = Stage.values();
    private static final long FIRST_WINDOW = 10_000_000_000L, NEXT_WINDOW = 60_000_000_000L;
    private static final int[] LIMITS = {8, 12, 17, 20, 25, 34, 42, 50, 67, 84, 100, 150, 250, 500, 1000};
    private final Histogram[] hist = new Histogram[STAGES.length];
    private final long[] last = new long[STAGES.length];
    private final long[] counts = new long[STAGES.length];
    private final VideoFrameClock.Sender sender = new VideoFrameClock.Sender();
    private long start, swipeLeadNs;
    private int windows, skipped, maxPending, merged, badStamp;

    public VideoTiming() { for (int i = 0; i < hist.length; i++) hist[i] = new Histogram(); }

    public synchronized long received(long stamp, long now) {
        if (start == 0) start = now;
        event(Stage.RECEIVED, now);
        long senderTime = sender.observe(stamp);
        if (senderTime == VideoFrameClock.UNKNOWN) badStamp++;
        else {
            hist[Stage.SOURCE.ordinal()].add(sender.gapMillis() * 1_000_000L);
            counts[Stage.SOURCE.ordinal()]++;
        }
        return senderTime;
    }

    public synchronized void event(Stage stage, long nanoTime) {
        int i = stage.ordinal();
        if (last[i] > 0 && nanoTime > last[i]) hist[i].add(nanoTime - last[i]);
        last[i] = nanoTime;
        counts[i]++;
    }
    public synchronized void duration(Stage stage, long nanos) { if (nanos >= 0) hist[stage.ordinal()].add(nanos); }
    public synchronized void pending(int size) { maxPending = Math.max(size, maxPending); }
    public synchronized void swipeAdvance(long nanos) { swipeLeadNs = Math.max(swipeLeadNs, nanos); }
    public synchronized void skipped() { skipped++; }
    public synchronized void merged() { merged++; }

    public String report(long now) {
        long[] totals;
        long summaryWindow, lead;
        int pending, drops, callbacks, invalid;
        boolean coarse;
        Sample[] summaries;
        synchronized (this) {
            if (start == 0 || now - start < (windows < 3 ? FIRST_WINDOW : NEXT_WINDOW)) return null;
            summaryWindow = now - start;
            totals = counts.clone();
            summaries = new Sample[STAGES.length];
            for (int i = 0; i < STAGES.length; i++) {
                summaries[i] = hist[i].snapshot();
                counts[i] = 0;
                hist[i].reset();
            }
            pending = maxPending; drops = skipped; callbacks = merged; invalid = badStamp; lead = swipeLeadNs;
            skipped = maxPending = merged = badStamp = 0;
            swipeLeadNs = 0;
            start = now;
            coarse = sender.coarse();
            windows++;
        }
        double seconds = summaryWindow / 1e9;
        StringBuilder result = new StringBuilder(384);
        for (Stage stage : STAGES) {
            int i = stage.ordinal();
            Sample sample = summaries[i];
            result.append(' ').append(stage.name().toLowerCase(Locale.ROOT)).append('=');
            if (stage == Stage.SOURCE) result.append(sample.size >= 3 ? sample.rate() : "-").append('/');
            else if (stage.ordinal() < Stage.QUEUE.ordinal())
                result.append(String.format(Locale.US, "%.1f/", totals[i] / seconds));
            result.append(sample.summary());
        }
        return result.append(" maxQueue=").append(pending).append(" lateDrop=").append(drops)
            .append(" glMerged=").append(callbacks).append(" invalidSourceTs=").append(invalid)
            .append(" sourceClock=").append(coarse ? "coarse" : totals[Stage.SOURCE.ordinal()] >= 3 ? "ms" : "unknown")
            .append(" swipeLeadMs=").append(lead / 1_000_000L).toString();
    }

    private static final class Sample {
        final int size, over50;
        final long p99, max, totalNs;
        Sample(int size, int over50, long p99, long max, long totalNs) {
            this.size = size; this.over50 = over50; this.p99 = p99; this.max = max; this.totalNs = totalNs;
        }
        String rate() { return totalNs == 0 ? "-" : String.format(Locale.US, "%.1f", size * 1e9 / totalNs); }
        String summary() { return size == 0 ? "-/-/0" : p99 + "/" + max + "/" + over50; }
    }

    private static final class Histogram {
        private final int[] buckets = new int[LIMITS.length + 1];
        private int size, over50;
        private long maxNs, totalNs;
        void add(long ns) {
            int i = 0;
            while (i < LIMITS.length && ns > LIMITS[i] * 1_000_000L) i++;
            buckets[i]++;
            size++;
            if (ns > 50_000_000L) over50++;
            maxNs = Math.max(maxNs, ns);
            totalNs += ns;
        }
        Sample snapshot() {
            if (size == 0) return new Sample(0, 0, 0, 0, 0);
            int pos = Math.max(1, size - size / 100), accumulated = 0, i = 0;
            for (; i < LIMITS.length; i++) if ((accumulated += buckets[i]) >= pos) break;
            long max = (maxNs + 999_999L) / 1_000_000L;
            long p99 = i == LIMITS.length ? max : Math.min(max, LIMITS[i]);
            return new Sample(size, over50, p99, max, totalNs);
        }
        void reset() { java.util.Arrays.fill(buckets, 0); size = over50 = 0; maxNs = totalNs = 0; }
    }
}
