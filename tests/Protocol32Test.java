/* SPDX-License-Identifier: Apache-2.0 */
import com.sixcast.receiver.core.*;
import java.io.*;
import java.net.*;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

final class Protocol32Test {
    private static final byte[] ACCEPT=new Proto.Builder().number(1,1).build();
    private static final byte[] FORMAT=new Proto.Builder().number(1,48000).number(2,2).number(3,16).build();
    private static void check(boolean yes,String label){CoreTest.check(yes,label);}
    private static final class Events extends CoreTest.Events {
        final BlockingQueue<Integer> rates=new LinkedBlockingQueue<>();
        final AtomicInteger sizes=new AtomicInteger();
        final BlockingQueue<Boolean> cues=new LinkedBlockingQueue<>();
        final BlockingQueue<SourceDisplayState> displays=new LinkedBlockingQueue<>();
        final BlockingQueue<byte[]> covers=new LinkedBlockingQueue<>();
        @Override public void uiSound(){cues.offer(true);}
        @Override public void sourceDisplay(SourceDisplayState state){displays.offer(state);}
        @Override public void mediaInfo(String title,String artist,String album,long duration,byte[] artwork){super.mediaInfo(title,artist,album,duration);covers.offer(artwork==null?Wire.EMPTY:artwork);}
        Events(){super(1920,720);}
        @Override public void videoSize(int w,int h,int fps){super.videoSize(w,h,fps);sizes.incrementAndGet();}
        @Override public void videoRate(int fps){rates.offer(fps);}
    }
    static void run()throws Exception {
        check(ProtocolProfile.saved(null)==ProtocolProfile.MODERN&&ProtocolProfile.saved("1.0")==ProtocolProfile.LEGACY,"App default is new profile with explicit legacy selection");
        connect(false,false);connect(true,false);connect(true,true);
        rejectIdentity();rejectVersion();missingIdentity();practical();
    }
    private static CarLifeSession session(CoreTest.Phone phone,Events events,boolean encrypted,boolean aac,VehicleExtensions extensions){
        return new CarLifeSession(new CarLifeSession.Config("127.0.0.1","3.2-test",30,ProtocolProfile.MODERN,encrypted,aac,phone.ports),Socket::new,events,extensions);
    }
    private static void intro(CoreTest.Phone phone,CarLifeSession session)throws Exception {
        session.start();phone.accept();Proto.Message hello=Proto.parse(phone.until(0,0x18001).payload);
        check(hello.number(1,0)==3&&hello.number(2,0)==2,"Actual 3.2 wire version");
        phone.command(0x10002,ACCEPT);
        check(phone.until(0,0x18027).type==0x18027&&phone.until(0,0x18003).type==0x18003,"Identity introduction precedes capabilities");
        phone.until(0,0x18028);phone.until(0,0x18028);
        quiet(phone,"No premature encoder request after version match");
    }
    private static void quiet(CoreTest.Phone phone,String reason)throws Exception {
        Socket socket=phone.sockets[0];socket.setSoTimeout(180);
        try{Wire.command(socket.getInputStream());throw new AssertionError(reason);}catch(SocketTimeoutException expected){check(true,reason);}finally{socket.setSoTimeout(5000);}
    }
    private static void capabilities(CoreTest.Phone phone,boolean encrypted,boolean aac)throws Exception {
        phone.command(0x10051,Wire.EMPTY);
        Proto.Message features=Proto.parse(phone.until(0,0x18052).payload);
        Map<String,Long> values=new HashMap<>();for(byte[] item:features.messages(2)){Proto.Message p=Proto.parse(item);values.put(p.text(1),p.number(2,-1));}
        check(features.number(1,-1)==values.size()&&values.size()==15,"Unique complete capabilities");
        check(values.get("DISABLE_RESOLUTION_OPTION")==1&&values.get("CONNECT_TYPE")==5,"Fixed size and wireless keepalive negotiated");
        check(values.get("VOICE_MIC")==1&&values.get("BLUETOOTH_AUTO_PAIR")==0&&values.get("BLUETOOTH_AUTO_CONNECT")==0,"Phone mic, no optional Bluetooth claims");
        check(values.get("CONFIG_HAS_TTS_DONE")==1&&values.get("CONTENT_ENCRYPTION")== (encrypted?1:0)&&values.get("AAC_SUPPORT")== (aac?1:0),"Feature bits match configured implementation");
        Wire.Frame beat=Wire.media(phone.sockets[1].getInputStream(),Wire.MAX_VIDEO);
        check(beat.type==0x20002&&beat.payload.length==0,"Reverse heartbeat on correct video socket");
    }
    private static void crypto(CoreTest.Phone phone)throws Exception {
        phone.command(0x1006a,Wire.EMPTY);
        String publicKey=Proto.parse(phone.until(0,0x1806b).payload).text(1);
        PublicKey key=KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Base64Codec.decode(publicKey)));
        Cipher rsa=Cipher.getInstance("RSA/ECB/PKCS1Padding");rsa.init(Cipher.ENCRYPT_MODE,key);
        byte[] aes="test-only-3.2key".getBytes("UTF-8");
        phone.command(0x1006c,new Proto.Builder().text(1,Base64Codec.encode(rsa.doFinal(aes))).build());
        phone.until(0,0x1806d);phone.aes=new SecretKeySpec(aes,"AES");
    }
    private static void connect(boolean encrypted,boolean authFirst)throws Exception {
        try(CoreTest.Phone phone=new CoreTest.Phone()) {
            Events events=new Events();BlockingQueue<Integer> optional=new LinkedBlockingQueue<>();
            VehicleExtensions extensions=new VehicleExtensions(){
                public void navigation(int type,Proto.Message info){optional.offer(type);}
                public void telephony(int type,Proto.Message info){optional.offer(type);}
                public void sensorControl(boolean start,Proto.Message info){optional.offer(start?0x10033:0x10034);}
                public void phoneDisplay(Proto.Message info){optional.offer(0x10075);}
            };
            try(CarLifeSession session=session(phone,events,encrypted,encrypted,extensions)) {
                intro(phone,session);capabilities(phone,encrypted,encrypted);
                quiet(phone,"Capabilities without identity cannot initialize video");
                if(encrypted) {
                    if(authFirst){phone.command(0x1004b,ACCEPT);quiet(phone,"Identity alone cannot skip negotiated crypto");}
                    crypto(phone);
                    if(!authFirst){phone.command(0x1006e,Wire.EMPTY);quiet(phone,"Encryption alone cannot authorize media");}
                    phone.command(authFirst?0x1006e:0x1004b,authFirst?Wire.EMPTY:ACCEPT);
                }else{
                    phone.media(2,0x30001,FORMAT);phone.media(2,0x30006,new byte[]{1,2,3,4});
                    check(events.audioFrames.poll(250,TimeUnit.MILLISECONDS)==null,"Pre-auth audio not played");
                    phone.command(0x1004b,ACCEPT);
                }
                Proto.Message init=Proto.parse(phone.until(0,0x18007).payload);
                check(init.number(1,0)==1920&&init.number(2,0)==720&&init.number(3,0)==30,"New negotiation preserves fixed width, height, rate");
                phone.command(0x1004b,ACCEPT);phone.command(0x1006e,Wire.EMPTY);
                quiet(phone,"Repeated successful handshake does not restart encoder");
                phone.command(0x10008,new Proto.Builder().number(1,1920).number(2,720).number(3,30).build());
                CoreTest.await(events.sized,"3.2 video initialization accepted");
                phone.until(0,0x18009);phone.until(0,0x1801d);
                byte[] image={0,0,0,1,0x65,1,2,3};phone.media(1,0x20001,image);CoreTest.await(events.video,"3.2 video data received");
                check(Arrays.equals(events.picture,image),"Video bytes preserved through handshake/encryption");
                if(encrypted)phone.media(2,0x30001,FORMAT);
                phone.media(2,0x30006,new byte[]{1,2,3,4});
                CoreTest.checkAudio(events,2,0x30001,FORMAT);CoreTest.checkAudio(events,2,0x30006,new byte[]{1,2,3,4});
                session.touch(0,960,360,1920,720);
                check(Proto.parse(phone.until(5,0x68001).payload).number(2,-1)==960,"3.2 fixed-width touch scaling");
                check(session.requestFrameRate(60)&&!session.requestFrameRate(30),"One frame-rate adjustment in flight");
                check(Proto.parse(phone.until(0,0x1800c).payload).number(1,0)==60,"Frame-rate change uses actual request message");
                phone.command(0x1000d,new Proto.Builder().number(1,30).build());
                check(Integer.valueOf(30).equals(events.rates.poll(3,TimeUnit.SECONDS))&&session.confirmedFps()==30,"Phone may retain a lower rate");
                check(session.requestFrameRate(60),"New rate request after phone acknowledgement");phone.until(0,0x1800c);
                phone.command(0x1000d,new Proto.Builder().number(1,60).build());
                check(Integer.valueOf(60).equals(events.rates.poll(3,TimeUnit.SECONDS))&&session.confirmedFps()==60&&events.sizes.get()==1,"Confirmed rate updates without rebuilding geometry");
                check(session.requestFrameRate(30),"Rate request for timeout check");phone.until(0,0x1800c);
                setLong(session,"rateDeadline",System.nanoTime()-1);watchdog(session);
                check(session.confirmedFps()==60&&session.active(),"Missing frame-rate acknowledgement preserves last confirmed rate and session");
                check(session.requestFrameRate(30),"Timeout releases adjustment slot");phone.until(0,0x1800c);
                phone.command(0x1000d,new Proto.Builder().number(1,999).build());
                phone.command(0x10031,Wire.EMPTY);
                check(Proto.parse(phone.until(0,0x18032).payload).number(1,-1)==0,"No fake GPS/vehicle data capabilities");
                for(int type:new int[]{0x10033,0x10034,0x10030,0x1003b,0x10040})phone.command(type,Wire.EMPTY);
                phone.command(0x10075,new Proto.Builder().number(1,1080).number(2,2400).number(3,1).number(5,1).build());phone.until(0,0x18076);
                for(int type:new int[]{0x10033,0x10034,0x10030,0x1003b,0x10040,0x10075})check(Integer.valueOf(type).equals(optional.poll(3,TimeUnit.SECONDS)),"Reserved callback dispatch "+Integer.toHexString(type));
                CoreTest.protocolCompletion(phone,session,events);
                Wire.Frame heartbeat=Wire.media(phone.sockets[1].getInputStream(),Wire.MAX_VIDEO);
                check(heartbeat.type==0x20002&&heartbeat.payload.length==0,"Heartbeat continues independently of audio and commands");
                check(session.active()&&session.confirmedFps()==60,"3.2 stream and existing protocols remain alive");
            }
            CoreTest.await(events.ended,"3.2 close releases all sockets");
        }
    }
    private static byte[] subscription(int module,int supported){return new Proto.Builder().number(1,1)
        .bytes(2,new Proto.Builder().number(1,module).number(2,supported).build()).build();}
    private static void practical()throws Exception {
        VideoVisibility visibility=new VideoVisibility();
        check(visibility.update(true,true,false,100)==VideoVisibility.Action.NONE,"Hide debounce starts");
        check(visibility.update(true,true,false,1599)==VideoVisibility.Action.NONE,"Brief hiding does not pause");
        check(visibility.update(true,true,false,1600)==VideoVisibility.Action.PAUSE,"Sustained hide pauses");
        check(visibility.update(true,true,false,2000)==VideoVisibility.Action.NONE,"No repeated hide commands");
        check(visibility.update(true,true,true,2001)==VideoVisibility.Action.RESUME,"Foreground resumes");
        visibility.update(true,true,false,3000);visibility.update(true,true,false,4500);
        check(visibility.update(true,false,false,4501)==VideoVisibility.Action.RESUME,"Disabling pause restores video");
        SourceClockSync clock=new SourceClockSync();
        long at=10000000000L;
        clock.sample(0xffffff00L,at);clock.sample(744,at+1000000000L);clock.sample(1744,at+2000000000L);
        check("ms".equals(clock.unit())&&clock.relativeMs(1844,at+2120000000L)==20,"Clock wrap and relative arrival delay");
        check(clock.relativeMs(987654,at+2120000000L)==SourceClockSync.UNKNOWN,"Unrelated media time is not used for sync");
        SourceClockSync seconds=new SourceClockSync();seconds.sample(100,at);seconds.sample(101,at+1000000000L);seconds.sample(102,at+2000000000L);
        check("s".equals(seconds.unit())&&seconds.relativeMs(102,at+2100000000L)==SourceClockSync.UNKNOWN,"Coarse seconds remain advisory");
        check(WheelInput.voiceCode(1)==34&&WheelInput.voiceCode(4)==34&&WheelInput.voiceCode(0)==33&&WheelInput.validCode(34),"Voice state selects start or stop");
        try(CoreTest.Phone phone=new CoreTest.Phone()){
            Events events=new Events();
            java.util.concurrent.BlockingQueue<Integer> turns=new java.util.concurrent.LinkedBlockingQueue<>();
            VehicleExtensions instrument=new VehicleExtensions(){
                @Override public void navigation(int type,Proto.Message info){
                    if(type==0x10030){
                        com.sixcast.receiver.core.TurnGuidance g=com.sixcast.receiver.core.TurnGuidance.parse(info);
                        turns.add(g==null?0:g.icon);
                    }
                }
            };
            try(CarLifeSession s=session(phone,events,false,false,instrument)){
                intro(phone,s);capabilities(phone,false,false);
                phone.command(0x1004b,ACCEPT);phone.until(0,0x18007);
                phone.command(0x10008,new Proto.Builder().number(1,1920).number(2,720).number(3,30).build());
                phone.until(0,0x18009);phone.until(0,0x1801d);
                byte[] image={0,0,0,1,0x65,1,2,3};
                check(!s.pauseVideo(),"No pause before source sends video");
                phone.media(1,0x20001,image);check(Arrays.equals(events.videoFrames.poll(2,TimeUnit.SECONDS),image),"Initial video delivered");
                check(s.pauseVideo()&&s.videoPaused()&&!s.pauseVideo(),"Pause is idempotent");phone.until(0,0x1800a);
                s.resetVideoEncoder();phone.media(1,0x20001,image);
                phone.command(0x10039,Wire.EMPTY);
                check(events.videoFrames.poll(200,TimeUnit.MILLISECONDS)==null&&events.cues.isEmpty(),"Hidden video and cue not delivered");
                phone.media(2,0x30006,new byte[]{1,2});CoreTest.checkAudio(events,2,0x30006,new byte[]{1,2});
                setLong(s,"lastReceiveNanos",System.nanoTime()-TimeUnit.SECONDS.toNanos(40));watchdog(s);
                check(s.active(),"Intentional hide does not trip idle timeout");
                setLong(s,"lastReceiveNanos",System.nanoTime());
                quiet(phone,"Paused encoder reset suppressed");
                check(s.resumeVideo()&&!s.resumeVideo(),"Resume exactly once");phone.until(0,0x18009);phone.until(0,0x1800b);
                setLong(s,"resumeDeadline",System.nanoTime()-1);watchdog(s);
                phone.until(0,0x18009);phone.until(0,0x1800b);
                phone.media(1,0x20001,image);check(Arrays.equals(events.videoFrames.poll(2,TimeUnit.SECONDS),image),"Video reopens");
                s.videoRendered();setLong(s,"resumeDeadline",System.nanoTime()-1);watchdog(s);
                quiet(phone,"Successful picture cancels retry");
                s.reportVideoError();check(Proto.parse(phone.until(0,0x18055).payload).text(1).equals("10203901"),"Structured private video error");s.reportVideoError();
                quiet(phone,"Error report rate limited");
                s.pauseMedia();check(phone.until(0,0x1800e).payload.length==0,"Media pause uses command socket");
                phone.command(0x10039,Wire.EMPTY);check(events.cues.poll(2,TimeUnit.SECONDS)!=null,"Control UI sound");
                Wire.command(phone.sockets[5].getOutputStream(),0x60009,Wire.EMPTY);
                check(events.cues.poll(100,TimeUnit.MILLISECONDS)==null,"Duplicate touch cue coalesced");
                Thread.sleep(60);Wire.command(phone.sockets[5].getOutputStream(),0x60009,Wire.EMPTY);
                check(events.cues.poll(2,TimeUnit.SECONDS)!=null,"Legacy touch cue");
                phone.media(4,0x50005,subscription(4,1));check("4:1".equals(events.moduleEvents.poll(2,TimeUnit.SECONDS)),"VR module state on VR socket");
                check(events.audioChannels.get(2).isEmpty(),"VR state is not sent to PCM player");
                phone.command(0x10075,Wire.EMPTY);quiet(phone,"Malformed phone geometry does not get ACK");
                phone.command(0x10075,new Proto.Builder().number(1,1080).number(2,2400).number(3,1).build());
                phone.until(0,0x18076);SourceDisplayState display=events.displays.poll(2,TimeUnit.SECONDS);
                check(display!=null&&display.width==1080&&events.sizes.get()==1,"Phone window does not change projection geometry");
                s.setMusicInfoEnabled(true);Proto.Message query=Proto.parse(phone.until(0,0x18043).payload);
                check(query.number(1,0)==1&&Proto.parse(query.messages(2).get(0)).number(1,-1)==2,"Only music requested");
                phone.command(0x10044,subscription(2,0));quiet(phone,"Unsupported subscription stays inactive");
                phone.command(0x10044,subscription(2,1));phone.until(0,0x18045);
                phone.command(0x10044,subscription(2,1));quiet(phone,"No duplicate start");
                s.setGuidanceEnabled(true);
                Proto.Message navQuery=Proto.parse(phone.until(0,0x18043).payload);
                check(Proto.parse(navQuery.messages(2).get(0)).number(1,-1)==0,"Request turn subscription including explicit zero");
                phone.command(0x10044,subscription(0,0));quiet(phone,"No start when rejected");
                phone.command(0x10044,subscription(0,1));
                Proto.Message start=Proto.parse(phone.until(0,0x18045).payload);
                check(Proto.parse(start.messages(2).get(0)).number(1,-1)==0&&s.guidanceSubscribed(),"Turn subscription");
                s.setGuidanceEnabled(true);quiet(phone,"No duplicate turn subscription");
                byte[] right=new Proto.Builder().number(1,1).number(2,3).text(3,"滨江大道").number(4,1000).number(5,300).bytes(6,Wire.EMPTY).build();
                phone.command(0x10030,right);
                check(Integer.valueOf(103).equals(turns.poll(2,TimeUnit.SECONDS)),"E01 right turn");
                com.sixcast.receiver.core.TurnGuidance parsed=com.sixcast.receiver.core.TurnGuidance.parse(Proto.parse(right));
                check(parsed.nextMeters==300&&"滨江大道".equals(parsed.road),"Correct segment distance");
                for(int[] v:new int[][]{{1,109},{7,102},{24,115},{1000,0}}){
                    phone.command(0x10030,new Proto.Builder().number(1,2).number(2,v[0]).number(5,250).build());
                    check(Integer.valueOf(v[1]).equals(turns.poll(2,TimeUnit.SECONDS)),"Verified turn or clear");
                }
                phone.command(0x10030,new Proto.Builder().number(1,3).number(2,24).number(5,0).build());
                check(Integer.valueOf(0).equals(turns.poll(2,TimeUnit.SECONDS)),"Hide clears card even with destination");
                byte[] cover={1,2,3};phone.command(0x10035,new Proto.Builder().text(2,"test-song").text(3,"artist").text(4,"album").bytes(5,cover).number(6,10).build());
                check(Arrays.equals(events.covers.poll(2,TimeUnit.SECONDS),cover)&&"test-song:artist:album:10000".equals(events.mediaEvents.poll(2,TimeUnit.SECONDS)),"Artwork and metadata are passed together");
                s.setMusicInfoEnabled(false);phone.until(0,0x18046);
                s.setMusicInfoEnabled(true);phone.until(0,0x18045);
                check(s.guidanceSubscribed(),"Music toggle preserves guidance");
                s.setGuidanceEnabled(false);
                Proto.Message stop=Proto.parse(phone.until(0,0x18046).payload);
                check(Proto.parse(stop.messages(2).get(0)).number(1,-1)==0&&!s.guidanceSubscribed(),"Stop only guidance");
                phone.command(0x10044,subscription(0,1));quiet(phone,"Late reply cannot resume guidance");
                check(s.active(),"Optional practical messages preserve session");
            }
        }
    }
    private static void setLong(CarLifeSession s,String field,long value)throws Exception{java.lang.reflect.Field f=CarLifeSession.class.getDeclaredField(field);f.setAccessible(true);f.setLong(s,value);}
    private static void watchdog(CarLifeSession s)throws Exception{java.lang.reflect.Method m=CarLifeSession.class.getDeclaredMethod("watchdog");m.setAccessible(true);m.invoke(s);}
    private static void rejectIdentity()throws Exception {
        try(CoreTest.Phone p=new CoreTest.Phone()){Events e=new Events();try(CarLifeSession s=session(p,e,false,false,VehicleExtensions.NONE)){intro(p,s);capabilities(p,false,false);p.command(0x1004b,new Proto.Builder().number(1,0).build());CoreTest.await(e.ended,"Explicit rejection closes 3.2");check(!s.retryableFailure()&&e.reason.contains("拒绝车机身份")&&e.sizes.get()==0,"No downgrade or fabricated identity on rejection");}}
    }
    private static void rejectVersion()throws Exception {
        try(CoreTest.Phone p=new CoreTest.Phone()){Events e=new Events();try(CarLifeSession s=session(p,e,false,false,VehicleExtensions.NONE)){s.start();p.accept();p.until(0,0x18001);p.command(0x10002,new Proto.Builder().number(1,2).build());CoreTest.await(e.ended,"Version mismatch closes attempt");check(!s.retryableFailure()&&e.reason.contains("1.0 兼容"),"Explicit manual legacy fallback offered");}}
    }
    private static void missingIdentity()throws Exception {
        try(CoreTest.Phone p=new CoreTest.Phone()){Events e=new Events();try(CarLifeSession s=session(p,e,false,false,VehicleExtensions.NONE)){intro(p,s);capabilities(p,false,false);setLong(s,"connectedNanos",System.nanoTime()-TimeUnit.SECONDS.toNanos(37));watchdog(s);CoreTest.await(e.ended,"Missing identity times out");check(!s.retryableFailure()&&e.reason.contains("未返回有效身份"),"No media starts without actual positive acknowledgement");}}
    }
}
