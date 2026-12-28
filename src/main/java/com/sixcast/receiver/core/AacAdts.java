/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** CarLife's compressed music frames contain ADTS AAC-LC access units. */
public final class AacAdts {
    private static final int[] RATES={96000,88200,64000,48000,44100,32000,24000,22050,16000,12000,11025,8000,7350};
    private byte[] pending=Wire.EMPTY;
    public static final class Frame {
        public final int rate,channels,frequencyIndex;
        public final byte[] data;
        Frame(int rate,int channels,int index,byte[] data){this.rate=rate;this.channels=channels;frequencyIndex=index;this.data=data;}
        // AAC-LC AudioSpecificConfig, no ADTS header in the decoder input.
        public byte[] config(){return new byte[]{(byte)((2<<3)|(frequencyIndex>>1)),(byte)(((frequencyIndex&1)<<7)|(channels<<3))};}
    }
    public List<Frame> accept(byte[] packet)throws IOException {
        if(packet.length>Wire.MAX_AUDIO)throw new IOException("AAC 包超出限制");
        byte[] joined=Arrays.copyOf(pending,pending.length+packet.length);
        System.arraycopy(packet,0,joined,pending.length,packet.length);pending=Wire.EMPTY;
        List<Frame> out=new ArrayList<>();int pos=0;
        while(joined.length-pos>=7) {
            int b0=joined[pos]&255,b1=joined[pos+1]&255,b2=joined[pos+2]&255,b3=joined[pos+3]&255,b4=joined[pos+4]&255,b5=joined[pos+5]&255,b6=joined[pos+6]&255;
            if(b0!=255||(b1&0xf6)!=0xf0)throw new IOException("AAC 缺少 ADTS 同步头");
            int objectType=(b2>>6)+1,index=(b2>>2)&15,channels=((b2&1)<<2)|(b3>>6);
            int header=(b1&1)!=0?7:9,length=((b3&3)<<11)|(b4<<3)|(b5>>5);
            if(objectType!=2||index>=RATES.length||channels<1||channels>2||(b6&3)!=0||length<=header)
                throw new IOException("不支持的 AAC-LC ADTS 参数");
            if(joined.length-pos<length)break;
            out.add(new Frame(RATES[index],channels,index,Arrays.copyOfRange(joined,pos+header,pos+length)));
            pos+=length;
        }
        pending=Arrays.copyOfRange(joined,pos,joined.length);
        return out;
    }
    public void reset(){pending=Wire.EMPTY;}
}
