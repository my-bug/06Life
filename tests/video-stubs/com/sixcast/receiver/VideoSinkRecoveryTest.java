package com.sixcast.receiver;

import android.media.MediaCodec;
import android.view.Surface;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

public final class VideoSinkRecoveryTest {
    private static final byte[] KEY = {0,0,1,103,9,0,0,1,104,8,0,0,1,101,7};
    private static final byte[] DELTA = {0,0,1,65,8};
    private static final long SECONDS_ONLY = 1_765_000_000L;

    public static void main(String[] args) throws Exception {
        recoverWindow();
        resumeAfterPause();
        skipOldPictures();
        recoverBurst(true);
        recoverBurst(false);
        keepRegularFrames();
        recoverDuringContinuedSwipe();
        liveRateWithoutGeometryChange();
        System.out.println("PASS video direct/GL burst recovery, regular cadence, window recreation, IDR recovery and stale frame catch-up.");
    }

    private static VideoSink newSink(Surface target, int fps, LinkedBlockingQueue<String> events) {
        return newSink(target, fps, events, true);
    }

    private static VideoSink newSink(Surface target, int fps, LinkedBlockingQueue<String> events, boolean direct) {
        return new VideoSink(target, 1920, 720, fps, true, direct, new VideoSink.Listener() {
            public void firstFrame() { events.add("first"); }
            public void formatChanged(int width, int height) { }
            public void failed(String reason) { events.add("failed: " + reason); }
            public void log(String text) { }
            public void resetEncoder() { events.add("reset"); }
        });
    }

    private static void resumeAfterPause() throws Exception {
        Surface target=new Surface();
        LinkedBlockingQueue<String> events=new LinkedBlockingQueue<>();
        VideoSink original=newSink(target,30,events);
        VideoSink restored=null;
        try{
            original.offer(KEY,SECONDS_ONLY);
            require(MediaCodec.PRESENTED.poll(2,TimeUnit.SECONDS)==target,"Original video shows key frame");
            require("first".equals(events.poll(2,TimeUnit.SECONDS)),"Original first frame");
            VideoSink.Parameters cached=original.parameters();close(original);
            restored=new VideoSink(target,1920,720,30,true,true,cached,true,original,new VideoSink.Listener(){
                public void firstFrame(){events.add("first");}
                public void formatChanged(int w,int h){}
                public void failed(String reason){events.add("failed: "+reason);}
                public void log(String text){}
                public void resetEncoder(){events.add("reset");}
            });
            restored.offer(DELTA,SECONDS_ONLY);
            require(MediaCodec.PRESENTED.poll(120,TimeUnit.MILLISECONDS)==null,"Resume never displays stale dependent frame");
            restored.offer(new byte[]{0,0,1,101,7},SECONDS_ONLY);
            require(MediaCodec.PRESENTED.poll(2,TimeUnit.SECONDS)==target,"Bare IDR can recover using cached parameter sets");
            require("first".equals(events.poll(2,TimeUnit.SECONDS))&&events.isEmpty(),"New decoder signals restoration without another reset");
        }finally{if(restored!=null)close(restored);close(original);}
    }

    private static void liveRateWithoutGeometryChange()throws Exception {
        Surface target=new Surface();LinkedBlockingQueue<String> events=new LinkedBlockingQueue<>();
        VideoSink sink=newSink(target,30,events);
        try{
            sink.offer(KEY,1000);
            require(MediaCodec.PRESENTED.poll(2,TimeUnit.SECONDS)==target,"Initial standard-rate surface presents");
            require("first".equals(events.poll(2,TimeUnit.SECONDS)),"First-frame notification");
            sink.frameRate(60);sink.offer(DELTA,1017);
            require(MediaCodec.PRESENTED.poll(2,TimeUnit.SECONDS)==target,"Confirmed higher rate continues with dependent frame on same surface");
            require(events.isEmpty(),"Rate acknowledgement does not trigger decoder reset or first-frame callback");
            sink.frameRate(30);sink.offer(DELTA,1050);
            require(MediaCodec.PRESENTED.poll(2,TimeUnit.SECONDS)==target,"Returning to standard rate preserves decoder state");
        }finally{close(sink);}
    }
    private static void recoverWindow() throws Exception {
        Surface first = new Surface(), restored = new Surface();
        LinkedBlockingQueue<String> events = new LinkedBlockingQueue<>();
        VideoSink sink = newSink(first, 30, events);
        try {
            sink.offer(KEY, SECONDS_ONLY);
            require(MediaCodec.PRESENTED.poll(2, TimeUnit.SECONDS) == first, "30 fps goes straight to the display Surface");
            require("first".equals(events.poll(2, TimeUnit.SECONDS)), "One first-frame callback");
            sink.attach(null);
            require("reset".equals(events.poll(2, TimeUnit.SECONDS)), "Detach requests a fresh key frame");
            sink.offer(DELTA, SECONDS_ONLY);
            require(MediaCodec.PRESENTED.poll(100, TimeUnit.MILLISECONDS) == null, "No dependent frame is released before an IDR");
            sink.offer(KEY, SECONDS_ONLY);
            Surface parked = MediaCodec.PRESENTED.poll(2, TimeUnit.SECONDS);
            require(parked != null && parked != first && parked != restored, "GL drains frames while the display is gone");
            sink.attach(restored);
            sink.offer(KEY, SECONDS_ONLY);
            require(MediaCodec.PRESENTED.poll(2, TimeUnit.SECONDS) == restored, "First fresh IDR restores hardware output");
            require(events.isEmpty(), "Window recovery does not disconnect or signal another first frame");
        } finally {
            close(sink);
        }
    }

    private static void skipOldPictures() throws Exception {
        Surface surface = new Surface();
        LinkedBlockingQueue<String> events = new LinkedBlockingQueue<>();
        VideoSink sink = newSink(surface, 60, events);
        try {
            MediaCodec.QUEUED_TIMES.clear();
            MediaCodec.NOT_PRESENTED.set(0);
            MediaCodec.holdOutput(true);
            long old = System.nanoTime() - TimeUnit.MILLISECONDS.toNanos(170);
            sink.offer(KEY, SECONDS_ONLY, old);
            sink.offer(DELTA, SECONDS_ONLY, old);
            awaitCodecTime();
            long second = awaitCodecTime();
            MediaCodec.holdOutput(false);
            require(MediaCodec.PRESENTED.poll(2, TimeUnit.SECONDS) == surface, "Burst catches up to the newest decoded picture");
            require(MediaCodec.NOT_PRESENTED.get() == 1, "Two decoded old pictures do not both flash onto the screen");
            MediaCodec.holdOutput(true);
            // The old slots are now free. Reusing PTS zero here caused the regression.
            sink.offer(DELTA, SECONDS_ONLY, old);
            require(awaitCodecTime() > second, "Repeated seconds timestamp still advances codec identity");
            sink.offer(DELTA, SECONDS_ONLY, System.nanoTime());
            awaitCodecTime();
            MediaCodec.holdOutput(false);
            require(MediaCodec.PRESENTED.poll(2, TimeUnit.SECONDS) == surface, "New picture still presents after duplicate source timestamp");
            require(MediaCodec.NOT_PRESENTED.get() == 2, "Only the outdated decoded picture is discarded");
            require("first".equals(events.poll(2, TimeUnit.SECONDS)), "First frame is signalled once");
        } finally {
            MediaCodec.holdOutput(false);
            close(sink);
        }
    }

    private static void recoverBurst(boolean direct) throws Exception {
        Surface target = new Surface();
        LinkedBlockingQueue<String> events = new LinkedBlockingQueue<>();
        VideoSink sink = newSink(target, 60, events, direct);
        try {
            MediaCodec.QUEUED_TIMES.clear();
            MediaCodec.NOT_PRESENTED.set(0);
            long now = System.nanoTime();
            sink.offer(KEY, SECONDS_ONLY, now - 240_000_000L);
            Surface output = MediaCodec.PRESENTED.poll(2, TimeUnit.SECONDS);
            require(output != null && (output == target) == direct, "Selected output route displayed the first frame");
            require("first".equals(events.poll(2, TimeUnit.SECONDS)), "Startup completed before the burst");
            awaitCodecTime();
            MediaCodec.holdOutput(true);
            long old = System.nanoTime() - 64_000_000L;
            sink.offer(DELTA, SECONDS_ONLY, old);
            sink.offer(DELTA, SECONDS_ONLY, old + 4_000_000L);
            sink.offer(DELTA, SECONDS_ONLY, old + 8_000_000L);
            for (int i = 0; i < 3; i++) awaitCodecTime();
            MediaCodec.holdOutput(false);
            require(MediaCodec.PRESENTED.poll(2, TimeUnit.SECONDS) == output, "Recovered output presents the newest decoded picture");
            require(MediaCodec.NOT_PRESENTED.get() == 2, "Older pictures from one receive burst are skipped on both routes");
            require(MediaCodec.PRESENTED.poll(40, TimeUnit.MILLISECONDS) == null, "The batch produced a single display submission");
            sink.offer(DELTA, SECONDS_ONLY, System.nanoTime());
            require(MediaCodec.PRESENTED.poll(2, TimeUnit.SECONDS) == output && events.isEmpty(), "Following frame needs no reconnect or key frame");
        } finally {
            MediaCodec.holdOutput(false);
            close(sink);
        }
    }

    private static void keepRegularFrames() throws Exception {
        Surface target = new Surface();
        VideoSink sink = newSink(target, 60, new LinkedBlockingQueue<>(), true);
        try {
            MediaCodec.QUEUED_TIMES.clear();
            MediaCodec.NOT_PRESENTED.set(0);
            MediaCodec.holdOutput(true);
            long old = System.nanoTime() - 82_000_000L;
            sink.offer(KEY, SECONDS_ONLY, old);
            sink.offer(DELTA, SECONDS_ONLY, old + 16_000_000L);
            sink.offer(DELTA, SECONDS_ONLY, old + 33_000_000L);
            for (int i = 0; i < 3; i++) awaitCodecTime();
            MediaCodec.holdOutput(false);
            for (int i = 0; i < 3; i++)
                require(MediaCodec.PRESENTED.poll(2, TimeUnit.SECONDS) == target, "Normally spaced pictures preserve cadence despite decode residence");
            require(MediaCodec.NOT_PRESENTED.get() == 0, "No catch-up during steady arrivals");
        } finally {
            MediaCodec.holdOutput(false);
            close(sink);
        }
    }

    private static void recoverDuringContinuedSwipe() throws Exception {
        Surface target = new Surface();
        VideoSink sink = newSink(target, 60, new LinkedBlockingQueue<>(), true);
        try {
            MediaCodec.QUEUED_TIMES.clear();
            MediaCodec.NOT_PRESENTED.set(0);
            MediaCodec.holdOutput(true);
            long now = System.nanoTime(), old = now - 120_000_000L;
            sink.offer(KEY, SECONDS_ONLY, old);
            for (int i = 1; i < 8; i++) sink.offer(DELTA, SECONDS_ONLY, old + i * 16_000_000L);
            for (int i = 0; i < 4; i++) awaitCodecTime();
            // A later MOVE keeps catch-up active even without a new gesture start.
            sink.touchWritten(now, now, System.nanoTime());
            MediaCodec.holdOutput(false);
            for (int i = 0; i < 4; i++) awaitCodecTime();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (MediaCodec.NOT_PRESENTED.get() + MediaCodec.PRESENTED.size() < 8 && System.nanoTime() < deadline)
                Thread.sleep(2);
            require(MediaCodec.NOT_PRESENTED.get() > 0 && !MediaCodec.PRESENTED.isEmpty(),
                "A continued drag catches up when the input queue backs up");
            require(MediaCodec.NOT_PRESENTED.get() + MediaCodec.PRESENTED.size() == 8,
                "All eight compressed pictures reached the codec");
            MediaCodec.PRESENTED.clear();
        } finally {
            MediaCodec.holdOutput(false);
            close(sink);
        }
    }

    private static long awaitCodecTime() throws Exception {
        Long pts = MediaCodec.QUEUED_TIMES.poll(2, TimeUnit.SECONDS);
        require(pts != null, "Expected decoder input");
        return pts;
    }

    private static void close(VideoSink sink) throws Exception {
        sink.close();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (MediaCodec.LIVE.get() > 0 && System.nanoTime() < deadline) Thread.sleep(10);
        require(MediaCodec.LIVE.get() == 0, "Old and replacement codecs are released");
    }

    private static void require(boolean condition, String detail) {
        if (!condition) throw new AssertionError(detail);
    }
}
