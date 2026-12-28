/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

/** UI-thread animation only. No vehicle state, route output or timers are owned here. */
public final class PrairieMotion {
    public enum Action { WAKE, RIDE, MUSIC, PAUSE, WAIT, VOICE }
    private TurnGuidance turn;
    private long moved,received,cadence,started=-1,previous=-1,paused=-1;
    private boolean music,waiting;
    private volatile float energy;
    private float intensity;
    // Audio thread: read at most 64 samples, never retain the buffer or post UI work.
    public void samples(byte[] pcm,int bits){
        int width=bits==16?2:1,count=pcm.length/width;
        int step=Math.max(1,(count+63)/64);
        int total=0,n=0;
        for(int i=0;i<count;i+=step){
            int sample=width==1?(pcm[i]&255)-128:pcm[2*i+1];
            total+=Math.abs(sample);n++;
        }
        energy=n==0?0:Math.min(1,total/(34f*n));
    }
    public float intensity(){return intensity;}
    private float speed,distance,headphones,microphone;
    private long changed;
    private Action action=Action.WAKE;

    public void guidance(TurnGuidance next,long now){
        if(next==null){
            turn=null;
            cadence=0;
            return;
        }
        boolean newLeg=!next.sameTurn(turn);
        if(newLeg||next.nextMeters>turn.nextMeters+50)cadence=0;
        else if(next.nextMeters!=turn.nextMeters){
            // Do not learn a long stop as the normal interval between messages.
            long gap=now-received;
            if(gap>0&&gap<=6000)cadence=cadence==0?gap:(cadence*3+gap)/4;
        }
        if(newLeg||turn.nextMeters!=next.nextMeters)moved=now;
        received=now;
        turn=next;
    }

    public void playing(boolean value,long now){
        if(music==value)return;
        music=value;
        paused=value?-1:now;
    }

    private static float approach(float from,float target,float step){
        return from+Math.max(-step,Math.min(step,target-from));
    }

    public void frame(long now,boolean voice){
        if(started<0){started=previous=changed=now;}
        float dt=Math.max(0,Math.min(120,now-previous))/1000f;
        previous=now;
        // An unchanged distance and complete silence both count as inactivity.
        long idle=turn==null?0:Math.max(0,now-moved-Math.max(0,cadence*2-3000));
        boolean greeting=now-started<3700&&action==Action.WAKE;
        boolean holding=paused>=0&&now-paused<750;
        if(voice||action==Action.VOICE){paused=-1;holding=false;}
        Action next=voice?Action.VOICE:greeting?Action.WAKE:
            music||holding?Action.MUSIC:paused>=0&&now-paused<3050?Action.PAUSE:
            idle>=5000?Action.WAIT:Action.RIDE;
        if(next!=action){action=next;changed=now;}
        float target=greeting?0:Math.min(1,Math.max(0,(5000-idle)/2000f));
        speed=approach(speed,target,dt*1.2f);
        intensity=approach(intensity,music?energy:0,dt*(energy>intensity?6:2));
        distance+=speed*dt;
        microphone=approach(microphone,voice?1:0,dt*3.4f);
        headphones=approach(headphones,next==Action.MUSIC&&microphone<.1f?1:0,
                dt*(voice?5:1.65f));
        waiting=idle>=10000;
    }
    public boolean longWait(){return waiting;}
    public Action action(){return action;}
    public float seconds(){return (previous-changed)/1000f;}
    public float speed(){return speed;}
    public float distance(){return distance;}
    public float headphones(){return headphones;}
    public float microphone(){return microphone;}
    public void reset(){
        turn=null;cadence=0;started=previous=paused=-1;
        music=waiting=false;
        energy=intensity=speed=distance=headphones=microphone=0;
        action=Action.WAKE;
    }
}
