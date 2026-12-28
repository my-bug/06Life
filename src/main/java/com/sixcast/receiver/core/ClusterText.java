/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

/** Serialized on the E01 publisher thread. UI choices and OEM day/night modes are different enums. */
public final class ClusterText {
    public static final int AUTO=0,LIGHT=1,DARK=2;
    public interface Port {
        int savedMode();
        boolean saveMode(int mode);
        int systemMode();
        boolean powered();
        boolean frameReady();
        boolean send(int op,byte[] packet);
        void later(Runnable task,int delay);
        void status(String message);
        long now();
    }
    private final Port port;
    private int original,observed=-1,applied=-1,choice=0,retries;
    private long serial,quietUntil;
    private boolean live,retain;
    public ClusterText(Port port){
        this.port=port;
        int saved=port.savedMode();
        original=saved==0||saved==1?saved:-1;
    }
    public static int dayNight(int key,int state){
        return key!=10019?-1:state==37?0:state==38?1:-1;
    }
    public void newSession(){observed=-1;}
    public void choose(int choice){
        if(this.choice==choice)return;
        this.choice=choice;
        reset();
    }
    public void route(boolean active,boolean retain){
        this.live=active;this.retain=retain;
        applied=-1;
        reset();
    }
    public void observe(int mode){
        if(mode!=0&&mode!=1)return;
        observed=mode;
        if(mode!=applied)applied=-1;
        reconcile(++serial);
    }
    private void reset(){retries=0;quietUntil=0;reconcile(++serial);}
    private void retry(long ticket,String reason){
        if(ticket!=serial)return;
        int delay=retries>=4?30000:1000<<retries++;
        port.status("原厂文字颜色 · "+reason+"，稍后重试");
        quietUntil=port.now()+delay;
        port.later(()->reconcile(ticket),delay);
    }
    private void reconcile(long ticket){
        if(ticket!=serial||!port.powered())return;
        try{
            int target=choice==LIGHT?1:choice==DARK?0:-1;
            if(!retain)target=-1;
            if(target<0&&original<0)return;
            if(target>=0&&(!live||!port.frameReady()))return;
            long gap=quietUntil-port.now();
            if(gap>0){port.later(()->reconcile(ticket),(int)gap);return;}
            int baseline=observed>=0?observed:original;
            if(target>=0){
                if(baseline<0)baseline=port.systemMode();
                if(baseline!=0&&baseline!=1){retry(ticket,"未读到原车日夜状态");return;}
                if(original!=baseline){
                    if(!port.saveMode(baseline)){retry(ticket,"无法保存原车状态");return;}
                    original=baseline;
                }
                if(applied==target||!port.powered()||!port.frameReady())return;
                if(!write(target)){retry(ticket,"设置未受理");return;}
                applied=target;
                quietUntil=port.now()+3000;
                port.status("原厂文字颜色指令已受理 · "+(target==1?"强制浅色":"强制深色"));
            }else{
                if(!write(baseline)){retry(ticket,"恢复未受理");return;}
                if(!port.saveMode(-1)){retry(ticket,"恢复记录清理失败");return;}
                original=applied=-1;
                port.status("原厂文字颜色恢复指令已受理 · "+(baseline==1?"夜间":"白天"));
            }
            retries=0;
        }catch(RuntimeException|LinkageError err){retry(ticket,err.getClass().getSimpleName());}
    }
    private boolean write(int mode){
        return port.powered()&&port.send(0x76b,new byte[]{0x10,(byte)mode});
    }
}
