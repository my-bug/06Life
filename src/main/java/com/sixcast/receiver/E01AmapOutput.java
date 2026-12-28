/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.ResolveInfo;
import java.util.HashSet;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** One worker per application, independent of Activity, Surface and route publisher lifetimes. */
final class E01AmapOutput {
    interface Queue {void post(Runnable work,int delay);}
    private static E01AmapOutput shared;
    static synchronized E01AmapOutput get(Context app,SharedPreferences prefs,E01RouteCard.Log log){
        if(shared==null){
            ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor(r->{
                Thread t=new Thread(r,"06Life-Amap");t.setDaemon(true);return t;
            });
            shared=new E01AmapOutput(app,prefs,log,(work,delay)->worker.schedule(work,delay,TimeUnit.MILLISECONDS));
        }
        return shared;
    }
    private static final String RESTORE="amap_restore_receiver";
    private static final int CHECK=30000;
    private final Context app;
    private final SharedPreferences prefs;
    private final E01RouteCard.Log log;
    private final Queue queue;
    private volatile int revision;
    private boolean requested;
    // Everything below belongs to the worker. A new connection must settle previous writes first.
    private int pausedAt=-1,failures;
    private String pending,identity,last="";
    E01AmapOutput(Context app,SharedPreferences prefs,E01RouteCard.Log log,Queue queue){
        this.app=app;this.prefs=prefs;this.log=log;this.queue=queue;
    }
    synchronized void update(boolean active){
        if(!E01Hardware.supported()||(revision!=0&&active==requested))return;
        requested=active;
        int token=++revision;
        queue.post(()->{failures=0;reconcile(token,active);},0);
    }
    private String resolve(){
        String pkg=E01NavigationService.MAP;
        String standard=pkg+".adapter.internal.AmapAutoBroadcastReceiver";
        HashSet<String> matches=new HashSet<>();
        Intent filter=new Intent(E01NavigationService.ACTION).setPackage(pkg);
        for(ResolveInfo entry:app.getPackageManager().queryBroadcastReceivers(filter,0)){
            ActivityInfo r=entry==null?null:entry.activityInfo;
            if(r==null||!pkg.equals(r.packageName)||!r.exported||!r.enabled
                ||r.applicationInfo==null||!r.applicationInfo.enabled||!E01NavigationService.validReceiver(r.name))continue;
            if(standard.equals(r.name))return standard;
            matches.add(r.name);
        }
        return matches.size()==1?matches.iterator().next():null;
    }
    private void note(String value){
        if(!value.equals(last))log.write("原车高德 · "+value);
        last=value;
    }
    private void later(int token,boolean active,int delay){
        if(token==revision)queue.post(()->reconcile(token,active),delay);
    }
    private void reconcile(int token,boolean active){
        if(token!=revision)return;
        String phase="读取恢复记录";
        try{
            if(pausedAt==token){
                phase="核对进程";
                String now=E01NavigationService.publisher();
                if(now==null)note("暂时无法核对进程，保留原请求");
                else if(now.isEmpty())identity=now;
                else if(!now.equals(identity)){
                    phase="重新暂停";
                    if(!pending.equals(resolve()))note("接收器已变化，跳过重新暂停");
                    else if(token==revision&&E01NavigationService.ready()&&token==revision){
                        if(E01NavigationService.output(pending,false)){
                            identity=now;
                            last="";note("检测到高德进程启动，已重新发送暂停请求");
                        }else note("重新暂停未确认");
                    }
                }
                later(token,active,CHECK);
                return;
            }
            if(pending==null)pending=prefs.getString(RESTORE,null);
            if(pending!=null){
                phase="恢复路口输出";
                if(!pending.equals(resolve())||!E01NavigationService.ready()
                    ||!E01NavigationService.output(pending,true)
                    ||!prefs.edit().remove(RESTORE).commit())throw new IllegalStateException();
                pending=null;identity=null;pausedAt=-1;
                note("已发送恢复路口输出请求");
            }
            if(!active||token!=revision)return;
            phase="识别接收器";
            String target=resolve();
            if(target==null){
                note("未找到可唯一识别的接收器，跳过暂停");
                later(token,true,CHECK);return;
            }
            phase="检查原车接口";
            if(!E01NavigationService.ready())throw new IllegalStateException();
            if(token!=revision)return;
            // A missing reply cannot tell us whether delivery occurred. Journal before dispatch.
            phase="保存恢复记录";
            if(!prefs.edit().putString(RESTORE,target).commit()){
                prefs.edit().remove(RESTORE).commit();
                throw new IllegalStateException();
            }
            pending=target;
            if(token!=revision){
                if(prefs.edit().remove(RESTORE).commit())pending=null;
                return;
            }
            phase="暂停路口输出";
            if(!E01NavigationService.output(target,false))throw new IllegalStateException();
            pausedAt=token;failures=0;identity=null;
            note("已发送暂停路口输出请求 · 实际停发需实车核对");
            if(token!=revision)return;
            phase="核对进程";
            identity=E01NavigationService.publisher();
            later(token,true,CHECK);
        }catch(Exception|LinkageError error){
            note(phase+"未确认，将重试");
            int delay=pausedAt==token?CHECK:Math.min(CHECK,3000<<Math.min(4,failures++));
            later(token,active,delay);
        }
    }
}
