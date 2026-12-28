/* SPDX-License-Identifier: Apache-2.0 */
import com.sixcast.receiver.core.AvcPacket;
import com.sixcast.receiver.core.AvcReorder;
import com.sixcast.receiver.core.Proto;
import com.sixcast.receiver.core.TouchGesture;
import com.sixcast.receiver.core.VideoTiming;
import com.sixcast.receiver.core.VideoFrameClock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class ProjectionPerformanceTest {
    static void run() throws Exception {
        touch();
        accessUnits();
        reorder();
        measurements();
        frameClock();
    }

    private static void touch() throws Exception {
        TouchGesture input = new TouchGesture();
        List<TouchGesture.Event> output = new ArrayList<>();
        TouchGesture.Sink sink = output::add;
        // Android may reorder its pointer array during the gesture. Wire slots follow pointer IDs.
        input.event(0, 0, new int[]{17}, new float[]{10}, new float[]{20}, 1, sink);
        input.event(5, 1, new int[]{17, 3}, new float[]{10, 80}, new float[]{20, 90}, 2, sink);
        input.event(2, 0, new int[]{3, 17}, new float[]{85, 8}, new float[]{95, 18}, 2, sink);
        input.event(2, 0, new int[]{3, 17}, new float[]{85, 8}, new float[]{95, 18}, 2, sink);
        input.event(6, 0, new int[]{17, 3}, new float[]{8, 85}, new float[]{18, 95}, 2, sink);
        input.event(2, 0, new int[]{3}, new float[]{82}, new float[]{93}, 1, sink);
        input.event(1, 0, new int[]{3}, new float[]{82}, new float[]{93}, 1, sink);
        input.event(0, 0, new int[]{7}, new float[]{40}, new float[]{30}, 1, sink);
        input.event(1, 0, new int[]{7}, new float[]{40}, new float[]{30}, 1, sink);
        assertTouch(output, new int[][]{
            {0,100,100,-1,-1}, {261,100,100,800,450}, {2,80,90,850,475}, {6,80,90,850,475},
            {1,850,475,-1,-1}, {0,400,150,-1,-1}, {1,400,150,-1,-1}
        }, "primary lift ends the gesture before another real down");

        output.clear();
        input.event(0, 0, new int[]{4}, new float[]{10}, new float[]{10}, 1, sink);
        input.event(5, 1, new int[]{4, 12}, new float[]{10, 0}, new float[]{10, 0}, 2, sink);
        input.event(2, 0, new int[]{4, 12}, new float[]{10, 20}, new float[]{10, 20}, 2, sink);
        input.event(6, 0, new int[]{12, 4}, new float[]{20, 10}, new float[]{20, 10}, 2, sink);
        input.event(2, 0, new int[]{4}, new float[]{11}, new float[]{10}, 1, sink);
        input.event(1, 0, new int[]{4}, new float[]{11}, new float[]{10}, 1, sink);
        assertTouch(output, new int[][]{
            {0,100,50,-1,-1}, {261,100,50,1,0}, {2,100,50,200,100}, {262,100,50,200,100},
            {2,110,50,-1,-1}, {1,110,50,-1,-1}
        }, "secondary lifts, stationary first finger remains stable and can continue dragging");

        output.clear();
        input.event(0, 0, new int[]{4}, new float[]{10}, new float[]{10}, 1, sink);
        input.event(5, 1, new int[]{4, 12}, new float[]{10, 20}, new float[]{10, 20}, 2, sink);
        input.event(5, 2, new int[]{4, 12, 1}, new float[]{10, 20, 30}, new float[]{10, 20, 30}, 3, sink);
        input.cancel(sink);
        input.cancel(sink);
        assertTouch(output, new int[][]{
            {0,100,50,-1,-1}, {261,100,50,200,100}, {262,100,50,200,100}, {3,100,50,-1,-1}
        }, "third pointer is ignored and both contacts are cancelled once");
    }

    private static void assertTouch(List<TouchGesture.Event> output, int[][] expected, String description) throws Exception {
        CoreTest.check(output.size() == expected.length, description + ": message count");
        for (int i = 0; i < expected.length; i++) {
            Proto.Message decoded = Proto.parse(output.get(i).encode(100, 100, 1000, 500));
            for (int field = 1; field <= 5; field++) {
                CoreTest.check(decoded.number(field,-1) == expected[i][field - 1],
                        description + ": event " + i + " field " + field);
            }
        }
    }

    private static void accessUnits() {
        byte[] access = {0,0,0,1,9,16,0,0,0,1,103,9,0,0,1,104,8,0,0,1,101,7};
        AvcPacket packet = AvcPacket.inspect(access);
        CoreTest.check(packet.idr && packet.picture && packet.annexB &&
                Arrays.equals(packet.sps, new byte[]{0,0,0,1,103,9}) &&
                Arrays.equals(packet.pps, new byte[]{0,0,0,1,104,8}), "recoverable IDR and Annex B parameter sets");
        CoreTest.check(!AvcPacket.inspect(new byte[]{0,0,1,103,4}).picture, "SPS does not consume a picture slot");
        CoreTest.check(AvcPacket.inspect(new byte[]{0,0,1,65,4}).picture &&
                !AvcPacket.inspect(new byte[]{0,0,1,65,4}).idr, "dependent slice is not a recovery point");
        CoreTest.check(!AvcPacket.inspect(new byte[]{0,0,0,5,0x41,1}).annexB, "unknown framing keeps compatible route");
    }

    private static void reorder() {
        // SPS from synthetic FFmpeg AVC samples, with zero and nonzero reordering respectively.
        byte[] baseline = hex("000000016742c02adc07805ba1000003000100000300788f183380");
        byte[] reordered = hex("0000000167640015acd94141fb0110000003001000000780f162d960");
        CoreTest.check(AvcReorder.explicitlyZero(baseline), "explicit zero reordering in progressive SPS");
        CoreTest.check(!AvcReorder.explicitlyZero(reordered), "B-frame stream retains standard reordering");
        for (int size = 0; size < baseline.length; size++)
            CoreTest.check(!AvcReorder.explicitlyZero(Arrays.copyOf(baseline,size)), "truncated SPS retains reordering");
    }

    private static byte[] hex(String text) {
        byte[] out = new byte[text.length()/2];
        for (int i = 0; i < out.length; i++) out[i] = (byte)Integer.parseInt(text.substring(i*2,i*2+2),16);
        return out;
    }

    private static void measurements() {
        VideoTiming timing = new VideoTiming();
        long start = 100_000_000L;
        timing.received(0xfffffff8L, start);
        timing.received(8, start + 16_000_000L);
        timing.received(24, start + 80_000_000L);
        timing.received(40, start + 96_000_000L);
        timing.event(VideoTiming.Stage.DECODED, start + 83_000_000L);
        timing.duration(VideoTiming.Stage.QUEUE, 22_000_000L);
        timing.pending(4);
        timing.skipped();
        CoreTest.check(timing.report(start + 2_000_000_000L) == null, "report waits for its window");
        String sample = timing.report(start + 10_000_000_000L);
        CoreTest.check(sample.contains("source=62.5/16/16/0") && sample.contains("received=0.4/64/64/1") &&
                sample.contains("queue=22/22/0") && sample.contains("maxQueue=4 lateDrop=1"),
                "send timing, network jitter, queue and late display loss stay distinct: " + sample);
        CoreTest.check(timing.report(start + 20_000_000_000L).contains("lateDrop=0"), "window counters are reset");
    }
    private static void frameClock() {
        VideoFrameClock codec = new VideoFrameClock();
        long first = codec.codecTimeUs(1000);
        long second = codec.codecTimeUs(1000);
        long third = codec.codecTimeUs(1000);
        CoreTest.check(first < second && second < third,
                "frames of a single burst always preserve increasing decoder identity");
        CoreTest.check(codec.codecTimeUs(900) > third, "a regressed clock never reuses the previous decoder key");

        VideoTiming timing = new VideoTiming();
        long start = 900_000_000_000L, last = 0;
        for (int frame = 0; frame < 300; frame++) {
            last = timing.received(1_765_000_000L + frame / 30, start + frame * 33_333_333L);
            CoreTest.check(last == VideoFrameClock.UNKNOWN, "seconds-only timestamp never drives pacing");
        }
        String summary = timing.report(start + 10_000_000_000L);
        CoreTest.check(summary.contains("source=-/-/-/0") && summary.contains("sourceClock=coarse")
                        && summary.contains("received=30.0/"),
                "seconds-only source reports observed 30 fps and no invented sender rate: " + summary);

        VideoFrameClock.Sender sender = new VideoFrameClock.Sender();
        sender.observe(1100);
        sender.observe(1101);
        CoreTest.check(sender.observe(1117) < 0 && sender.observe(1134) < 0 && sender.observe(1150) >= 0,
                "recover real timestamps only after consistent deltas");
    }
}
