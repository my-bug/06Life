/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

import android.app.*;
import android.content.*;
import android.os.*;

/** Keeps an application-owned session alive while a car camera or launcher covers its Activity. */
public final class ProjectionService extends Service {
    private static ProjectionService current;
    private boolean expectedStop;
    static void ensure(Context context) {
        if(current!=null&&!current.expectedStop){refresh();return;}
        try{context.startService(new Intent(context,ProjectionService.class));}
        catch(RuntimeException e){failed(e);}
    }
    private static void failed(Exception e) {
        LifeRuntime runtime=LifeRuntime.peek();
        if(runtime!=null){runtime.addLog("后台会话服务不可用："+e.getClass().getSimpleName());
            runtime.main.post(()->{if(!runtime.disposed)runtime.shutdown();});}
    }
    static void finish(Context context) {
        if(current!=null)current.expectedStop=true;
        context.stopService(new Intent(context,ProjectionService.class));
    }
    static void refresh(){if(current!=null)current.update();}
    public void onCreate() {
        super.onCreate();current=this;
        if(Build.VERSION.SDK_INT>=26)try{
            Class<?> type=Class.forName("android.app.NotificationChannel");
            Object channel=type.getConstructor(String.class,CharSequence.class,int.class).newInstance("06life_projection","手机互联",2);
            NotificationManager.class.getMethod("createNotificationChannel",type).invoke(getSystemService(NOTIFICATION_SERVICE),channel);
        }catch(Exception e){failed(e);}
        update();
    }
    public int onStartCommand(Intent intent,int flags,int id) {
        LifeRuntime runtime=LifeRuntime.peek();
        if(runtime==null){expectedStop=true;stopSelf();return START_NOT_STICKY;}
        if(intent!=null&&"stop".equals(intent.getAction()))runtime.disconnect("已通过通知断开投屏");
        if(!runtime.needsService()){expectedStop=true;stopSelf();}else{expectedStop=false;update();}
        return START_NOT_STICKY;
    }
    private void update() {
        try {
            LifeRuntime runtime=LifeRuntime.peek();
            int flags=PendingIntent.FLAG_UPDATE_CURRENT|(Build.VERSION.SDK_INT>=23?0x04000000:0);
            PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),flags);
            PendingIntent stop=PendingIntent.getService(this,1,new Intent(this,ProjectionService.class).setAction("stop"),flags);
            Notification.Builder builder=new Notification.Builder(this).setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle("06Life 手机互联").setContentText(runtime==null?"正在启动":runtime.title)
                .setOngoing(true).setContentIntent(open).addAction(android.R.drawable.ic_menu_close_clear_cancel,"断开投屏",stop);
            if(Build.VERSION.SDK_INT>=26)Notification.Builder.class.getMethod("setChannelId",String.class).invoke(builder,"06life_projection");
            startForeground(610,builder.build());
        }catch(Exception e){failed(e);}
    }
    public IBinder onBind(Intent intent){return null;}
    public void onDestroy() {
        if(current==this)current=null;
        stopForeground(true);
        LifeRuntime runtime=LifeRuntime.peek();
        if(!expectedStop&&runtime!=null&&runtime.needsService())runtime.shutdown();
        super.onDestroy();
    }
}
