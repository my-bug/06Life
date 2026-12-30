/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

import android.content.ComponentCallbacks2;
import android.content.res.Configuration;
import android.os.Handler;
import android.os.SystemClock;
import android.view.Surface;
import android.view.View;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** UI-thread checks on our own E01 presentation. A valid Surface does not imply panel visibility. */
final class E01Output implements ComponentCallbacks2,Runnable {
    interface Sink {
        void status(String line);
        void replaceSurface(ShanhaiView owner);
    }
    private final Handler ui;
    private final Sink sink;
    private ShanhaiView owner;
    private Method root;
    private Field surface;
    private boolean unavailable,hidden,waiting,reported;
    private long lastDraw,restoreAfter,probeAfter;
    private int bad,slow,level;
    private static final int PERIOD=3000;

    E01Output(Handler ui,Sink sink){this.ui=ui;this.sink=sink;}

    // The API 22 ViewRootImpl field is optional. Never hold or release the window's Surface.
    int surface(View v){
        if(unavailable)return -1;
        try{
            if(root==null){
                root=View.class.getDeclaredMethod("getViewRootImpl");
                root.setAccessible(true);
            }
            Object host=root.invoke(v);
            if(host==null)return -1;
            if(surface==null){
                for(Class<?> type=host.getClass();type!=null;type=type.getSuperclass()){
                    try{surface=type.getDeclaredField("mSurface");break;}
                    catch(NoSuchFieldException inherited){ /* Try the base ViewRootImpl. */ }
                }
                if(surface==null){unavailable=true;return -1;}
                surface.setAccessible(true);
            }
            Surface s=(Surface)surface.get(host);
            return s==null?-1:s.isValid()?1:0;
        }catch(Exception|LinkageError unsupported){unavailable=true;return -1;}
    }
    static boolean visible(View v){
        return v.isAttachedToWindow()&&v.getWindowVisibility()==View.VISIBLE&&v.isShown();
    }
    private static long free(){
        Runtime r=Runtime.getRuntime();
        return (r.maxMemory()-r.totalMemory()+r.freeMemory())/(1024*1024);
    }
    String describe(ShanhaiView v){
        int s=surface(v);
        return v.getWidth()+"×"+v.getHeight()+" · 附着="+v.isAttachedToWindow()
            +" · 可见="+visible(v)+" · Surface="+(s<0?"未知":s==1?"有效":"无效")
            +" · 本地绘制="+v.draws+" · 堆余量="+free()+" MiB";
    }
    void attach(ShanhaiView v){
        stop();
        owner=v;
        if(free()<=8)pressure(2,"堆余量不足");
        else if(free()<=16)pressure(1,"堆余量偏低");
        v.quality(level);
    }
    void watch(){
        if(owner==null)return;
        ui.removeCallbacks(this);
        lastDraw=owner.draws;
        probeAfter=SystemClock.elapsedRealtime()+15000;
        ui.postDelayed(this,PERIOD);
    }
    void stop(){
        ui.removeCallbacks(this);
        owner=null;
        bad=slow=0;
        waiting=hidden=reported=false;
    }
    @Override public void run(){
        ShanhaiView v=owner;
        if(v==null)return;
        ui.postDelayed(this,PERIOD);
        long now=SystemClock.elapsedRealtime();
        if(!visible(v)){
            if(!hidden)sink.status("仪表窗口不可见 · 暂停画面核对，保留原车显示");
            hidden=true;waiting=false;bad=slow=0;
            return;
        }
        if(hidden){hidden=false;v.invalidate();probeAfter=now+PERIOD;}
        if(surface(v)==0){
            if(++bad==1){
                sink.status("仪表 Surface 无效 · 请求重新布局 · "+describe(v));
                v.requestLayout();v.invalidate();
            }else if(bad==2)sink.replaceSurface(v);
            return;
        }
        if(bad>0)sink.status("仪表 Surface 重新可用 · "+describe(v));
        bad=0;
        if(v.draws!=lastDraw){
            if(reported)sink.status("仪表本地绘制恢复 · "+describe(v));
            waiting=reported=false;
            lastDraw=v.draws;
            probeAfter=now+15000;
        }else if(waiting&&!reported){
            reported=true;
            sink.status("仪表重绘未响应 · 保留导航来源，重新布局 · "+describe(v));
            v.requestLayout();v.invalidate();
        }else if(!waiting&&(v.animating()||now>=probeAfter)){
            // A static theme may legitimately have no changes. Ask it to draw once first.
            waiting=true;v.invalidate();
        }
        boolean lag=v.takeLag();
        slow=lag?slow+1:0;
        long headroom=free();
        if(v.decodeFailed())pressure(2,"动画解码异常");
        else if(headroom<=8)pressure(2,"堆余量不足");
        else if(headroom<=16)pressure(1,"堆余量偏低");
        else if(slow>=2){
            pressure(Math.min(2,level+1),"连续绘制延迟");
            slow=0;
        }else if(level>0&&!lag&&!waiting&&headroom>=24&&now>=restoreAfter){
            change(level-1,"负载回落");
            restoreAfter=now+15000;
        }
    }
    private void pressure(int requested,String reason){
        restoreAfter=SystemClock.elapsedRealtime()+15000;
        if(requested>level)change(requested,reason);
    }
    private void change(int next,String reason){
        level=next;
        if(owner!=null)owner.quality(level);
        sink.status("仪表动画 · "+(level==2?"静态背景":level==1?"降低刷新":"正常刷新")
            +" · "+reason+" · 堆余量="+free()+" MiB");
    }
    @Override public void onTrimMemory(int n){
        if(n>=TRIM_MEMORY_RUNNING_CRITICAL&&n!=TRIM_MEMORY_UI_HIDDEN)pressure(2,"系统内存紧张");
        else if(n>=TRIM_MEMORY_RUNNING_LOW&&n<TRIM_MEMORY_RUNNING_CRITICAL)pressure(1,"系统内存偏低");
    }
    @Override public void onLowMemory(){pressure(2,"系统内存不足");}
    @Override public void onConfigurationChanged(Configuration c){}
}
