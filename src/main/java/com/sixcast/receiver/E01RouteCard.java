/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.SystemClock;
import com.sixcast.receiver.core.TurnGuidance;
import java.util.ArrayList;
import java.util.HashMap;

/** One serial publisher for the lifetime of LifeRuntime. Serializes IPK writes with cluster transitions. */
final class E01RouteCard {
    interface Log { void write(String text); }
    private static final String API="com.ecarx.xui.adaptapi.diminteraction.";
    private static final String PACKAGE="com.neusoft.shockwave.instrumentserver";
    private final Context app;
    private final Log log;
    private final HandlerThread thread=new HandlerThread("06Life-TBT");
    final Handler worker;
    private final Runnable publish=this::flush;
    // Silence is normal at a standstill. Rate-limit duplicate updates without expiring the turn.
    private static final long REPEAT_MS=10000;
    interface Direct {boolean send(byte[] body);}
    private Direct direct;
    private boolean directWritten;
    private Connection binding;
    private IBinder remote;
    private TurnGuidance pending,sent;
    private boolean closing,owned,held,projected,neutral;
    private long lastWrite,retryAt;
    private int stopAttempts;

    E01RouteCard(Context app,Log log){
        this.app=app;
        this.log=log;
        thread.start();
        worker=new Handler(thread.getLooper());
    }
    // Select exactly one publisher at the connection boundary.
    void select(Direct output){
        worker.post(()->{
            worker.removeCallbacks(publish);
            if(!clearOwned()){log.write("上次路口卡片清理未确认");detach();}
            pending=null;direct=output;directWritten=false;
        });
    }
    // Worker thread only. Preserve the live turn while the source is switching.
    void hold(boolean value,boolean projecting){
        held=value;projected=projecting;
        if(!held){sent=null;flush();}
    }
    boolean clearOwned(){
        if(owned&&remote!=null&&remote.isBinderAlive()){
            try{write(null);}catch(Exception|LinkageError err){return false;}
        }
        detach();return true;
    }
    void discardTurn(){
        worker.post(()->pending=null);
    }
    void show(TurnGuidance next){
        worker.post(()->{
            if(closing)return;
            pending=next;
            flush();
        });
    }
    void suspendShutdown(){
        closing=true;held=true;pending=null;
        detach();thread.quitSafely();
    }
    void shutdown(){
        worker.post(()->{
            closing=true;held=projected=false;
            pending=null;
            flush();
        });
    }
    private final class Connection implements ServiceConnection {
        public void onServiceConnected(ComponentName name,IBinder binder){
            worker.post(()->{
                if(binding!=this)return;
                remote=binder;sent=null;retryAt=0;
                flush();
            });
        }
        public void onServiceDisconnected(ComponentName name){
            worker.post(()->{
                if(binding!=this)return;
                detach();
                if(pending!=null)retry(2000);
                else if(closing)thread.quitSafely();
            });
        }
    }
    private void detach(){
        if(binding!=null){
            try{app.unbindService(binding);}catch(RuntimeException ignored){}
        }
        directWritten=false;binding=null;remote=null;sent=null;owned=neutral=false;stopAttempts=0;retryAt=0;
    }
    private void retry(long delay){
        retryAt=SystemClock.elapsedRealtime()+delay;
        worker.postDelayed(publish,delay);
    }
    private void flush(){
        worker.removeCallbacks(publish);
        if(held)return;
        final long now=SystemClock.elapsedRealtime();
        if(direct!=null){
            if(closing){thread.quitSafely();return;}
            if(!projected||pending==null&&!directWritten)return;
            if(now<retryAt){worker.postDelayed(publish,retryAt-now);return;}
            if(pending!=null&&throttled(now))return;
            if(pending!=null)directWritten=true;
            for(byte[] field:fields(pending,sent)){
                if(!direct.send(field)){sent=null;retry(2000);return;}
            }
            if(sent==null&&pending!=null)log.write("已通过仪表投屏通道提交路口指引");
            directWritten=pending!=null;sent=pending;lastWrite=now;
            return;
        }
        if(pending==null){
            if(owned&&remote!=null&&remote.isBinderAlive()){
                if(projected&&neutral)return;
                try{
                    write(null);
                    // Keep the Binder until the channel is released. End the turn without
                    // ending navigation mode, then send a real stop on the final release.
                    if(projected){sent=null;neutral=true;stopAttempts=0;return;}
                }
                catch(Exception|LinkageError err){
                    if(++stopAttempts==1){retry(600);return;}
                    log.write("原厂路口卡片清理未确认");
                }
            }
            detach();
            if(closing)thread.quitSafely();
            return;
        }
        if(now<retryAt){worker.postDelayed(publish,retryAt-now);return;}
        if(remote==null){
            if(binding!=null)detach();
            Connection candidate=new Connection();
            String service=API+"NaviService";
            try{
                if(app.bindService(new Intent(service).setClassName(PACKAGE,service),candidate,Context.BIND_AUTO_CREATE)){
                    binding=candidate;
                    retry(5000);
                    return;
                }
            }catch(RuntimeException ex){ /* Not supported on this firmware. */ }
            log.write("原厂仪表服务不可用");
            retry(10000);
            return;
        }
        if(throttled(now))return;
        try{
            neutral=false;write(pending);
            if(sent==null)log.write("已向原厂仪表服务提交路口指引");
            sent=pending;lastWrite=now;stopAttempts=0;
        }catch(Exception|LinkageError err){
            sent=null;
            log.write("路口指引提交失败 "+err.getClass().getSimpleName());
            retry(5000);
        }
    }

    private boolean throttled(long now){
        if(!pending.sameTurn(sent))return false;
        long gap=now-lastWrite;
        if(pending.nextMeters==sent.nextMeters&&gap<REPEAT_MS)return true;
        if(gap>=500)return false;
        worker.postDelayed(publish,500-gap);
        return true;
    }
    // 0x10030 carries no destination totals. Update only the turn, never change display mode.
    static ArrayList<byte[]> fields(TurnGuidance next,TurnGuidance previous){
        ArrayList<byte[]> result=new ArrayList<>();
        int icon=next==null?0:next.icon;
        int code=icon>=101&&icon<=110?icon-100:icon==111?35:icon==112?36:icon==115?23:0;
        if(next==null||previous==null||icon!=previous.icon)result.add(new byte[]{7,(byte)code});
        long meters=next==null?0:next.nextMeters;
        if(next==null||previous==null||meters!=previous.nextMeters){
            boolean near=meters<1000;
            if(next==null||previous==null||near!=(previous.nextMeters<1000))
                result.add(new byte[]{10,(byte)(near?1:0)});
            long tenths=near?meters*10:(meters+50)/100;
            result.add(new byte[]{11,(byte)(tenths>>8),(byte)tenths});
        }
        if(next!=null)result.add(new byte[]{15,0});
        if(next!=null&&previous!=null&&next.road.equals(previous.road))return result;
        // TurnGuidance already bounds the road to 40 whole UTF-16 code units.
        String road=next==null||next.road.isEmpty()?" ":next.road;
        byte[] data=road.getBytes(java.nio.charset.StandardCharsets.UTF_16LE);
        result.add(new byte[]{13,(byte)road.length()});
        int count=(data.length+19)/20;
        for(int i=0;i<count;i++){
            int size=Math.min(20,data.length-i*20);
            byte[] part=new byte[size+3];
            part[0]=14;part[1]=(byte)size;part[2]=(byte)(16*count+i+1);
            System.arraycopy(data,i*20,part,3,size);
            result.add(part);
        }
        return result;
    }

    private void write(TurnGuidance turn)throws Exception{
        String service=API+"INaviTransListener";
        if(!service.equals(remote.getInterfaceDescriptor()))throw new IllegalStateException();
        ClassLoader loader=app.getClassLoader();
        Class<?> model=Class.forName(API+"NaviInfoModel",true,loader);
        Class<?> stub=Class.forName(service+"$Stub",true,loader);
        Object target=stub.getMethod("asInterface",IBinder.class).invoke(null,remote);
        Object value=model.getConstructor().newInstance();
        boolean active=turn!=null;
        model.getMethod("setNavigationInfo",int.class,long.class,long.class,long.class,String.class,int.class,int.class)
            .invoke(value,active?turn.icon:0,0L,active?turn.nextMeters:0L,0L,active?turn.road:"",(active||projected)?1:0,0);
        model.getMethod("setAreaInfo",int.class,String.class,int.class,int.class).invoke(value,-1,"",-1,-1);
        // 0x10030 carries no lane row. Clear any row from a previous junction.
        model.getMethod("setLaneInfo",ArrayList.class,HashMap.class,int.class)
            .invoke(value,new ArrayList<Integer>(),new HashMap<Integer,Integer>(),0);
        java.lang.reflect.Method update=Class.forName(service,true,loader).getMethod("updateNavigationInfo",model);
        if(active)owned=true;
        update.invoke(target,value);
    }
}
