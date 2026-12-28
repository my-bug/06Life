/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;
import android.content.*;
import com.sixcast.receiver.core.VehiclePolicy;
public final class BootReceiver extends BroadcastReceiver {
    public void onReceive(Context context,Intent intent){if(intent==null)return;LifeRuntime r=LifeRuntime.peek();boolean active=r!=null&&r.active();
        if(!VehiclePolicy.boot(intent.getAction(),context.getSharedPreferences("06cast",0).getBoolean("boot_start",false),active))return;
        LifeLog log=LifeLog.get(context);try{log.add("开机自启：准备打开 06Life");context.startActivity(new Intent(context,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP));}
        catch(RuntimeException e){log.add("开机自启未获系统允许："+e.getClass().getSimpleName());}}
}
