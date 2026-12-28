package com.sixcast.receiver;

import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import com.sixcast.receiver.core.CarLifeSession;
import com.sixcast.receiver.core.Proto;
import java.util.concurrent.atomic.AtomicInteger;

public final class ProjectionTouchTest {
    public static void main(String[] args)throws Exception {
        ProjectionTouch touch=new ProjectionTouch();
        View view=new View();
        CarLifeSession session=new CarLifeSession();
        AtomicInteger swipes=new AtomicInteger();
        touch.onSwipe(swipes::incrementAndGet);

        SystemClock.now=950;
        touch.event(session,view,event(0,new long[]{950},650));
        require(view.unbufferedRequests==1,"DOWN requests unbuffered Android gesture dispatch");
        SystemClock.now=1000;
        touch.event(session,view,event(2,new long[]{970,980,990,1000},610,520,440,500));
        require(session.samples.size()==4&&swipes.get()==1,"Stale history is omitted, recent points preserve the first swipe");
        int[] expected={650,520,440,500};
        for(int i=0;i<expected.length;i++) {
            Proto.Message wire=Proto.parse(session.samples.get(i).event.encode(1920,720,1920,720));
            require(wire.number(3,-1)==expected[i], "Physical position "+i+" is retained in order");
            if(i>1)require(session.samples.get(i).time-session.samples.get(i-1).time==10_000_000L,
                "Historical sample timestamps keep the actual interval");
        }
        SystemClock.now=1010;
        touch.event(session,view,event(1,new long[]{1010},510));
        require(session.samples.get(4).event.action()==1,"UP stays last");
        require(swipes.get()==1,"History causes only one start-of-swipe marker");
        SystemClock.now=1020;
        touch.event(session,view,event(0,new long[]{1020},120));
        require(view.unbufferedRequests==2,"Next gesture starts cleanly");
        view.width=1280;
        touch.event(session,view,event(2,new long[]{1030},130));
        require(session.samples.get(6).event.action()==3&&session.samples.size()==7,
            "Resize cancels previous coordinates before accepting another real DOWN");
        System.out.println("PASS real ProjectionTouch unbuffered dispatch, bounded historical samples, reversal and cancellation.");
    }

    private static MotionEvent event(int action,long[] times,int... positions) {
        float[][] xs=new float[positions.length][1],ys=new float[positions.length][1];
        for(int i=0;i<positions.length;i++){xs[i][0]=800;ys[i][0]=positions[i];}
        return new MotionEvent(action,0,new int[]{17},times,xs,ys);
    }

    private static void require(boolean ok,String detail){if(!ok)throw new AssertionError(detail);}
}
