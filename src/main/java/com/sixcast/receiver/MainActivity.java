/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;
import android.app.*;
import android.bluetooth.*;
import android.content.*;
import android.content.pm.*;
import android.content.res.Configuration;
import android.net.wifi.*;
import android.media.AudioManager;
import android.os.*;
import android.provider.Settings;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import com.sixcast.receiver.core.*;
import java.util.*;
public final class MainActivity extends Activity implements SurfaceHolder.Callback {
    private static final int BG=CarUi.BG,CARD=CarUi.CARD,ACCENT=CarUi.ACCENT,TEXT=CarUi.TEXT,MUTED=CarUi.MUTED;
    private LifeRuntime life;
    private final Handler handler=new Handler();
    private FrameLayout root,home;
    private SurfaceView surface;
    private final ProjectionTouch projectionTouch = new ProjectionTouch();
    private final DisplayRate displayRate = new DisplayRate();
    private DashboardView dashboard;
    private LinearLayout settingsShell,settingsContent;
    private CarUi ui;
    private AlertDialog openDialog;
    private String page="home";
    private boolean foreground,lastProjection;
    private int pendingBluetooth;

    public void onCreate(Bundle state){
        super.onCreate(state);life=LifeRuntime.get(this);ui=new CarUi(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);setVolumeControlStream(AudioManager.STREAM_MUSIC);
        setRequestedOrientation(life.car?ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE:ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        applyFullscreen();buildUi();
        if(state!=null){String saved=state.getString("home_page");if(saved!=null&&!saved.equals("home"))showSettings(saved);}
    }
    protected void onSaveInstanceState(Bundle state){super.onSaveInstanceState(state);state.putString("home_page",page);}
    private void buildUi(){
        root=new FrameLayout(this);root.setBackgroundColor(BG);setContentView(root);
        surface=new SurfaceView(this);surface.getHolder().addCallback(this);
        root.addView(surface,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        projectionTouch.onSwipe(() -> {
            VideoSink sink = life.video;
            if (sink != null) sink.swipe();
        });
        surface.setOnTouchListener((view,event)->{
            if (foreground && life.firstFrame && life.projection) projectionTouch.event(life.session, view, event);
            else projectionTouch.cancel();
            return true;
        });
        home=new FrameLayout(this);home.setBackgroundColor(BG);root.addView(home,new FrameLayout.LayoutParams(-1,-1));
        dashboard=createDashboard();
        home.addView(dashboard,new FrameLayout.LayoutParams(-1,-1));
        root.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->fit());render();
    }
    private DashboardView createDashboard(){
        return new DashboardView(this,life.car,new DashboardView.Actions(){
            public void primary(){homeAction(true);}public void secondary(){homeAction(false);}
            public void settings(){showSettings("connection");}public void logs(){diagnostics();}
            public void desktop(){returnDesktop();}public void bluetooth(){bluetoothAction();}
            public void network(){
                if(!life.car){openSettings(Settings.ACTION_WIRELESS_SETTINGS);return;}
                if(life.active()||life.cleaning)return;
                life.hardware.enableFiveGhzHotspot(message->{if(foreground&&!isFinishing())toast(message);});
            }
        });
    }
    private void render(){
        if(life==null||isFinishing())return;
        boolean show=life.session!=null&&life.firstFrame&&life.projection;
        if(lastProjection!=show){
            applyFullscreen();
            if(show&&openDialog!=null){openDialog.dismiss();openDialog=null;}
            if(!show){projectionTouch.cancel();showHome();}
        }
        home.setVisibility(show?View.GONE:View.VISIBLE);lastProjection=show;
        if(!show)dashboard.bind(life);
        applyDisplayRate();
        fit();
    }
    private void homeAction(boolean primary){
        HomeActions state=HomeActions.resolve(life.active(),life.session!=null&&life.firstFrame,
            life.cleaning,life.automatic.enabled(),life.automatic.paused(),life.candidates().size());
        HomeActions.Action action=primary?state.primary:state.secondary;
        switch(action){
            case RESUME:life.launch(0);render();break;
            case SEARCH:life.search();render();break;
            case CHOOSE:choosePhone();break;
            case MANUAL:manualConnection();break;
            case DISCONNECT:
                if(life.firstFrame){final int token=life.generation;confirm("断开投屏？","结束本次投屏并暂停自动连接；蓝牙保持不变。","断开",()->{if(token==life.generation)life.disconnect("已手动断开");render();});}
                else {life.disconnect("已取消连接");render();}break;
            default:break;
        }
    }
    private void bluetoothAction(){
        if(life.car||Build.VERSION.SDK_INT<28){openSettings(Settings.ACTION_BLUETOOTH_SETTINGS);return;}
        if(life.profile!=null)confirm("关闭辅助蓝牙？","部分手机需要保持蓝牙，关闭后可能中断手机互联。","关闭",()->{life.stopProfile();render();});
        else chooseBluetooth(1);
    }
    private void returnDesktop(){
        try{startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));}
        catch(RuntimeException e){moveTaskToBack(true);}
    }
    private void showHome(){page="home";if(settingsShell!=null){home.removeView(settingsShell);settingsShell=null;}dashboard.setVisibility(View.VISIBLE);}
    private void showSettings(String destination){
        String[] names=life.car?new String[]{"连接","显示与按键","车辆与兼容","测试工具","关于"}:new String[]{"连接","显示与按键","测试工具","关于"};
        String[] keys=life.car?new String[]{"connection","display","vehicle","tools","about"}:new String[]{"connection","display","tools","about"};
        page=Arrays.asList(keys).contains(destination)?destination:"connection";
        if(settingsShell!=null)home.removeView(settingsShell);dashboard.setVisibility(View.GONE);
        settingsShell=ui.row();settingsShell.setGravity(Gravity.TOP);settingsShell.setBackgroundColor(BG);home.addView(settingsShell,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout rail=column();rail.setPadding(dp(12),dp(12),dp(12),dp(12));rail.setBackgroundColor(CarUi.SIDE);settingsShell.addView(rail,ui.lp(164,-1));
        TextView brand=ui.text(BuildConfig.APP_NAME,23,TEXT,true);brand.setGravity(Gravity.CENTER_VERTICAL);rail.addView(brand,ui.lp(-1,52));ui.gap(rail,12);
        LinearLayout links=column();
        for(int i=0;i<keys.length;i++){final String key=keys[i];Button nav=button(names[i],()->showSettings(key));nav.setSelected(page.equals(key));if(page.equals(key)){ui.touch(nav,CarUi.TINT);nav.setTextColor(ACCENT);}links.addView(nav,ui.lp(-1,52));ui.gap(links,8);}
        rail.addView(ui.scroll(links),new LinearLayout.LayoutParams(-1,0,1));ui.gap(rail,10);rail.addView(button("返回首页",()->{showHome();render();}),ui.lp(-1,52));
        LinearLayout main=column();main.setPadding(dp(24),dp(12),dp(24),dp(12));settingsShell.addView(main,new LinearLayout.LayoutParams(0,-1,1));
        LinearLayout top=ui.row();String heading=names[Arrays.asList(keys).indexOf(page)];top.addView(ui.text(heading,24,TEXT,true),new LinearLayout.LayoutParams(0,-2,1));top.addView(ui.iconButton("logs","连接记录",this::diagnostics),ui.lp(-2,52));main.addView(top,ui.lp(-1,56));ui.gap(main,12);
        settingsContent=column();settingsContent.setPadding(0,0,0,dp(16));main.addView(ui.scroll(settingsContent),new LinearLayout.LayoutParams(-1,0,1));
        if(page.equals("connection"))connectionSettings();
        else if(page.equals("display"))displaySettings();
        else if(page.equals("vehicle"))vehicleSettings();
        else if(page.equals("tools"))testSettings();
        else aboutSettings();
    }
    private void section(String heading){if(settingsContent.getChildCount()>0)ui.gap(settingsContent,20);settingsContent.addView(ui.text(heading,14,MUTED,true));ui.gap(settingsContent,10);}
    private LinearLayout group(){LinearLayout group=column();group.setBackground(ui.shape(CARD,14,true));group.setPadding(dp(18),dp(6),dp(18),dp(6));settingsContent.addView(group,ui.lp(-1,-2));return group;}
    private LinearLayout settingRow(LinearLayout group,String title,String detail){
        if(group.getChildCount()>0){View separator=new View(this);separator.setBackgroundColor(CarUi.LINE);group.addView(separator,ui.lp(-1,1));}
        LinearLayout row=ui.row();row.setMinimumHeight(dp(68));row.setPadding(0,dp(10),0,dp(10));
        LinearLayout words=column();words.addView(ui.text(title,17,TEXT,true));if(detail!=null){ui.gap(words,5);words.addView(ui.text(detail,13,MUTED,false));}row.addView(words,new LinearLayout.LayoutParams(0,-2,1));ui.hgap(row,20);group.addView(row,ui.lp(-1,-2));return row;
    }
    private void settingButton(LinearLayout group,String title,String detail,String label,Runnable action){settingRow(group,title,detail).addView(button(label,action),ui.lp(136,52));}
    private void toggle(LinearLayout group,String title,String detail,boolean checked,boolean enabled,Change change){
        toggle(group,title,detail,null,checked,enabled,change);
    }
    private void toggle(LinearLayout group,String title,String detail,String label,boolean checked,boolean enabled,Change change){
        LinearLayout row=settingRow(group,title,detail);
        if(label!=null){row.addView(ui.text(label,15,ACCENT,true));ui.hgap(row,10);}
        Switch control=new Switch(this);control.setContentDescription(title);control.setChecked(checked);control.setMinimumHeight(dp(52));ui.enabled(control,enabled);row.addView(control,ui.lp(64,52));control.setOnCheckedChangeListener((v,value)->{change.set(value);render();});if(enabled){row.setOnClickListener(v->control.setChecked(!control.isChecked()));row.setFocusable(true);}
    }
    private void vehicleSettings(){
        section("仪表兼容");LinearLayout g=group();
        toggle(g,"卡片接管","开启后由原厂仪表服务显示 CarLife 路口指引。关闭后随仪表投屏显示。重连后生效。",
            life.prefs.getBoolean("tbt",false),true,value->life.prefs.edit().putBoolean("tbt",value).apply());
        toggle(g,"原厂路口卡片","仪表投屏时自动识别高德接口，暂停路口信息输出，断开后恢复。","暂停原车高德",
            life.prefs.getBoolean("pause_oem_guidance",true),true,value->{
                life.prefs.edit().putBoolean("pause_oem_guidance",value).apply();life.instrumentSettings(false);
            });
        if(life.instrumentSource()&&life.prefs.getBoolean("shanhai",false)){
            settingButton(g,"恢复仪表画面","原车导航退出后仪表消失时使用，保持中控连接","恢复",()->{
                if(!life.instrumentSource()||!life.prefs.getBoolean("shanhai",false)){toast("请连接手机并开启仪表投屏");return;}
                life.instrumentSettings(true);toast("正在请求恢复仪表画面");
            });
        }
    }
    private void connectionSettings(){
        section("自动连接");LinearLayout g=group();toggle(g,"启动自动连接","收到手机广播后自动接入",life.automatic.enabled(),!life.active(),value->life.auto(value));
        toggle(g,"开机自启","车机启动后打开 06Life",life.prefs.getBoolean("boot_start",false),true,value->life.prefs.edit().putBoolean("boot_start",value).apply());
        toggle(g,"后台等待手机","返回车机桌面后继续等待连接",life.background(),true,value->{life.prefs.edit().putBoolean("background_wait",value).apply();life.visible(foreground);});
        if(life.car)toggle(g,"自动开启已有热点","打开应用时开启原车已配置的热点",life.prefs.getBoolean("auto_hotspot",false),true,value->life.prefs.edit().putBoolean("auto_hotspot",value).apply());
        section("CarLife 协议");g=group();
        ProtocolProfile mode=ProtocolProfile.saved(life.prefs.getString("carlife_protocol",null));
        settingButton(g,"协议版本",life.active()||life.cleaning?"断开后可修改":"3.2 新协议／1.0 兼容模式",mode.id,this::protocolVersion);
        toggle(g,"内容加密（测试）","3.2 可选，重新连接后生效",life.prefs.getBoolean("carlife_encryption",false),mode.modern()&&!life.active()&&!life.cleaning,value->life.prefs.edit().putBoolean("carlife_encryption",value).apply());
        toggle(g,"AAC 压缩音乐（测试）","默认 PCM；重新连接后生效",life.prefs.getBoolean("carlife_aac",false),mode.modern()&&!life.active()&&!life.cleaning,value->life.prefs.edit().putBoolean("carlife_aac",value).apply());
        section("网络与蓝牙");g=group();
        settingButton(g,"系统蓝牙",life.car?"原车通话继续使用原车蓝牙":"首次连接前，先在系统中配对手机","打开",()->openSettings(Settings.ACTION_BLUETOOTH_SETTINGS));
        settingButton(g,"Wi-Fi","两端加入同一网络，或手机连接本机热点","打开",()->openSettings(Settings.ACTION_WIFI_SETTINGS));
        ui.gap(settingsContent,14);settingsContent.addView(text("06Link 与 06Life 共存时，只开启其中一款的开机自动连接。",13,MUTED));
    }
    private void displaySettings(){
        section("画面");LinearLayout g=group();
        settingRow(g,"投屏分辨率",CarLifeSession.REQUEST_WIDTH+" × "+CarLifeSession.REQUEST_HEIGHT);
        VideoFrameRate rate=VideoFrameRate.saved(life.prefs.getString("video_fps",null));
        settingButton(g,"投屏帧率",life.session!=null&&life.session.canChangeFrameRate()?"当前协商 "+life.videoFps+" fps；手机确认后切换":life.active()||life.cleaning?"当前连接结束后可修改":"30 / 60 fps，修改后下次连接生效",rate.label,this::frameRate);
        toggle(g,"后台暂停视频","3.2：隐藏画面时暂停视频，保持音频和连接",life.prefs.getBoolean("pause_hidden_video",true),true,
            value->{life.prefs.edit().putBoolean("pause_hidden_video",value).apply();life.updateVideoUse();});
        if(life.car) {
            toggle(g,"MTK 低延迟","重新连接后生效",life.prefs.getBoolean("mtk_low_latency",true),!life.active(),
                value->life.prefs.edit().putBoolean("mtk_low_latency",value).apply());
            toggle(g,"硬解直出","30／60 帧投屏适用，重新连接后生效",life.prefs.getBoolean("e01_direct_video",true),!life.active(),
                value->life.prefs.edit().putBoolean("e01_direct_video",value).apply());
            toggle(g,"中控 60 Hz","投屏时优先使用系统提供的 60 Hz 模式",life.prefs.getBoolean("e01_refresh_hint",true),true,
                value->life.prefs.edit().putBoolean("e01_refresh_hint",value).apply());
        }
        section("仪表导航");g=group();
        if(life.car){
            toggle(g,"仪表投屏","连接后自动开启，请先退出其他仪表投屏",
                life.prefs.getBoolean("shanhai",false),true,value->{
                    life.prefs.edit().putBoolean("shanhai",value).apply();life.instrumentSettings(false);
                });
            ClusterTheme[] choices=ClusterTheme.values();
            String[] themes=new String[choices.length];
            for(int i=0;i<choices.length;i++)themes[i]=choices[i].label;
            int theme=ClusterTheme.from(life.prefs.getInt("cluster_theme",0)).ordinal();
            settingButton(g,"仪表主题","湖畔晚风为静音循环动画，音乐跟随手机",themes[theme],()->
                showDialog(new AlertDialog.Builder(this).setTitle("仪表主题").setSingleChoiceItems(themes,theme,(dialog,index)->{
                    life.instrumentTheme(choices[index]);
                    dialog.dismiss();showSettings("display");
                }).setNegativeButton("取消",null)));
            String[] modes={"原色","减青增暖","加深暗部"};
            int selected=Math.max(0,Math.min(2,life.prefs.getInt("cluster_color",0)));
            settingButton(g,"仪表色彩","只调整主题底图与封面，不改变原车读数",modes[selected],()->
                showDialog(new AlertDialog.Builder(this).setTitle("仪表色彩").setSingleChoiceItems(modes,selected,(dialog,index)->{
                    life.prefs.edit().putInt("cluster_color",index).apply();life.instrumentSettings(false);
                    dialog.dismiss();showSettings("display");
                }).setNegativeButton("取消",null)));
            String[] colors={"跟随原车","强制浅色","强制深色"};
            int textChoice=life.prefs.getInt("cluster_text",0);
            int chosen=textChoice==1||textChoice==2?textChoice:0;
            settingButton(g,"原厂文字颜色","投屏期间生效，退出后恢复原车日夜模式",colors[chosen],()->
                showDialog(new AlertDialog.Builder(this).setTitle("原厂文字颜色").setSingleChoiceItems(colors,chosen,(dialog,index)->{
                    life.prefs.edit().putInt("cluster_text",index).apply();life.instrumentSettings(false);
                    dialog.dismiss();showSettings("display");
                }).setNegativeButton("取消",null)));
            toggle(g,"仪表状态核对","通过原车接口只读核对切屏，确认原车导航退出后自动恢复",
                life.prefs.getBoolean("cluster_verify",true),true,value->{
                    life.prefs.edit().putBoolean("cluster_verify",value).apply();life.instrumentSettings(false);
                });
            settingButton(g,"仪表兼容","卡片接管、暂停原车高德与恢复仪表画面","查看",()->showSettings("vehicle"));
        }else toggle(g,"路口数据诊断","CarLife 3.2，仅记录是否收到路口指引",
            life.prefs.getBoolean("tbt",false),true,value->{
                life.prefs.edit().putBoolean("tbt",value).apply();life.guidance(value);
            });
        section("声音与按键");g=group();settingButton(g,"方向盘按键映射","上一首、下一首、播放与语音短按","设置",this::mapping);
        toggle(g,"同步歌曲信息","支持订阅的手机同步曲名与封面",life.prefs.getBoolean("music_info",true),true,
            value->{life.prefs.edit().putBoolean("music_info",value).apply();life.musicInfo(value);});
        toggle(g,"操作提示音","使用媒体通道，默认关闭",life.prefs.getBoolean("ui_sound",false),true,
            value->life.prefs.edit().putBoolean("ui_sound",value).apply());
        settingRow(g,"通话与语音",life.car?"通话由原车蓝牙处理；手机麦克风用于语音":"音量使用设备媒体通道；手机麦克风用于语音");
        ui.gap(settingsContent,14);settingsContent.addView(text("60 fps 需要手机输出与车机解码支持；若画面卡顿，可改回 30 fps 后重新连接。投屏保持全屏。",13,MUTED));
    }
    private void testSettings(){
        section("连接测试");LinearLayout g=group();settingButton(g,"手动地址连接","自动发现失败时，输入来源手机的实际地址","输入地址",this::manualConnection);
        settingButton(g,"蓝牙引导连接","用于支持 CarLife 无线引导的来源手机","开始引导",()->{if(life.active()||life.cleaning){toast("请先结束当前连接");return;}chooseBluetooth(2);});
        settingButton(g,"连接记录","查看、复制或清空历史连接记录","查看记录",this::diagnostics);
        section("当前环境");g=group();settingRow(g,"本机地址",life.addresses());settingRow(g,"设备模式",life.car?"E01 / BX11QJ · Android 5.1":"通用安卓 · Android "+Build.VERSION.RELEASE);settingRow(g,"辅助蓝牙",life.car?"使用原车蓝牙":life.profileStatus);
    }
    private void aboutSettings(){
        section("06Life 测试版");LinearLayout g=group();settingRow(g,"版本",BuildConfig.VERSION_NAME+" · CarLife 无线接收");settingRow(g,"车机功能","横屏投屏、自动连接、音乐与方向盘按键");settingRow(g,"测试范围","E01 仪表投屏、路口卡片与高德兼容，暂不支持 USB 互联和接收端麦克风");
        section("结束使用");g=group();settingButton(g,"退出 06Life","结束投屏、辅助蓝牙和后台等待","退出",()->confirm("退出 06Life？","连接和后台等待将停止。","退出",()->{life.shutdown();finish();}));
    }
    private void choosePhone(){
        List<String> candidates=life.candidates();if(life.active()||life.cleaning)return;if(candidates.isEmpty()){toast("手机广播已过期，请重新搜索");render();return;}
        String[] hosts=candidates.toArray(new String[0]);showDialog(new AlertDialog.Builder(this).setTitle("选择来源手机").setItems(hosts,(d,index)->{if(!life.active()&&!life.cleaning)life.connect(hosts[index],null);render();}).setNegativeButton("取消",null));
    }
    private void manualConnection(){
        if(life.active()||life.cleaning){toast("请先结束当前连接");return;}
        LinearLayout box=column();box.setPadding(dp(24),dp(8),dp(24),dp(8));box.addView(text("填写手机在当前局域网中的 IPv4 地址。",15,MUTED));
        EditText address=new EditText(this);address.setTextColor(TEXT);address.setHintTextColor(MUTED);address.setTextSize(20);address.setSingleLine(true);address.setInputType(InputType.TYPE_CLASS_PHONE);address.setHint("例如 192.168.43.100");address.setText(life.prefs.getString("host",""));box.addView(address,ui.lp(-1,56));
        box.addView(button("填入手机热点网关",()->{try{WifiManager w=(WifiManager)getApplicationContext().getSystemService(WIFI_SERVICE);android.net.DhcpInfo d=w==null?null:w.getDhcpInfo();if(d==null||d.gateway==0){toast("当前没有可用的 Wi-Fi 网关");return;}int n=d.gateway;address.setText((n&255)+"."+((n>>>8)&255)+"."+((n>>>16)&255)+"."+((n>>>24)&255));}catch(RuntimeException e){toast("无法读取当前热点网关");}}),space());
        box.addView(text("仅在本机连接手机热点时使用网关；手机连接车机热点时，请填写手机自己的地址。",13,MUTED));
        AlertDialog dialog=showDialog(new AlertDialog.Builder(this).setTitle("手动连接").setView(ui.scroll(box)).setNegativeButton("取消",null).setPositiveButton("连接",null));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{if(life.active()||life.cleaning){dialog.dismiss();return;}String host=address.getText().toString().trim();try{Discovery.parseAddress(host);}catch(Exception e){address.setError("请输入有效的 IPv4 地址");return;}dialog.dismiss();life.connect(host,null);render();});
    }
    private void confirm(String title,String message,String positive,Runnable action){showDialog(new AlertDialog.Builder(this).setTitle(title).setMessage(message).setNegativeButton("取消",null).setPositiveButton(positive,(d,w)->action.run()));}
    private AlertDialog showDialog(AlertDialog.Builder builder){
        if(openDialog!=null)openDialog.dismiss();AlertDialog dialog=builder.create();openDialog=dialog;
        Window window=dialog.getWindow();if(window!=null)window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        dialog.show();if(window!=null){window.setBackgroundDrawable(ui.shape(CARD,18,true));int width=getResources().getDisplayMetrics().widthPixels;window.setLayout(Math.min(width-dp(48),dp(720)),-2);window.getDecorView().setSystemUiVisibility(getWindow().getDecorView().getSystemUiVisibility());window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);}
        for(int which:new int[]{AlertDialog.BUTTON_POSITIVE,AlertDialog.BUTTON_NEGATIVE}){Button b=dialog.getButton(which);if(b!=null){b.setTextSize(16);b.setMinHeight(dp(52));b.setTextColor(ACCENT);}}
        return dialog;
    }
    private void fit(){
        if(root==null||life==null||root.getWidth()==0||root.getHeight()==0)return;
        int videoWidth=life.decodedWidth>0?life.decodedWidth:life.width;
        int videoHeight=life.decodedHeight>0?life.decodedHeight:life.height;
        int[] size=ProjectionLayout.fit(root.getWidth(),root.getHeight(),videoWidth,videoHeight);
        FrameLayout.LayoutParams params=(FrameLayout.LayoutParams)surface.getLayoutParams();
        if(params.width!=size[0]||params.height!=size[1])
            surface.setLayoutParams(new FrameLayout.LayoutParams(size[0],size[1],Gravity.CENTER));
    }
    private void applyFullscreen(){
        if(life==null)return;
        Window window=getWindow();
        int flags=View.SYSTEM_UI_FLAG_LAYOUT_STABLE|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            |View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            |View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        if(window.getDecorView().getSystemUiVisibility()!=flags)window.getDecorView().setSystemUiVisibility(flags);
    }
    public void onWindowFocusChanged(boolean focused){super.onWindowFocusChanged(focused);if(focused){applyFullscreen();if(root!=null)root.post(this::fit);}}
    private final Runnable refresh=new Runnable(){public void run(){if(!foreground)return;render();handler.postDelayed(this,700);}};
    protected void onStart(){super.onStart();if(life.disposed)life=LifeRuntime.get(this);foreground=true;applyFullscreen();life.visible(true);Surface target=surface.getHolder().getSurface();if(target!=null&&target.isValid())life.attach(this,target);handler.post(refresh);if(life.car&&life.prefs.getBoolean("auto_hotspot",false))life.hardware.enableHotspot();}
    private void applyDisplayRate() {
        Surface target = foreground && life.firstFrame && life.projection ? surface.getHolder().getSurface() : null;
        displayRate.update(this, target, life.videoFps, life.car && life.prefs.getBoolean("e01_refresh_hint",true));
    }
    protected void onStop(){foreground=false;projectionTouch.cancel();applyDisplayRate();handler.removeCallbacks(refresh);life.attach(this,null);life.visible(false);super.onStop();}
    protected void onDestroy(){if(openDialog!=null)openDialog.dismiss();handler.removeCallbacksAndMessages(null);life.attach(this,null);super.onDestroy();}
    public void surfaceCreated(SurfaceHolder h){if(foreground){life.attach(this,h.getSurface());applyDisplayRate();}}
    public void surfaceChanged(SurfaceHolder h,int f,int w,int height){if(foreground)life.attach(this,h.getSurface());}
    public void surfaceDestroyed(SurfaceHolder h){projectionTouch.cancel();displayRate.update(this,null,0,false);life.attach(this,null);}
    public void onConfigurationChanged(Configuration c){super.onConfigurationChanged(c);applyFullscreen();String previous=page;home.removeView(dashboard);dashboard=createDashboard();home.addView(dashboard,0,new FrameLayout.LayoutParams(-1,-1));if(!previous.equals("home"))showSettings(previous);render();handler.post(this::fit);}
    public void onBackPressed(){if(life.firstFrame&&life.projection){life.projection=false;render();}else if(!page.equals("home")){showHome();render();}else returnDesktop();}
    private void openSettings(String action){try{startActivity(new Intent(action));}catch(RuntimeException e){toast("系统未提供此设置入口");}}
    private interface Change {void set(boolean value);}
    private static final String[] KEY_NAMES={"上一首键","下一首键","播放键短按","语音键短按"},KEY_PREFS={"key_previous","key_next","key_play","key_voice"},DEFAULTS={"previous","next","play_pause","voice"};
    private static final String[] ACTIONS={"previous","next","play_pause","voice","home","map","music","disabled"},LABELS={"上一首","下一首","播放／暂停","手机语音","CarLife 主页","地图","音乐","不接管"};
    private void mapping(){
        String[] items=new String[4];for(int i=0;i<4;i++){String saved=life.prefs.getString(KEY_PREFS[i],DEFAULTS[i]);int a=Arrays.asList(ACTIONS).indexOf(saved);items[i]=KEY_NAMES[i]+" → "+LABELS[a<0?i:a];}
        showDialog(new AlertDialog.Builder(this).setTitle("方向盘按键映射").setItems(items,(d,key)->showDialog(new AlertDialog.Builder(this).setTitle(KEY_NAMES[key]).setSingleChoiceItems(LABELS,Arrays.asList(ACTIONS).indexOf(life.prefs.getString(KEY_PREFS[key],DEFAULTS[key])),(dialog,a)->{life.prefs.edit().putString(KEY_PREFS[key],ACTIONS[a]).apply();if(key==2&&life.firstFrame&&life.car)life.hardware.interceptPlay(a!=7);dialog.dismiss();}).setNegativeButton("取消",null))).setPositiveButton("完成",null));
    }
    private void protocolVersion(){
        if(life.active()||life.cleaning){toast("请先断开投屏再选择协议");return;}
        ProtocolProfile[] modes=ProtocolProfile.values();
        int selected=ProtocolProfile.saved(life.prefs.getString("carlife_protocol",null)).ordinal();
        showDialog(new AlertDialog.Builder(this).setTitle("CarLife 协议 · 下次连接生效")
            .setSingleChoiceItems(new String[]{modes[0].label,modes[1].label},selected,(dialog,index)->{
                dialog.dismiss();if(life.active()||life.cleaning){toast("请先断开投屏");return;}
                life.prefs.edit().putString("carlife_protocol",modes[index].id).apply();showSettings("connection");render();
            }).setNegativeButton("取消",null));
    }
    private void frameRate(){
        CarLifeSession own=life.session;
        boolean live=own!=null&&own.canChangeFrameRate();
        if((life.active()&&!live)||life.cleaning){toast("请先断开投屏再调整帧率");return;}
        VideoFrameRate[] rates=VideoFrameRate.values();
        int selected=VideoFrameRate.saved(life.prefs.getString("video_fps",null)).ordinal();
        showDialog(new AlertDialog.Builder(this).setTitle(live?"投屏帧率 · 等待手机确认":"投屏帧率 · 下次连接生效")
            .setSingleChoiceItems(new String[]{"30 fps · 标准（默认）","60 fps · 高帧率（测试）"},selected,(dialog,index)->{
                if(life.cleaning||(life.active()&&(life.session!=own||own==null||!own.requestFrameRate(rates[index].fps)))){dialog.dismiss();toast("当前不能切换帧率，请等待或重新连接");return;}
                life.prefs.edit().putString("video_fps",rates[index].id).apply();dialog.dismiss();
                if(page.equals("display"))showSettings("display");render();
            }).setNegativeButton("取消",null));
    }
    private String connectionReport(){return life.log.report()+"\n当前投屏状态："+life.title+"\n当前辅助蓝牙："+life.profileStatus+"\n本机地址："+life.addresses();}
    private void diagnostics(){
        final String[] report={connectionReport()};TextView v=text(report[0],14,TEXT);v.setTextIsSelectable(true);v.setPadding(dp(20),dp(8),dp(20),dp(8));ScrollView scroll=ui.scroll(v);
        AlertDialog dialog=showDialog(new AlertDialog.Builder(this).setTitle("连接记录 · 最新在下方").setView(scroll)
            .setPositiveButton("复制记录",(d,w)->{((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("06Life 连接记录",report[0]));toast("记录已复制");})
            .setNeutralButton("清空日志",null).setNegativeButton("关闭",null));
        Button clear=dialog.getButton(AlertDialog.BUTTON_NEUTRAL);clear.setTextSize(16);clear.setTextColor(ACCENT);clear.setMinHeight(dp(52));
        clear.setOnClickListener(button->{
            ui.enabled(clear,false);ui.enabled(dialog.getButton(AlertDialog.BUTTON_POSITIVE),false);clear.setText("正在清空");
            life.log.clear(success->handler.post(()->{
                if(isFinishing()||!dialog.isShowing())return;
                report[0]=connectionReport();v.setText(report[0]);scroll.post(()->scroll.fullScroll(View.FOCUS_DOWN));
                clear.setText("清空日志");ui.enabled(clear,true);ui.enabled(dialog.getButton(AlertDialog.BUTTON_POSITIVE),true);
                toast(success?"历史日志已清空，新的连接记录会继续保存":"日志未全部清空，请稍后重试");
            }));
        });
        scroll.post(()->scroll.fullScroll(View.FOCUS_DOWN));
    }
    private void chooseBluetooth(int mode){if(mode==1&&Build.VERSION.SDK_INT<28){toast("此系统请使用原车蓝牙");return;}ArrayList<String> needed=new ArrayList<>();if(Build.VERSION.SDK_INT>=31&&checkCallingOrSelfPermission("android.permission.BLUETOOTH_CONNECT")!=PackageManager.PERMISSION_GRANTED)needed.add("android.permission.BLUETOOTH_CONNECT");
        if(mode==2&&Build.VERSION.SDK_INT>=23&&checkCallingOrSelfPermission("android.permission.ACCESS_FINE_LOCATION")!=PackageManager.PERMISSION_GRANTED)needed.add("android.permission.ACCESS_FINE_LOCATION");
        if(!needed.isEmpty()){pendingBluetooth=mode;try{Activity.class.getMethod("requestPermissions",String[].class,int.class).invoke(this,new Object[]{needed.toArray(new String[0]),606});}catch(Exception e){toast("请在系统中允许蓝牙或位置权限");}return;}
        try{BluetoothAdapter b=BluetoothAdapter.getDefaultAdapter();if(b==null||!b.isEnabled()){toast("请先开启系统蓝牙");return;}ArrayList<BluetoothDevice> peers=new ArrayList<>(b.getBondedDevices());Collections.sort(peers,(a,c)->peer(a).compareTo(peer(c)));if(peers.isEmpty()){toast("请先在系统蓝牙中配对手机");return;}
            String[] names=new String[peers.size()];int selected=0;for(int i=0;i<names.length;i++){names[i]=peer(peers.get(i));if(peers.get(i).getAddress().equals(life.prefs.getString("bootstrap_peer","")))selected=i;}final int[] choice={selected};
            showDialog(new AlertDialog.Builder(this).setTitle(mode==1?"选择要保持连接的手机":"选择 CarLife 来源手机").setSingleChoiceItems(names,selected,(d,i)->choice[0]=i).setPositiveButton(mode==1?"建立辅助连接":"开始引导",(d,w)->{BluetoothDevice p=peers.get(choice[0]);life.prefs.edit().putString("bootstrap_peer",p.getAddress()).apply();if(mode==1)life.profile(p);else life.bootstrap(p);}).setNegativeButton("取消",null));
        }catch(SecurityException e){toast("蓝牙权限未允许");}}
    public void onRequestPermissionsResult(int code,String[] permissions,int[] result){if(code==606){if(result.length==0)return;for(int value:result)if(value!=PackageManager.PERMISSION_GRANTED){toast("请允许所需权限后重试");return;}chooseBluetooth(pendingBluetooth);}}
    private String peer(BluetoothDevice d){String n=d.getName();return(n==null?"手机":n)+" · "+d.getAddress();}
    private int dp(float n){return ui.dp(n);}
    private TextView text(String s,int size,int color){return ui.text(s,size,color,false);}
    private LinearLayout column(){return ui.column();}
    private LinearLayout.LayoutParams space(){LinearLayout.LayoutParams p=ui.lp(-1,-2);p.topMargin=dp(8);p.bottomMargin=dp(8);return p;}
    private Button button(String s,Runnable action){return ui.button(s,false,action);}
    private void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
}
