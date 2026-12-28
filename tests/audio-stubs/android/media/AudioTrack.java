package android.media;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public final class AudioTrack {
    public static final int STATE_INITIALIZED=1,MODE_STREAM=1;
    public static final int PLAYSTATE_PLAYING=3,WRITE_NON_BLOCKING=1;
    public static final List<AudioTrack> tracks=new CopyOnWriteArrayList<>();
    public final int stream,capacity;
    public volatile int head,written,flushes,plays;
    public volatile float volume;
    public volatile boolean released;
    public volatile boolean failNextWrite;
    public final byte[] captured=new byte[640];
    private final int frameBytes;
    private volatile int state=1;

    public AudioTrack(int stream,int rate,int mask,int encoding,int bytes,int mode) {
        this.stream=stream;
        capacity=bytes;
        frameBytes=(mask==AudioFormat.CHANNEL_OUT_MONO?1:2)*(encoding==AudioFormat.ENCODING_PCM_8BIT?1:2);
        tracks.add(this);
    }

    public static int getMinBufferSize(int rate,int mask,int encoding){return 640;}
    public int getState(){return STATE_INITIALIZED;}
    public int getPlayState(){return state;}
    public int getPlaybackHeadPosition(){return head;}
    public void setVolume(float volume){this.volume=volume;}
    public void play(){state=PLAYSTATE_PLAYING;plays++;}
    public void pause(){state=2;}
    public void flush(){head=written=0;flushes++;}
    public void release(){released=true;}

    public int write(ByteBuffer pcm,int bytes,int mode) {
        if(failNextWrite){failNextWrite=false;return -6;}
        if(bytes%frameBytes!=0)throw new AssertionError("AudioTrack requires whole frames");
        int count=Math.min(bytes,80);
        if(written<captured.length) {
            int copy=Math.min(count,captured.length-written);
            ByteBuffer duplicate=pcm.duplicate();
            duplicate.get(captured,written,copy);
        }
        pcm.position(pcm.position()+count);
        written+=count;
        return count;
    }
}
