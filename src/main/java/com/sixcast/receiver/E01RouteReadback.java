/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

import android.os.Handler;
import android.os.SystemClock;
import com.sixcast.receiver.core.ClusterEvidence;
import com.sixcast.receiver.core.ClusterEvidence.Result;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** One fixed OEM diagnostic. No external input, raw log files, or polling. UI owns all event state. */
final class E01RouteReadback {
    interface Sink {
        boolean frameReady();
        void confirmedExit(boolean cardEnded);
        void status(String message);
    }
    private static final AtomicBoolean busy=new AtomicBoolean();
    private final Handler ui;
    private final Sink sink;
    private final ExecutorService worker=Executors.newSingleThreadExecutor(r->{
        Thread t=new Thread(r,"06Life-IPK-check");t.setDaemon(true);return t;
    });
    private int ticket;
    private long openedAt,nextCheck,signalAt;
    private boolean nav,cover,enabled;
    E01RouteReadback(Handler ui,Sink sink){this.ui=ui;this.sink=sink;}
    void enabled(boolean value){enabled=value;if(!value)reset();}
    void reset(){ticket++;openedAt=signalAt=nextCheck=0;nav=cover=false;}
    void shutdown(){reset();worker.shutdown();}
    void armed(long at){
        if(!enabled||!sink.frameReady()||at<=0)return;
        openedAt=at;signalAt=0;nav=cover=false;
        final int id=++ticket;
        ui.postDelayed(()->check(id,at,false),750);
    }
    void resumed(){
        ticket++;signalAt=0;nav=cover=false;
    }
    void signal(boolean navigation){
        if(!enabled||openedAt==0||!sink.frameReady()||SystemClock.elapsedRealtime()<nextCheck)return;
        if(navigation)nav=true;else cover=true;
        if(signalAt!=0)return;
        signalAt=System.currentTimeMillis();
        final int id=++ticket;
        ui.postDelayed(()->check(id,signalAt,true),600);
    }
    private void check(int id,long at,boolean exit){
        if(id!=ticket||!enabled||!sink.frameReady())return;
        final long open=openedAt;
        final boolean navigation=nav,album=cover;
        if(!busy.compareAndSet(false,true)){
            if(exit&&System.currentTimeMillis()-at<3300){
                ui.postDelayed(()->check(id,at,true),300);
            }else complete(id,Result.UNAVAILABLE,exit);
            return;
        }
        ui.postDelayed(()->complete(id,Result.UNAVAILABLE,exit),3500);
        worker.execute(()->{
            Result result;
            try{
                String events=E01NavigationService.snapshot();
                result=ClusterEvidence.inspect(events,open,at,System.currentTimeMillis(),navigation,album);
            }catch(Exception|LinkageError rejected){result=Result.UNAVAILABLE;}
            finally{busy.set(false);}
            final Result value=result;
            ui.post(()->complete(id,value,exit));
        });
    }
    private void complete(int id,Result result,boolean exit){
        if(id!=ticket)return;
        ticket++;signalAt=0;nav=cover=false;
        if(!sink.frameReady()||!enabled)return;
        if(exit)nextCheck=SystemClock.elapsedRealtime()+3000;
        switch(result){
            case BOTH: case MODE:
                nextCheck=SystemClock.elapsedRealtime()+15000;
                sink.confirmedExit(result==Result.BOTH);break;
            case MODE_OFF: sink.status("仪表回读 · 导航显示模式已关闭，未确认退出，保留手动恢复");break;
            case SENT: sink.status("仪表回读 · 检测到切屏发送记录，实际画面待确认");break;
            case CLOSED: sink.status("仪表回读 · 检测到明确关闭，不重开");break;
            case UNAVAILABLE: sink.status("仪表回读不可用或结果不完整，保留手动恢复");break;
            default: sink.status(exit?"仪表回读 · 未确认原车退出，不重开":"仪表回读 · 未见本次切屏发送记录");
        }
    }
}
