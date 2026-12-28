/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

/** All actions run on the route publisher queue. Never block the queue for the settling interval. */
public final class ClusterChannel {
    public interface Port {
        boolean send(int opcode,byte[] body);
        boolean frameReady();
        void opened();
        boolean album(boolean visible);
        void holdCard(boolean hold,boolean projected);
        boolean clearCard();
        void later(Runnable action,int ms);
        void status(String text);
    }
    private final Port io;
    private volatile long revision,exitRevision;
    private long serial;
    private boolean map,source,album,card,repair,initialized;
    private static final byte[][] START={
        {7,1},{8,0},{9,0,0},{10,1},{11,0,0},{12,0,0},{13,6},
        {14,12,17,'0',0,'6',0,'L',0,'i',0,'f',0,'e',0}
    };
    private static final byte[][] STOP={
        {7,0},{8,0},{9,0,0},{10,1},{11,0,0},{12,0,0},
        {15,1},{13,1},{14,2,17,32,0},{6,0}
    };
    public ClusterChannel(Port io){this.io=io;}
    private static byte[] mode(int target,int state){
        byte[] body=new byte[25];body[0]=(byte)target;body[1]=(byte)state;return body;
    }
    /** A visible window can prepare the source. The physical switch also requires a full local frame. */
    public Runnable request(boolean powered,boolean visible,Runnable finished){
        return request(powered,visible,finished,false);
    }
    public Runnable request(boolean powered,boolean visible,Runnable finished,boolean manual){
        final long id=++revision;
        return ()->{
            if(id!=revision)return;
            serial=id;
            io.holdCard(true,false);
            if(!powered){initialized=false;return;}
            repair=manual&&initialized;
            if(!repair)initialized=false;
            if(visible)prepare(id,0);
            else release(id,0,finished);
        };
    }
    private boolean current(long id){return id==revision&&serial==id;}
    private boolean send(long id,int op,byte[] body){return current(id)&&io.send(op,body);}
    // A driver gesture withdrawing the map cancels in-flight retries without reissuing a close.
    public Runnable withdraw(){
        final long id=++revision;
        return ()->{
            if(id!=revision)return;
            serial=id;
            map=false;
            io.holdCard(false,source);
        };
    }
    // A verified external exit is repaired without closing the route or disturbing the video session.
    public void cancelExit(){++exitRevision;}
    public Runnable externalExit(boolean ended){
        final long id=revision,check=++exitRevision;
        return ()->repairExit(id,check,ended,false,0);
    }
    private boolean repairable(long id,long check){
        return current(id)&&check==exitRevision&&map&&initialized&&io.frameReady();
    }
    private void repairExit(long id,long check,boolean ended,boolean opening,int attempt){
        if(!repairable(id,check))return;
        boolean ok=true;
        if(opening)ok=send(id,0x75d,mode(0x4a,1));
        else{
            if(ended){
                ok=send(id,0x76b,new byte[]{15,0});
                if(ok&&repairable(id,check))ok=send(id,0x76b,new byte[]{6,1});
            }
            if(ok&&repairable(id,check))ok=send(id,0x76c,mode(1,1));
            if(ok&&ended&&repairable(id,check))io.holdCard(false,true);
            if(ok&&repairable(id,check))ok=io.album(false);
        }
        if(!repairable(id,check))return;
        if(!ok){
            if(attempt==0)io.later(()->repairExit(id,check,ended,opening,1),500);
            else io.status("原车退出后的恢复未受理 · 已停止本轮重试");
        }else if(!opening)io.later(()->repairExit(id,check,ended,true,0),1000);
        else{
            io.status("仪表自动恢复指令已受理");
            io.opened();
        }
    }
    private void prepare(long id,int attempt){
        if(!current(id))return;
        source=true;
        // Submit the complete ordered group, including when a previous field was rejected.
        boolean ok=send(id,0x76b,new byte[]{15,0});
        ok&=send(id,0x76b,new byte[]{6,1});
        ok&=send(id,0x76c,mode(1,1));
        // During a requested repair, preserve the live IPK turn.
        if(!repair)for(byte[] entry:START)ok&=send(id,0x76b,entry);
        if(ok&&current(id)){album=true;ok=io.album(false);}
        if(!current(id))return;
        if(!ok){retry(id,attempt,false);return;}
        initialized=true;
        // Allow a pending real IPK turn to replace the bootstrap marker during the settling interval.
        io.holdCard(false,true);
        io.status("仪表来源已就绪 · 至少等待 1000 ms 和副屏首帧");
        io.later(()->open(id,0),1000);
    }
    private void open(long id,int attempt){
        if(!current(id))return;
        if(!io.frameReady()){
            // Window owner has a separate first-draw watchdog and cancels this generation on loss.
            io.later(()->open(id,attempt),100);
            return;
        }
        map=true;
        if(!send(id,0x75d,mode(0x4a,1))){retry(id,attempt,true);return;}
        if(!current(id))return;
        io.status("仪表开启指令已受理 · 请核对实屏");
        io.opened();
    }
    private void retry(long id,int attempt,boolean opening){
        if(!current(id))return;
        int delay=attempt>=4?30000:500<<attempt;
        if(!opening)io.holdCard(false,false);
        io.status((opening?"仪表切屏":"仪表初始化")+"未受理 · "+delay+" ms 后重试");
        io.later(()->{
            if(!current(id))return;
            int next=Math.min(4,attempt+1);
            if(opening)open(id,next);
            else{io.holdCard(true,false);prepare(id,next);}
        },delay);
    }
    private void release(long id,int attempt,Runnable finished){
        if(!current(id))return;
        if(map&&send(id,0x75d,mode(0x4a,2))){
            map=false;io.status("仪表关闭指令已受理");
        }
        if(!current(id))return;
        if(source||card)card=!io.clearCard();
        if(source){
            boolean ok=true;
            for(byte[] entry:STOP)ok=send(id,0x76b,entry)&&ok;
            if(send(id,0x76c,mode(1,0))&&ok)source=false;
        }
        if(!current(id))return;
        if(album&&io.album(true))album=false;
        if(!current(id))return;
        if(map||source||album||card){
            if(attempt<2){io.later(()->release(id,attempt+1,finished),600);return;}
            io.status("仪表复位未确认，请检查原车显示");
        }
        io.holdCard(false,false);
        if(finished!=null)finished.run();
    }
}
