/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;
/** Tracks submitted audible PCM through playback-head drain, never modifies samples. */
public final class PromptDrain {
    private long bytes,audibleEnd,head,lastRaw,lastProgress,drainedAt=-1;
    private boolean active;
    public static boolean signal(byte[] data,int offset,int count,int bits){
        if(bits==16){for(int i=offset;i+1<offset+count;i+=2){int sample=(short)((data[i]&255)|(data[i+1]<<8));if(Math.abs(sample)>64)return true;}}
        else for(int i=offset;i<offset+count;i++)if(Math.abs((data[i]&255)-128)>1)return true;
        return false;
    }
    public void accepted(byte[] data,int offset,int count,int bits,int frameBytes,long now){
        bytes+=count;if(signal(data,offset,count,bits)){audibleEnd=(bytes+frameBytes-1)/frameBytes;if(!active)lastProgress=now;active=true;drainedAt=-1;}
    }
    public boolean tick(long raw,long now){raw&=0xffffffffL;long delta=(raw-lastRaw)&0xffffffffL;lastRaw=raw;
        if(delta>0x80000000L){reset();lastRaw=raw;return false;}head+=delta;if(delta>0)lastProgress=now;
        if(active&&head>=audibleEnd){if(drainedAt<0)drainedAt=now;if(now-drainedAt>=250)active=false;}
        if(active&&now-lastProgress>=2000)active=false;return active;
    }
    public int startupPadding(int capacityBytes) {
        return bytes>0 && head==0 && bytes<capacityBytes ? (int)(capacityBytes-bytes) : 0;
    }
    public boolean hasData(){return bytes>0;}
    public boolean playedAll(int frameBytes){return frameBytes>0 && head>=(bytes+frameBytes-1)/frameBytes;}
    public void reset(){bytes=audibleEnd=head=lastRaw=lastProgress=0;drainedAt=-1;active=false;}
}
