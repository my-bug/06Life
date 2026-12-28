/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

/** Optional source timestamp samples. Estimate only relative arrival delay; a one-way
 * clock message cannot establish absolute clock offset or playout latency. Never sets
 * the system clock and never delays audio/video on the basis of unproven clock units.
 */
public final class SourceClockSync {
    public static final long UNKNOWN=Long.MIN_VALUE;
    private long anchor,receivedNs;
    private boolean have;
    private int unit,consistent;
    private final long[] min=new long[5],max=new long[5];
    private final int[] counts=new int[5];
    private long reportNs;
    public synchronized void sample(long value,long arrivalNs) {
        if(value<Integer.MIN_VALUE||value>0xffffffffL)return;
        long stamp=value&0xffffffffL;
        if(have){
            long elapsed=(arrivalNs-receivedNs)/1_000_000L;
            long delta=(int)(stamp-anchor);
            int next=0;
            if(elapsed>=1&&elapsed<=120000&&delta>0){
                long tolerance=Math.max(250,elapsed/2);
                if(Math.abs(delta-elapsed)<=tolerance&&delta>=4)next=1;
                else if(Math.abs(delta*1000-elapsed)<=Math.max(900,tolerance)&&elapsed>=700)next=1000;
            }
            if(next==0){unit=consistent=0;}
            else{consistent=next==unit?consistent+1:1;unit=next;}
        }
        have=true;anchor=stamp;receivedNs=arrivalNs;
    }
    public synchronized String unit(){return consistent<2?"unknown":unit==1?"ms":"s";}
    public synchronized long relativeMs(long stamp,long arrivalNs) {
        if(!have||consistent<2||unit!=1||stamp==0)return UNKNOWN;
        long elapsed=(arrivalNs-receivedNs)/1_000_000L,delta=(int)((stamp&0xffffffffL)-anchor);
        if(Math.abs(elapsed)>120000||Math.abs(delta)>120000||Math.abs(elapsed-delta)>5000)return UNKNOWN;
        return elapsed-delta;
    }
    public synchronized void media(int channel,long stamp,long arrivalNs) {
        if(channel<1||channel>4)return;long value=relativeMs(stamp,arrivalNs);if(value==UNKNOWN)return;
        if(counts[channel]++==0)min[channel]=max[channel]=value;else{min[channel]=Math.min(min[channel],value);max[channel]=Math.max(max[channel],value);}
    }
    public synchronized String report(long now) {
        if(!have)return null;
        if(reportNs==0){reportNs=now;return null;}
        if(now-reportNs<10_000_000_000L)return null;
        reportNs=now;StringBuilder out=new StringBuilder("TIME_SYNC unit=").append(unit());
        for(int i=1;i<=4;i++)if(counts[i]>0){out.append(" ch").append(i).append(" relativeMs=").append(min[i]).append('/').append(max[i]).append(" n=").append(counts[i]);counts[i]=0;}
        return out.toString();
    }
}
