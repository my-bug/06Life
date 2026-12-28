/* SPDX-License-Identifier: Apache-2.0 */
import com.sixcast.receiver.core.*;
import java.util.*;
import static java.util.Collections.frequency;

final class ClusterTest implements ClusterChannel.Port {
    final ClusterChannel channel=new ClusterChannel(this);
    final List<String> events=new ArrayList<>();
    final Deque<Runnable> queue=new ArrayDeque<>();
    int delay,failures;
    boolean failAlbum,miss,failStart,frame=true;
    public boolean frameReady(){return frame;}
    public void opened(){events.add("opened");}
    static void check(boolean ok){CoreTest.check(ok,"E01 cluster sequence / playback clock");}
    public boolean send(int op,byte[] b){
        if(op==0x75d||op==0x76c){
            check(b.length==25);
            check(Arrays.equals(Arrays.copyOfRange(b,2,25),new byte[23]));
        }
        if(op==0x76b&&b[0]==14&&b[1]==12){
            check(b.length==15&&b[2]==17&&new String(b,3,12,java.nio.charset.StandardCharsets.UTF_16LE).equals("06Life"));
        }
        events.add(Integer.toHexString(op)+"/"+b[0]+"/"+b[1]);
        if(op==0x76b&&b[0]==15&&b[1]==0&&failStart)return false;
        if(op==0x75d&&b[1]==1&&miss)return false;
        if(op==0x75d&&b[1]==2&&failures>0){failures--;return false;}
        return true;
    }
    public boolean album(boolean show){events.add("album"+show);return show||!failAlbum;}
    public void holdCard(boolean hold,boolean projected){events.add(hold?"hold":projected?"publish":"standalone");}
    public boolean clearCard(){events.add("clear");return true;}
    public void later(Runnable action,int ms){delay=ms;queue.addLast(action);}
    public void status(String text){}
    void start(){channel.request(true,true,null).run();}
    void finish(){channel.request(true,false,()->events.add("done")).run();}
    void drain(){for(int n=0;!queue.isEmpty();n++){check(n<12);queue.removeFirst().run();}}
    void test(){
        start();
        check(events.equals(Arrays.asList("hold","76b/15/0","76b/6/1","76c/1/1","76b/7/1","76b/8/0","76b/9/0",
            "76b/10/1","76b/11/0","76b/12/0","76b/13/6","76b/14/12","albumfalse","publish")));
        check(delay==1000);drain();
        check(events.get(14).equals("75d/74/1")&&events.get(15).equals("opened"));
        events.clear();start();drain();
        check(!events.contains("75d/74/2")&&!events.contains("albumtrue"));
        events.clear();failures=1;finish();drain();
        check(events.get(1).equals("75d/74/2")&&events.get(2).equals("clear"));
        check(frequency(events,"75d/74/2")==2&&frequency(events,"albumtrue")==1&&frequency(events,"76c/1/0")==1);
        check(events.get(events.size()-1).equals("done"));
        events.clear();finish();drain();
        check(events.equals(Arrays.asList("hold","standalone","done")));
        events.clear();start();finish();drain();
        check(!events.contains("75d/74/1")&&!events.contains("75d/74/2")&&events.contains("albumtrue"));
        events.clear();Runnable stale=channel.request(true,true,null);finish();stale.run();drain();
        check(!events.contains("76b/15/0"));
        start();channel.request(false,false,null).run();events.clear();drain();check(events.isEmpty());
        start();drain();check(frequency(events,"75d/74/1")==1);
        finish();drain();events.clear();failAlbum=true;start();
        for(int i=0;i<4;i++)queue.remove().run();
        check(delay==30000&&!events.contains("75d/74/1")&&frequency(events,"albumfalse")==5);
        failAlbum=false;queue.remove().run();check(delay==1000);drain();
        check(frequency(events,"opened")==1);finish();drain();
        events.clear();miss=true;start();
        for(int i=0;i<5;i++)queue.remove().run();
        check(frequency(events,"75d/74/1")==5&&frequency(events,"76b/15/0")==1&&delay==30000);
        check(!events.contains("opened")&&!events.contains("75d/74/2"));
        miss=false;drain();check(frequency(events,"opened")==1);finish();drain();
        events.clear();frame=false;start();queue.remove().run();
        check(!events.contains("75d/74/1"));frame=true;drain();
        check(frequency(events,"opened")==1);finish();drain();
        events.clear();failStart=true;start();
        check(events.contains("76b/14/12")&&!events.contains("albumfalse")&&delay==500);
        failStart=false;drain();check(frequency(events,"opened")==1);finish();drain();
        events.clear();start();channel.withdraw().run();drain();
        check(!events.contains("75d/74/1"));start();drain();check(frequency(events,"opened")==1);
        events.clear();channel.externalExit(false).run();
        check(events.equals(Arrays.asList("76c/1/1","albumfalse"))&&delay==1000);
        drain();check(frequency(events,"opened")==1&&!events.contains("75d/74/2"));
        events.clear();channel.externalExit(true).run();drain();
        check(events.contains("76b/6/1")&&events.contains("publish")&&!events.contains("76b/14/12")&&events.contains("opened"));
        events.clear();channel.externalExit(false).run();channel.cancelExit();drain();
        check(!events.contains("75d/74/1"));
        events.clear();miss=true;channel.externalExit(true).run();drain();
        check(frequency(events,"75d/74/1")==2&&!events.contains("opened"));
        events.clear();channel.externalExit(false).run();channel.withdraw().run();drain();check(!events.contains("75d/74/1"));
        events.clear();miss=true;start();queue.remove().run();finish();drain();
        check(!events.contains("opened")&&frequency(events,"75d/74/1")==1);
    }
    static void run(){
        new ClusterTest().test();
        ClusterTextTest.run();
        ClusterEvidenceTest.run();
        ClusterWake w=new ClusterWake();
        byte[] frame={8,0,0,0,0,0,4,1};
        check(ClusterWake.mode(0x71c,frame)==4&&ClusterWake.mode(0x72c,frame)==-1);
        frame[7]=0;check(ClusterWake.mode(0x71c,frame)==-1);
        check(!w.sample(2)&&!w.sample(4)&&!w.sample(-1));
        check(!w.sample(0)&&w.sample(4)&&!w.on()&&!w.sample(2));
        w.off();check(w.on()&&!w.sample(4)&&!w.on());
        w.off();check(w.sample(2)&&!w.on());
        ClusterPlayback p=new ClusterPlayback();
        p.playing(true,1000);p.track(20000,true);check(p.position(5000)==-1);
        p.progress(5000,6000);check(p.position(7000)==6000);
        p.playing(false,7000);check(p.position(8000)==6000);
        p.playing(true,9000);p.track(20000,false);check(p.position(9300)==6300);
        check(p.position(99999)==20000);
        p.track(30000,true);check(p.position(100000)==-1);
        p.progress(3000,0);p.module(1,0);p.frame(0);
        for(int n=1;n<=35;n++)p.frame(32*n);
        check(p.frame(1120)==1&&p.position(1120)==4120);
        p.module(0,1120);float phase=p.frame(1152);check(phase>0&&phase<1);
        p.module(4,1152);check(p.frame(1184)>phase);
        p.module(2,1200);check(!p.active(1200));p.module(3,1200);check(!p.active(1200));
        p.speech(.8f,1300);check(p.active(1800)&&!p.active(1900));
        p.module(1,2000);check(!p.active(32100));p.reset();
        check(p.frame(32100)==0&&p.position(32100)==-1&&p.level()==0);
    }
}
