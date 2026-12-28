/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

/** UI clock. No invented duration, audio playback or sample progress. */
public final class ClusterPlayback {
    public final PrairieMotion prairie=new PrairieMotion();
    private long duration=-1,position=-1,since,voiceUntil,pcmUntil;
    private boolean playing;
    private float phase,level;
    private long previous=-1;
    public long duration(){return duration;}
    public long position(long now){
        if(position<0||duration<=0)return -1;
        return Math.min(duration,position+(playing?Math.max(0,now-since):0));
    }
    public void track(long ms,boolean changed){
        if(changed)position=-1;
        duration=ms;
    }
    public void progress(long ms,long now){position=ms;since=now;}
    public void playing(boolean on,long now){
        if(on==playing)return;
        if(position>=0&&duration>0)position=position(now);
        playing=on;since=now;
        prairie.playing(on,now);
    }
    public void module(int state,long now){
        voiceUntil=(state==1||state==4)?now+30000:0;
        if(voiceUntil==0)pcmUntil=0;
    }
    public void speech(float amplitude,long now){
        pcmUntil=now+580;
        level=Math.max(level,Math.min(1,Math.max(0,amplitude)));
    }
    public void endSpeech(){pcmUntil=0;}
    public boolean active(long now){return now<voiceUntil||now<pcmUntil;}
    public float level(){return level;}
    public float frame(long now){
        long dt=previous<0?0:Math.max(0,Math.min(80,now-previous));
        previous=now;
        phase=Math.min(1,Math.max(0,phase+dt*(active(now)?1f/1090:-1f/960)));
        level*=(float)Math.exp(-dt/185f);
        return phase;
    }
    public void reset(){
        prairie.reset();
        duration=position=previous=-1;
        since=voiceUntil=pcmUntil=0;level=phase=0;playing=false;
    }
}
