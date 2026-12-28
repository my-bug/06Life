/* SPDX-License-Identifier: Apache-2.0 */
package android.os;
import java.util.*;
public class Handler {
    public Handler(Object looper){}
    private static final Map<Runnable,Long> queue=new HashMap<>();
    public void post(Runnable task){task.run();}
    public void postDelayed(Runnable task,long delay){queue.put(task,SystemClock.now+delay);}
    public void removeCallbacks(Runnable task){queue.remove(task);}
    public static void advance(long ms){
        SystemClock.now+=ms;
        for(Runnable r:new ArrayList<>(queue.keySet())){
            if(queue.containsKey(r)&&queue.get(r)<=SystemClock.now){queue.remove(r);r.run();}
        }
    }
}
