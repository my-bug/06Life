/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;

import android.app.Presentation;
import android.content.*;
import android.graphics.*;
import android.hardware.display.DisplayManager;
import android.os.*;
import android.view.*;
import static com.sixcast.receiver.E01ClusterWindow.matches;
import com.sixcast.receiver.core.ClusterTheme;
import com.sixcast.receiver.core.ClusterChannel;
import com.sixcast.receiver.core.ClusterPlayback;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import com.sixcast.receiver.core.ClusterWake;
import com.sixcast.receiver.core.ClusterText;
import android.content.res.Configuration;
import android.content.res.Resources;
import java.util.concurrent.*;

/** The E01 owns all gauges. The Android window owns only the backdrop and CarLife overlays. */
final class E01Instrument implements DisplayManager.DisplayListener,ClusterChannel.Port,ClusterText.Port,E01RouteReadback.Sink,E01Output.Sink {
    private static final String ALBUM="com.neusoft.shockwave.audio.AlbumShowBroadcast";
    private static final String DAY_NIGHT="AUTONAVI_STANDARD_BROADCAST_SEND";
    private static final String GESTURE="com.neusoft.alfus.three_finger";
    private static final String BACKUP="cluster_text_restore";
    private final SharedPreferences prefs;
    private final ClusterText text;
    private static final String OFF="android.intent.action.POWER_OFF",ON="android.intent.action.POWER_ON";
    private final Context app;
    private final E01RouteCard card;
    private final E01RouteCard.Log log;
    private final DisplayManager displays;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final E01Output output=new E01Output(ui,this);
    private final E01Priority priority=new E01Priority();
    private boolean memoryListener,localRebuild;
    private long rebuildAfter;
    private final ClusterChannel channel=new ClusterChannel(this);
    private final ThreadPoolExecutor images=new ThreadPoolExecutor(1,1,10,TimeUnit.SECONDS,
        new ArrayBlockingQueue<Runnable>(2),r->new Thread(r,"06Life-lake"),new ThreadPoolExecutor.AbortPolicy());
    final ClusterPlayback playback=new ClusterPlayback();
    private Presentation window;
    private ShanhaiView view;
    private ShanhaiView.Art art;
    private volatile ClusterTheme theme;
    void musicSamples(byte[] pcm,int bits){
        if(enabled&&theme==ClusterTheme.PRAIRIE)playback.prairie.samples(pcm,bits);
    }
    private Runnable pendingArt;
    private volatile boolean powered=true,enabled,ready,withdrawn;
    private boolean watching,registered,closed;
    private volatile boolean displayAsleep;
    private final E01RouteReadback diagnostic=new E01RouteReadback(ui,this);
    private volatile int drawTicket;
    private volatile long lastSwitch;
    private boolean checking;
    private long manualAfter;
    private int load,attempts,color;
    private Object rpc;
    private Method method;
    private String title="",subtitle="";
    private Bitmap cover;
    private final Runnable retry=this::show;
    private ClusterWake wake=new ClusterWake();
    private Object powerManager,powerCallback;
    private Class<?> powerInterface;
    // Listener lifetime follows the enabled window, including suspension during a power cycle.
    private void watchAcc(boolean start){
        final ClusterWake ticket=wake;
        priority.watch(start,()->status("仪表倒车状态读取受限 · 无法确认原车影像状态"));
        card.worker.post(()->{
            try{
                if(!start){
                    if(powerManager!=null&&powerCallback!=null)
                        powerManager.getClass().getMethod("unregisterListener",int.class,byte.class,powerInterface)
                            .invoke(powerManager,0x71c,(byte)8,powerCallback);
                    return;
                }
                Class<?> api=Class.forName("com.neusoft.alfus.RpcManager");
                powerManager=api.getMethod("getInstance").invoke(null);
                powerInterface=Class.forName("com.neusoft.alfus.RpcManager$OnRpcListener");
                powerCallback=Proxy.newProxyInstance(powerInterface.getClassLoader(),new Class<?>[]{powerInterface},
                    (proxy,m,args)->{
                        String name=m.getName();
                        if("hashCode".equals(name))return System.identityHashCode(proxy);
                        if("equals".equals(name))return args!=null&&args.length==1&&args[0]==proxy;
                        if("toString".equals(name))return "06Life ACC";
                        if("onCallback".equals(name)&&args!=null&&args.length==2&&args[0] instanceof Integer&&args[1] instanceof byte[]){
                            int mode=ClusterWake.mode((Integer)args[0],(byte[])args[1]);
                            if(mode>=0)ui.post(()->{if(!closed&&registered&&wake==ticket&&ticket.sample(mode))resumePower();});
                        }
                        return null;
                    });
                api.getMethod("registerListener",int.class,byte.class,powerInterface)
                    .invoke(powerManager,0x71c,(byte)8,powerCallback);
            }catch(Exception|LinkageError unavailable){
                if(start)status("仪表 ACC 监听不可用，保留电源广播");
            }finally{
                if(!start){powerManager=powerCallback=null;}
            }
        });
    }
    private void resumePower(){
        powered=true;displayAsleep=false;
        if(!enabled){stop();return;}
        status("仪表电源恢复，重新请求显示");
        if(!withdrawn)recover(false);
    }
    private void unwatch(){
        if(!registered)return;
        registered=false;app.unregisterReceiver(receiver);watchAcc(false);
        priority.resetEvents();
        if(memoryListener){app.unregisterComponentCallbacks(output);memoryListener=false;}
    }
    private final BroadcastReceiver receiver=new BroadcastReceiver(){
        public void onReceive(Context context,Intent intent){
            if(closed||!registered)return;
            String action=intent.getAction();
            if(E01Priority.RADAR.equals(action)||E01Priority.ECALL.equals(action)){
                try{priority.event(intent);}catch(RuntimeException malformed){return;}
                if(priority.busy())channel.cancelExit();
                return;
            }
            if(ON.equals(action)){if(wake.on())resumePower();}
            else if(OFF.equals(action)&&powered){
                wake.off();powered=false;submit(false,null);dismiss();
            }else if(DAY_NIGHT.equals(action)){
                try{
                    if(intent.getIntExtra("KEY_TYPE",-1)!=10019)return;
                    int state=intent.getIntExtra("EXTRA_STATE",-1);
                    int mode=ClusterText.dayNight(10019,state);
                    if(mode>=0)card.worker.post(()->text.observe(mode));
                    else if(state==8){diagnostic.resumed();channel.cancelExit();}
                    else if(state==9&&!isInitialStickyBroadcast())diagnostic.signal(true);
                }catch(RuntimeException ignored){}
            }else if(ALBUM.equals(action)&&!isInitialStickyBroadcast()){
                try{
                    if(intent.getBooleanExtra("isShow",false)&&frameReady()){
                        status("仪表收到原厂封面显示信号 · "+(checking?"按回读结果处理":"状态核对已关闭"));
                        diagnostic.signal(false);
                    }
                }catch(RuntimeException malformed){}
            }else if(GESTURE.equals(action)&&enabled&&powered&&!isInitialStickyBroadcast()){
                String direction;
                try{direction=intent.getStringExtra("direction");}catch(RuntimeException malformed){return;}
                if("right".equals(direction)&&!withdrawn){
                    withdrawn=true;diagnostic.reset();output.stop();
                    if(view!=null)view.presented(false);
                    ++drawTicket;
                    ui.removeCallbacks(retry);
                    card.worker.post(channel.withdraw());
                    card.worker.post(()->text.route(false,false));
                    status("原车右滑收起仪表 · 已取消待执行的切屏");
                }else if("left".equals(direction)){
                    restore();
                }
            }
        }
    };
    E01Instrument(Context context,E01RouteCard card,E01RouteCard.Log log){
        app=context;this.card=card;this.log=log;
        prefs=app.getSharedPreferences("06cast",Context.MODE_PRIVATE);
        theme=ClusterTheme.from(prefs.getInt("cluster_theme",0));
        text=new ClusterText(this);
        if(prefs.contains(BACKUP))card.worker.post(()->text.route(false,false));
        displays=(DisplayManager)app.getSystemService(Context.DISPLAY_SERVICE);
        images.allowCoreThreadTimeOut(true);
    }
    public long now(){return SystemClock.elapsedRealtime();}
    public int savedMode(){return prefs.getInt(BACKUP,-1);}
    public boolean saveMode(int mode){
        SharedPreferences.Editor edit=prefs.edit();
        if(mode<0)edit.remove(BACKUP);else edit.putInt(BACKUP,mode);
        return edit.commit();
    }
    public int systemMode(){
        int mode=Resources.getSystem().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK;
        return mode==Configuration.UI_MODE_NIGHT_YES?1:mode==Configuration.UI_MODE_NIGHT_NO?0:-1;
    }
    public boolean powered(){return powered;}
    public boolean frameReady(){return enabled&&powered&&ready&&!withdrawn&&!displayAsleep&&!priority.busy();}
    public void confirmedExit(boolean cardEnded){
        if(!frameReady()||view==null||!checking)return;
        if(!E01Output.visible(view)||output.surface(view)==0){
            status("仪表回读 · 本地窗口尚不可用，跳过自动切屏");return;
        }
        status(cardEnded?"仪表回读 · 原车结束导航，恢复卡片与画面":"仪表回读 · 原车关闭显示模式，恢复画面");
        view.invalidate();
        card.worker.post(channel.externalExit(cardEnded));
    }
    void checking(boolean value){
        if(checking==value)return;
        checking=value;
        diagnostic.enabled(value);
        if(!value)channel.cancelExit();
        else if(frameReady()&&lastSwitch>0)diagnostic.armed(lastSwitch);
    }
    public void opened(){
        if(!frameReady())return;
        int ticket=drawTicket;
        long at=lastSwitch;
        ui.post(()->{
            if(ticket!=drawTicket||!frameReady()||view==null)return;
            view.invalidate();diagnostic.armed(at);
            status("仪表切屏后本地检查 · "+output.describe(view));
        });
        text.route(true,true);
    }
    void enable(boolean value,int correction,int textChoice){
        if(closed)return;
        card.worker.post(()->text.choose(textChoice));
        if(color!=correction){
            color=correction;
            if(view!=null)view.color(color);
        }
        if(enabled==value)return;
        enabled=value;withdrawn=false;manualAfter=rebuildAfter=0;
        if(!enabled){stop();return;}
        if(!E01Hardware.supported()||displays==null){enabled=false;return;}
        try{
            if(!registered){
                card.worker.post(text::newSession);
                IntentFilter filter=new IntentFilter(OFF);filter.addAction(ON);
                filter.addAction(DAY_NIGHT);filter.addAction(GESTURE);filter.addAction(ALBUM);
                filter.addAction(E01Priority.RADAR);filter.addAction(E01Priority.ECALL);
                app.registerReceiver(receiver,filter);registered=true;
                try{app.registerComponentCallbacks(output);memoryListener=true;}
                catch(RuntimeException unavailable){status("仪表内存通知不可用 · 保留堆余量检查");}
                wake=new ClusterWake();watchAcc(true);
            }
            displays.registerDisplayListener(this,ui);watching=true;
        }catch(RuntimeException err){enabled=false;stop();status("仪表显示服务不可用");return;}
        attempts=0;
        status("仪表投屏启动 · "+theme.label+" · 等待副屏 1");
        loadArt();
    }
    void theme(ClusterTheme selected){
        if(closed||theme==selected)return;
        theme=selected;
        if(enabled)loadArt();
    }
    // Keep the existing surface, first-frame ticket and card ownership during a live change.
    private void loadArt(){
        final int ticket=++load;
        final ClusterTheme request=theme;
        if(pendingArt!=null)images.remove(pendingArt);
        pendingArt=null;
        if(art!=null&&art.theme==request)return;
        pendingArt=()->{
            try{
                ShanhaiView.Art result=new ShanhaiView.Art(app,request);
                ui.post(()->{
                    if(ticket!=load||!enabled)return;
                    pendingArt=null;
                    art=result;
                    if(request==ClusterTheme.LAKESIDE&&result.loop==null)
                        status("仪表动画帧包不可用 · 使用湖畔静态背景");
                    if(view!=null)view.theme(result);
                    else show();
                });
            }catch(Exception|OutOfMemoryError err){
                ui.post(()->{
                    if(ticket!=load||!enabled)return;
                    pendingArt=null;
                    status(request.label+"背景读取失败 · "+err.getClass().getSimpleName());
                    if(art!=null)theme=art.theme;
                    else if(request!=ClusterTheme.SHANHAI){theme=ClusterTheme.SHANHAI;loadArt();}
                    else enable(false,color,prefs.getInt("cluster_text",0));
                });
            }
        };
        try{images.execute(pendingArt);}
        catch(RejectedExecutionException busy){
            ui.postDelayed(()->{if(ticket==load&&enabled)loadArt();},120);
        }
    }
    void restore(){
        if(!enabled||!powered)return;
        if(displayAsleep||priority.busy()){
            status("仪表休眠或原车优先显示中 · 略过恢复请求");return;
        }
        if(!withdrawn&&now()<manualAfter)return;
        manualAfter=now()+5000;
        withdrawn=false;
        recover(true);
    }
    private void recover(boolean manual){
        attempts=0;
        if(window==null){show();return;}
        if(!window.isShowing()||!matches(window.getDisplay())){lost();return;}
        view.presented(!displayAsleep&&!withdrawn);
        // Repaint the same local window before asking the car to show it again.
        awaitFrame(window,manual,false);
    }
    private void submit(boolean open,Runnable done){submit(open,done,false);}
    private void submit(boolean open,Runnable done,boolean repair){
        diagnostic.reset();lastSwitch=0;
        boolean keep=enabled&&!withdrawn;
        Runnable command=channel.request(powered,open,done,repair);
        card.worker.post(()->{
            text.route(false,keep);
            command.run();
        });
    }
    private void firstFrame(Presentation next,int ticket){
        if(window!=next||ticket!=drawTicket||!enabled||!powered||withdrawn||displayAsleep||ready)return;
        if(!next.isShowing()||!matches(next.getDisplay())){lost();return;}
        if(view.getWidth()!=1920||view.getHeight()!=720||!E01Output.visible(view)||output.surface(view)==0){
            // Re-arm without spinning on a hidden or invalid surface.
            ui.postDelayed(()->{
                if(window==next&&ticket==drawTicket&&!ready)view.awaitFrame(()->firstFrame(next,ticket));
            },250);
            return;
        }
        ready=true;attempts=0;
        status("仪表副屏首帧 · "+output.describe(view));
        if(localRebuild)status("仪表本地窗口已恢复 · 保持原有路口与切屏状态");
        localRebuild=false;
        output.watch();
    }
    private void awaitFrame(Presentation next,boolean repair,boolean local){
        final int ticket=++drawTicket;
        ready=false;
        localRebuild=local;
        output.attach(view);
        view.awaitFrame(()->firstFrame(next,ticket));
        if(!local)submit(true,null,repair);
        ui.postDelayed(()->{
            if(ticket!=drawTicket||window!=next||ready)return;
            status("仪表首帧等待中 · "+output.describe(view));
            try{
                next.getWindow().setLayout(1920,720);
                view.requestLayout();view.invalidate();
            }catch(RuntimeException removed){lost();}
        },900);
        ui.postDelayed(()->{
            if(ticket!=drawTicket||window!=next||ready)return;
            status("仪表副屏首帧超时 · "+output.describe(view));
            lost();
        },3500);
    }
    private void stop(){
        load++;pendingArt=null;art=null;displayAsleep=false;images.getQueue().clear();
        if(watching){displays.unregisterDisplayListener(this);watching=false;}
        dismiss();
        if(powered)unwatch();
        submit(false,null);
    }
    void disconnected(){
        if(enabled)card.discardTurn();
        enable(false,color,prefs.getInt("cluster_text",0));
        playback.reset();title=subtitle="";cover=null;
    }
    void shutdown(){
        closed=true;enabled=false;stop();diagnostic.shutdown();images.shutdownNow();
        unwatch();priority.shutdown();
        if(powered)submit(false,card::shutdown);
        else card.worker.post(card::suspendShutdown);
    }
    @Override public void replaceSurface(ShanhaiView owner){
        if(owner!=view||!frameReady()||lastSwitch==0||now()<rebuildAfter)return;
        if(window==null||!window.isShowing()||!matches(window.getDisplay()))return;
        rebuildAfter=now()+60000;
        status("仪表 Surface 连续失效 · 仅重建本地窗口");
        channel.cancelExit();
        dismiss();
        show(true);
    }
    private void show(){show(false);}
    private void show(boolean local){
        ui.removeCallbacks(retry);
        if(!enabled||!powered||withdrawn||art==null||window!=null)return;
        String stage="检查副屏";
        try{
            Display display=displays.getDisplay(1);
            if(display!=null&&display.getState()==Display.STATE_OFF){
                displayAsleep=true;
                status("仪表副屏休眠 · 暂缓创建窗口");return;
            }
            stage="创建窗口";
            Presentation next=E01ClusterWindow.create(app,display);
            if(next==null){
                if(attempts==0)status("仪表副屏不匹配 · "+(display==null?"未找到 1 号屏":describe(display)));
                if(!local)unavailable();return;
            }
            displayAsleep=false;
            Window w=next.getWindow();
            w.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN|WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED);
            w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                |View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
            window=next;
            view=new ShanhaiView(next.getContext(),art,playback,images,null);
            view.presented(!displayAsleep&&!withdrawn);
            view.color(color);view.media(title,subtitle,cover);
            view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
                public void onViewAttachedToWindow(View v){}
                public void onViewDetachedFromWindow(View v){
                    if(window!=next)return;
                    ready=false;
                    ui.post(()->{if(window==next)lost();});
                }
            });
            next.setContentView(view);
            next.setOnDismissListener(dialog->{if(window==next)lost();});
            stage="提交窗口";
            next.show();
            status("仪表窗口已提交 · type="+w.getAttributes().type+" · "+describe(display));
            stage="等待首帧";
            awaitFrame(next,false,local);
        }catch(RuntimeException|OutOfMemoryError err){
            String cause=err instanceof OutOfMemoryError?"内存不足":
                    err instanceof WindowManager.BadTokenException?"窗口令牌或悬浮窗授权被拒":
                    err instanceof SecurityException?"窗口权限不足":
                    err instanceof WindowManager.InvalidDisplayException?"目标副屏失效":"窗口异常";
            status("仪表窗口创建失败 · "+stage+" · "+cause+" · "+err.getClass().getSimpleName()
                +(view==null?"":" · "+output.describe(view)));
            dismiss();
            if(!local)unavailable();
            else status("仪表本地重建未完成 · 保留路口，等待手动恢复");
        }
    }
    private static String describe(Display d){
        Point p=new Point();d.getRealSize(p);
        return "屏 "+d.getDisplayId()+" "+p.x+"×"+p.y+" flags="+d.getFlags();
    }
    private void dismiss(){
        ++drawTicket;ui.removeCallbacks(retry);ready=false;
        output.stop();localRebuild=false;
        if(view!=null)view.presented(false);
        Presentation old=window;window=null;view=null;
        if(old!=null)try{old.dismiss();}catch(RuntimeException ignored){}
    }
    private void lost(){
        if(localRebuild){
            dismiss();status("仪表本地重建未完成 · 保留路口，等待手动恢复");return;
        }
        status("仪表窗口失效 · 请求释放并等待副屏");
        dismiss();submit(false,null);
        if(enabled&&powered)unavailable();
    }
    private void unavailable(){
        if(!enabled||!powered||withdrawn)return;
        int delay=attempts>=4?30000:500<<attempts;
        attempts=Math.min(4,attempts+1);
        ui.removeCallbacks(retry);
        ui.postDelayed(retry,delay);
        status("等待原车仪表副屏 · 1 / 1920×720 · "+delay+" ms 后重试");
    }
    public void onDisplayAdded(int id){
        if(id!=1||!enabled||!powered)return;
        attempts=0;
        if(displayAsleep&&window!=null)onDisplayChanged(id);
        else show();
    }
    public void onDisplayRemoved(int id){if(id==1&&enabled&&window!=null)lost();}
    public void onDisplayChanged(int id){
        if(id!=1||!enabled||!powered)return;
        Display d=displays.getDisplay(1);
        if(d!=null&&d.getState()==Display.STATE_OFF){
            // Android display state alone does not establish an OEM power-off.
            displayAsleep=true;
            ++drawTicket;ready=false;
            output.stop();diagnostic.reset();channel.cancelExit();
            ui.removeCallbacks(retry);
            if(view!=null)view.presented(false);
            return;
        }
        if(displayAsleep&&matches(d)){
            displayAsleep=false;
            if(view!=null)view.presented(!withdrawn);
            if(!withdrawn)recover(false);
        }else if(window!=null&&!matches(d))lost();
        else if(window==null&&matches(d))show();
    }
    void media(String name,String detail,Bitmap picture){
        title=name;subtitle=detail;cover=picture;
        if(view!=null)view.media(name,detail,picture);
    }
    void cover(Bitmap picture){media(title,subtitle,picture);}
    void refresh(){if(view!=null)view.refresh();}
    public boolean send(int op,byte[] body){
        if(!powered)return false;
        try{
            if(rpc==null){
                Class<?> type=Class.forName("com.neusoft.alfus.RpcManager");
                method=type.getMethod("sendMessage",int.class,byte[].class);
                rpc=type.getMethod("getInstance").invoke(null);
            }
            boolean opening=op==0x75d&&body[1]==1;
            long start=opening?System.currentTimeMillis():0;
            if(rpc!=null&&Boolean.TRUE.equals(method.invoke(rpc,op,body))){
                if(opening)lastSwitch=start;
                return true;
            }
            status("仪表指令未受理 "+Integer.toHexString(op)+"/"+(body[0]&255));
        }catch(Exception|LinkageError err){
            status("仪表指令异常 "+Integer.toHexString(op)+"/"+(body[0]&255)+" · "+err.getClass().getSimpleName());
        }
        rpc=null;return false;
    }
    public boolean album(boolean visible){
        if(!powered)return false;
        try{
            app.sendBroadcast(new Intent(ALBUM)
                .setPackage("com.neusoft.shockwave.instrumentserver").putExtra("isShow",visible));
            return true;
        }catch(RuntimeException err){status("原厂封面切换失败 · "+err.getClass().getSimpleName());return false;}
    }
    public boolean clearCard(){return card.clearOwned();}
    public void holdCard(boolean hold,boolean projected){card.hold(hold,projected);}
    public void later(Runnable action,int ms){card.worker.postDelayed(action,ms);}
    public void status(String text){log.write(text);}
}
