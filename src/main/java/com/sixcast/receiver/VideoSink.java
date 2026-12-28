/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.Build;
import android.view.Surface;
import com.sixcast.receiver.core.AvcPacket;
import com.sixcast.receiver.core.AvcReorder;
import com.sixcast.receiver.core.VideoFrameClock;
import com.sixcast.receiver.core.VideoFrameRate;
import com.sixcast.receiver.core.VideoTiming;
import com.sixcast.receiver.core.Wire;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Feeds the codec on one thread and drains it independently on another. */
final class VideoSink implements AutoCloseable {
    interface Listener {
        void firstFrame();
        void formatChanged(int width, int height);
        void failed(String reason);
        void log(String text);
        void resetEncoder();
        default void decoderError() { }
    }

    private static final int IN_FLIGHT = 4;
    private static final long STALL_NS = TimeUnit.SECONDS.toNanos(3);
    private static final long LATE_NS = TimeUnit.MILLISECONDS.toNanos(150);
    private static final long SWIPE_LATE_NS = TimeUnit.MILLISECONDS.toNanos(100);
    private static final long SWIPE_WINDOW_NS = TimeUnit.MILLISECONDS.toNanos(400);
    private static final int CATCH_UP_LIMIT = 3;
    private static final String MTK_AVC = "OMX.MTK.VIDEO.DECODER.AVC";
    private static final int NON_PICTURE = MediaCodec.BUFFER_FLAG_CODEC_CONFIG | MediaCodec.BUFFER_FLAG_END_OF_STREAM;

    private static final class Packet {
        final byte[] data;
        final long arrival, senderTimeUs, burst;
        final AvcPacket access;

        Packet(byte[] data, long arrival, long senderTimeUs, long burst, AvcPacket access) {
            this.data = data;
            this.arrival = arrival;
            this.senderTimeUs = senderTimeUs;
            this.burst = burst;
            this.access = access;
        }
    }

    private static final class Picture {
        final long arrival, senderTimeUs, burst, sentToCodec;
        long decodedAt;
        Picture(Packet packet, long sentToCodec) {
            arrival = packet.arrival;
            senderTimeUs = packet.senderTimeUs;
            burst = packet.burst;
            this.sentToCodec = sentToCodec;
        }
    }

    private volatile Surface surface;
    private final Object displayLock = new Object();
    private VideoOutput bridge;
    private final int width,height;
    private volatile int fps;
    private volatile long burstGapNs,burstSpacingNs,recoveryAgeNs;
    private final boolean mtkRequested, directRequested, e01 = E01Hardware.supported();
    private final Listener listener;
    private final ArrayBlockingQueue<Packet> queue = new ArrayBlockingQueue<>(8);
    private final VideoTiming timing = new VideoTiming();
    private final SwipeSample swipeSample = new SwipeSample();
    private final Thread thread;
    private volatile boolean active = true;
    private volatile long swipeStart, lastMotion;
    // Only the media reader observes packet arrivals.
    private long lastPictureArrival, burstStart;
    private volatile String route = "starting";
    private boolean firstPicture;
    private volatile byte[] sps, pps;
    private final boolean resumeKey;
    private VideoSink previous;
    static final class Parameters {
        final byte[] sps,pps;
        Parameters(byte[] sps,byte[] pps){this.sps=sps;this.pps=pps;}
    }
    Parameters parameters(){return new Parameters(sps,pps);}

    VideoSink(Surface surface, int width, int height, int fps, boolean mtkRequested,
              boolean directRequested, Listener listener) {
        this(surface,width,height,fps,mtkRequested,directRequested,null,false,null,listener);
    }
    VideoSink(Surface surface,int width,int height,int fps,boolean mtkRequested,boolean directRequested,
              Parameters cached,boolean resumeKey,VideoSink previous,Listener listener) {
        this.surface = surface;this.resumeKey=resumeKey;this.previous=previous;
        if(cached!=null){sps=cached.sps;pps=cached.pps;}
        this.width=width;this.height=height;frameRate(fps);
        this.mtkRequested = mtkRequested; this.directRequested = directRequested; this.listener = listener;
        thread = new Thread(this::run, "06Life-video-input");
        thread.setDaemon(true);
        thread.start();
    }

    void frameRate(int value){
        if(!VideoFrameRate.validReply(value))return;
        long intervalNs=VideoFrameRate.intervalUs(value)*1000;
        burstGapNs=Math.max(60_000_000L,intervalNs*3);burstSpacingNs=intervalNs/2;
        recoveryAgeNs=Math.max(40_000_000L,intervalNs*2);fps=value;
    }
    void offer(byte[] data, long timestamp) throws InterruptedException {
        offer(data, timestamp, System.nanoTime());
    }

    void offer(byte[] data, long timestamp, long wireArrival) throws InterruptedException {
        if (!active) return;
        AvcPacket access = AvcPacket.inspect(data);
        long senderTime = access.picture ? timing.received(timestamp, wireArrival) : VideoFrameClock.UNKNOWN;
        long burst = access.picture ? observeBurst(wireArrival) : 0;
        Packet packet = new Packet(data, wireArrival, senderTime, burst, access);
        long ready = System.nanoTime();
        if (access.picture) timing.duration(VideoTiming.Stage.RECEIVER_WORK, ready - wireArrival);
        // Apply backpressure rather than discarding compressed reference pictures.
        boolean offered = queue.offer(packet);
        if (!offered) {
            timing.pending(queue.size());
            while (active && !queue.offer(packet, 100, TimeUnit.MILLISECONDS)) { }
            timing.duration(VideoTiming.Stage.BACKPRESSURE, System.nanoTime() - ready);
        }
        timing.pending(queue.size());
    }

    private long observeBurst(long arrival) {
        long gap = arrival - lastPictureArrival;
        if (lastPictureArrival != 0 && gap >= burstGapNs) burstStart = arrival;
        else if (gap < 0 || gap > burstSpacingNs || arrival - burstStart > recoveryAgeNs) burstStart = 0;
        lastPictureArrival = arrival;
        return burstStart;
    }

    void report(long now) {
        String summary = timing.report(now);
        if (summary != null && active)
            listener.log("VIDEO route=" + route + " fps=" + fps + summary);
    }

    private void run() {
        try {
            VideoSink old=previous;previous=null;
            if(old!=null)old.thread.join();
            Packet first = resumeKey ? awaitResumeKey() : nextPacket();
            if (first == null) return;
            remember(first);
            boolean directAllowed = e01 && directRequested && first.access.annexB;
            boolean recover = resumeKey && first.access.annexB;
            boolean tune = true, allowNoReorder = true;
            while (active && first != null) {
                Surface target = directAllowed ? usableSurface() : null;
                boolean direct = target != null;
                boolean noReorder = tune && mtkRequested && e01 && allowNoReorder && first.access.pps != null
                    && !first.access.multipleSets && first.access.idr && AvcReorder.explicitlyZero(first.access.sps);
                Packet nextIdr = null;
                try (Decoder decoder = new Decoder(target, tune, noReorder, first, recover)) {
                    try {
                        feed(decoder, first, directAllowed && !direct);
                        return;
                    } catch (DirectWindowReady ready) {
                        nextIdr = ready.packet;
                    } catch (ParameterChange change) {
                        allowNoReorder = false;
                        remember(change.packet);
                        if (change.packet.access.idr && sps != null && pps != null) nextIdr = change.packet;
                        listener.log("手机切换了 AVC 参数，恢复帧重排");
                    } catch (OutputChanged changed) {
                        listener.log("视频窗口已切换，等待关键帧恢复画面");
                    } catch (Exception failure) {
                        if (!active) return;
                        listener.decoderError();
                        if (!direct && !tune) throw failure;
                        allowNoReorder = false;
                        directAllowed = false;
                        tune = false;
                        listener.log("视频解码恢复：使用兼容配置等待关键帧（" + description(failure) + "）");
                    }
                } catch (OutputChanged changed) {
                    if (!active) return;
                    continue;
                } catch (Exception failure) {
                    if (!active) return;
                    if (noReorder) {
                        allowNoReorder = false;
                        listener.log("MTK 帧重排参数配置未接受，保留重排");
                        continue;
                    }
                    if (direct) {
                        directAllowed = false;
                        listener.log("硬解直出未就绪，改用 OpenGL（" + description(failure) + "）");
                        continue;
                    }
                    if (!tune) throw failure;
                    tune = false;
                    listener.log("已重试标准解码配置（" + description(failure) + "）");
                    continue;
                }
                recover = true;
                first = nextIdr == null ? recoveryPacket() : nextIdr;
            }
        } catch (InterruptedException interrupted) {
            if (active) listener.failed("画面解码意外中断");
        } catch (Exception error) {
            if (active) listener.failed("画面解码失败：" + description(error));
        } finally {
            active = false;
            queue.clear();
        }
    }

    private Packet nextPacket() throws InterruptedException {
        while (active) {
            Packet packet = queue.poll(25, TimeUnit.MILLISECONDS);
            if (packet != null) return packet;
        }
        return null;
    }

    private Packet awaitResumeKey() throws InterruptedException {
        while(active){
            Packet packet=nextPacket();if(packet==null)return null;
            remember(packet);
            if((packet.access.idr&&sps!=null&&pps!=null)||(!packet.access.annexB&&packet.access.picture))return packet;
        }
        return null;
    }

    private Packet recoveryPacket() throws Exception {
        // Existing packets still contain reference frames from the old decoder.
        listener.resetEncoder();
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (active) {
            Packet packet = queue.poll(50, TimeUnit.MILLISECONDS);
            if (packet != null) {
                remember(packet);
                if (packet.access.idr && sps != null && pps != null) return packet;
            }
            // Sources may pause video while hidden. Start a fresh wait after foreground resumes.
            if (surface == null) until = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
            else if (System.nanoTime() > until) throw new IOException("等待手机重新发送关键帧超时");
        }
        return null;
    }

    private void remember(Packet packet) {
        if (packet.access.sps != null) sps = packet.access.sps;
        if (packet.access.pps != null) pps = packet.access.pps;
    }

    private Surface usableSurface() {
        Surface target = surface;
        return target != null && target.isValid() ? target : null;
    }

    private void feed(Decoder decoder, Packet first, boolean mayReturnToDirect) throws Exception {
        Packet pending = first;
        VideoFrameClock clock = new VideoFrameClock();
        long waitingSince = 0;
        while (active) {
            decoder.check();
            if (pending == null) {
                pending = queue.poll(10, TimeUnit.MILLISECONDS);
                if (pending == null) continue;
                waitingSince = 0;
            }
            if (decoder.changedParameters(pending)) throw new ParameterChange(pending);
            remember(pending);
            if (mayReturnToDirect && pending.access.idr && sps != null && pps != null && usableSurface() != null)
                throw new DirectWindowReady(pending);

            if (waitingSince == 0) waitingSince = System.nanoTime();
            if (!decoder.awaitRoom(pending.access.picture)) {
                if (System.nanoTime() - waitingSince > STALL_NS) throw new IOException("解码输出超时");
                continue;
            }
            int index = decoder.codec.dequeueInputBuffer(2000);
            if (index < 0) {
                if (System.nanoTime() - waitingSince > STALL_NS) throw new IOException("解码输入超时");
                continue;
            }
            ByteBuffer buffer = decoder.codec.getInputBuffer(index);
            if (buffer == null || buffer.capacity() < pending.data.length)
                throw new IOException("单帧数据超出解码器输入缓冲区");
            buffer.clear();
            buffer.put(pending.data);
            long pts = clock.codecTimeUs(pending.arrival);
            if (pending.access.picture) {
                long now = System.nanoTime();
                decoder.reserve(pts, new Picture(pending, now));
                timing.duration(VideoTiming.Stage.QUEUE, now - pending.arrival);
                timing.event(VideoTiming.Stage.INPUT, now);
            }
            try {
                decoder.codec.queueInputBuffer(index, 0, pending.data.length, pts, 0);
            } catch (RuntimeException failure) {
                if (pending.access.picture) decoder.retirePicture(pts);
                throw failure;
            }
            pending = null;
        }
    }

    private final class Decoder implements AutoCloseable {
        private final Surface nativeWindow;
        private final VideoOutput output;
        private final MediaCodec codec;
        private final Thread drain;
        private final LinkedHashMap<Long,Picture> pending = new LinkedHashMap<>();
        private final boolean paced;
        private final byte[] tunedSps, tunedPps;
        private volatile boolean stopping;
        private volatile Exception error;
        private long basePts, baseTime, lastRelease, lastSwipe;

        Decoder(Surface target, boolean tune, boolean noReorder, Packet first, boolean recover) throws Exception {
            nativeWindow = target;
            VideoOutput gl = null;
            MediaCodec opened = null;
            try {
                opened = MediaCodec.createDecoderByType("video/avc");
                String name = opened.getName();
                if (target != null && !MTK_AVC.equals(name)) throw new IOException("当前 AVC 解码器不支持 E01 直出：" + name);
                if (target == null) {
                    gl = new VideoOutput(timing, e01, Build.VERSION.SDK_INT >= 30);
                    synchronized (displayLock) { bridge = gl; gl.attach(surface); }
                } else if (!target.isValid() || target != surface) throw new OutputChanged();

                MediaFormat format = MediaFormat.createVideoFormat("video/avc", width, height);
                format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, Wire.MAX_VIDEO);
                boolean mtk = tune && mtkRequested && e01 && name.startsWith("OMX.MTK.");
                if (tune) {
                    format.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
                    format.setInteger("priority", 0);
                }
                if (mtk) format.setInteger("vdec-lowlatency", 1);
                tunedSps = mtk && noReorder ? first.access.sps : null;
                tunedPps = mtk && noReorder ? first.access.pps : null;
                if (tunedSps != null) format.setInteger("vdec-no-record", 1);
                if (recover && (first.access.sps == null || first.access.pps == null)) {
                    format.setByteBuffer("csd-0", ByteBuffer.wrap(sps));
                    format.setByteBuffer("csd-1", ByteBuffer.wrap(pps));
                }
                opened.configure(format, target != null ? target : gl.decoderSurface(), null, 0);
                opened.start();
                codec = opened;
                output = gl;
                paced = target == null && Build.VERSION.SDK_INT >= 30;
                route = target == null ? "gl-oes" : "direct";
                listener.log("H.264 " + name + " · " + route + " · " + fps + " fps · MTK 低延迟 " + (mtk ? "开" : "关") + " · 帧重排 " + (tunedSps == null ? "正常" : "禁用（码流声明）"));
                drain = new Thread(this::drain, "06Life-video-output");
                drain.setDaemon(true);
                drain.start();
            } catch (Exception failure) {
                stopCodec(opened);
                closeBridge(gl);
                throw failure;
            }
        }

        boolean changedParameters(Packet packet) {
            return tunedSps != null && (!packet.access.annexB || packet.access.multipleSets ||
                (packet.access.sps != null && !Arrays.equals(tunedSps, packet.access.sps)) ||
                (packet.access.pps != null && !Arrays.equals(tunedPps, packet.access.pps)));
        }

        void check() throws Exception {
            if (nativeWindow != null && (nativeWindow != surface || !nativeWindow.isValid())) throw new OutputChanged();
            if (error != null) throw error;
        }

        boolean awaitRoom(boolean picture) throws InterruptedException {
            if (!picture || nativeWindow == null) return true;
            synchronized (pending) {
                if (pending.size() >= IN_FLIGHT && !stopping && error == null && active) pending.wait(12);
                return pending.size() < IN_FLIGHT;
            }
        }

        void reserve(long pts, Picture packet) {
            synchronized (pending) {
                if (nativeWindow == null && pending.size() >= 64) {
                    Iterator<Long> it = pending.keySet().iterator();
                    it.next();
                    it.remove();
                }
                pending.put(pts, packet);
            }
        }

        Picture retirePicture(long pts) {
            synchronized (pending) {
                Picture packet = pending.remove(pts);
                pending.notifyAll();
                return packet;
            }
        }

        private Picture decoded(long pts) {
            Picture packet = retirePicture(pts);
            if (packet != null) {
                packet.decodedAt = System.nanoTime();
                timing.duration(VideoTiming.Stage.DECODER_WAIT, packet.decodedAt - packet.sentToCodec);
            }
            return packet;
        }


        private void drain() {
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo(), next = new MediaCodec.BufferInfo();
            int index = MediaCodec.INFO_TRY_AGAIN_LATER;
            try {
                while (active && !stopping) {
                    if (index == MediaCodec.INFO_TRY_AGAIN_LATER) index = take(info, 10_000);
                    if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) formatChanged(codec.getOutputFormat());
                    if (index < 0) { index = MediaCodec.INFO_TRY_AGAIN_LATER; continue; }
                    Picture packet = isPicture(info) ? decoded(info.presentationTimeUs) : null;
                    int newer = MediaCodec.INFO_TRY_AGAIN_LATER;
                    boolean caughtUp = false;
                    for (int i = 0; i < CATCH_UP_LIMIT && packet != null && !stopping; i++) {
                        long now = System.nanoTime();
                        long age = now - packet.arrival;
                        long swipe = swipeStart;
                        long motion = lastMotion;
                        boolean beforeSwipe = swipe > packet.arrival && now - swipe < SWIPE_WINDOW_NS;
                        boolean stale = age >= (beforeSwipe ? SWIPE_LATE_NS : LATE_NS);
                        boolean swipingWithBacklog = age >= recoveryAgeNs && motion != 0
                            && now - motion < SWIPE_WINDOW_NS && queue.size() >= 2;
                        boolean inBurst = age >= recoveryAgeNs && packet.burst != 0;
                        if (!stale && !swipingWithBacklog && !inBurst) break;
                        newer = take(next, 0);
                        if (newer < 0 || !isPicture(next) || next.presentationTimeUs <= info.presentationTimeUs) break;
                        Picture nextPicture;
                        synchronized (pending) { nextPicture = pending.get(next.presentationTimeUs); }
                        if (nextPicture == null || (!stale && !swipingWithBacklog && packet.burst != nextPicture.burst)) break;
                        // Skip only decoded output. Keep every compressed reference frame and the
                        // newest available picture, even when the phone delivers several together.
                        codec.releaseOutputBuffer(index, false);
                        caughtUp = true;
                        timing.skipped();
                        index = newer;
                        newer = MediaCodec.INFO_TRY_AGAIN_LATER;
                        info.set(next.offset, next.size, next.presentationTimeUs, next.flags);
                        packet = decoded(info.presentationTimeUs);
                    }
                    if (isPicture(info) && active && !stopping &&
                            (nativeWindow == null || (surface == nativeWindow && nativeWindow.isValid()))) {
                        long releasing = System.nanoTime();
                        codec.releaseOutputBuffer(index, renderAt(packet, caughtUp));
                        long submitted = System.nanoTime();
                        timing.duration(VideoTiming.Stage.RELEASE_TIME, submitted - releasing);
                        timing.event(VideoTiming.Stage.SUBMITTED, submitted);
                        if (packet != null && swipeSample.active()) {
                            String sample = swipeSample.finished(packet, submitted);
                            if (sample != null) listener.log(sample);
                        }
                        if (!firstPicture) { firstPicture = true; listener.firstFrame(); }
                    } else codec.releaseOutputBuffer(index, false);
                    index = newer;
                    if (newer >= 0) info.set(next.offset, next.size, next.presentationTimeUs, next.flags);
                }
            } catch (Exception failure) {
                error = failure;
            } finally {
                synchronized (pending) { pending.notifyAll(); }
            }
        }

        private int take(MediaCodec.BufferInfo info, long waitUs) {
            int index = codec.dequeueOutputBuffer(info, waitUs);
            if (index >= 0 && isPicture(info)) timing.event(VideoTiming.Stage.DECODED, System.nanoTime());
            return index;
        }

        private long renderAt(Picture packet, boolean caughtUp) {
            long now = System.nanoTime();
            long render = now;
            long pts = packet == null ? VideoFrameClock.UNKNOWN : packet.senderTimeUs;
            if (caughtUp || pts == VideoFrameClock.UNKNOWN) baseTime = 0;
            if (!caughtUp && paced && pts != VideoFrameClock.UNKNOWN) {
                if (baseTime == 0) { baseTime = now; basePts = pts; }
                long step = pts - basePts;
                long desired = baseTime + step * 1000L;
                if (desired < now - 40_000_000L || desired > now + 100_000_000L) {
                    basePts = pts;
                    baseTime = now;
                } else render = Math.max(now, Math.min(desired, now + 16_666_667L));
                long swipe = swipeStart;
                if (swipe > lastSwipe && packet.arrival >= swipe && now - swipe < 120_000_000L) {
                    lastSwipe = swipe;
                    timing.swipeAdvance(render - Math.max(now, lastRelease));
                    render = now;
                }
            }
            lastRelease = Math.max(lastRelease + 1, render);
            return lastRelease;
        }

        @Override public void close() {
            stopping = true;
            synchronized (pending) { pending.notifyAll(); }
            boolean interrupted = Thread.interrupted();
            while (drain.isAlive()) {
                try { drain.join(); }
                catch (InterruptedException error) { interrupted = true; }
            }
            stopCodec(codec);
            closeBridge(output);
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private static boolean isPicture(MediaCodec.BufferInfo frame) { return (frame.flags & NON_PICTURE) == 0; }

    private void formatChanged(MediaFormat format) {
        int w = format.getInteger(MediaFormat.KEY_WIDTH), h = format.getInteger(MediaFormat.KEY_HEIGHT);
        if (format.containsKey("crop-left") && format.containsKey("crop-right"))
            w = format.getInteger("crop-right") - format.getInteger("crop-left") + 1;
        if (format.containsKey("crop-top") && format.containsKey("crop-bottom"))
            h = format.getInteger("crop-bottom") - format.getInteger("crop-top") + 1;
        listener.log("实际解码画面 " + w + " × " + h);
        listener.formatChanged(w, h);
    }

    private void closeBridge(VideoOutput output) {
        if (output == null) return;
        synchronized (displayLock) { if (bridge == output) bridge = null; }
        output.close();
        output.awaitClosed();
    }

    private static void stopCodec(MediaCodec codec) {
        if (codec == null) return;
        try { codec.stop(); } catch (RuntimeException ignored) { }
        try { codec.release(); } catch (RuntimeException ignored) { }
    }

    private static String description(Exception error) {
        return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
    }

    private static final class OutputChanged extends IOException { }
    private static final class ParameterChange extends IOException {
        final Packet packet;
        ParameterChange(Packet packet) { this.packet = packet; }
    }

    private static final class DirectWindowReady extends IOException {
        final Packet packet;
        DirectWindowReady(Packet packet) { this.packet = packet; }
    }

    private static final class SwipeSample {
        private volatile long start;
        private long lastStart, written, queued, writing;
        private int samples;

        boolean active() { return start != 0; }

        synchronized void begin(long now) {
            if (samples >= 6 || (lastStart != 0 && now - lastStart < 5_000_000_000L)) return;
            start = lastStart = now;
            written = 0;
        }

        synchronized void written(long enqueued, long began, long ended) {
            if (start == 0 || enqueued < start || ended - start > 2_000_000_000L || written != 0) return;
            queued = enqueued;
            writing = began;
            written = ended;
        }

        synchronized String finished(Picture packet, long submitted) {
            if (start == 0) return null;
            if (submitted - start > 2_000_000_000L) { start = 0; return null; }
            if (written == 0 || packet.arrival < written) return null;
            long gesture = start;
            start = 0;
            samples++;
            return "起滑采样（距首个移动 ms）入队=" + ms(queued - gesture)
                + " 写出开始=" + ms(writing - gesture) + " 写出结束=" + ms(written - gesture)
                + " 收包=" + ms(packet.arrival - gesture) + " 送解码=" + ms(packet.sentToCodec - gesture)
                + " 解出=" + ms(packet.decodedAt - gesture) + " 提交=" + ms(submitted - gesture);
        }

        private static long ms(long ns) { return ns / 1_000_000L; }
    }

    void swipe() {
        long now = System.nanoTime();
        swipeStart = now;
        swipeSample.begin(now);
    }

    void touchWritten(long enqueued, long writing, long written) {
        lastMotion = written;
        if (swipeSample.active()) swipeSample.written(enqueued, writing, written);
    }

    void attach(Surface target) {
        synchronized (displayLock) {
            surface = target;
            if (bridge != null) bridge.attach(target);
        }
    }

    @Override public void close() {
        active = false;
        queue.clear();
        thread.interrupt();
    }
}
