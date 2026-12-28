/* SPDX-License-Identifier: Apache-2.0 */
import com.sixcast.receiver.core.ClusterText;
import java.util.*;

final class ClusterTextTest implements ClusterText.Port {
    int disk=-1,system=0;
    boolean power=true,frame=true,failWrite,failSave;
    long now;
    final List<Integer> writes=new ArrayList<>();
    final Deque<Runnable> timers=new ArrayDeque<>();
    static void check(boolean ok){CoreTest.check(ok,"E01 text override and restore");}
    public int savedMode(){return disk;}
    public boolean saveMode(int mode){if(failSave)return false;disk=mode;return true;}
    public int systemMode(){return system;}
    public boolean powered(){return power;}
    public boolean frameReady(){return frame;}
    public boolean send(int op,byte[] b){
        check(power&&disk>=0&&op==0x76b&&b.length==2&&b[0]==16&&(b[1]==0||b[1]==1));
        if(failWrite)return false;
        writes.add((int)b[1]);return true;
    }
    public void later(Runnable task,int delay){timers.add(()->{now+=delay;task.run();});}
    public long now(){return now;}
    public void status(String message){}
    void drain(){for(int n=0;!timers.isEmpty();n++){check(n<12);timers.remove().run();}}
    static void run(){new ClusterTextTest().test();}
    void test(){
        check(ClusterText.dayNight(10019,37)==0&&ClusterText.dayNight(10019,38)==1);
        check(ClusterText.dayNight(10019,9)==-1&&ClusterText.dayNight(0,38)==-1);
        ClusterText t=new ClusterText(this);
        t.route(true,true);t.route(false,true);t.choose(1);check(writes.isEmpty());
        t.route(true,true);check(writes.equals(Arrays.asList(1))&&disk==0);
        t.choose(2);check(writes.equals(Arrays.asList(1,0))&&disk==0);
        t.observe(1);t.observe(1);check(writes.size()==2);drain();
        check(writes.equals(Arrays.asList(1,0,0))&&disk==1);
        t.choose(0);check(writes.equals(Arrays.asList(1,0,0,1))&&disk==-1);
        t.choose(1);t.route(false,true);check(disk==1&&writes.size()==5);
        power=false;t.route(false,false);check(disk==1&&writes.size()==5);
        power=true;t.route(true,true);check(writes.size()==6);
        failWrite=true;t.route(false,false);check(disk==1&&writes.size()==6);
        failWrite=false;drain();check(writes.size()==7&&disk==-1);
        writes.clear();t=new ClusterText(this);system=-1;t.choose(2);t.route(true,true);
        check(disk==-1&&writes.isEmpty());
        system=1;failSave=true;timers.remove().run();check(writes.isEmpty()&&disk==-1);
        failSave=false;drain();check(writes.equals(Arrays.asList(0))&&disk==1);
        // Simulate process loss after a force, and recovery on the next launch.
        t=new ClusterText(this);t.route(false,false);
        check(writes.equals(Arrays.asList(0,1))&&disk==-1);
        writes.clear();t.choose(1);failWrite=true;t.route(true,true);
        frame=false;failWrite=false;t.route(false,false);drain();
        check(writes.equals(Arrays.asList(1))&&disk==-1);
        frame=true;t.route(true,true);t.choose(2);t.route(false,false);
        check(writes.equals(Arrays.asList(1,1,0,1))&&disk==-1);
    }
}
