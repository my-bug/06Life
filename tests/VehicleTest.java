/* SPDX-License-Identifier: Apache-2.0 */
import com.sixcast.receiver.core.*;

final class VehicleTest {
    private static void check(boolean value,String message){CoreTest.check(value,message);}
    static void run(){detection();wheel();focus();drain();background();}
    private static void detection(){
        check(VehiclePolicy.e01(22,"E01","BX11QJ"),"exact vehicle enables OEM integration");
        check(!VehiclePolicy.e01(23,"E01","BX11QJ")&&!VehiclePolicy.e01(22,"E01","other")&&!VehiclePolicy.e01(22,"tablet","BX11QJ")&&!VehiclePolicy.e01(22,null,null),"generic devices never call OEM interfaces");
        check(VehiclePolicy.liveCall(0)&&VehiclePolicy.liveCall(4)&&VehiclePolicy.liveCall(6)&&!VehiclePolicy.liveCall(7)&&!VehiclePolicy.liveCall(-1),"terminated OEM call entries do not keep projection muted");
        for(String action:new String[]{"android.intent.action.BOOT_COMPLETED","android.intent.action.QUICKBOOT_POWERON","android.intent.action.ACTION_BOOT_IPO","android.intent.action.MY_PACKAGE_REPLACED"}){
            check(VehiclePolicy.boot(action,true,false),"enabled boot event opens receiver");
            check(!VehiclePolicy.boot(action,false,false)&&!VehiclePolicy.boot(action,true,true),"disabled boot and live sessions are not interrupted");
        }
        check(!VehiclePolicy.boot(null,true,false)&&!VehiclePolicy.boot("other",true,false),"unrelated broadcasts do not open receiver");
    }
    private static byte[] packet(int key,int state){return new byte[]{4,(byte)key,(byte)state,0,0};}
    private static void wheel(){
        WheelInput k=new WheelInput();
        check(k.packet(0x72c,packet(0,1),100)==WheelInput.PREVIOUS,"E01 direction 0 is previous");
        check(k.packet(0x72c,packet(0,1),120)==-1&&k.packet(0x72c,packet(0,0),140)==-1,"held previous and release never repeat");
        check(k.packet(0x72c,packet(0,1),180)==WheelInput.PREVIOUS,"rapid separate physical press still works");
        check(k.packet(0x72c,packet(1,1),200)==WheelInput.NEXT,"E01 direction 1 is next");
        int next=k.packet(0x72c,packet(1,0),210);
        check(next==-1,"next release never repeats");
        next=k.packet(0x72c,packet(1,1),220);
        check(k.accept(next,1,220)&&!k.accept(WheelInput.NEXT,0,230),
            "E01 and Android next events for the same press are deduplicated");
        check(k.packet(0x72c,packet(64,0),250)==-1,"unpaired play release ignored");
        check(k.packet(0x72c,packet(64,1),300)==-1&&k.packet(0x72c,packet(64,0),500)==WheelInput.PLAY,"short play maps once on release");
        k.packet(0x72c,packet(64,1),600);
        check(k.packet(0x72c,packet(64,0),1400)==-1,"long press remains OEM behavior");
        k.packet(0x72c,packet(64,1),1600);k.packet(0x72c,packet(64,3),1610);
        check(k.packet(0x72c,packet(64,0),1620)==-1,"cancelled play is never sent");
        check(k.packet(0,packet(1,1),1700)==-1&&k.packet(0x72c,new byte[4],1700)==-1&&k.packet(0x72c,packet(23,1),1700)==-1,"unrelated packet, malformed packet and other key ignored");
        check(k.accept(2,1,2000)&&!k.accept(2,2,2020)&&!k.accept(2,0,2030),"three delivery paths produce one action");
        check(k.accept(2,1,2150)&&!k.accept(2,2,2170),"rapid second physical click survives deduplication");
        check(k.accept(2,2,2600)&&k.accept(1,1,2620),"later events and different keys remain independent");
        check(WheelInput.code("play_pause",false)==31&&WheelInput.code("play_pause",true)==32,"play mapping follows source state");
        check(WheelInput.code("disabled",true)==0&&WheelInput.code("invalid",true)==0,"disabled/unknown mappings send nothing");
        check(WheelInput.code("previous",false)==15&&WheelInput.code("next",false)==16&&WheelInput.code("voice",false)==33&&WheelInput.code("home",false)==1&&WheelInput.code("map",false)==11&&WheelInput.code("music",false)==9,"configured actions use phone hardkey codes");
    }
    private static void focus(){
        AudioFocusState f=new AudioFocusState();
        check(f.volume(0)==0f&&f.volume(1)==0f,"Media starts silent before focus is granted");
        f.granted(true);f.prompt(true);
        check(f.volume(0)==.25f&&f.volume(1)==1f&&f.volume(2)==1f,"Local prompt ducks only music on all devices");
        f.changed(-3);
        check(f.volume(0)==.25f&&f.volume(1)==.25f,"External and local duck do not multiply");
        f.prompt(false);check(f.volume(0)==.25f,"Ending prompt preserves external duck");
        f.changed(-2);check(f.volume(0)==0f&&f.volume(1)==0f&&f.volume(2)==0f,"Shared focus loss silences all projection tracks");
        f.changed(1);check(f.volume(0)==1f&&f.volume(1)==1f,"Shared focus gain restores all tracks");
        f.prompt(true);f.call(true);
        check(f.volume(0)==0f&&f.volume(1)==0f&&f.volume(2)==0f,"OEM call silences all tracks");
        f.muted(true);f.call(false);check(f.volume(0)==0f,"Ending call preserves manual mute");
        f.muted(false);check(f.volume(0)==.25f&&f.volume(2)==1f,"Ending call restores local duck");
        f.prompt(false);check(f.volume(0)==1f,"Prompt tail restores media gain");
        f.granted(false);check(f.volume(0)==0f&&f.volume(1)==0f,"Denied focus never emits audio");
    }
    private static void drain(){
        PromptDrain p=new PromptDrain();byte[] tone={0,1,0,1},zero=new byte[400];
        check(!PromptDrain.signal(zero,0,zero.length,16)&&!PromptDrain.signal(new byte[]{(byte)128},0,1,8),"8/16-bit digital silence is not speech");
        p.accepted(tone,0,2,16,2,0);p.accepted(tone,2,2,16,2,10);
        check(p.tick(0,10)&&p.tick(1,200),"partial writes keep prompt active until actual samples drain");
        check(p.tick(2,220)&&p.tick(2,469)&&!p.tick(2,470),"tail starts when playback consumes audible frames");
        p.reset();p.accepted(tone,0,4,16,2,0);p.accepted(zero,0,zero.length,16,2,20);
        check(p.tick(2,40)&&!p.tick(100,290),"trailing silence does not extend prompt focus");
        p.reset();p.accepted(tone,0,4,16,2,100);
        check(p.tick(0,2099)&&!p.tick(0,2100),"stalled audio cannot hold prompt focus forever");
        p.reset();p.tick(0xfffffff0L,0);p.accepted(tone,0,4,16,2,1);
        check(p.tick(0x10L,2)&&!p.tick(0x10L,252),"32-bit playback head wrap is a forward drain");
        p.reset();p.accepted(tone,0,4,16,2,0);p.tick(2,2);p.reset();
        check(!p.tick(0,100),"stop and flush clear pending prompt state");
    }
    private static void background(){
        AutoConnect a=new AutoConnect();a.enter(true);a.pause();a.available(false);a.available(true);a.found("192.168.1.2",100);
        check(a.take(3000)==null&&a.paused(),"returning from camera/launcher preserves manual disconnect");
        a.resume();a.found("192.168.1.2",4000);a.take(6000);a.available(false);a.available(true);a.found("192.168.1.2",7000);
        check(a.take(10000)==null,"Activity restart cannot create a second live session");
        a.failed(11000,true);a.available(true);a.found("192.168.1.2",12000);
        check("192.168.1.2".equals(a.take(14000)),"background-enabled retry still requires a fresh phone broadcast");
    }
}
