/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

import android.app.Presentation;
import android.content.*;
import android.os.Handler;
import android.view.*;
import com.neusoft.alfus.RvcManager;
import java.util.List;
import java.util.concurrent.*;
import static com.neusoft.alfus.RpcManager.sent;
import static com.sixcast.receiver.ClusterLifecycleTest.*;

public class OutputTest {
    final Context app=new Context();
    final List<String> log=new CopyOnWriteArrayList<>();
    final E01RouteCard card=new E01RouteCard(app,log::add);
    final E01Instrument display=new E01Instrument(app,card,log::add);
    void expect(String fragment)throws Exception{
        for(int n=0;n<200;n++){
            for(String line:log)if(line.contains(fragment))return;
            Thread.sleep(5);
        }
        throw new AssertionError(fragment+" missing in "+log);
    }
    void tick(ShanhaiView v,long elapsed){
        v.draws++;Handler.advance(elapsed);
    }
    void run()throws Exception{
        E01Hardware.e01=true;
        Presentation.failure=new WindowManager.BadTokenException();
        display.enable(true,0,0);
        expect("等待原车仪表副屏");
        expect("窗口令牌");
        Presentation.failure=new SecurityException();
        Handler.advance(500);expect("窗口权限不足");
        Presentation.failure=new WindowManager.InvalidDisplayException();
        Handler.advance(1000);expect("目标副屏失效");
        Presentation.failure=new OutOfMemoryError();
        Handler.advance(2000);expect("内存不足");
        check(sent.isEmpty());
        Presentation.failure=null;
        Handler.advance(4000);
        ShanhaiView v=ShanhaiView.last;
        v.mSurface.valid=false;
        v.callback.run();
        Handler.advance(1000);check(opens()==0&&!display.frameReady());
        v.mSurface.valid=true;
        v.callback.run();
        Handler.advance(100);check(opens()==1);
        expect("Surface=有效");
        int count=sent.size();
        app.callbacks.onTrimMemory(20);check(v.level==0);
        app.callbacks.onTrimMemory(10);check(v.level==1);
        app.callbacks.onLowMemory();check(v.level==2);
        tick(v,14999);check(v.level==2);
        tick(v,3000);check(v.level==1);
        tick(v,15000);check(v.level==0);
        v.lag=true;
        tick(v,3000);check(v.level==0);
        tick(v,3000);check(v.level==1);
        v.lag=false;
        tick(v,15000);check(v.level==0);
        v.fault=true;tick(v,3000);check(v.level==2);
        v.fault=false;tick(v,15000);tick(v,15000);
        check(v.level==0&&sent.size()==count);
        // A static frame can sit unchanged. A delayed draw is challenged before any action.
        int layouts=v.layouts;
        Handler.advance(15000);check(v.layouts==layouts);
        Handler.advance(3000);check(v.layouts==layouts+1);
        tick(v,3000);expect("本地绘制恢复");
        v.visible=false;v.mSurface.valid=false;
        Handler.advance(3000);Handler.advance(3000);
        check(v==ShanhaiView.last&&sent.size()==count);
        v.visible=true;v.mSurface=null;
        Handler.advance(3000);Handler.advance(3000);
        check(v==ShanhaiView.last&&sent.size()==count);
        v.mSurface=new Surface();v.mSurface.valid=false;
        Handler.advance(3000);check(v==ShanhaiView.last);
        v.mSurface.valid=true;tick(v,3000);check(v==ShanhaiView.last);
        v.mSurface.valid=false;
        Handler.advance(3000);Handler.advance(3000);
        check(v!=ShanhaiView.last&&!display.frameReady());
        v.callback.run();check(!display.frameReady());
        v=ShanhaiView.last;v.callback.run();
        check(display.frameReady()&&sent.size()==count);
        expect("仅重建本地窗口");
        v.mSurface.valid=false;
        Handler.advance(3000);Handler.advance(3000);
        check(v==ShanhaiView.last&&sent.size()==count);
        v.mSurface.valid=true;
        gesture(app,"right");
        int afterRight=sent.size();
        for(int n=0;n<200&&RvcManager.current==null;n++)Thread.sleep(5);
        RvcManager.OnRvcListener listener=RvcManager.current;
        check(listener!=null);
        listener.onCallback(0,3,new byte[]{10});
        gesture(app,"left");check(!v.shown);
        listener.onCallback(0,3,new byte[]{4});
        Intent radar=new Intent(E01Priority.RADAR);
        radar.radar=1;app.receiver.onReceive(app,radar);
        gesture(app,"left");check(!v.shown);
        radar.radar=0;app.receiver.onReceive(app,radar);
        Intent emergency=new Intent(E01Priority.ECALL);
        emergency.call="incoming call";app.receiver.onReceive(app,emergency);
        gesture(app,"left");check(!v.shown&&sent.size()==afterRight);
        emergency.call="call end";app.receiver.onReceive(app,emergency);
        Handler.advance(60000);check(!v.shown&&sent.size()==afterRight);
        gesture(app,"left");v.callback.run();check(v.shown);
        app.displays.display.state=Display.STATE_OFF;display.onDisplayChanged(1);
        Handler.advance(5000);check(opens()==1);
        app.displays.display.state=Display.STATE_ON;display.onDisplayChanged(1);
        v.callback.run();Handler.advance(1000);check(opens()==2);
        display.disconnected();
        for(int n=0;n<200&&RvcManager.current!=null;n++)Thread.sleep(5);
        check(app.callbacks==null&&RvcManager.current==null);
        listener.onCallback(0,3,new byte[]{7});
        int end=sent.size();Handler.advance(60000);check(sent.size()==end);
        System.out.println("PASS E01 output: errors, first surface, redraw, cooldown, no route writes on replacement, pressure, OEM priority and sleep");
    }
    public static void main(String[] args)throws Exception{
        OutputTest test=new OutputTest();
        try{test.run();}finally{test.display.shutdown();}
    }
}
