/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.ToneGenerator;
import android.os.SystemClock;
import com.sixcast.receiver.core.AudioFocusState;
import com.sixcast.receiver.core.PromptDrain;
import com.sixcast.receiver.core.Proto;
import com.sixcast.receiver.core.Wire;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

final class AudioSink implements AutoCloseable {
    interface Listener {void log(String text);void music(boolean playing);default void musicSamples(byte[] pcm,int bits){} default void promptDone(int channel){} default void permanentFocusLost(){}}

    private static final int MUSIC_PAUSE=0x30003, MUSIC_RESUME=0x30004, MUSIC_SEEK=0x30005;
    private static final int MUSIC_AAC=0x30007;
    private static final int[] INTERRUPT={0,0x40005,0x50006}, FEED_END={0,0x40006,0x50008};
    private static final int[] INIT={0x30001,0x40001,0x50002};
    private static final int[] PCM={0x30006,0x40003,0x50003};
    private static final int[] END={0x30002,0x40002,0x50004};
    private static final String[] NAMES={"音乐","导航","语音"};
    private static final int FOCUS_GRACE_MS=600, RETRY_MS=300;

    private final Player[] players=new Player[3];
    private final AudioManager manager;
    private final boolean modern;
    private final Listener listener;
    private final boolean e01=E01Hardware.supported();
    private final AudioFocusState focus=new AudioFocusState();
    private final boolean[] prompts=new boolean[3];
    private volatile boolean call,closed;
    private boolean musicPlaying,mediaBlocked,manualMuted;
    private ToneGenerator cue;
    private int mediaAttempts;
    private long mediaReleaseAt,mediaRetryAt;
    private FocusLease mediaLease;

    AudioSink(Context context,Listener listener){this(context,listener,false);}
    AudioSink(Context context,Listener listener,boolean modern) {
        manager=(AudioManager)context.getSystemService(Context.AUDIO_SERVICE);
        this.listener=listener;this.modern=modern;
        for(int i=0;i<players.length;i++)players[i]=new Player(i);
    }

    void accept(int channel,Wire.Frame frame)throws InterruptedException {
        Player player=players[channel-2];
        while(player.active&&!player.queue.offer(frame,150,TimeUnit.MILLISECONDS)){}
    }

    synchronized void setMuted(boolean muted){manualMuted=muted;focus.muted(muted);if(muted&&cue!=null)cue.stopTone();}
    synchronized void uiSound(){
        // Optional, very short cue on the existing media stream; never steals focus.
        if(closed||call||manualMuted||mediaBlocked||(activeAudio()&&focus.volume(2)==0))return;
        try{if(cue==null)cue=new ToneGenerator(AudioManager.STREAM_MUSIC,14);cue.startTone(ToneGenerator.TONE_PROP_BEEP,35);}
        catch(RuntimeException ignored){}
    }

    synchronized void call(boolean active) {
        if(closed||call==active)return;
        call=active;
        focus.call(active);
        listener.log(active?"原车通话开始，投屏音频暂避让":"原车通话结束，恢复投屏音频");
        if(active){if(cue!=null)cue.stopTone();releaseFocus();}else resumeFocus();
    }

    synchronized void resumeFocus() {
        if(closed||call)return;
        resetFocusRetry();
        maintainFocus();
    }

    private boolean activeAudio(){return musicPlaying||prompts[1]||prompts[2];}

    private void resetFocusRetry() {
        mediaBlocked=false;
        mediaAttempts=0;
        mediaRetryAt=0;
    }

    private synchronized void music(boolean playing) {
        if(closed||musicPlaying==playing)return;
        boolean wasActive=activeAudio();
        musicPlaying=playing;
        listener.music(playing);
        if(playing)resetFocusRetry();
        updateFocus(wasActive);
    }

    private synchronized void prompt(int index,boolean audible) {
        if(closed||prompts[index]==audible)return;
        boolean wasActive=activeAudio();
        prompts[index]=audible;
        focus.prompt(prompts[1]||prompts[2]);
        if(!wasActive&&activeAudio())resetFocusRetry();
        updateFocus(wasActive);
    }

    private void updateFocus(boolean wasActive) {
        if(activeAudio()) {
            mediaReleaseAt=0;
            maintainFocus();
        }else if(wasActive) {
            // Keep the same media route across a brief song/scene transition.
            mediaReleaseAt=SystemClock.elapsedRealtime()+FOCUS_GRACE_MS;
        }
    }

    private synchronized void maintainFocus() {
        if(closed||call)return;
        long now=SystemClock.elapsedRealtime();
        if(!activeAudio()) {
            if(mediaReleaseAt!=0&&now>=mediaReleaseAt)releaseFocus();
            return;
        }
        // Both PCM prompts and music share this single owner. A prompt must never
        // replace it or return it while another player is still producing audio.
        if(mediaLease!=null||mediaBlocked||mediaAttempts>=3||now<mediaRetryAt)return;
        mediaAttempts++;
        mediaRetryAt=now+RETRY_MS;
        FocusLease lease=new FocusLease();
        mediaLease=lease;
        if(request(lease)) {
            focus.granted(true);
            listener.log("媒体音频焦点已获得");
        }else{
            mediaLease=null;
            focus.granted(false);
            abandon(lease);
            listener.log("媒体音频焦点暂未授予（"+mediaAttempts+"/3）");
        }
    }

    private boolean request(FocusLease lease) {
        try{return manager.requestAudioFocus(lease,AudioManager.STREAM_MUSIC,AudioManager.AUDIOFOCUS_GAIN)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED;}
        catch(RuntimeException error){listener.log("申请音频焦点失败："+error.getClass().getSimpleName());return false;}
    }

    private void abandon(FocusLease lease) {
        if(lease==null)return;
        try{manager.abandonAudioFocus(lease);}
        catch(RuntimeException error){listener.log("归还音频焦点失败："+error.getClass().getSimpleName());}
    }

    private void releaseFocus() {
        FocusLease old=mediaLease;
        mediaLease=null;
        mediaReleaseAt=0;
        focus.granted(false);
        abandon(old);
    }

    private final class FocusLease implements AudioManager.OnAudioFocusChangeListener {
        public void onAudioFocusChange(int change) {
            synchronized(AudioSink.this) {
                if(closed||this!=mediaLease)return;
                focus.changed(change);
                listener.log("媒体音频焦点变化："+change);
                if(change==AudioManager.AUDIOFOCUS_LOSS) {
                    mediaBlocked=true;
                    if(cue!=null)cue.stopTone();
                    releaseFocus();
                    if(musicPlaying&&!call)listener.permanentFocusLost();
                }
            }
        }
    }

    public synchronized void close() {
        if(closed)return;
        closed=true;
        if(cue!=null){cue.release();cue=null;}
        for(Player player:players)player.close();
        releaseFocus();
    }

    private final class Player implements AutoCloseable {
        final int index;
        final ArrayBlockingQueue<Wire.Frame> queue=new ArrayBlockingQueue<>(24);
        final Thread thread;
        final PromptDrain drain=new PromptDrain();
        volatile boolean active=true;
        AudioTrack track;
        int rate,channels,bits,frameBytes,bufferBytes;
        int declaredRate,declaredChannels,declaredBits;
        AacDecoder aac;
        boolean aacPaused,musicSubmitted;
        boolean ending,ackPending,feedAcknowledged,firstMusicPcm=true;
        long retryTrackAt,endDeadline;
        final java.util.HashSet<Integer> reported=new java.util.HashSet<>();
        float lastVolume=-1;

        Player(int index) {
            this.index=index;
            thread=new Thread(this::run,"06Life-audio-"+index);
            thread.setDaemon(true);
            thread.start();
        }

        void run() {
            try {
                while(active) {
                    Wire.Frame frame=queue.poll(index==0?60:20,TimeUnit.MILLISECONDS);
                    try {
                        serviceOutput();
                        if(frame!=null)handle(frame);
                    }catch(IOException|RuntimeException error) {
                        boolean reply=ackPending;
                        closeAac();releaseTrack();
                        if(reply)acknowledge();
                        retryTrackAt=SystemClock.elapsedRealtime()+RETRY_MS;
                        if(index==0)music(false);
                        listener.log(NAMES[index]+"音轨等待重建："+error.getMessage());
                    }
                }
            }catch(InterruptedException stopped){Thread.currentThread().interrupt();}
            finally {
                active=false;
                queue.clear();
                closeAac();releaseTrack();
                if(index==0)music(false);
            }
        }

        void handle(Wire.Frame frame)throws IOException,InterruptedException {
            int type=frame.type;
            if(index==0 && type>=INIT[0] && type<=MUSIC_SEEK) {
                firstMusicPcm=true;
                listener.log("音乐协议："+new String[]{"INIT","STOP","PAUSE","RESUME","SEEK"}[type-INIT[0]]);
            }
            if(type==INIT[index]) {
                if(index==0){
                    closeAac();aacPaused=false;
                    if(modern&&track!=null&&musicSubmitted)discard();
                }
                if(index>0&&ackPending)completePrompt(true);
                feedAcknowledged=false;
                configure(frame.payload);
            }else if(type==PCM[index]) {
                if(index==0){closeAac();setFormat(declaredRate,declaredChannels,declaredBits);}
                if(rate<=0||frame.payload.length<frameBytes){reportOnce(type,"收到未初始化或不完整的 PCM");return;}
                if(index>0&&ackPending)completePrompt(true);
                feedAcknowledged=false;
                playPcm(frame.payload);
            }
            else if(index==0) {
                if(type==MUSIC_RESUME&&(rate>0||aac!=null)) {
                    aacPaused=false;
                    if(musicPlaying)resumeFocus();else music(true);
                    if(track!=null) {
                        applyVolume();
                        track.play();
                    }
                }else if(type==MUSIC_PAUSE) {
                    aacPaused=true;music(false);
                    if(track!=null)track.pause();
                }else if(type==MUSIC_SEEK){closeAac();discard();}
                else if(type==END[index]) {
                    closeAac();aacPaused=false;music(false);
                    discard();
                }else if(type==MUSIC_AAC)playAac(frame.payload);
                else reportOnce(type,"未处理的音乐消息");
            }else if(type==FEED_END[index])finishPrompt(true);
            else if(type==END[index])finishPrompt(false);
            else if(type==INTERRUPT[index])completePrompt(false);
            else reportOnce(type,"未处理的"+NAMES[index]+"消息");
        }

        void reportOnce(int type,String message) {
            if(reported.size()<24&&reported.add(type))listener.log(message+" 0x"+Integer.toHexString(type));
        }

        void configure(byte[] payload)throws IOException,InterruptedException {
            Proto.Message format=Proto.parse(payload);
            int newRate=(int)format.number(1,0);
            int newChannels=(int)format.number(2,0);
            int newBits=(int)format.number(3,0);
            if(newRate<8000||newRate>96000||(newChannels!=1&&newChannels!=2)||(newBits!=8&&newBits!=16)) {
                rate=declaredRate=0;
                throw new IOException("不支持的 PCM 格式");
            }
            if(index==0){declaredRate=newRate;declaredChannels=newChannels;declaredBits=newBits;}
            setFormat(newRate,newChannels,newBits);
        }
        void setFormat(int newRate,int newChannels,int newBits)throws IOException,InterruptedException {
            if(newRate==rate&&newChannels==channels&&newBits==bits)return;
            if(index>0&&track!=null&&!call) {
                finishPrompt(false);
                long deadline=SystemClock.elapsedRealtime()+750;
                while(active&&ending&&!call&&SystemClock.elapsedRealtime()<deadline) {
                    Thread.sleep(10);
                    serviceOutput();
                }
            }
            releaseTrack();
            rate=newRate;
            channels=newChannels;
            bits=newBits;
            frameBytes=channels*(bits/8);
            retryTrackAt=0;
        }

        void playAac(byte[] data)throws InterruptedException {
            try {
                if(aac==null) {
                    // ADTS self-describes its format; no compressed bytes ever enter AudioTrack.
                    aac=new AacDecoder((pcm,hz,count)->{setFormat(hz,count,16);playPcm(pcm);});
                    reportOnce(MUSIC_AAC,"接收 AAC-LC ADTS 音乐，使用系统解码器");
                }
                aacPaused=false;aac.accept(data);
            }catch(IOException|RuntimeException error){
                // A malformed/unsupported compressed packet is isolated from the other streams.
                closeAac();reportOnce(-MUSIC_AAC,"AAC 解码失败："+error.getMessage());
                // A following PCM packet must recover the declared PCM format.
                try{setFormat(declaredRate,declaredChannels,declaredBits);}catch(IOException ignored){}
            }
        }
        void closeAac(){if(aac!=null){aac.close();aac=null;}}
        void openTrack()throws IOException {
            int mask=channels==1?AudioFormat.CHANNEL_OUT_MONO:AudioFormat.CHANNEL_OUT_STEREO;
            int encoding=bits==8?AudioFormat.ENCODING_PCM_8BIT:AudioFormat.ENCODING_PCM_16BIT;
            int min=AudioTrack.getMinBufferSize(rate,mask,encoding);
            if(min<=0)throw new IOException("无法建立 PCM 格式");
            int bytes=e01&&index==1?min:Math.max(min*2,rate*frameBytes/5);
            bufferBytes=(bytes+frameBytes-1)/frameBytes*frameBytes;
            int stream=AudioManager.STREAM_MUSIC;
            track=new AudioTrack(stream,rate,mask,encoding,bufferBytes,AudioTrack.MODE_STREAM);
            if(track.getState()!=AudioTrack.STATE_INITIALIZED)throw new IOException("音轨未初始化");
            listener.log(NAMES[index]+"音频 "+rate+" Hz / "+channels+" 声道 / "+bits+" bit · 播放流 "+stream);
        }

        void playPcm(byte[] bytes)throws IOException,InterruptedException {
            if(track==null&&SystemClock.elapsedRealtime()<retryTrackAt)return;
            int length=bytes.length-bytes.length%frameBytes;
            ByteBuffer pcm=ByteBuffer.wrap(bytes,0,length);
            if(index==0)music(true);
            ending=false;
            if(track==null)openTrack();
            try{write(pcm);}
            catch(IOException|RuntimeException error) {
                releaseTrack();
                if(!active||!pcm.hasRemaining())return;
                listener.log(NAMES[index]+"音轨重建："+error.getMessage());
                openTrack();
                write(pcm);
            }
            if(index==0&&length>0)listener.musicSamples(bytes,bits);
            if(index==0&&firstMusicPcm&&!pcm.hasRemaining()) {
                firstMusicPcm=false;
                listener.log("音乐首包 PCM 写入 "+length+" 字节 · 播放状态 "+track.getPlayState()+" · 增益 "+lastVolume);
            }
        }

        void write(ByteBuffer pcm)throws IOException,InterruptedException {
            if(index>0&&PromptDrain.signal(pcm.array(),pcm.position(),pcm.remaining(),bits))prompt(index,true);
            applyVolume();
            if(track.getPlayState()!=AudioTrack.PLAYSTATE_PLAYING)track.play();
            long progress=SystemClock.elapsedRealtime();
            while(active&&pcm.hasRemaining()) {
                applyVolume();
                int offset=pcm.position();
                int written=track.write(pcm,pcm.remaining(),AudioTrack.WRITE_NON_BLOCKING);
                long now=SystemClock.elapsedRealtime();
                if(written<0)throw new IOException("写入错误 "+written);
                if(written==0) {
                    if(now-progress>=500)throw new IOException("500 ms 未写入 PCM");
                    Thread.sleep(5);
                    continue;
                }
                progress=now;
                if(index>0)drain.accepted(pcm.array(),offset,written,bits,frameBytes,now);
                else musicSubmitted=true;
            }
        }

        void finishPrompt(boolean needsAck)throws IOException,InterruptedException {
            if(needsAck&&(feedAcknowledged||ackPending))return;
            if(needsAck)ackPending=true;
            if(track==null||!drain.hasData()) {completePrompt(false);return;}
            if(ending&&!needsAck)return;
            ending=true;
            endDeadline=SystemClock.elapsedRealtime()+2000L;
            // Pad only when the old AudioTrack has not started consuming a short cue.
            int pad=drain.startupPadding(bufferBytes);
            if(pad>0) {
                byte[] silence=new byte[pad];
                if(bits==8)Arrays.fill(silence,(byte)128);
                write(ByteBuffer.wrap(silence));
            }
            serviceOutput();
        }

        void serviceOutput()throws IOException,InterruptedException {
            if(index==0){maintainFocus();if(aac!=null&&!aacPaused)aac.poll();}
            if(track==null)return;
            applyVolume();
            if(index==0)return;
            long now=SystemClock.elapsedRealtime();
            boolean audible=drain.tick(track.getPlaybackHeadPosition(),now);
            prompt(index,audible);
            if(ending) {
                if(ackPending) {
                    if(drain.playedAll(frameBytes)&&!audible)completePrompt(false);
                    else if(now>=endDeadline)completePrompt(true);
                }else if(!audible)discard();
            }
        }

        void acknowledge() {
            if(feedAcknowledged||!active||closed)return;
            feedAcknowledged=true;
            listener.promptDone(index+2);
        }

        void completePrompt(boolean forced) {
            boolean reply=ackPending;
            if(forced&&reply)listener.log(NAMES[index]+"播报提前结束或播放头超时，清理后回复完成");
            discard();
            if(reply)acknowledge();
        }

        void applyVolume() {
            float volume=focus.volume(index);
            if(e01&&index==1)volume*=0.7071f; // 3 dB of navigation headroom before the OEM mix.
            if(volume!=lastVolume){track.setVolume(volume);lastVolume=volume;}
        }

        void discard() {
            if(track!=null){track.pause();track.flush();}
            resetDrain();
        }

        void resetDrain() {
            ending=false;ackPending=false;musicSubmitted=false;
            drain.reset();
            if(index>0)prompt(index,false);
        }

        void releaseTrack() {
            if(track!=null) {
                try{track.release();}
                catch(RuntimeException error){listener.log(NAMES[index]+"音轨释放失败："+error.getClass().getSimpleName());}
                track=null;
                lastVolume=-1;
            }
            resetDrain();
        }

        public void close(){active=false;queue.clear();thread.interrupt();}
    }
}
