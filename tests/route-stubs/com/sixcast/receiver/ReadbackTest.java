/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;
import android.os.Handler;
import com.neusoft.alfus.ExtraUtils;
import java.util.concurrent.*;
public final class ReadbackTest implements E01RouteReadback.Sink {
    final BlockingQueue<String> results=new LinkedBlockingQueue<>();
    public boolean frameReady(){return true;}
    public void confirmedExit(boolean ended){results.add(ended?"both":"mode");}
    public void status(String message){results.add(message);}
    static void check(boolean value){if(!value)throw new AssertionError();}
    String next()throws Exception{return results.poll(3,TimeUnit.SECONDS);}
    public static void main(String[] args)throws Exception{new ReadbackTest().run();}
    void run()throws Exception{
        E01Hardware.e01=true;
        E01RouteReadback monitor=new E01RouteReadback(new Handler(null),this);
        try{
            monitor.enabled(true);monitor.armed(System.currentTimeMillis());
            Handler.advance(749);check(ExtraUtils.calls==0);
            Handler.advance(1);check(next().contains("切屏发送记录"));
            monitor.signal(true);monitor.resumed();Handler.advance(1000);check(ExtraUtils.calls==1);
            monitor.signal(true);monitor.signal(true);Handler.advance(600);check("mode".equals(next()));
            monitor.signal(true);Handler.advance(1000);check(ExtraUtils.calls==2);
            Handler.advance(16000);ExtraUtils.fail=true;
            monitor.signal(true);Handler.advance(600);check(next().contains("不可用"));
            monitor.enabled(false);monitor.signal(true);Handler.advance(10000);
            check(ExtraUtils.calls==3&&results.isEmpty());
            System.out.println("PASS E01 fixed readback, cancellation, confirmation, coalescing, cooldown and refusal");
        }finally{monitor.shutdown();}
    }
}
