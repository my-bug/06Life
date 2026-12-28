/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver;
import android.bluetooth.*;
import android.content.*;
import android.media.*;
import android.graphics.Bitmap;
import java.util.concurrent.*;
import android.media.session.*;
import android.net.*;
import android.net.wifi.*;
import android.os.*;
import android.view.*;
import com.sixcast.receiver.core.*;
import java.net.*;
import java.util.*;
import javax.net.SocketFactory;
/** Application-owned connection. Activities attach a view, never own sockets or audio. */
final class LifeRuntime {
    private static LifeRuntime instance;
    static synchronized LifeRuntime get(Context c){if(instance==null)instance=new LifeRuntime(c);return instance;}
    static synchronized LifeRuntime peek(){return instance;}
    final Context context;final SharedPreferences prefs;final LifeLog log;final Handler main=new Handler(Looper.getMainLooper());
    final AutoConnect automatic=new AutoConnect();final E01Hardware hardware;final boolean car=E01Hardware.supported();
    volatile CarLifeSession session;volatile VideoSink video;volatile AudioSink audio;
    BluetoothProfileLink profile;CarLifeBluetoothBootstrap bootstrap;boolean cleaning,visible,disposed,projection=true,call;volatile boolean firstFrame,musicPlaying;
    volatile int width=CarLifeSession.REQUEST_WIDTH,height=CarLifeSession.REQUEST_HEIGHT,decodedWidth,decodedHeight,videoFps,generation;boolean muted;
    String title="等待手机开始连接",detail="两台设备连在同一网络，在手机上点开始连接即可。",bluetoothStatus="",profileStatus="辅助蓝牙尚未开启";
    Discovery discovery;private volatile Surface surface;private Object surfaceOwner;private final Object mediaLock=new Object();private MediaSession media;private long mediaDuration=-1,mediaPosition=PlaybackState.PLAYBACK_POSITION_UNKNOWN;private boolean transportMusicKnown;private final WheelInput keyFilter=new WheelInput();
    private final VideoVisibility videoVisibility=new VideoVisibility();
    private volatile int videoGeneration;
    private VideoSink.Parameters savedParameters;
    private VideoSink retiredVideo;
    private int fatalVideoRetries,voiceState,artworkVersion;
    private E01RouteCard routeCard;
    private final E01Instrument instrument;
    private final E01AmapOutput amap;
    private volatile boolean cardTakeover;
    private boolean guidanceWanted(){
        return car?(cardTakeover||prefs.getBoolean("shanhai",false)):prefs.getBoolean("tbt",false);
    }
    private String currentTrack="";
    private Bitmap currentArt;
    private boolean phoneVideo;
    boolean instrumentSource(){return session!=null&&session.active()&&(phoneVideo||firstFrame);}
    private void sourceStarted(int token){
        if(token!=generation||session==null||!session.active()||phoneVideo||disposed)return;
        phoneVideo=true;
        instrumentSettings(false);
    }
    void instrumentTheme(ClusterTheme selected){
        prefs.edit().putInt("cluster_theme",selected.id).apply();
        if(instrument!=null)instrument.theme(selected);
    }
    void instrumentSettings(boolean restore){
        if(instrument==null)return;
        boolean active=instrumentSource()&&prefs.getBoolean("shanhai",false);
        if(instrumentSource()&&!active)addLog("仪表投屏未开启 · 路口卡片由独立开关控制");
        amap.update(active&&prefs.getBoolean("pause_oem_guidance",true));
        if(firstFrame)guidance(guidanceWanted());
        instrument.checking(prefs.getBoolean("cluster_verify",true));
        instrument.enable(active,prefs.getInt("cluster_color",0),prefs.getInt("cluster_text",0));
        if(active&&restore){addLog("手动恢复仪表投屏");instrument.restore();}
    }
    private boolean turnReceived;
    void guidance(boolean enabled){
        if(session!=null)session.setGuidanceEnabled(enabled);
        if(!enabled)clearTurn("关闭路口卡片");
    }
    private void clearTurn(String reason){
        if(turnReceived)addLog("清除路口卡片 · "+reason);
        if(instrument!=null)instrument.playback.prairie.guidance(null,0);
        turnReceived=false;
        if(routeCard!=null)routeCard.show(null);
    }
    private void turn(int token,TurnGuidance next){
        if(token!=generation||session==null||!session.guidanceSubscribed()||!guidanceWanted())return;
        if(next==null){clearTurn("手机隐藏路口或指引不可用");return;}
        if(!turnReceived)addLog("已收到手机路口指引 · 未解析到逐车道数据");
        // Observe accepted phone guidance before the OEM card coalesces duplicate writes.
        if(instrument!=null)instrument.playback.prairie.guidance(next,SystemClock.elapsedRealtime());
        turnReceived=true;
        if(car){
            routeCard.show(next);
        }
    }
    private final ThreadPoolExecutor artworkWorker=new ThreadPoolExecutor(1,1,15,TimeUnit.SECONDS,
            new ArrayBlockingQueue<Runnable>(1),r->{Thread t=new Thread(r,"06Life-artwork");t.setDaemon(true);return t;},new ThreadPoolExecutor.DiscardOldestPolicy());
    private WifiManager.MulticastLock multicast;private WifiManager.WifiLock wifiLock;private PowerManager.WakeLock wake;
    private LifeRuntime(Context c){context=c.getApplicationContext();prefs=context.getSharedPreferences("06cast",Context.MODE_PRIVATE);log=LifeLog.get(context);
        if(!prefs.contains("instance"))prefs.edit().putString("instance",UUID.randomUUID().toString()).apply();
        automatic.enter(prefs.getBoolean("automatic_connect",true));
        amap=car?E01AmapOutput.get(context,prefs,log::add):null;
        if(car)amap.update(false);
        if(car)routeCard=new E01RouteCard(context,this::addLog);
        instrument=car?new E01Instrument(context,routeCard,this::addLog):null;
        hardware=new E01Hardware(context,new E01Hardware.Listener(){public void log(String s){addLog(s);}public void state(String s,boolean active){bluetoothStatus=s;call=active;AudioSink sink=audio;if(sink!=null)sink.call(active);addLog(s);}public boolean key(int key,int source){return wheel(key,source);}});
        hardware.start();addLog("06Life "+BuildConfig.VERSION_NAME+" · "+Build.MODEL+" / "+Build.DEVICE+" · Android "+Build.VERSION.RELEASE+(car?" · E01 适配":" · 通用模式"));main.post(tick);
    }
    void addLog(String text){log.add(text);}
    boolean active(){return session!=null||bootstrap!=null;}
    boolean background(){return prefs.getBoolean("background_wait",car);}
    void visible(boolean value){visible=value;automatic.available(value||background());
        if(value){if(audio!=null)audio.resumeFocus();if(automatic.enabled()&&!automatic.paused()&&!active())ensureDiscovery();}
        else if(!background()&&!active())stopDiscovery();updateService();}
    void attach(Object owner,Surface value){synchronized(mediaLock){if(value==null&&surfaceOwner!=owner)return;surfaceOwner=value==null?null:owner;surface=value;VideoSink sink=video;if(sink!=null)sink.attach(value);}}
    void status(String name,String text){boolean changed=!name.equals(title)||!text.equals(detail);title=name;detail=text;if(changed)ProjectionService.refresh();}
    void auto(boolean enabled){prefs.edit().putBoolean("automatic_connect",enabled).apply();automatic.enabled(enabled);automatic.available(visible||background());
        if(enabled)search();else{stopDiscovery();status("自动连接已关闭","仍可手动搜索或填写手机地址。");updateService();}}
    void search(){if(active()||cleaning)return;automatic.resume();automatic.available(visible||background());stopDiscovery();status("等待手机开始连接","保持同一网络，在手机点开始连接；发现多台手机时请选择。");ensureDiscovery();}
    List<String> candidates(){return automatic.candidates(SystemClock.elapsedRealtime());}
    private void ensureDiscovery(){if(discovery!=null||active()||cleaning||disposed||(!visible&&!background()))return;acquire();Discovery own=new Discovery();discovery=own;
        own.start(new Discovery.Listener(){public void found(String host){main.post(()->{if(discovery==own&&!active()&&localPhone(host))automatic.found(host,SystemClock.elapsedRealtime());});}
            public void note(String text){main.post(()->{if(discovery==own){addLog(text);status("无线发现暂不可用",text);}});}});updateService();}
    private void stopDiscovery(){Discovery d=discovery;discovery=null;if(d!=null)d.close();}
    private final Runnable tick=new Runnable(){public void run(){if(disposed)return;
        if(discovery!=null&&!active()){String host=automatic.take(SystemClock.elapsedRealtime());if(host!=null){addLog("根据手机广播自动连接："+host);connect(host,null);}else if(automatic.choosing())status("发现多台手机","请选择下方目标手机。");}
        updateVideoUse();VideoSink sink = video; if (sink != null) sink.report(System.nanoTime());
        if(wake!=null&&(active()||(!visible&&discovery!=null))&&!wake.isHeld())wake.acquire(600000);main.postDelayed(this,500);}};
    private boolean localPhone(String host){try{ArrayList<LocalNetwork.Link> links=new ArrayList<>();Enumeration<NetworkInterface> all=NetworkInterface.getNetworkInterfaces();while(all!=null&&all.hasMoreElements()){NetworkInterface n=all.nextElement();if(!n.isUp()||n.isLoopback())continue;for(InterfaceAddress a:n.getInterfaceAddresses()){if(a.getAddress().getHostAddress().equals(host))return false;links.add(new LocalNetwork.Link(n.getName(),a.getAddress(),a.getNetworkPrefixLength()));}}return LocalNetwork.select(Discovery.parseAddress(host),links)!=null;}catch(Exception e){return false;}}
    String addresses(){StringBuilder out=new StringBuilder();try{Enumeration<NetworkInterface> all=NetworkInterface.getNetworkInterfaces();while(all!=null&&all.hasMoreElements()){NetworkInterface n=all.nextElement();if(!n.isUp()||n.isLoopback())continue;for(InterfaceAddress a:n.getInterfaceAddresses())if(a.getAddress() instanceof Inet4Address){if(out.length()>0)out.append(" / ");out.append(a.getAddress().getHostAddress());}}}catch(Exception ignored){}return out.length()==0?"请连接手机热点或原车热点":out.toString();}
    void connect(String host,CarLifeSession.SocketFactory dedicated){if(session!=null||cleaning||disposed)return;try{Discovery.parseAddress(host);}catch(Exception e){status("手机地址无效",e.getMessage());return;}
        stopDiscovery();automatic.begin();acquire();prefs.edit().putString("host",host).apply();phoneVideo=firstFrame=false;projection=true;transportMusicKnown=false;mediaDuration=-1;mediaPosition=PlaybackState.PLAYBACK_POSITION_UNKNOWN;decodedWidth=decodedHeight=videoFps=0;muted=false;fatalVideoRetries=voiceState=0;videoVisibility.reset();savedParameters=null;final int token=++generation;
        if(car){
            cardTakeover=prefs.getBoolean("tbt",false);
            routeCard.select(cardTakeover?null:body->instrument.send(0x76b,body));
        }
        VideoFrameRate frameRate=VideoFrameRate.saved(prefs.getString("video_fps",null));
        ProtocolProfile protocol=ProtocolProfile.saved(prefs.getString("carlife_protocol",null));
        CarLifeSession.Config config=new CarLifeSession.Config(host,prefs.getString("instance","06life"),frameRate.fps,protocol,
                prefs.getBoolean("carlife_encryption",false),prefs.getBoolean("carlife_aac",false));
        audio=new AudioSink(context,new AudioSink.Listener(){
            public void musicSamples(byte[] pcm,int bits){
                if(token==generation&&instrument!=null)instrument.musicSamples(pcm,bits);
            }
            public void log(String text){if(token==generation)addLog(text);}public void music(boolean value){main.post(()->{if(token==generation){transportMusicKnown=true;musicPlaying=value;updateMedia();}});}public void promptDone(int channel){CarLifeSession own=session;if(token==generation&&own!=null)own.promptDone(channel);}public void permanentFocusLost(){main.post(()->{CarLifeSession own=session;if(token==generation&&own!=null&&own.profile().modern())own.pauseMedia();});}},protocol.modern());audio.call(call);
        session=new CarLifeSession(config,dedicated!=null?dedicated:wifiSocketFactory(host),new CarLifeSession.Listener(){
            public void status(String stage,String text){main.post(()->{if(token==generation)LifeRuntime.this.status(stage,text);});}
            public void log(String text){if(token==generation)addLog(text);}
            public void videoSize(int w,int h,int fps){synchronized(mediaLock){if(token!=generation)return;
                boolean changed=width!=w||height!=h;width=w;height=h;videoFps=fps;
                if(changed)savedParameters=null;
                if(session!=null&&session.videoPaused())return;
                installVideo(token,false,null);
            }}
            public void videoRate(int fps){synchronized(mediaLock){if(token==generation){videoFps=fps;VideoSink sink=video;if(sink!=null)sink.frameRate(fps);}}}
            public void video(byte[] data,long stamp)throws Exception{video(data,stamp,System.nanoTime());}
            private boolean notifiedInstrument;
            public void video(byte[] data,long stamp,long arrived)throws Exception{
                if(token!=generation)return;
                // The local canvas needs a live CarLife source, not a decoder surface on display 0.
                if(car&&!notifiedInstrument){notifiedInstrument=true;main.post(()->sourceStarted(token));}
                VideoSink sink=video;
                if(sink!=null)sink.offer(data,stamp,arrived);
            }
            public void touchWritten(long enqueued,long writing,long written){VideoSink sink=video;if(token==generation&&sink!=null)sink.touchWritten(enqueued,writing,written);}
            private long nextLevel;
            public void audio(int channel,Wire.Frame frame)throws Exception{
                AudioSink sink=audio;if(token!=generation||sink==null)return;
                sink.accept(channel,frame);
                if(instrument==null||channel!=4)return;
                long now=SystemClock.elapsedRealtime();
                if(frame.type==0x50003&&now>=nextLevel){
                    nextLevel=now+48;
                    byte[] data=frame.payload;int peak=0;
                    for(int i=0;i+1<data.length;i+=16)peak=Math.max(peak,Math.abs((data[i]&255)|(data[i+1]<<8)));
                    final float amplitude=Math.min(1,peak/15500f);
                    main.post(()->{if(token==generation){instrument.playback.speech(amplitude,now);instrument.refresh();}});
                }else if(frame.type==0x50004||frame.type==0x50006||frame.type==0x50008){
                    main.post(()->{if(token==generation)instrument.playback.endSpeech();});
                }
            }
            public void moduleStatus(int module,int state){main.post(()->{if(token!=generation)return;
                if(module==2&&(state==0||state==2))clearTurn(state==2?"手机导航结束":"导航空闲或取消订阅");
                if(module==4){
                    voiceState=state;
                    if(instrument!=null){instrument.playback.module(state,SystemClock.elapsedRealtime());instrument.refresh();}
                }
                if(module==3&&(state==0||state==1)&&!transportMusicKnown){musicPlaying=state==1;updateMedia();}
            });}
            public void mediaInfo(String title,String artist,String album,long durationMs,byte[] artwork){main.post(()->publishMediaInfo(token,title,artist,album,durationMs,artwork));}
            public void uiSound(){main.post(()->{if(token==generation&&visible&&projection&&prefs.getBoolean("ui_sound",false)&&audio!=null)audio.uiSound();});}
            public void mediaProgress(long positionMs){main.post(()->{if(token==generation&&(mediaDuration<0||positionMs<=mediaDuration+2000)){mediaPosition=positionMs;
                if(instrument!=null&&prefs.getBoolean("music_info",true)){
                    instrument.playback.progress(positionMs,SystemClock.elapsedRealtime());instrument.refresh();
                }
                updateMedia();}});}
            public void projection(boolean value){main.post(()->{if(token==generation){projection=value;updateVideoUse();}});}
            public void disconnected(String reason){main.post(()->{if(token!=generation||session==null)return;boolean retry=session.retryableFailure()&&bootstrap==null;automatic.failed(SystemClock.elapsedRealtime(),retry);closeSession(reason);
                if(automatic.enabled()&&!automatic.paused()){status("等待手机重新连接","收到手机新广播后有限重试。");ensureDiscovery();}});}
        },new VehicleExtensions(){
            private final Set<String> forms=new HashSet<>();
            public void navigation(int type,Proto.Message info){
                if(token!=generation||type==0x10044||!guidanceWanted())return;
                if(forms.size()<12){
                    String form="0x"+Integer.toHexString(type)+" 字段 "+info.fieldIds();
                    if(forms.add(form))addLog("导航消息 "+form);
                }
                if(type!=0x10030)return;
                TurnGuidance next=TurnGuidance.parse(info);
                main.post(()->turn(token,next));
            }
        });
        startMedia();updateService();status("正在连接手机",host);
        try {
            WifiManager wifi = (WifiManager)context.getSystemService(Context.WIFI_SERVICE);
            WifiInfo info = wifi == null ? null : wifi.getConnectionInfo();
            if (info != null && info.getIpAddress() != 0 && info.getFrequency() > 0)
                addLog("车机作为 Wi-Fi 客户端时的频率：" + info.getFrequency() + " MHz");
        } catch (RuntimeException ignored) { }
        addLog("连接来源手机 "+host+" · CarLife "+protocol.id+" · "+CarLifeSession.REQUEST_WIDTH+"×"+CarLifeSession.REQUEST_HEIGHT+" · 请求 "+config.fps+" fps");session.start();
    }
    // Called under mediaLock. Do not join a decoder on the activity thread.
    private void installVideo(int token,boolean resume,VideoSink.Parameters params){
        VideoSink old=video!=null?video:retiredVideo;retiredVideo=null;
        final int slot=++videoGeneration;
        if(old!=null)old.close();
        video=new VideoSink(surface,width,height,videoFps,prefs.getBoolean("mtk_low_latency",true),
                prefs.getBoolean("e01_direct_video",true),params,resume,old,new VideoSink.Listener(){
            public void firstFrame(){main.post(()->{if(!validVideo(token,slot))return;boolean initial=!firstFrame;
                firstFrame=true;CarLifeSession own=session;own.videoRendered();musicInfo(prefs.getBoolean("music_info",true));guidance(guidanceWanted());
                if(initial){if(car)sourceStarted(token);automatic.connected(SystemClock.elapsedRealtime());if(car)hardware.interceptPlay(!"disabled".equals(prefs.getString("key_play","play_pause")));}
                status("手机已连接","返回车机首页或倒车遮挡时，会话继续保持。");addLog(initial?"已提交首帧画面":"已恢复投屏画面");
            });}
            public void formatChanged(int w,int h){if(validVideo(token,slot)){decodedWidth=w;decodedHeight=h;}}
            public void failed(String reason){main.post(()->recoverVideo(token,slot,reason));}
            public void log(String text){if(validVideo(token,slot))addLog(text);}
            public void resetEncoder(){CarLifeSession own=session;if(validVideo(token,slot)&&own!=null)own.resetVideoEncoder();}
            public void decoderError(){CarLifeSession own=session;if(validVideo(token,slot)&&own!=null)own.reportVideoError();}
        });
    }
    private boolean validVideo(int token,int slot){return token==generation&&slot==videoGeneration&&session!=null;}
    private void recoverVideo(int token,int slot,String reason){
        if(!validVideo(token,slot)||session.videoPaused())return;
        CarLifeSession own=session;own.reportVideoError();addLog(reason);
        if(fatalVideoRetries++>=1){main.postDelayed(()->{if(validVideo(token,slot)&&!own.videoPaused())own.fail(reason);},250);return;}
        synchronized(mediaLock){if(!validVideo(token,slot))return;VideoSink current=video;
            installVideo(token,true,current==null?null:current.parameters());}
        own.recoverVideo();
    }
    void updateVideoUse(){
        CarLifeSession own=session;Surface window=surface;
        boolean ready=own!=null&&own.active()&&firstFrame;
        VideoVisibility.Action action=videoVisibility.update(ready,ready&&own.profile().modern()&&prefs.getBoolean("pause_hidden_video",true),
                visible&&projection&&window!=null&&window.isValid(),SystemClock.elapsedRealtime());
        if(action==VideoVisibility.Action.PAUSE){
            if(!own.pauseVideo()){videoVisibility.reset();return;}
            synchronized(mediaLock){VideoSink old=video;video=null;++videoGeneration;
                if(old!=null){savedParameters=old.parameters();retiredVideo=old;old.close();}}
        }else if(action==VideoVisibility.Action.RESUME&&own.videoPaused()){
            synchronized(mediaLock){installVideo(generation,true,savedParameters);}
            own.resumeVideo();
        }
    }
    void musicInfo(boolean enabled){
        CarLifeSession own=session;if(own!=null)own.setMusicInfoEnabled(enabled);
        if(!enabled){
            artworkVersion++;currentTrack="";currentArt=null;
            if(media!=null)media.setMetadata(null);
            if(instrument==null)return;
            instrument.playback.track(-1,true);
            instrument.media("","",null);
        }
    }
    private void publishMediaInfo(int token,String title,String artist,String album,long durationMs,byte[] artwork){
        if(token!=generation||media==null||!prefs.getBoolean("music_info",true))return;
        String key=title+"\n"+artist+"\n"+album;
        boolean changed=!key.equals(currentTrack);
        currentTrack=key;
        mediaDuration=durationMs;
        if(changed){mediaPosition=PlaybackState.PLAYBACK_POSITION_UNKNOWN;currentArt=null;}
        boolean hasImage=artwork!=null&&artwork.length>0;
        if(changed||hasImage)artworkVersion++;
        int revision=artworkVersion;
        if(instrument!=null){
            instrument.playback.track(durationMs,changed);
            if(changed)instrument.media(title,artist.isEmpty()?album:artist,null);
            instrument.refresh();
        }
        MediaMetadata.Builder metadata=new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE,title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST,artist).putString(MediaMetadata.METADATA_KEY_ALBUM,album);
        if(durationMs>=0)metadata.putLong(MediaMetadata.METADATA_KEY_DURATION,durationMs);
        MediaMetadata base=metadata.build();
        if(currentArt!=null)metadata.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART,currentArt);
        media.setMetadata(metadata.build());updateMedia();
        if(changed||hasImage)artworkWorker.getQueue().clear();
        if(!hasImage)return;
        artworkWorker.execute(()->{Bitmap cover=MediaArtwork.decode(artwork);if(cover==null)return;
            main.post(()->{if(token!=generation||revision!=artworkVersion||media==null){cover.recycle();return;}
                currentArt=cover;
                if(instrument!=null)instrument.cover(cover);
                media.setMetadata(new MediaMetadata.Builder(base).putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART,cover).build());
            });
        });
    }
    void disconnect(String reason){automatic.pause();stopDiscovery();closeSession(reason);}
    private void closeSession(String reason){
        currentTrack="";currentArt=null;
        phoneVideo=false;
        if(amap!=null)amap.update(false);
        if(instrument!=null)instrument.disconnected();
        clearTurn("连接结束");CarLifeSession s;VideoSink v;AudioSink a;synchronized(mediaLock){generation++;videoGeneration++;s=session;session=null;v=video!=null?video:retiredVideo;video=null;retiredVideo=null;savedParameters=null;a=audio;audio=null;}if(s!=null)s.close();if(v!=null)v.close();if(a!=null)a.close();videoVisibility.reset();artworkVersion++;artworkWorker.getQueue().clear();
        if(bootstrap!=null){CarLifeBluetoothBootstrap b=bootstrap;bootstrap=null;cleaning=true;b.close(()->{cleaning=false;updateService();});}
        if(media!=null){media.setActive(false);media.release();media=null;}if(car)hardware.interceptPlay(false);firstFrame=false;videoFps=0;musicPlaying=false;
        status("连接已结束",reason+(automatic.enabled()&&automatic.paused()?"\n自动连接已暂停，点恢复自动连接继续。":""));addLog(reason);updateService();}
    void bootstrap(BluetoothDevice peer){if(active()||cleaning)return;stopDiscovery();automatic.begin();acquire();bootstrap=new CarLifeBluetoothBootstrap(context,peer,new CarLifeBluetoothBootstrap.Listener(){
        public void status(String a,String b){LifeRuntime.this.status(a,b);}public void log(String s){addLog(s);}public void connect(String host,CarLifeSession.SocketFactory factory){if(bootstrap!=null)LifeRuntime.this.connect(host,factory);}public void failed(String reason){if(bootstrap!=null)disconnect(reason);}});bootstrap.start();updateService();}
    void profile(BluetoothDevice peer){if(Build.VERSION.SDK_INT<28||profile!=null)return;final BluetoothProfileLink[] own=new BluetoothProfileLink[1];
        try{own[0]=new HidProfileLinkApi28(context,peer,new BluetoothProfileLink.Listener(){public void status(String text){if(profile==own[0]){profileStatus=text;addLog(text);}}public void ended(String text){if(profile==own[0]){profile=null;profileStatus=text;addLog(text);updateService();}}});profile=own[0];profile.start();updateService();}catch(RuntimeException|LinkageError e){stopProfile();profileStatus="辅助蓝牙不可用："+e.getClass().getSimpleName();}}
    void stopProfile(){BluetoothProfileLink p=profile;profile=null;if(p!=null)p.close();profileStatus="辅助蓝牙已关闭";updateService();}
    boolean wheel(int key,int source){if(session==null||!firstFrame||key<0||key>3)return false;String option=prefs.getString(new String[]{"key_previous","key_next","key_play","key_voice"}[key],new String[]{"previous","next","play_pause","voice"}[key]);if("disabled".equals(option))return false;
        synchronized(keyFilter){if(!keyFilter.accept(key,source,SystemClock.elapsedRealtime()))return true;}
        final int token=generation;main.post(()->{if(token!=generation||session==null||!firstFrame)return;int code="voice".equals(option)?WheelInput.voiceCode(voiceState):WheelInput.code(option,musicPlaying);if(code!=0){session.hardKey(code);if("play_pause".equals(option)){musicPlaying=!musicPlaying;updateMedia();}addLog("按键映射："+option+" → "+code);}});return true;}
    void launch(int mode){CarLifeSession s=session;if(s!=null){projection=true;updateVideoUse();s.launch(mode);}}
    void mute(){muted=!muted;AudioSink a=audio;if(a!=null)a.setMuted(muted);}
    private void startMedia(){if(media!=null)media.release();media=new MediaSession(context,"06Life");media.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS|MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        media.setCallback(new MediaSession.Callback(){public void onSkipToNext(){wheel(WheelInput.NEXT,0);}public void onSkipToPrevious(){wheel(WheelInput.PREVIOUS,0);}public void onPlay(){if(session!=null)session.hardKey(31);}public void onPause(){if(session!=null){if(session.profile().modern())session.pauseMedia();session.hardKey(32);}}
            public boolean onMediaButtonEvent(Intent intent){KeyEvent key=intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);if(key==null)return false;int physical=key.getKeyCode()==KeyEvent.KEYCODE_MEDIA_PREVIOUS?0:key.getKeyCode()==KeyEvent.KEYCODE_MEDIA_NEXT?1:key.getKeyCode()==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE?2:-1;
                if(physical<0)return super.onMediaButtonEvent(intent);if(key.getAction()==KeyEvent.ACTION_UP)return wheel(physical,0);return true;}} ,main);
        media.setActive(true);updateMedia();}
    private void updateMedia(){
        if(instrument!=null)instrument.playback.playing(musicPlaying,SystemClock.elapsedRealtime());
        if(media!=null)media.setPlaybackState(new PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY|PlaybackState.ACTION_PAUSE|PlaybackState.ACTION_SKIP_TO_NEXT|PlaybackState.ACTION_SKIP_TO_PREVIOUS|PlaybackState.ACTION_PLAY_PAUSE).setState(musicPlaying?PlaybackState.STATE_PLAYING:PlaybackState.STATE_PAUSED,mediaPosition,musicPlaying?1f:0f).build());}
    private void acquire(){try{WifiManager w=(WifiManager)context.getSystemService(Context.WIFI_SERVICE);if(multicast==null){multicast=w.createMulticastLock("06Life-discovery");multicast.setReferenceCounted(false);}if(!multicast.isHeld())multicast.acquire();
        if(wifiLock==null){wifiLock=w.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF,"06Life-stream");wifiLock.setReferenceCounted(false);}if(!wifiLock.isHeld())wifiLock.acquire();
        if(wake==null){wake=((PowerManager)context.getSystemService(Context.POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"06Life:Session");wake.setReferenceCounted(false);}if(active()&&!wake.isHeld())wake.acquire(600000);
        }catch(RuntimeException e){addLog("系统未允许保持网络活跃："+e.getClass().getSimpleName());}}
    private void release(){if(multicast!=null&&multicast.isHeld())multicast.release();if(wifiLock!=null&&wifiLock.isHeld())wifiLock.release();if(wake!=null&&wake.isHeld())wake.release();}
    boolean needsService(){return !disposed&&(active()||profile!=null||(discovery!=null&&background()));}
    void updateService(){if(!active()&&wake!=null&&wake.isHeld())wake.release();if(needsService())ProjectionService.ensure(context);else{ProjectionService.finish(context);if(discovery==null)release();}}
    void shutdown(){disposed=true;disconnect("已退出 06Life");if(instrument!=null)instrument.shutdown();artworkWorker.shutdownNow();stopProfile();stopDiscovery();main.removeCallbacksAndMessages(null);attach(surfaceOwner,null);hardware.close();release();ProjectionService.finish(context);synchronized(LifeRuntime.class){if(instance==this)instance=null;}}
    private CarLifeSession.SocketFactory wifiSocketFactory(String host) {
        ConnectivityManager manager = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        SocketFactory system = SocketFactory.getDefault();
        try {
            Network[] networks = manager == null ? new Network[0] : manager.getAllNetworks();
            for (Network n : networks) {
                NetworkCapabilities capabilities = manager.getNetworkCapabilities(n);
                if (capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                    addLog("检测到 VPN，投屏连接遵循系统当前网络路由");
                    return system::createSocket;
                }
            }
            java.util.ArrayList<LocalNetwork.Link> links = new java.util.ArrayList<>();
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface iface = interfaces.nextElement();
                if (!iface.isUp() || iface.isLoopback()) continue;
                for (InterfaceAddress address : iface.getInterfaceAddresses())
                    links.add(new LocalNetwork.Link(iface.getName(), address.getAddress(), address.getNetworkPrefixLength()));
            }
            LocalNetwork.Link local = LocalNetwork.select(Discovery.parseAddress(host), links);
            if (local != null) {
                CarLifeSession.SocketFactory bound = LocalNetwork.bind(system::createSocket, local.address);
                for (Network n : networks) {
                    LinkProperties properties = manager.getLinkProperties(n);
                    NetworkInfo info = manager.getNetworkInfo(n);
                    if (properties != null && local.name.equals(properties.getInterfaceName())
                            && info != null && info.isConnected()) {
                        addLog("投屏连接使用手机所在网络：" + local.name + " · " + local.address.getHostAddress());
                        return new SocketRoute(n.getSocketFactory()::createSocket, bound,
                                () -> addLog("网络专用连接不可用，改用对应本机地址连接"));
                    }
                }
                addLog("投屏连接使用手机所在本地网段：" + local.name + " · " + local.address.getHostAddress());
                return bound;
            }
            addLog("未匹配到唯一的手机本地网段，使用系统网络路由");
        } catch (Exception e) { addLog("未取得手机对应网络，使用系统网络路由"); }
        return system::createSocket;
    }

}
