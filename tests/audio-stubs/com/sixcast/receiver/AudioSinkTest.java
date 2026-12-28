package com.sixcast.receiver;

import android.content.Context;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.ToneGenerator;
import com.sixcast.receiver.core.Proto;
import com.sixcast.receiver.core.Wire;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

public final class AudioSinkTest {
    private static final byte[] FORMAT=new Proto.Builder().number(1,24000).number(2,1).number(3,16).build();
    private static final byte[] PCM={0,100,0,-100};
    private static final byte[] EMPTY=new byte[0];

    public static void main(String[] args)throws Exception {
        AudioManager focus=new AudioManager();
        focus.denials=1;
        List<String> log=new CopyOnWriteArrayList<>();
        List<Integer> completions=new CopyOnWriteArrayList<>();
        List<Integer> samples=new CopyOnWriteArrayList<>();
        List<Boolean> permanentLoss=new CopyOnWriteArrayList<>();
        try(AudioSink sink=new AudioSink(new Context(focus),new AudioSink.Listener() {
            public void log(String text){log.add(text);}
            public void music(boolean active){}
            public void musicSamples(byte[] data,int bits){samples.add(bits);}
            public void promptDone(int channel){completions.add(channel);}
            public void permanentFocusLost(){permanentLoss.add(true);}
        })) {
            send(sink,3,0x40001,FORMAT);
            send(sink,3,0x40003,PCM);
            send(sink,3,0x40002,EMPTY);
            await(()->track(0)!=null&&track(0).written==640,"Short cue primes the navigation track at END");
            check(samples.isEmpty(),"Navigation excluded from music animation");
            AudioTrack nav=track(0);
            await(()->focus.owners.size()==1&&nav.volume>.7f,"Standalone guidance retries the shared media focus after denial");
            AudioManager.OnAudioFocusChangeListener first=owner(focus);
            check(nav.stream==3&&nav.flushes==0&&focus.mediaRequests==2,"Guidance uses media routing and waits for the queued cue");
            check(nav.captured[1]==100&&nav.captured[3]==-100&&nav.captured[4]==0
                &&Math.abs(nav.volume-.7071f)<.001f,"E01 gain leaves headroom without changing PCM");
            send(sink,2,0x30001,FORMAT);
            send(sink,2,0x30006,PCM);
            await(()->track(1)!=null&&track(1).written==4&&track(1).volume==.25f,"Music plays with local ducking during guidance");
            await(()->samples.contains(16),"PCM observed after write");
            AudioTrack music=track(1);
            check(music.stream==3&&owner(focus)==first&&focus.mediaRequests==2,"Music shares the existing guidance media focus");
            nav.head=2;
            await(()->nav.flushes==1&&music.volume==1,"After drain, music returns to full volume");
            check(owner(focus)==first&&focus.mediaReleases==0,"Prompt tail never returns focus while music is active");

            send(sink,2,0x30003,EMPTY);
            await(()->music.getPlayState()!=AudioTrack.PLAYSTATE_PLAYING,"Pause preserves the queued track");
            check(music.flushes==0,"Pause alone retains PCM");
            send(sink,2,0x30004,EMPTY);
            await(()->music.plays==2,"Explicit resume resumes queued audio without waiting for more packets");
            for(int i=0;i<20;i++) {
                int flushes=music.flushes+1,plays=music.plays+1;
                send(sink,2,0x30003,EMPTY);
                send(sink,2,0x30002,EMPTY);
                send(sink,2,0x30001,FORMAT);
                send(sink,2,0x30006,PCM);
                await(()->music.flushes==flushes&&music.written==4&&music.plays==plays&&music.volume==1,"Each consecutive song transition starts audible PCM");
                check(track(2)==null&&owner(focus)==first&&focus.mediaReleases==0&&focus.mediaRequests==2,"Short track changes hold the existing media focus lease");
            }
            music.failNextWrite=true;
            send(sink,2,0x30006,PCM);
            await(()->track(2)!=null&&track(2).written==4&&track(2).volume==1,"Invalidated track recreates and retries the remaining PCM");
            check(music.released&&track(2).stream==3&&log.stream().anyMatch(line->line.contains("音乐音轨重建")),
                "Recovered track resumes at media volume and records the recovery");
            AudioTrack recovered=track(2);
            send(sink,2,0x30003,EMPTY);
            await(()->focus.mediaReleases==1&&focus.owners.isEmpty(),"A real pause returns media focus after the grace period");
            send(sink,2,0x30004,EMPTY);
            await(()->recovered.plays==2&&recovered.volume==1&&focus.owners.size()==1,"Resume reacquires media focus after a long pause");
            first.onAudioFocusChange(-1);
            check(focus.owners.size()==1,"Stale callback cannot revoke new media focus");
            sink.uiSound();check(ToneGenerator.started==1&&ToneGenerator.stream==AudioManager.STREAM_MUSIC,"Cue uses media without another focus lease");
            sink.setMuted(true);sink.uiSound();check(ToneGenerator.started==1,"Muted cue suppressed");sink.setMuted(false);
            overlappingPromptsAndCall(sink,focus,nav,recovered);
            check(permanentLoss.size()==1,"Only permanent external loss notifies source pause");
            completionLifecycle(sink,nav,track(3),recovered,completions,log);
        }
        check(focus.owners.isEmpty()&&focus.overlapRequests==0,"Closing returns the single media owner without overlapping leases");
        modernInitTransitions();
        System.out.println("PASS AudioSink unified media routing, legacy and modern song transitions (including INIT-only), AAC switching, prompt completion, interrupts, track recovery, focus and OEM call/mute.");
    }

    private static void modernInitTransitions()throws Exception {
        AudioManager focus=new AudioManager();int base=AudioTrack.tracks.size();
        try(AudioSink sink=new AudioSink(new Context(focus),new AudioSink.Listener(){public void log(String x){}public void music(boolean x){}},true)) {
            send(sink,2,0x30001,FORMAT);send(sink,2,0x30006,PCM);
            await(()->track(base)!=null&&track(base).written==4&&track(base).volume==1,"Modern first track playing");
            AudioTrack music=track(base);AudioManager.OnAudioFocusChangeListener own=owner(focus);
            for(int i=0;i<20;i++){
                int count=music.flushes+1,plays=music.plays+1;
                send(sink,2,0x30001,FORMAT);send(sink,2,0x30006,PCM);
                await(()->music.written==4&&music.flushes==count&&music.plays==plays,"INIT alone cleanly replaces the previous track without STOP");
                check(owner(focus)==own&&focus.mediaRequests==1&&focus.mediaReleases==0,"Modern transition retains media focus and AudioTrack");
            }
            send(sink,2,0x30003,EMPTY);
            await(()->music.getPlayState()!=AudioTrack.PLAYSTATE_PLAYING,"Paused track still holds submitted samples");
            int flushed=music.flushes+1;
            send(sink,2,0x30001,FORMAT);send(sink,2,0x30006,PCM);
            await(()->music.flushes==flushed&&music.written==4&&music.getPlayState()==AudioTrack.PLAYSTATE_PLAYING,"INIT after pause discards old samples and begins next song");
        }
    }
    private static void overlappingPromptsAndCall(AudioSink sink,AudioManager focus,AudioTrack nav,AudioTrack music)throws Exception {
        AudioManager.OnAudioFocusChangeListener prior=owner(focus);
        int requests=focus.mediaRequests,releases=focus.mediaReleases;
        send(sink,3,0x40003,PCM);
        await(()->nav.written==4&&music.volume==.25f,"Guidance lowers music gain on the common media route");
        send(sink,2,0x30003,EMPTY);
        send(sink,2,0x30002,EMPTY);
        send(sink,2,0x30004,EMPTY);
        send(sink,2,0x30006,PCM);
        await(()->music.written==4&&music.flushes==1&&music.volume==.25f,"Cutover from pause/stop to new PCM during guidance");
        check(owner(focus)==prior&&focus.mediaRequests==requests&&focus.mediaReleases==releases,"Song changes retain shared focus with guidance");

        send(sink,4,0x50002,FORMAT);
        send(sink,4,0x50003,PCM);
        await(()->track(3)!=null&&track(3).written==4&&track(3).volume==1,"Assistant starts on the same media route during guidance");
        AudioTrack voice=track(3);
        check(voice.stream==3&&owner(focus)==prior&&focus.mediaRequests==requests,"All three tracks share one media focus owner");
        prior.onAudioFocusChange(-2);
        await(()->music.volume==0&&nav.volume==0&&voice.volume==0,"External transient focus loss silences all three media tracks");
        prior.onAudioFocusChange(1);
        await(()->music.volume==.25f&&nav.volume>.7f&&voice.volume==1,"External focus gain restores all three tracks with local ducking");
        send(sink,4,0x50006,EMPTY);
        await(()->voice.flushes==1,"Assistant interruption flushes voice");
        check(music.volume==.25f&&owner(focus)==prior,"Ending one prompt cannot end the other or release media focus");

        sink.call(true);
        await(()->music.volume==0&&nav.volume==0&&focus.owners.isEmpty(),"OEM call mutes projection and releases media focus");
        sink.setMuted(true);
        sink.call(false);
        await(()->focus.owners.size()==1,"Call ending restores shared media focus");
        check(music.volume==0&&nav.volume==0,"Manual mute survives the call");
        prior.onAudioFocusChange(-1);
        check(focus.owners.size()==1,"Callback from pre-call owner cannot affect current audio");
        sink.setMuted(false);
        await(()->music.volume==.25f&&nav.volume>.7f,"Removing manual mute restores music and guidance");
        send(sink,3,0x40002,EMPTY);
        await(()->nav.written==640,"Guidance END supplies padding after overlapping scenes");
        nav.head=2;
        await(()->nav.flushes==2&&music.volume==1,"Guidance drains and music remains audible after the call");
        AudioManager.OnAudioFocusChangeListener current=owner(focus);
        requests=focus.mediaRequests;
        current.onAudioFocusChange(-1);
        await(()->focus.owners.isEmpty()&&music.volume==0,"Permanent external focus loss is respected");
        send(sink,2,0x30006,PCM);
        await(()->music.written==8,"Existing PCM arrives during loss");
        check(focus.mediaRequests==requests,"PCM alone does not steal externally lost focus");
        send(sink,2,0x30004,EMPTY);
        await(()->music.volume==1&&focus.owners.size()==1,"Explicit phone resume reacquires lost media focus even without a local pause");
    }

    private static void completionLifecycle(AudioSink sink,AudioTrack nav,AudioTrack voice,AudioTrack music,List<Integer> done,List<String> log)throws Exception {
        check(done.isEmpty(),"Legacy STOP does not emit the new FEED_END acknowledgement");
        send(sink,3,0x40003,PCM);
        send(sink,3,0x40006,EMPTY);
        send(sink,3,0x40006,EMPTY);
        await(()->nav.written==nav.capacity,"FEED_END pads a short prompt without waiting for legacy STOP");
        check(done.isEmpty(),"Navigation ack must not precede actual playback");
        nav.head=2;
        Thread.sleep(300);
        check(done.isEmpty(),"Navigation waits for all submitted data, including tail samples");
        nav.head=nav.capacity/2;
        await(()->done.size()==1&&music.volume==1,"Navigation completes on playback drain and restores music");
        check(done.get(0)==3,"Correct navigation reply channel");
        send(sink,3,0x40002,EMPTY);
        send(sink,3,0x40006,EMPTY);
        send(sink,3,0x40003,PCM);
        await(()->nav.written==4&&music.volume==.25f,"Another prompt begins after legacy STOP");
        send(sink,3,0x40005,EMPTY);
        await(()->nav.written==0&&music.volume==1,"Navigation interruption flushes pending PCM immediately");
        check(done.size()==1,"Interrupted legacy prompt does not emit unsolicited ack");
        send(sink,4,0x50003,PCM);
        send(sink,4,0x50008,EMPTY);
        await(()->voice.written==voice.capacity,"VR FEED_END completes short voice replies");
        check(done.size()==1,"VR cannot acknowledge before drain");
        voice.head=voice.capacity/2;
        await(()->done.size()==2&&music.volume==1,"Voice drains and emits its completion acknowledgement");
        check(done.get(1)==4,"Correct voice reply channel");
        send(sink,3,0x40003,new byte[4]);
        send(sink,3,0x40006,EMPTY);
        await(()->nav.written==nav.capacity,"Silent prompt data still starts and drains");
        nav.head=nav.capacity/2;
        await(()->done.size()==3,"Silent prompt completion emitted");
        send(sink,3,0x40003,PCM);
        send(sink,3,0x40006,EMPTY);
        await(()->nav.written==nav.capacity,"New prompt remains pending before interruption");
        send(sink,3,0x40005,EMPTY);
        await(()->done.size()==4&&nav.written==0&&music.volume==1,"Interrupt after FEED_END resolves pending completion");
        send(sink,3,0x40001,FORMAT);send(sink,3,0x40006,EMPTY);
        await(()->done.size()==5,"Empty initialized segment completes rather than waiting for nonexistent audio");
        send(sink,3,0x40003,PCM);send(sink,3,0x40006,EMPTY);
        await(()->nav.written==nav.capacity,"Stalled playback has a pending acknowledgement");
        await(()->done.size()==6&&music.volume==1,"Stalled playback clears within bounded time and releases the sender");
        check(log.stream().anyMatch(x->x.contains("播放头超时")),"Early completion is explicitly diagnosed");
        send(sink,2,0x30007,PCM);send(sink,2,0x30007,PCM);
        await(()->log.stream().anyMatch(x->x.contains("AAC 解码失败")),"Malformed AAC diagnosed instead of silently discarded");
        check(log.stream().filter(x->x.contains("AAC 解码失败")).count()==1,"Malformed AAC logged once, not once per frame");
        send(sink,2,0x30002,EMPTY);send(sink,2,0x30001,FORMAT);send(sink,2,0x30006,PCM);
        await(()->music.written==4&&music.volume==1,"Unsupported packet does not prevent following playable PCM");
        int before=AudioTrack.tracks.size();
        byte[] adts={(byte)255,(byte)241,0x50,(byte)0x80,0x01,0x3f,(byte)252,1,2}; // AAC-LC 44.1kHz stereo, nine-byte unit
        send(sink,2,0x30007,java.util.Arrays.copyOf(adts,4));
        send(sink,2,0x30007,java.util.Arrays.copyOfRange(adts,4,adts.length));
        await(()->AudioTrack.tracks.size()==before+1&&track(before).written==4&&track(before).volume==1,"AAC is decoded to media PCM on its own format");
        android.media.MediaCodec codec=android.media.MediaCodec.codecs.get(0);
        check(java.util.Arrays.equals(codec.lastInput,new byte[]{1,2})&&track(before).stream==3,"ADTS header stripped, audio decoder output uses media stream");
        send(sink,2,0x30002,EMPTY);
        send(sink,2,0x30001,FORMAT);
        send(sink,2,0x30006,PCM);
        await(()->codec.released&&AudioTrack.tracks.size()==before+2&&track(before+1).written==4,"Stop closes AAC decoder and PCM format is restored for next song");
    }

    private static AudioManager.OnAudioFocusChangeListener owner(AudioManager focus) {
        check(focus.owners.size()==1&&focus.owners.containsValue(3),"Exactly one media focus owner");
        return focus.owners.keySet().iterator().next();
    }

    private static void send(AudioSink sink,int channel,int type,byte[] payload)throws InterruptedException {
        sink.accept(channel,new Wire.Frame(type,0,payload));
    }

    private static AudioTrack track(int ordinal) {
        return AudioTrack.tracks.size()>ordinal?AudioTrack.tracks.get(ordinal):null;
    }

    private static void await(BooleanSupplier condition,String message)throws InterruptedException {
        long limit=System.nanoTime()+3_000_000_000L;
        while(!condition.getAsBoolean()&&System.nanoTime()<limit)Thread.sleep(5);
        check(condition.getAsBoolean(),message);
    }

    private static void check(boolean condition,String message){if(!condition)throw new AssertionError(message);}
}
