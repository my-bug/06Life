/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;
import android.content.*;
import android.os.*;
import android.net.wifi.*;
import com.sixcast.receiver.core.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
/** Reads the car-owned Bluetooth service and observed key feed; never installs an OEM component. */
final class E01Hardware implements AutoCloseable {
    interface Listener {void state(String text,boolean call);void log(String text);boolean key(int key,int source);}
    static boolean supported(){return VehiclePolicy.e01(Build.VERSION.SDK_INT,Build.MODEL,Build.DEVICE);}
    private final Context context;private final Listener listener;private final Handler main=new Handler(Looper.getMainLooper());
    private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"06Life-car");t.setDaemon(true);return t;});
    private final WheelInput keys=new WheelInput();private volatile boolean closed;private volatile Object hfp;
    private long lastHotspotRequest = -10_000L;
    private Method asInterface;private boolean bound,voiceRegistered;private Object rpc,callback,input,inputCallback;private Class<?> rpcClass,rpcListener,inputClass,inputListener;
    private String last="";private long nextBind;private boolean sdkDown;private long sdkPressedAt;private boolean lastCall;
    private final ServiceConnection connection=new ServiceConnection(){public void onServiceConnected(ComponentName n,IBinder b){try{if(!closed)hfp=asInterface.invoke(null,b);}catch(Exception e){listener.log("原车蓝牙接口未就绪");}}public void onServiceDisconnected(ComponentName n){hfp=null;}};
    private final BroadcastReceiver voice=new BroadcastReceiver(){public void onReceive(Context c,Intent i){if(!closed && isOrderedBroadcast() && !isInitialStickyBroadcast()
        && i.getIntExtra("ecarx.extra.ECARX_KEY_EVENT_TYPE",-1)==200231 && i.getIntExtra("ecarx.extra.ECARX_KEY_ACTION_TYPE",-1)==0 && listener.key(WheelInput.VOICE,3))abortBroadcast();}};
    E01Hardware(Context c,Listener l){context=c.getApplicationContext();listener=l;}
    void start(){if(!supported())return;worker.execute(this::registerKeys);worker.scheduleWithFixedDelay(this::poll,0,2,TimeUnit.SECONDS);
        IntentFilter f=new IntentFilter("ecarx.intent.action.ECARX_KEY_RVOICEASSIST_EVENT");f.addCategory(Intent.CATEGORY_DEFAULT);f.setPriority(1000);
        try{context.registerReceiver(voice,f);voiceRegistered=true;}catch(RuntimeException e){listener.log("原车语音键不可用："+e.getClass().getSimpleName());}}
    private void bind(){if(bound||closed||SystemClock.elapsedRealtime()<nextBind)return;nextBind=SystemClock.elapsedRealtime()+5000;
        try{ClassLoader loader=context.createPackageContext("com.nforetek.bt",Context.CONTEXT_INCLUDE_CODE|Context.CONTEXT_IGNORE_SECURITY).getClassLoader();
            asInterface=Class.forName("com.nforetek.bt.aidl.INfCommandHfp$Stub",true,loader).getMethod("asInterface",IBinder.class);
            bound=context.bindService(new Intent().setComponent(new ComponentName("com.nforetek.bt","com.nforetek.bt.service.NfServiceHfp")),connection,Context.BIND_AUTO_CREATE);
        }catch(Exception|LinkageError e){state("原车蓝牙接口不可用，请在原车设置连接手机",false);}}
    private Object call(Object service,String method)throws Exception{Method m=service.getClass().getMethod(method);m.setAccessible(true);return m.invoke(service);}
    private void poll(){if(closed)return;bind();Object service=hfp;if(service==null){state("等待原车蓝牙服务",false);return;}
        try{boolean connected=Boolean.TRUE.equals(call(service,"isHfpConnected"));boolean active=false;
            if(connected){active=Integer.valueOf(140).equals(call(service,"getHfpAudioConnectionState"));Object list=call(service,"getHfpCallList");if(list instanceof List)for(Object entry:(List<?>)list){if(entry!=null){Object state=call(entry,"getState");if(state instanceof Integer&&VehiclePolicy.liveCall((Integer)state))active=true;}}}
            state(connected?(active?"原车电话正在使用，投屏音频暂避让":"原车蓝牙已连接，免提通话保持") :"请在原车蓝牙中连接来源手机",active);
        }catch(Exception e){state("原车蓝牙状态读取失败："+e.getClass().getSimpleName(),false);}}
    private void state(String text,boolean call){if(closed)return;if(!text.equals(last)||call!=lastCall){last=text;lastCall=call;main.post(()->{if(!closed)listener.state(text,call);});}}
    private Object invokeKey(Object proxy,Method method,Object[] args){
        String n=method.getName();if("hashCode".equals(n))return System.identityHashCode(proxy);if("equals".equals(n))return args!=null&&args.length==1&&proxy==args[0];if("toString".equals(n))return "06Life keys";
        if(closed)return method.getReturnType()==boolean.class?false:null;
        if("onCallback".equals(n)&&args!=null&&args.length==2&&args[0] instanceof Integer&&args[1] instanceof byte[]){int key;synchronized(keys){key=keys.packet((Integer)args[0],(byte[])args[1],SystemClock.elapsedRealtime());}if(key>=0)listener.key(key,1);}
        if(("onKeyPressed".equals(n)||"onKeyReleased".equals(n))&&args!=null&&args.length==1&&Integer.valueOf(85).equals(args[0])){
            long now=SystemClock.elapsedRealtime();boolean shortPress=false;
            synchronized(keys){if("onKeyPressed".equals(n)){if(!sdkDown){sdkDown=true;sdkPressedAt=now;}return true;}
                shortPress=sdkDown&&now-sdkPressedAt>=0&&now-sdkPressedAt<800;sdkDown=false;}
            return shortPress&&listener.key(WheelInput.PLAY,2);}
        return method.getReturnType()==boolean.class?false:null;
    }
    private void registerKeys(){try{
        rpcClass=Class.forName("com.neusoft.alfus.RpcManager");rpcListener=Class.forName("com.neusoft.alfus.RpcManager$OnRpcListener");rpc=rpcClass.getMethod("getInstance").invoke(null);
        callback=Proxy.newProxyInstance(rpcListener.getClassLoader(),new Class<?>[]{rpcListener},this::invokeKey);
        if(!closed){rpcClass.getMethod("registerListener",int.class,byte.class,rpcListener).invoke(rpc,0x72c,(byte)4,callback);listener.log("原车方向盘按键监听已就绪");}
        }catch(Exception|LinkageError e){listener.log("原车按键接口不可用，保留标准媒体按键："+e.getClass().getSimpleName());}}
    void interceptPlay(boolean enable){if(closed)return;worker.execute(()->{releaseInput();if(!enable||closed)return;try{
        inputClass=Class.forName("com.ecarx.xui.adaptapi.input.Input");inputListener=Class.forName("com.ecarx.xui.adaptapi.input.IKeyCallback");input=inputClass.getMethod("create",Context.class).invoke(null,context);
        if(input==null){listener.log("原车按键拦截未获授权，使用已有按键监听");return;}
        inputCallback=Proxy.newProxyInstance(inputListener.getClassLoader(),new Class<?>[]{inputListener},this::invokeKey);
        Object accepted=inputClass.getMethod("requestKeysInterception",int[].class,inputListener).invoke(input,new int[]{85},inputCallback);
        boolean granted=false;if(accepted instanceof int[])for(int key:(int[])accepted)if(key==85)granted=true;
        listener.log(granted?"已申请原车播放键映射":"原车播放键拦截未接受");if(!granted)releaseInput();
        }catch(Exception|LinkageError e){releaseInput();listener.log("播放键拦截不可用："+e.getClass().getSimpleName());}});}
    private void releaseInput(){synchronized(keys){sdkDown=false;}Object old=input,cb=inputCallback;input=null;inputCallback=null;if(old==null)return;
        try{if(cb!=null)inputClass.getMethod("abandonKeysInterception",inputListener).invoke(old,cb);}catch(Exception ignored){}
        for(String[] item:new String[][]{{"sc","unbindService","android.content.ServiceConnection"},{"receiver","unregisterReceiver","android.content.BroadcastReceiver"}}){try{Field f=old.getClass().getDeclaredField(item[0]);f.setAccessible(true);Object value=f.get(old);if(value!=null)Context.class.getMethod(item[1],Class.forName(item[2])).invoke(context,value);}catch(Exception ignored){}}}
    interface HotspotResult { void show(String message); }

    void enableHotspot() { requestHotspot(false, null); }

    void enableFiveGhzHotspot(HotspotResult result) { requestHotspot(true, result); }

    private void requestHotspot(boolean fiveGhz, HotspotResult result) {
        if (closed || !supported()) return;
        worker.execute(() -> {
            if (closed) return;
            String message = startCarHotspot(fiveGhz);
            listener.log(message);
            if (result != null) main.post(() -> { if (!closed) result.show(message); });
        });
    }

    private String startCarHotspot(boolean fiveGhz) {
        try {
            WifiManager wifi = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
            if (Boolean.TRUE.equals(WifiManager.class.getMethod("isWifiApEnabled").invoke(wifi))) {
                return fiveGhz ? "原车热点已开启。如需切换频段，请先关闭当前热点。"
                    : "原车热点已开启，沿用现有网络";
            }
            if (SystemClock.elapsedRealtime() - lastHotspotRequest < 5000L) return "热点正在开启，请稍候";
            WifiConfiguration saved = (WifiConfiguration) WifiManager.class.getMethod("getWifiApConfiguration").invoke(wifi);
            if (saved == null) return "请先在原车设置中配置热点";

            WifiConfiguration requested = saved;
            if (fiveGhz) {
                if ("*".equals(saved.preSharedKey)) return "无法读取已有热点配置，请在原车设置中开启";
                requested = new WifiConfiguration(saved);
                WifiConfiguration.class.getField("channel").setInt(requested, 149);
            } else if (onFiveGhzChannel(saved)) {
                // Some E01 firmware retains the previous channel in the saved hotspot configuration.
                return "已配置 5 GHz 热点，请在首页手动开启";
            }
            boolean accepted = Boolean.TRUE.equals(WifiManager.class
                .getMethod("setWifiApEnabled", WifiConfiguration.class, boolean.class).invoke(wifi, requested, true));
            if (!accepted) return fiveGhz ? "系统未接受 5 GHz 热点请求" : "热点开启未被系统接受，请使用原车热点设置";
            lastHotspotRequest = SystemClock.elapsedRealtime();
            return fiveGhz ? "已请求开启 5 GHz 热点，请在手机上查看"
                : "已提交热点开启请求，请等待系统建立网络";
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            return fiveGhz ? "车机无法通过此入口开启 5 GHz 热点，请使用原车热点设置"
                : "热点接口不可用，请使用原车热点设置";
        }
    }

    private static boolean onFiveGhzChannel(WifiConfiguration configuration) {
        try {
            // The legacy channel field is absent on some E01 firmware.
            return WifiConfiguration.class.getField("channel").getInt(configuration) >= 32;
        } catch (ReflectiveOperationException | RuntimeException error) {
            return false;
        }
    }

    public void close(){if(closed)return;closed=true;worker.execute(()->{releaseInput();try{if(rpc!=null&&callback!=null)rpcClass.getMethod("unregisterListener",int.class,byte.class,rpcListener).invoke(rpc,0x72c,(byte)4,callback);}catch(Exception ignored){}});worker.shutdown();
        if(bound)try{context.unbindService(connection);}catch(RuntimeException ignored){}bound=false;hfp=null;if(voiceRegistered)try{context.unregisterReceiver(voice);}catch(RuntimeException ignored){}voiceRegistered=false;}
}
