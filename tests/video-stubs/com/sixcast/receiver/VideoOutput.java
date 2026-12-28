package com.sixcast.receiver;

import android.view.Surface;
import com.sixcast.receiver.core.VideoTiming;

final class VideoOutput implements AutoCloseable {
    private final Surface input = new Surface();
    VideoOutput(VideoTiming timing, boolean e01, boolean paced) { }
    Surface decoderSurface() { return input; }
    void attach(Surface target) { }
    @Override public void close() { }
    void awaitClosed() { }
}
