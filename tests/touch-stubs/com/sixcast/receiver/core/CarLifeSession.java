package com.sixcast.receiver.core;

import java.util.ArrayList;
import java.util.List;

/** Captures the real ProjectionTouch output. Actual wire framing is tested in GestureTransportTest. */
public final class CarLifeSession {
    public static final class Sample {
        public final TouchGesture.Event event;
        public final long time;
        Sample(TouchGesture.Event event,long time){this.event=event;this.time=time;}
    }
    public final List<Sample> samples=new ArrayList<>();
    public void touch(TouchGesture.Event event,int width,int height,long sampleNs) {
        samples.add(new Sample(event,sampleNs));
    }
}
