package android.media;

import android.view.Surface;
import java.nio.ByteBuffer;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class MediaCodec {
    public static final int BUFFER_FLAG_CODEC_CONFIG = 2, BUFFER_FLAG_END_OF_STREAM = 4;
    public static final int INFO_TRY_AGAIN_LATER = -1, INFO_OUTPUT_FORMAT_CHANGED = -2;
    public static final BlockingQueue<Surface> PRESENTED = new LinkedBlockingQueue<>();
    public static final AtomicInteger LIVE = new AtomicInteger();
    public static final BlockingQueue<Long> QUEUED_TIMES = new LinkedBlockingQueue<>();
    public static final AtomicInteger NOT_PRESENTED = new AtomicInteger();
    private static final Object OUTPUT_GATE = new Object();
    private static boolean holdOutput;

    public static void holdOutput(boolean hold) {
        synchronized (OUTPUT_GATE) {
            holdOutput = hold;
            OUTPUT_GATE.notifyAll();
        }
    }
    private final ByteBuffer bytes = ByteBuffer.allocate(4096);
    private final BlockingQueue<Long> decoded = new LinkedBlockingQueue<>();
    private Surface surface;

    public static MediaCodec createDecoderByType(String unused) {
        LIVE.incrementAndGet();
        return new MediaCodec();
    }
    public String getName() { return "OMX.MTK.VIDEO.DECODER.AVC"; }
    public void configure(MediaFormat format, Surface surface, Object crypto, int flags) {
        if (!surface.isValid()) throw new IllegalStateException("Invalid surface");
        this.surface = surface;
    }
    public void start() { }
    public void stop() { }
    public void release() { LIVE.decrementAndGet(); }
    public int dequeueInputBuffer(long timeout) { return 0; }
    public ByteBuffer getInputBuffer(int index) { return bytes; }
    public void queueInputBuffer(int index, int offset, int length, long pts, int flags) {
        synchronized (OUTPUT_GATE) {
            decoded.add(pts);
            QUEUED_TIMES.add(pts);
            OUTPUT_GATE.notifyAll();
        }
    }
    public int dequeueOutputBuffer(BufferInfo info, long timeout) {
        long deadline = System.nanoTime() + TimeUnit.MICROSECONDS.toNanos(timeout);
        synchronized (OUTPUT_GATE) {
            for (;;) {
                Long pts = holdOutput ? null : decoded.poll();
                if (pts != null) {
                    info.set(0, 0, pts, 0);
                    return 0;
                }
                long wait = deadline - System.nanoTime();
                if (wait <= 0) return INFO_TRY_AGAIN_LATER;
                try { TimeUnit.NANOSECONDS.timedWait(OUTPUT_GATE, wait); }
                catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    return INFO_TRY_AGAIN_LATER;
                }
            }
        }
    }
    public void releaseOutputBuffer(int index, boolean render) {
        if (render) PRESENTED.add(surface);
        else NOT_PRESENTED.incrementAndGet();
    }
    public void releaseOutputBuffer(int index, long timestamp) { PRESENTED.add(surface); }
    public MediaFormat getOutputFormat() { return MediaFormat.createVideoFormat("video/avc", 1920, 720); }

    public static final class BufferInfo {
        public int offset, size, flags;
        public long presentationTimeUs;
        public void set(int offset, int size, long pts, int flags) {
            this.offset = offset; this.size = size; this.presentationTimeUs = pts; this.flags = flags;
        }
    }
}
