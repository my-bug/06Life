/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.SystemClock;
import com.sixcast.receiver.core.AacAdts;
import java.io.IOException;
import java.nio.ByteBuffer;

/** Session-local synchronous AAC-LC decoder (API 21+), owned by the music worker. */
final class AacDecoder implements AutoCloseable {
    interface Output {void pcm(byte[] data,int rate,int channels)throws IOException,InterruptedException;}
    private final AacAdts parser=new AacAdts();
    private final Output output;
    private final MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
    private MediaCodec codec;
    private int rate,channels,outputRate,outputChannels;
    private long pts;
    AacDecoder(Output output){this.output=output;}

    void accept(byte[] packet)throws IOException,InterruptedException {
        for(AacAdts.Frame frame:parser.accept(packet)) {
            if(codec==null||rate!=frame.rate||channels!=frame.channels){releaseCodec();open(frame);}
            long deadline=SystemClock.elapsedRealtime()+500;
            int slot;
            while((slot=codec.dequeueInputBuffer(5000))<0){
                if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                poll();if(SystemClock.elapsedRealtime()>=deadline)throw new IOException("AAC 解码输入超时");
            }
            ByteBuffer input=codec.getInputBuffer(slot);
            if(input==null||input.capacity()<frame.data.length)throw new IOException("AAC 解码输入缓冲不足");
            input.clear();input.put(frame.data);
            codec.queueInputBuffer(slot,0,frame.data.length,pts,0);
            pts+=1024_000_000L/rate;
            poll();
        }
    }
    private void open(AacAdts.Frame frame)throws IOException {
        rate=outputRate=frame.rate;channels=outputChannels=frame.channels;pts=0;
        MediaFormat format=MediaFormat.createAudioFormat("audio/mp4a-latm",rate,channels);
        format.setByteBuffer("csd-0",ByteBuffer.wrap(frame.config()));
        codec=MediaCodec.createDecoderByType("audio/mp4a-latm");
        codec.configure(format,null,null,0);codec.start();
    }
    void poll()throws IOException,InterruptedException {
        if(codec==null)return;
        // A bounded drain prevents a faulty decoder from monopolizing the music worker.
        for(int i=0;i<32;i++) {
            int slot=codec.dequeueOutputBuffer(info,0);
            if(slot==MediaCodec.INFO_TRY_AGAIN_LATER)return;
            if(slot==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                MediaFormat format=codec.getOutputFormat();
                outputRate=format.getInteger(MediaFormat.KEY_SAMPLE_RATE);outputChannels=format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                if(outputRate<8000||outputRate>96000||outputChannels<1||outputChannels>2
                        ||(format.containsKey("pcm-encoding")&&format.getInteger("pcm-encoding")!=2))throw new IOException("不支持的 AAC PCM 输出格式");
                continue;
            }
            if(slot<0)continue;
            byte[] pcm=null;
            try {
                ByteBuffer data=codec.getOutputBuffer(slot);
                if(info.size>0&&(info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0) {
                    if(data==null||info.offset<0||info.size>data.capacity()-info.offset||info.size>256*1024)throw new IOException("AAC PCM 输出长度无效");
                    data.position(info.offset);data.limit(info.offset+info.size);pcm=new byte[info.size];data.get(pcm);
                }
            }finally{codec.releaseOutputBuffer(slot,false);}
            if(pcm!=null)output.pcm(pcm,outputRate,outputChannels);
        }
    }
    private void releaseCodec(){
        MediaCodec old=codec;codec=null;
        if(old!=null){try{old.stop();}catch(RuntimeException ignored){}try{old.release();}catch(RuntimeException ignored){}}
    }
    public void close(){releaseCodec();parser.reset();}
}
