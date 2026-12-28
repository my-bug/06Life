/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

import android.content.Context;
import android.content.pm.ResolveInfo;
import com.neusoft.alfus.ExtraUtils;
import java.util.*;

public final class AmapOutputTest implements E01AmapOutput.Queue {
    static final String STANDARD="com.autonavi.amapauto.adapter.internal.AmapAutoBroadcastReceiver";
    static final String RESTORE="amap_restore_receiver";
    final Context app=new Context();
    final List<ResolveInfo> receivers=app.pm.receivers;
    final List<String> sent=ExtraUtils.sent;
    final List<String> logs=new ArrayList<>();
    final TreeMap<Long,Runnable> tasks=new TreeMap<>();
    long clock;
    E01AmapOutput output=new E01AmapOutput(app,app.prefs,logs::add,this);
    public void post(Runnable work,int delay){
        long at=clock+delay;
        while(tasks.containsKey(at))at++;
        tasks.put(at,work);
    }
    long next(){
        long old=clock;
        clock=tasks.firstKey();tasks.remove(clock).run();
        return clock-old;
    }
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    void commands(String expected){
        String actual="";
        for(String s:sent)actual+=s.endsWith(" 0 && echo DONE")?"0":s.endsWith(" 1 && echo DONE")?"1":"?";
        if(!expected.equals(actual))throw new AssertionError(actual+" expected "+expected+" "+logs);
    }
    void run()throws Exception{
        output.update(true);check(tasks.isEmpty());
        E01Hardware.e01=true;
        output.update(false);next();check(ExtraUtils.calls==0);
        output.update(true);next();commands("");
        receivers.add(new ResolveInfo("demo.Other"));
        receivers.add(new ResolveInfo("demo.Third"));
        check(next()==30000);commands("");
        receivers.add(new ResolveInfo(STANDARD));
        ExtraUtils.onSend=()->check(STANDARD.equals(app.prefs.getString(RESTORE,null)));
        next();commands("0");check(sent.get(0).contains("/.adapter.internal.AmapAutoBroadcastReceiver'"));
        output.update(true);check(next()==30000);commands("0");
        ExtraUtils.publisher="truncated";next();commands("0");
        ExtraUtils.publisher="33:999\nEND";next();commands("0");
        ExtraUtils.publisher="33:1001\nEND";next();commands("00");
        ExtraUtils.publisher="END";next();commands("00");
        ExtraUtils.publisher="34:1002\nEND";next();commands("000");
        receivers.remove(2);
        ExtraUtils.publisher="41:1003\nEND";next();commands("000");
        receivers.remove(1);
        output.update(false);next();commands("000");check(app.prefs.contains(RESTORE));
        receivers.add(new ResolveInfo(STANDARD));
        check(next()==3000);commands("0001");check(!app.prefs.contains(RESTORE));
        next();check(tasks.isEmpty());
        // A disconnect during the original request must still restore.
        ExtraUtils.onSend=()->output.update(false);
        output.update(true);next();next();commands("000101");
        ExtraUtils.onSend=null;
        sent.clear();
        receivers.clear();
        ResolveInfo hidden=new ResolveInfo(STANDARD);hidden.activityInfo.exported=false;receivers.add(hidden);
        ResolveInfo disabled=new ResolveInfo("demo.Bad");disabled.activityInfo.applicationInfo.enabled=false;receivers.add(disabled);
        ResolveInfo other=new ResolveInfo(STANDARD);other.activityInfo.packageName="another";receivers.add(other);
        receivers.add(new ResolveInfo("foo.Receiver'"));receivers.add(new ResolveInfo("demo.Other"));
        app.prefs.writable=false;output.update(true);next();commands("");
        app.prefs.writable=true;ExtraUtils.uid="2000";next();commands("");
        ExtraUtils.uid="0";
        String ok=ExtraUtils.ack;ExtraUtils.ack="Broadcast completed: result=0";
        next();commands("0");check(sent.get(0).contains("/demo.Other'")&&app.prefs.contains(RESTORE));
        ExtraUtils.ack=ok;next();commands("010");
        // Simulate process death and cold start with an outstanding restore.
        tasks.clear();output=new E01AmapOutput(app,app.prefs,logs::add,this);
        ExtraUtils.fail=true;output.update(false);next();commands("010");check(app.prefs.contains(RESTORE));
        ExtraUtils.fail=false;next();commands("0101");check(!app.prefs.contains(RESTORE));
        output.update(true);output.update(false);next();next();commands("0101");
        check(tasks.isEmpty());
        System.out.println("PASS E01 Amap discovery, ownership, journal, cold start, PID reuse, late disconnect, ACK and restore retries");
    }
    public static void main(String[] args)throws Exception{new AmapOutputTest().run();}
}
