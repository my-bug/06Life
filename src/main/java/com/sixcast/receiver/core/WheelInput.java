/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;
/** Physical E01 events normalized before configurable CarLife mapping. */
public final class WheelInput {
    public static final int PREVIOUS=0,NEXT=1,PLAY=2,VOICE=3;
    private final boolean[] down=new boolean[3];
    private long pressedAt,lastTime=-1000; private int lastKey=-1,lastSource=-1,seenSources;
    public int packet(int opcode,byte[] bytes,long now) {
        if(opcode!=0x72c || bytes==null || bytes.length!=5 || (bytes[0]&255)!=4)return -1;
        // E01 reports previous as 0 and next as 1. Normalize before action mapping and deduplication.
        int value=bytes[1]&255,state=bytes[2]&255,key=value==0?PREVIOUS:value==1?NEXT:value==64?PLAY:-1;
        if(key<0)return -1;
        if(state>1){down[key]=false;return -1;}
        if(state==1){if(down[key])return -1;down[key]=true;if(key==PLAY){pressedAt=now;return -1;}return key;}
        boolean held=down[key];down[key]=false;
        return key==PLAY && held && now-pressedAt>=0 && now-pressedAt<800?PLAY:-1;
    }
    public boolean accept(int key,int source,long now) {
        if(key==lastKey && source!=lastSource && now-lastTime<350 && (seenSources&(1<<source))==0){seenSources|=1<<source;return false;}
        lastKey=key;lastSource=source;lastTime=now;seenSources=1<<source;return true;
    }
    public static int code(String action,boolean playing) {
        if("previous".equals(action))return 15;if("next".equals(action))return 16;
        if("play_pause".equals(action))return playing?32:31;if("voice".equals(action))return 33;
        if("home".equals(action))return 1;if("map".equals(action))return 11;if("music".equals(action))return 9;
        return 0;
    }
    public static int voiceCode(int state){return state==1||state==4?34:33;}
    public static boolean validCode(int code){return code==1||code==9||code==11||code==15||code==16||code==31||code==32||code==33||code==34;}
}
