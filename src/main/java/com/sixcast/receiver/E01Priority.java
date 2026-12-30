/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

import android.content.Intent;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Read-only E01 indications. Never take over a parking camera, radar or emergency call. */
final class E01Priority {
    static final String RADAR="com.neusoft.radarDefanceView",ECALL="com.neusoft.ecallForThreeFinger";
    private volatile boolean radar,emergency,camera;
    private volatile Object listener;
    private Object manager;
    private Method unregister;

    boolean busy(){return radar||emergency||camera;}
    void event(Intent intent){
        if(RADAR.equals(intent.getAction())){
            int state=intent.getIntExtra("state",-1);
            if(state>=0)radar=state==1;
        }else if(ECALL.equals(intent.getAction())&&"ECall".equals(intent.getStringExtra("CallType"))){
            String state=intent.getStringExtra("CallStatus");
            if("call data sending".equals(state)||"incoming call".equals(state))emergency=true;
            else if("call end".equals(state)||"call failed".equals(state))emergency=false;
        }
    }
    private synchronized void sample(Object token,byte[] data){
        if(token!=listener||data==null||data.length==0)return;
        int state=data[0]&255;
        if(state>=6&&state<=11)camera=true;
        else if(state>=1&&state<=5)camera=false;
    }
    // Vendor calls must not block the main thread, the TBT publisher or bitmap decoding.
    private final ThreadPoolExecutor worker=new ThreadPoolExecutor(0,1,3,TimeUnit.SECONDS,
            new LinkedBlockingQueue<Runnable>(),r->new Thread(r,"06Life-RVC"));
    private volatile int generation;
    void watch(boolean start,Runnable unavailable){
        int ticket=++generation;
        worker.execute(()->{
            if(start&&ticket!=generation)return;
            if(!connect(start)&&ticket==generation)unavailable.run();
        });
    }
    void shutdown(){worker.shutdown();}
    private boolean connect(boolean start){
        if(!start){
            Object old=listener;
            synchronized(this){listener=null;camera=false;}
            try{if(old!=null)unregister.invoke(manager,0,3,old);}
            catch(Exception|LinkageError ignored){}
            manager=null;unregister=null;
            return true;
        }
        try{
            Class<?> api=Class.forName("com.neusoft.alfus.RvcManager");
            Class<?> callback=Class.forName("com.neusoft.alfus.RvcManager$OnRvcListener");
            manager=api.getMethod("getInstance").invoke(null);
            unregister=api.getMethod("unregisterListener",int.class,int.class,callback);
            listener=Proxy.newProxyInstance(callback.getClassLoader(),new Class<?>[]{callback},(proxy,method,args)->{
                String name=method.getName();
                if("hashCode".equals(name))return System.identityHashCode(proxy);
                if("equals".equals(name))return args!=null&&args.length==1&&args[0]==proxy;
                if("toString".equals(name))return "06Life RVC";
                if("onCallback".equals(name)&&args!=null&&args.length==3&&args[2] instanceof byte[])
                    sample(proxy,(byte[])args[2]);
                return null;
            });
            api.getMethod("registerListener",int.class,int.class,callback).invoke(manager,0,3,listener);
            byte[] current=(byte[])api.getMethod("getMessage",int.class,int.class,byte[].class)
                    .invoke(manager,0,1,new byte[255]);
            if(current==null||current.length==0)return false;
            sample(listener,current);
            return true;
        }catch(Exception|LinkageError unavailable){return false;}
    }
    void resetEvents(){radar=emergency=false;}
}
