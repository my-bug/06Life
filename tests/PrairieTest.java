/* SPDX-License-Identifier: Apache-2.0 */
import com.sixcast.receiver.core.*;
import static com.sixcast.receiver.core.PrairieMotion.Action.*;

final class PrairieTest {
    static TurnGuidance turn(int distance,int direction)throws Exception{
        return TurnGuidance.parse(Proto.parse(new Proto.Builder().number(1,1).number(2,direction)
            .number(5,distance).build()));
    }
    static void run()throws Exception{
        ClusterPlayback p=new ClusterPlayback();
        PrairieMotion s=p.prairie;
        s.frame(0,false);
        CoreTest.check(s.action()==WAKE,"wake on first draw");
        for(int i=0;i<=5000;i+=50)s.frame(i,false);
        CoreTest.check(s.action()==RIDE&&s.speed()==1,"no guidance drives");
        s.guidance(turn(180,2),5000);
        for(int i=5050;i<=9000;i+=50){
            if(i%1000==0)s.guidance(turn(180,2),i);
            s.frame(i,false);
        }
        CoreTest.check(s.speed()>.4f&&s.speed()<.6f,"duplicate guidance slows animation");
        for(int i=9050;i<=10000;i+=50)s.frame(i,false);
        CoreTest.check(s.speed()==0&&s.action()==WAIT,"silent stop");
        float d=s.distance();
        s.frame(15000,false);
        CoreTest.check(s.distance()==d&&s.longWait(),"long wait");
        s.samples(new byte[]{0,-128,0,126},16);
        p.playing(true,15020);s.frame(15020,false);
        CoreTest.check(s.intensity()>0,"animation reacts to PCM");
        s.samples(new byte[]{-128,-128},8);s.frame(15120,false);
        CoreTest.check(s.intensity()==0,"unsigned PCM silence");
        CoreTest.check(s.action()==MUSIC&&s.speed()==0,"music while waiting");
        p.playing(false,15030);s.frame(15600,false);
        CoreTest.check(s.action()==MUSIC,"no reaction to short audio gap");
        p.playing(true,15650);s.frame(15800,false);
        CoreTest.check(s.action()==MUSIC,"gap cancelled");
        p.playing(false,16000);s.frame(16750,false);
        CoreTest.check(s.action()==PAUSE,"take off headphones");
        s.frame(17000,true);
        CoreTest.check(s.action()==VOICE&&s.speed()==0,"voice has priority");
        s.frame(17100,false);
        CoreTest.check(s.action()==WAIT,"no stale pause after voice");
        s.guidance(turn(159,2),17150);s.frame(17150,false);
        CoreTest.check(s.action()==RIDE&&s.speed()>0,"restart");
        s.frame(23150,false);s.guidance(turn(159,3),23200);s.frame(23200,false);
        CoreTest.check(s.action()==RIDE,"new turn, same distance");
        s.guidance(turn(149,3),27200);s.frame(33000,false);
        CoreTest.check(s.action()==RIDE,"sparse updates");
        s.frame(43000,false);
        CoreTest.check(s.action()==WAIT,"sparse stop");
        s.guidance(null,43000);s.frame(43100,false);
        CoreTest.check(s.action()==RIDE&&!s.longWait(),"navigation ended");
        p.playing(true,43100);s.frame(43200,true);s.frame(43400,false);
        CoreTest.check(s.action()==MUSIC,"voice returns to music");
        p.reset();s.frame(48000,false);
        CoreTest.check(s.action()==WAKE&&s.distance()==0&&s.headphones()==0,"reconnect");
    }
}
