/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

/** Requested rate is independent of resolution; a phone may acknowledge a lower rate. */
public enum VideoFrameRate {
    STANDARD("30", "30 fps", 30), HIGH("60", "60 fps", 60);
    public final String id, label;
    public final int fps;
    VideoFrameRate(String id,String label,int fps){this.id=id;this.label=label;this.fps=fps;}
    public static VideoFrameRate saved(String id){
        for(VideoFrameRate rate:values())if(rate.id.equals(id))return rate;
        return STANDARD;
    }
    public static boolean validReply(long fps){return fps>=1&&fps<=60;}
    public static int accepted(int requested,long reported){
        return validReply(reported)?(int)reported:validReply(requested)?requested:STANDARD.fps;
    }
    /** Nominal frame interval for timing heuristics. It does not cap decoding or phone output. */
    public static long intervalUs(int fps){return 1000000L/accepted(STANDARD.fps,fps);}
}
