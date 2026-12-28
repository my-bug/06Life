/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;
import android.content.*;
import android.os.Handler;
import android.view.Display;
import com.sixcast.receiver.core.ClusterTheme;
import static com.neusoft.alfus.RpcManager.sent;
import java.util.Collections;
import java.util.concurrent.*;

public class ClusterLifecycleTest {
    static void check(boolean condition){if(!condition)throw new AssertionError(sent.toString());}
    static int opens(){return Collections.frequency(sent,"75d/74/1");}
    static void gesture(Context app,String direction){
        Intent i=new Intent("com.neusoft.alfus.three_finger");
        i.direction=direction;app.receiver.onReceive(app,i);
    }
    public static void main(String[] args)throws Exception{
        E01Hardware.e01=true;
        Context app=new Context();
        CountDownLatch loaded=new CountDownLatch(1);
        E01RouteCard card=new E01RouteCard(app,m->{});
        E01Instrument display=new E01Instrument(app,card,m->{if(m.contains("等待原车仪表副屏"))loaded.countDown();});
        try{
            app.displays.display=null;
            display.enable(true,0,1);
            check(loaded.await(3,TimeUnit.SECONDS));
            check(sent.isEmpty());
            app.displays.display=new Display();display.onDisplayAdded(1);
            check(sent.contains("76c/1/1")&&opens()==0);
            Handler.advance(1000);check(opens()==0);
            ShanhaiView.last.callback.run();Handler.advance(100);
            check(opens()==1&&sent.get(sent.size()-1).equals("76b/16/1"));
            ShanhaiView original=ShanhaiView.last;
            int beforeTheme=sent.size();
            check(original.shown&&original.selected==ClusterTheme.SHANHAI);
            for(int id:new int[]{1,2,0,2,1,0,2}){
                ClusterTheme theme=ClusterTheme.from(id);
                display.theme(theme);
                for(int wait=0;wait<200&&original.selected!=theme;wait++)Thread.sleep(10);
                check(original.selected==theme&&ShanhaiView.last==original);
                check(sent.size()==beforeTheme&&display.frameReady());
            }
            display.enable(true,0,2);check(opens()==1&&sent.get(sent.size()-1).equals("76b/16/0"));
            display.enable(true,0,0);check(!app.prefs.contains("cluster_text_restore")&&opens()==1);
            display.restore();
            check(Collections.frequency(sent,"76b/14/12")==1);
            Runnable stale=ShanhaiView.last.callback;
            gesture(app,"right");check(!original.shown);stale.run();Handler.advance(4000);check(opens()==1);
            gesture(app,"left");check(original.shown);ShanhaiView.last.callback.run();Handler.advance(1000);check(opens()==2);
            ShanhaiView previous=ShanhaiView.last;
            previous.listener.onViewDetachedFromWindow(previous);
            Handler.advance(510);check(previous!=ShanhaiView.last);
            previous.callback.run();Handler.advance(1000);check(opens()==2);
            ShanhaiView.last.callback.run();Handler.advance(100);check(opens()==3);
            display.enable(true,0,1);
            check(app.prefs.contains("cluster_text_restore"));
            int before=sent.size();
            app.receiver.onReceive(app,new Intent("android.intent.action.POWER_OFF"));
            Handler.advance(30000);check(sent.size()==before);
            app.receiver.onReceive(app,new Intent("android.intent.action.POWER_ON"));
            ShanhaiView.last.callback.run();Handler.advance(1000);check(opens()==4);
            check(sent.get(sent.size()-1).equals("76b/16/1"));
            app.displays.display.state=Display.STATE_OFF;
            display.onDisplayChanged(1);check(!ShanhaiView.last.shown);
            app.displays.display.state=Display.STATE_ON;
            display.onDisplayChanged(1);check(ShanhaiView.last.shown);
            ShanhaiView.last.callback.run();Handler.advance(1000);check(opens()==5);
            display.disconnected();check(!ShanhaiView.last.shown);Handler.advance(30000);
            check(opens()==5&&!app.prefs.contains("cluster_text_restore")&&sent.contains("75d/74/2"));
            // A rendered frame from a disconnected session must never reopen the route.
            ShanhaiView.last.callback.run();Handler.advance(30000);check(opens()==5);
            System.out.println("PASS E01 instrument controller: late display, frame gate, live colors, gestures, detach, ACC and disconnect");
        }finally{display.shutdown();}
    }
}
