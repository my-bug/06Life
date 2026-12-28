/* SPDX-License-Identifier: Apache-2.0
 * Message identifiers and schemas reference: Copyright 2017 The Baidu Authors, Apache-2.0.
 */
package com.sixcast.receiver.core;

import com.sixcast.receiver.BuildConfig;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** One explicit connection attempt. Instances cannot reconnect or outlive their Activity owner. */
public final class CarLifeSession implements AutoCloseable {
    public static final int REQUEST_WIDTH = 1920, REQUEST_HEIGHT = 720;
    public static final int[] PORTS = {7240, 8240, 9240, 9241, 9242, 9340};
    private static final int OUTGOING_CAPACITY = 128;
    private static final long TOUCH_BACKLOG_NS = 48_000_000L;
    private static final long TOUCH_SPACING_NS = 8_000_000L;
    private static final String[] CHANNELS = {"控制", "画面", "音乐", "导航播报", "语音播报", "触控"};
    public interface SocketFactory { Socket create() throws IOException; }
    public interface Listener {
        void status(String stage, String detail);
        void log(String message);
        void videoSize(int width, int height, int fps) throws Exception;
        void video(byte[] data, long timestamp) throws Exception;
        default void video(byte[] data, long timestamp, long wireArrivalNs) throws Exception {
            video(data, timestamp);
        }
        default void touchWritten(long enqueuedNs, long writingNs, long writtenNs) { }
        void audio(int channel, Wire.Frame frame) throws Exception;
        default void moduleStatus(int module, int status) { }
        default void mediaInfo(String title, String artist, String album, long durationMs) { }
        default void mediaProgress(long positionMs) { }
        default void videoRate(int fps) { }
        default void mediaInfo(String title,String artist,String album,long duration,byte[] artwork){mediaInfo(title,artist,album,duration);}
        default void uiSound() { }
        default void sourceDisplay(SourceDisplayState state) { }
        void projection(boolean visible);
        void disconnected(String reason);
    }
    public static final class Config {
        public final String host, instanceId;
        public final int fps;
        public final int[] ports;
        public final ProtocolProfile profile;
        public final boolean encryption,aac;
        public Config(String host, String instanceId, int fps) {
            this(host, instanceId, fps, PORTS);
        }
        public Config(String host, String instanceId, int fps, int[] ports) {
            this(host,instanceId,fps,ProtocolProfile.LEGACY,false,false,ports);
        }
        public Config(String host,String instanceId,int fps,ProtocolProfile profile,boolean encryption,boolean aac) {
            this(host,instanceId,fps,profile,encryption,aac,PORTS);
        }
        public Config(String host,String instanceId,int fps,ProtocolProfile profile,boolean encryption,boolean aac,int[] ports) {
            if (fps < 1 || fps > 60 || ports.length != 6 || profile==null)
                throw new IllegalArgumentException("帧率、协议或端口配置无效");
            this.host=host;this.instanceId=instanceId;this.fps=fps;this.ports=ports.clone();this.profile=profile;
            this.encryption=profile.modern()&&encryption;this.aac=profile.modern()&&aac;
        }
    }
    private static final class Outgoing {
        final int channel, type, action;
        final byte[] data;
        final boolean move;
        final long sampledNs, enqueuedNs;
        Outgoing(int channel, int type, byte[] data, int action, long sampledNs) {
            this.channel = channel; this.type = type; this.data = data; this.action = action;
            this.move = action == TouchGesture.MOVE;
            this.sampledNs = sampledNs;
            enqueuedNs = action >= 0 ? System.nanoTime() : 0;
        }
    }
    private final Config config;
    private final SocketFactory factory;
    private final Listener listener;
    private final VehicleExtensions extensions;
    private final AtomicBoolean alive = new AtomicBoolean(true), started = new AtomicBoolean(false);
    private final Socket[] sockets = new Socket[6];
    private final ExecutorService workers = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "06Life-session"); t.setDaemon(true); return t;
    });
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "06Life-watchdog"); t.setDaemon(true); return t;
    });
    private final ArrayDeque<Outgoing> outgoing = new ArrayDeque<>(OUTGOING_CAPACITY);
    private final ArrayDeque<Outgoing> touches = new ArrayDeque<>(OUTGOING_CAPACITY);
    // The two playback-completion replies travel on their own 12-byte media channels.
    private final ArrayDeque<Outgoing> navigationReplies = new ArrayDeque<>(16);
    private final ArrayDeque<Outgoing> voiceReplies = new ArrayDeque<>(16);
    private final AtomicInteger discardedMoves = new AtomicInteger();
    private final SessionCrypto crypto = new SessionCrypto();
    private volatile boolean protocolAccepted, initialized, videoStarted, retryableFailure;
    // Only the control reader writes handshake state; other channel workers read it.
    private volatile boolean featuresSent, identityAccepted, keyRequested, encryptionReady, videoInitRequested;
    private final Object rateLock=new Object();
    private final Object videoStateLock=new Object(), subscriptionLock=new Object();
    private volatile boolean videoPaused,awaitingVideo;
    private long resumeDeadline;
    private int resumeAttempts;
    private long lastVideoError,lastUiSound;
    private final Subscription music=new Subscription(2,"音乐信息");
    private final Subscription guidance=new Subscription(0,"路口指引");
    private String lastDisplay="";
    private final SourceClockSync sourceClock=new SourceClockSync();
    private int requestedRate;
    private long rateDeadline;
    private volatile long lastReceiveNanos = System.nanoTime(), connectedNanos;
    private volatile int width, height, confirmedFps;
    private final java.util.HashSet<Integer> unknownMessages = new java.util.HashSet<>();
    private volatile long videoPackets, audioBytes;

    public CarLifeSession(Config config, SocketFactory factory, Listener listener) {
        this(config,factory,listener,VehicleExtensions.NONE);
    }
    public CarLifeSession(Config config,SocketFactory factory,Listener listener,VehicleExtensions extensions) {
        this.config=config;this.factory=factory;this.listener=listener;this.extensions=extensions==null?VehicleExtensions.NONE:extensions;
        width=REQUEST_WIDTH;height=REQUEST_HEIGHT;
    }
    public ProtocolProfile profile(){return config.profile;}
    public int confirmedFps(){return confirmedFps;}
    public void start() {
        if (!alive.get() || !started.compareAndSet(false, true)) return;
        workers.execute(this::connect);
    }
    public boolean active() { return alive.get() && started.get(); }
    public boolean retryableFailure() { return retryableFailure; }
    public long videoPackets() { return videoPackets; }
    public long audioBytes() { return audioBytes; }
    private void connect() {
        int channel = 0;
        try {
            InetAddress address = Discovery.parseAddress(config.host);
            for (; channel < 6 && alive.get(); channel++) {
                listener.status("正在连接手机", CHANNELS[channel] + "通道 " + (channel + 1) + "/6");
                Socket socket = factory.create();
                synchronized (sockets) {
                    if (!alive.get()) { socket.close(); return; }
                    sockets[channel] = socket;
                }
                socket.setTcpNoDelay(true); socket.setKeepAlive(true);
                socket.setReceiveBufferSize(channel == 1 ? 256 * 1024 : 64 * 1024);
                socket.connect(new InetSocketAddress(address, config.ports[channel]), 3500);
                listener.log(CHANNELS[channel] + "通道已连接 :" + config.ports[channel]);
            }
            if (!alive.get()) return;
            connectedNanos = lastReceiveNanos = System.nanoTime();
            workers.execute(() -> writeLoop(0, outgoing));
            workers.execute(() -> writeLoop(5, touches));
            workers.execute(() -> writeLoop(3, navigationReplies));
            workers.execute(() -> writeLoop(4, voiceReplies));
            if(config.profile.modern())workers.execute(this::heartbeatLoop);
            for (int i = 0; i < 6; i++) { final int slot = i; workers.execute(() -> readLoop(slot)); }
            listener.status("正在协商 CarLife", "请在来源手机上确认连接提示");
            listener.log("请求 CarLife "+config.profile.id+" 协议");
            command(0x18001,config.profile.hello());
            timer.scheduleAtFixedRate(this::watchdog, 2, 2, TimeUnit.SECONDS);
        } catch (Exception e) {
            fail((channel < 6 ? CHANNELS[channel] + "通道未连接（" + config.ports[channel] + "）" : "连接初始化失败")
                    + "：" + describe(e) + "。确认两台手机在同一网络，来源端已开启 CarLife 无线连接。", e instanceof IOException);
        }
    }
    // The source's Wi-Fi heartbeat reader expects a zero-payload 12-byte VIDEO_HEARTBEAT
    // header in the reverse direction on the video socket, not on the command socket.
    private void heartbeatLoop() {
        try {
            java.io.OutputStream output=sockets[1].getOutputStream();
            boolean first=true;
            while(alive.get()) {
                if(!featuresSent){Thread.sleep(100);continue;}
                Wire.media(output,0x20002,0,Wire.EMPTY);
                if(first){first=false;listener.log("3.2 无线视频反向心跳已启动");}
                Thread.sleep(2000);
            }
        }catch(InterruptedException stopped){Thread.currentThread().interrupt();}
        catch(IOException error){if(alive.get())fail("视频心跳发送失败："+describe(error),true);}
    }
    private void readLoop(int channel) {
        try {
            java.util.HashSet<Integer> unknownVideo = channel == 1 ? new java.util.HashSet<>() : null;
            InputStream input = new DataInputStream(new BufferedInputStream(sockets[channel].getInputStream(), 32 * 1024));
            Wire.Frame pendingAudioInit=null;
            while (alive.get()) {
                Wire.Frame frame = (channel == 0 || channel == 5) ? Wire.command(input)
                        : Wire.media(input, channel == 1 ? Wire.MAX_VIDEO : Wire.MAX_AUDIO);
                long wireArrival = System.nanoTime();
                lastReceiveNanos = wireArrival;
                if(channel==1&&videoPaused&&frame.type==0x20001)continue;
                byte[] data = crypto.decode(frame.payload);
                if (channel == 0) handleCommand(frame.type, data);
                else if (channel == 1) {
                    if (frame.type == 0x20001 && data.length > 0) {
                        if (!initialized) throw new IOException("手机在画面参数确认前发送了视频");
                        videoPackets++;
                        sourceClock.media(1,frame.timestamp,wireArrival);
                        if(!videoPaused)listener.video(data,frame.timestamp,wireArrival);
                    } else if (frame.type != 0x20001 && frame.type != 0x20002 && unknownVideo.size() < 24 && unknownVideo.add(frame.type)) listener.log("未识别的视频消息 0x" + Integer.toHexString(frame.type));
                } else if (channel >= 2 && channel <= 4) {
                    Wire.Frame audio=new Wire.Frame(frame.type,frame.timestamp,data);
                    if(config.profile.modern()&&!videoInitRequested) {
                        // A source may prepare PCM before its identity response arrives. Retain
                        // format only, and never play unconfirmed media before authorization.
                        if(data.length<=256 && frame.type==(channel==2?0x30001:channel==3?0x40001:0x50002))pendingAudioInit=audio;
                        continue;
                    }
                    if(pendingAudioInit!=null){listener.audio(channel,pendingAudioInit);pendingAudioInit=null;}
                    if(channel==4&&frame.type==0x50005){handleModules(data,true);continue;}
                    if(frame.type==0x30006||frame.type==0x30007||frame.type==0x40003||frame.type==0x50003)sourceClock.media(channel,frame.timestamp,wireArrival);
                    audioBytes += data.length;
                    listener.audio(channel,audio);
                }else if(channel==5&&frame.type==0x60009)uiSound();
            }
        } catch (Exception e) { if (alive.get()) fail(CHANNELS[channel] + "通道中断：" + describe(e), networkFailure(e)); }
    }
    private void writeLoop(int channel, ArrayDeque<Outgoing> queue) {
        TouchTrace trace = channel == 5 ? new TouchTrace() : null;
        try {
            java.io.OutputStream socket = sockets[channel].getOutputStream();
            while (alive.get()) {
                Outgoing message;
                synchronized (queue) {
                    while (alive.get() && queue.isEmpty()) queue.wait();
                    if (!alive.get()) return;
                    if (channel == 5) trimTouchBacklog();
                    message = queue.removeFirst();
                }
                // Historical samples can be delivered together. Keep a small part of their
                // original timing on the dedicated writer; ordinary unbuffered input sends immediately.
                if (trace != null && message.action >= 0) trace.pace(message);
                long writing = message.action >= 0 ? System.nanoTime() : 0;
                byte[] payload = crypto.encode(message.data);
                if (channel == 3 || channel == 4) {
                    Wire.media(socket, message.type, 0, payload);
                    listener.log(CHANNELS[channel] + "播放完成应答 0x" + Integer.toHexString(message.type));
                }
                else Wire.command(socket, message.type, payload);
                if (trace != null && message.action >= 0) {
                    long written = System.nanoTime();
                    if (message.move) listener.touchWritten(message.enqueuedNs, writing, written);
                    trace.written(message, writing, written);
                }
            }
        } catch (Exception e) {
            if (alive.get()) fail(CHANNELS[channel] + "发送失败：" + describe(e), networkFailure(e));
        }
    }

    // Called under the touch queue monitor. Bound backlog without losing the end of a
    // gesture or crossing a pointer/UP/DOWN boundary. Retain its final three MOVE samples.
    private void trimTouchBacklog() {
        long now = System.nanoTime();
        for (;;) {
            Outgoing first = touches.peekFirst();
            if (first == null || !first.move || now - first.enqueuedNs < TOUCH_BACKLOG_NS) return;
            int consecutive = 0;
            for (Outgoing packet : touches) {
                if (!packet.move) break;
                if (++consecutive == 4) break;
            }
            if (consecutive < 4) return;
            touches.removeFirst();
            discardedMoves.incrementAndGet();
        }
    }

    private final class TouchTrace {
        long lastSample, lastWrite, lastMove, lastReported;
        long maxDispatch, maxQueue, maxWrite, maxMoveGap, minMoveGap;
        int moveCount;

        void pace(Outgoing message) throws InterruptedException {
            if (message.action == TouchGesture.DOWN || message.action == TouchGesture.CANCEL || lastWrite == 0) return;
            long spacing = Math.min(TOUCH_SPACING_NS, Math.max(0L, message.sampledNs - lastSample));
            long delay = lastWrite + spacing - System.nanoTime();
            if (delay > 0) TimeUnit.NANOSECONDS.sleep(delay);
        }

        void written(Outgoing message, long writing, long written) {
            lastSample = message.sampledNs;
            lastWrite = written;
            if (message.action == TouchGesture.DOWN) {
                moveCount = 0;
                lastMove = maxDispatch = maxQueue = maxWrite = maxMoveGap = 0;
                minMoveGap = Long.MAX_VALUE;
                return;
            }
            if (message.move) {
                moveCount++;
                if (lastMove != 0) {
                    long gap = written - lastMove;
                    minMoveGap = Math.min(minMoveGap, gap);
                    maxMoveGap = Math.max(maxMoveGap, gap);
                }
                lastMove = written;
                maxDispatch = Math.max(maxDispatch, message.enqueuedNs - message.sampledNs);
                maxQueue = Math.max(maxQueue, writing - message.enqueuedNs);
                maxWrite = Math.max(maxWrite, written - writing);
            }
            if ((message.action == TouchGesture.UP || message.action == TouchGesture.CANCEL) && moveCount > 0
                    && (lastReported == 0 || written - lastReported >= 5_000_000_000L)) {
                lastReported = written;
                listener.log("触控滑动 MOVE=" + moveCount + " 本地回调最大=" + ms(maxDispatch)
                    + "ms 排队最大=" + ms(maxQueue) + "ms 写出最大=" + ms(maxWrite)
                    + "ms 移动间隔=" + (moveCount > 1 ? ms(minMoveGap) + "/" + ms(maxMoveGap) : "-")
                    + "ms 累计合并=" + discardedMoves.get());
            }
        }
        private long ms(long ns) { return ns / 1_000_000L; }
    }
    private void handleCommand(int type, byte[] data) throws Exception {
        switch (type) {
            case 0x10002: {
                int match = (int) Proto.parse(data).number(1, -1);
                if (match != 1) throw new IOException("手机不接受 CarLife "+config.profile.id+" 协议（"+match+"）"+(config.profile.modern()?"，可在设置中手动选择 1.0 兼容模式":""));
                if (protocolAccepted) return;
                protocolAccepted = true; listener.log("CarLife "+config.profile.id+" 协议协商通过");
                // The archived Android example introduces its channel before its device.
                // Its bdcf channel is published for debugging, not production certification.
                command(0x18027, new Proto.Builder().text(1, config.instanceId).text(2, BuildConfig.VERSION_NAME)
                        .number(3, BuildConfig.VERSION_CODE).text(4, BuildConfig.CARLIFE_CHANNEL).number(5, 1).number(6, 1)
                        .number(7, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - connectedNanos)).build());
                listener.log("已发送公开示例调试渠道 " + BuildConfig.CARLIFE_CHANNEL);
                command(0x18003, new Proto.Builder().text(1, "Android").text(4, BuildConfig.APP_NAME)
                        .text(13, BuildConfig.APP_NAME).text(14, "Android receiver").text(15, BuildConfig.APP_NAME)
                        .text(19, "5.1+").number(21, 22).build());
                command(0x18028, new Proto.Builder().number(1, 5).number(2, 5).build());
                command(0x18028, new Proto.Builder().number(1, 6).number(2, 1).build());
                if(!config.profile.modern())initializeVideo();
                else listener.status("正在协商 CarLife 3.2","等待能力交换与手机身份确认");
                break;
            }
            case 0x10004: {
                Proto.Message info = Proto.parse(data);
                listener.log("来源手机：" + clean(info.text(14)) + " · " + clean(info.text(1))
                        + " · 系统 " + clean(info.text(19)) + " · SDK " + clean(info.text(20)));
                break;
            }
            case 0x10008: {
                if(config.profile.modern()&&!videoInitRequested)throw new IOException("3.2 手机在身份及参数请求确认前返回视频参数");
                Proto.Message info = Proto.parse(data);
                long rawW=info.number(1,0),rawH=info.number(2,0);
                if(rawW<240||rawW>3840||rawH<240||rawH>2160)throw new IOException("手机返回了无效画面尺寸");
                int w=(int)rawW,h=(int)rawH;
                long reportedFps=info.number(3,0);
                int fps=VideoFrameRate.accepted(config.fps,reportedFps);
                if (initialized && w == width && h == height && confirmedFps == fps) break;
                width = w; height = h; confirmedFps = fps;
                listener.log(VideoFrameRate.validReply(reportedFps)
                    ? "手机声明视频参数："+w+" × "+h+" · "+reportedFps+" fps（协商值，非实测帧率）"
                    : "手机未提供有效帧率，缺失时间戳按请求的 "+fps+" fps 补足");
                listener.videoSize(w, h, fps); initialized = true;
                synchronized(videoStateLock){
                    if(!videoPaused)command(0x18009, Wire.EMPTY);
                    if(!videoStarted)command(0x1801d, Wire.EMPTY);
                    videoStarted=true;
                }
                listener.status("等待手机画面", w + " × " + h + " · 请确认来源手机上的提示");
                listener.log("请求启动画面 " + w + "x" + h); break;
            }
            case 0x10051:
                if(config.profile.modern()&&!protocolAccepted)throw new IOException("3.2 能力请求早于版本协商");
                command(0x18052, features());featuresSent=true;
                listener.log("已发送触控、网络音频和手机麦克风能力 · AAC="+(config.aac?1:0)+" · 加密="+(config.encryption?1:0));
                requestModernVideo();break;
            case 0x1006a:
                if(config.profile.modern()&&(!featuresSent||videoInitRequested))throw new IOException("3.2 加密协商不在能力协商阶段");
                keyRequested=true;
                command(0x1806b, new Proto.Builder().text(1, crypto.publicKey()).build());
                listener.log("已响应会话公钥协商"); break;
            case 0x1006c:
                if(config.profile.modern()&&(!keyRequested||crypto.enabled()))throw new IOException("3.2 无效的会话密钥顺序");
                crypto.acceptKey(Proto.parse(data).text(1)); command(0x1806d, Wire.EMPTY);
                listener.log("会话加密密钥已建立"); break;
            case 0x1006e:
                if(config.profile.modern()) {
                    if((keyRequested||config.encryption)&&!crypto.enabled())throw new IOException("3.2 加密完成通知缺少会话密钥");
                    encryptionReady=true;requestModernVideo();
                }else if (!videoStarted) initializeVideo();
                break;
            case 0x1000d:
                handleRateReply(data);break;
            case 0x10060:
                if(protocolAccepted)try{sourceClock.sample(Proto.parse(data).number(1,Long.MIN_VALUE),System.nanoTime());}catch(IOException invalid){listener.log("忽略无效时间同步报文");}
                break;
            case 0x10039:uiSound();break;
            case 0x10021:
                listener.log("手机请求返回车机（0x10021），保留连接和音频"); listener.projection(false); break;
            case 0x1001b:
                listener.log("手机通知显示投屏（0x1001B）"); listener.projection(true); break;
            case 0x1001c:
                listener.log("手机通知返回接收端首页（0x1001C），保留连接和音频"); listener.projection(false); break;
            case 0x10038:
                command(0x18025, Wire.EMPTY); listener.projection(true); break;
            case 0x10022: case 0x10024:
                command(0x18028, new Proto.Builder().number(1, 6).number(2, 1).build());
                listener.log("语音请求：使用来源手机麦克风"); break;
            case 0x10037: case 0x10059:
                throw new IOException("手机端结束了 CarLife 会话（0x" + Integer.toHexString(type) + "）");
            case 0x1004b: {
                long result = Proto.parse(data).number(1, -1);
                listener.log("手机身份校验结果：0x0001004B · result=" + result);
                if (result == 0) throw new IOException("手机拒绝车机身份确认（result=0）；请检查渠道配置和手机端兼容性");
                if (result != 1) throw new IOException("手机身份校验报文缺少有效结果，已停止连接");
                if(config.profile.modern()&&!protocolAccepted)throw new IOException("3.2 身份结果早于版本协商");
                identityAccepted=true;
                listener.log("手机报告车机身份确认通过");requestModernVideo();break;
            }
            case 0x10014: case 0x10015: case 0x10016: case 0x10017:
            case 0x10040: case 0x1004f: case 0x10058: case 0x10006: case 0x1004d: case 0x10054:
                optionalExtension(type,data);break;
            case 0x10018: case 0x10019: case 0x1001a: case 0x10023: break;
            case 0x10044:
                handleSubscriptionReply(data);optionalExtension(type,data);break;
            case 0x10075:handlePhoneDisplay(data);break;
            case 0x10030: case 0x1003b: case 0x10047:
                optionalExtension(type,data);break;
            case 0x10026: case 0x10035: case 0x10036:
                // Optional status/metadata may vary by channel. Malformed data must not
                // take down usable projection or audio.
                try { handleMediaStatus(type, data); }
                catch (IOException invalid) { listener.log("忽略无效媒体状态报文 0x" + Integer.toHexString(type)); }
                break;
            case 0x10031: case 0x10033: case 0x10034:
                optionalExtension(type,data);break;
            default:
                if (unknownMessages.size() < 64 && unknownMessages.add(type)) listener.log("手机消息 0x" + Integer.toHexString(type) + " · " + data.length + " 字节");
        }
    }
    private void optionalExtension(int type,byte[] data) {
        if(config.profile.modern()&&!videoInitRequested)return;
        try {
            Proto.Message message=Proto.parse(data);
            switch(type) {
                case 0x10031:
                    byte[] supported=extensions.supportedSensors(message);
                    if(supported==null)supported=new Proto.Builder().number(1,0).build();
                    Proto.Message list=Proto.parse(supported);long count=list.number(1,-1);
                    if(count!=list.messages(2).size()||supported.length>Wire.MAX_COMMAND-16)throw new IOException("无效传感器支持列表");
                    command(0x18032,supported);
                    listener.log("车辆数据订阅：支持项 "+count);break;
                case 0x10033: case 0x10034:extensions.sensorControl(type==0x10033,message);break;
                case 0x10030: case 0x1003b: case 0x10047: case 0x10044:extensions.navigation(type,message);break;
                case 0x10075:extensions.phoneDisplay(message);break;
                default:extensions.telephony(type,message);break;
            }
        }catch(IOException|RuntimeException error) {
            if(type==0x10031)command(0x18032,new Proto.Builder().number(1,0).build());
            listener.log("忽略无效扩展消息 0x"+Integer.toHexString(type));
        }
    }
    private void handleMediaStatus(int type, byte[] data) throws IOException {
        Proto.Message message = Proto.parse(data);
        if(type==0x10026){handleModules(data,false);}
        else if (type == 0x10035) {
            // Default vehicle profile sends duration in seconds and progress in ms.
            long seconds = message.number(6, -1);
            listener.mediaInfo(clean(message.text(2)),clean(message.text(3)),clean(message.text(4)),
                    seconds>=0&&seconds<=86400?seconds*1000:-1,message.bytes(5));
        } else {
            long position = message.number(1, -1);
            if (position >= 0 && position <= 86400000) listener.mediaProgress(position);
        }
    }
    private void handleModules(byte[] data,boolean voiceOnly) {
        try{
            Proto.Message message=Proto.parse(data);
            for(byte[] entry:message.messages(2)){
                Proto.Message item=Proto.parse(entry);long id=item.number(1,-1),status=item.number(2,-1);
                if(id>=1&&id<=9&&status>=0&&status<=255&&(!voiceOnly||id==4)&& (id!=4||status<=4))listener.moduleStatus((int)id,(int)status);
            }
        }catch(IOException invalid){listener.log("忽略无效模块状态");}
    }
    private synchronized void uiSound(){
        long now=System.nanoTime();if(!initialized||videoPaused||!alive.get()||(lastUiSound!=0&&now-lastUiSound<150_000_000L))return;
        lastUiSound=now;listener.uiSound();
    }
    private void handlePhoneDisplay(byte[] data){
        if(!initialized||!alive.get())return;
        try{
            Proto.Message message=Proto.parse(data);SourceDisplayState state=SourceDisplayState.parse(message);
            listener.sourceDisplay(state);extensions.phoneDisplay(message);
            String now=state.summary();if(!now.equals(lastDisplay)){lastDisplay=now;listener.log("手机窗口状态 "+now+"（不改变投屏尺寸）");}
            command(0x18076,Wire.EMPTY);
        }catch(IOException|RuntimeException invalid){listener.log("忽略无效手机窗口状态");}
    }
    // Module 0 is valid. Keep its lifecycle independent from music (2).
    private final class Subscription {
        final int id;
        final String name;
        final byte[] list;
        boolean wanted,requested,supported;
        volatile boolean started;
        Subscription(int id,String name) {
            this.id=id;this.name=name;
            list=new Proto.Builder().number(1,1).bytes(2,new Proto.Builder().number(1,id).build()).build();
        }
        void enable(boolean value) {
            synchronized(subscriptionLock) {
                if(!config.profile.modern()||!initialized||!videoStarted||!alive.get())return;
                wanted=value;
                if(value&&!requested){requested=true;command(0x18043,list);}
                else apply();
            }
        }
        void apply() {
            boolean active=wanted&&supported;
            if(active==started)return;
            started=active;
            command(active?0x18045:0x18046,list);
            if(active)listener.log("已订阅手机"+name);
            else if(id==0)listener.moduleStatus(2,0);
        }
        void reply(long module,boolean available) {
            if(module!=id||!requested)return;
            supported=available;
            if(!available&&wanted)listener.log("手机未提供"+name);
            apply();
        }
    }
    public void setMusicInfoEnabled(boolean enabled){music.enable(enabled);}
    public void setGuidanceEnabled(boolean enabled){guidance.enable(enabled);}
    public boolean guidanceSubscribed(){return guidance.started&&alive.get();}
    private void handleSubscriptionReply(byte[] data){
        try{
            Proto.Message list=Proto.parse(data);
            java.util.List<byte[]> items=list.messages(2);
            if(list.number(1,-1)!=items.size()||items.size()>32)throw new IOException();
            java.util.Map<Long,Boolean> replies=new java.util.HashMap<>();
            for(byte[] item:items){
                Proto.Message module=Proto.parse(item);
                long id=module.number(1,-1),support=module.number(2,0);
                if(id<0||support<0||support>1||replies.put(id,support==1)!=null)throw new IOException();
            }
            synchronized(subscriptionLock){
                for(long id:replies.keySet()){
                    music.reply(id,replies.get(id));
                    guidance.reply(id,replies.get(id));
                }
            }
        }catch(IOException invalid){listener.log("忽略无效手机订阅应答");}
    }
    private void requestModernVideo() {
        if(!config.profile.modern()||videoInitRequested||!protocolAccepted||!featuresSent||!identityAccepted)return;
        if((config.encryption||keyRequested)&&(!crypto.enabled()||!encryptionReady))return;
        initializeVideo();
    }
    private void initializeVideo() {
        if (!protocolAccepted) return;
        videoInitRequested=true;
        listener.log("请求画面参数："+REQUEST_WIDTH+" × "+REQUEST_HEIGHT+" · "+config.fps+" fps");
        command(0x18007, new Proto.Builder().number(1, REQUEST_WIDTH).number(2, REQUEST_HEIGHT).number(3, config.fps).build());
    }
    private byte[] features() {
        String[] names = {"VOICE_WAKEUP", "VOICE_MIC", "BLUETOOTH_AUTO_PAIR", "BLUETOOTH_INTERNAL_UI", "FOCUS_UI",
                "MEDIA_SAMPLE_RATE", "AUDIO_TRANSMISSION_MODE", "CONTENT_ENCRYPTION", "INPUT_DISABLE", "ENGINE_TYPE",
                "AAC_SUPPORT", "CONFIG_HAS_TTS_DONE"};
        int[] values = {0, 1, 0, 0, 0, 0, 0, config.encryption?1:0, 0, 0, config.aac?1:0, 1};
        Proto.Builder builder = new Proto.Builder().number(1,names.length+(config.profile.modern()?3:0));
        for(int i=0;i<names.length;i++)feature(builder,names[i],values[i]);
        if(config.profile.modern()) {
            feature(builder,"DISABLE_RESOLUTION_OPTION",1);
            feature(builder,"CONNECT_TYPE",5); // Wi-Fi; reverse video heartbeat is implemented.
            feature(builder,"BLUETOOTH_AUTO_CONNECT",0);
        }
        return builder.build();
    }
    private static void feature(Proto.Builder list,String name,int value){list.bytes(2,new Proto.Builder().text(1,name).number(2,value).build());}
    public boolean canChangeFrameRate(){return config.profile.modern()&&initialized&&videoStarted&&!videoPaused&&alive.get();}
    public boolean requestFrameRate(int fps) {
        synchronized(rateLock) {
            if(!canChangeFrameRate()||!VideoFrameRate.validReply(fps)||requestedRate!=0)return false;
            if(fps==confirmedFps)return true;
            requestedRate=fps;rateDeadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
            command(0x1800c,new Proto.Builder().number(1,fps).build());listener.log("请求运行中帧率 "+fps+" fps");return true;
        }
    }
    private void handleRateReply(byte[] data) {
        synchronized(rateLock) {
            if(requestedRate==0)return;
            try {
                long reported=Proto.parse(data).number(1,-1);
                if(!VideoFrameRate.validReply(reported))throw new IOException("无效帧率");
                confirmedFps=(int)reported;
                listener.videoRate(confirmedFps);
                listener.log("手机确认运行中帧率 "+confirmedFps+" fps（协商值，非实测）");
            }catch(IOException invalid){listener.log("手机返回无效帧率，保留原协商帧率");}
            requestedRate=0;
        }
    }
    private void checkRateTimeout() {
        synchronized(rateLock){if(requestedRate!=0&&System.nanoTime()>=rateDeadline){requestedRate=0;listener.log("手机未确认帧率调整，保持原协商帧率");}}
    }
    public void touch(int action, float x, float y, int viewWidth, int viewHeight) {
        if (action >= TouchGesture.DOWN && action <= TouchGesture.CANCEL)
            touch(new TouchGesture.Event(action, x, y), viewWidth, viewHeight);
    }
    public void touch(TouchGesture.Event event, int viewWidth, int viewHeight) {
        touch(event, viewWidth, viewHeight, System.nanoTime());
    }

    public void touch(TouchGesture.Event event, int viewWidth, int viewHeight, long sampledNs) {
        if (!initialized || videoPaused || !alive.get() || viewWidth <= 0 || viewHeight <= 0) return;
        send(new Outgoing(5, 0x68001, event.encode(viewWidth, viewHeight, width, height),
                event.action(), sampledNs));
    }
    public boolean videoPaused(){return videoPaused;}
    public boolean pauseVideo(){
        synchronized(videoStateLock){
            if(!initialized||!videoStarted||videoPaused||videoPackets==0||!alive.get())return false;
            videoPaused=true;awaitingVideo=false;command(0x1800a,Wire.EMPTY);listener.log("视频暂停，保留音频与无线会话");return true;
        }
    }
    public boolean resumeVideo(){
        synchronized(videoStateLock){
            if(!initialized||!videoStarted||!videoPaused||!alive.get())return false;
            videoPaused=false;awaitingVideo=true;resumeAttempts=0;resumeDeadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
            command(0x18009,Wire.EMPTY);command(0x1800b,Wire.EMPTY);listener.log("视频恢复，等待新关键帧");return true;
        }
    }
    public void videoRendered(){synchronized(videoStateLock){awaitingVideo=false;}}
    public void recoverVideo(){
        synchronized(videoStateLock){if(!initialized||!videoStarted||videoPaused||!alive.get())return;awaitingVideo=true;resumeAttempts=0;resumeDeadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);command(0x1800b,Wire.EMPTY);}
    }
    public void resetVideoEncoder(){synchronized(videoStateLock){if(initialized&&videoStarted&&!videoPaused)command(0x1800b,Wire.EMPTY);}}
    public void reportVideoError(){
        synchronized(videoStateLock){
            long now=System.nanoTime();if(!initialized||!alive.get()||videoPaused||(lastVideoError!=0&&now-lastVideoError<5_000_000_000L))return;
            lastVideoError=now;
            // Published code format: HU(1), video(02), Wi-Fi(03), private 06Life detail 901.
            command(0x18055,new Proto.Builder().text(1,"10203901").build());listener.log("已报告本地视频解码错误 10203901");
        }
    }
    public void pauseMedia(){if(initialized&&alive.get()){command(0x1800e,Wire.EMPTY);listener.log("通知手机暂停媒体");}}
    private void checkVideoRecovery(long now){
        synchronized(videoStateLock){
            if(!awaitingVideo||videoPaused||now<resumeDeadline)return;
            if(resumeAttempts++==0){command(0x18009,Wire.EMPTY);command(0x1800b,Wire.EMPTY);resumeDeadline=now+TimeUnit.SECONDS.toNanos(7);listener.log("画面恢复超时，重试一次启动与关键帧");}
            else fail("恢复投屏画面超时，请重新连接手机",true);
        }
    }
    public void hardKey(int code) { if(initialized && WheelInput.validCode(code))send(5,0x68008,new Proto.Builder().number(1,code).build()); }
    public void launch(int mode) {
        if (initialized && mode >= 0 && mode <= 3) command(0x1801d + mode, Wire.EMPTY);
    }
    public void promptDone(int channel) {
        if (!protocolAccepted) return;
        if (channel == 3) send(3, 0x48007, Wire.EMPTY);
        else if (channel == 4) send(4, 0x58009, Wire.EMPTY);
    }
    private void command(int type, byte[] data) { send(0, type, data); }
    private void send(int channel, int type, byte[] data) {
        send(new Outgoing(channel, type, data, -1, 0));
    }
    private void send(Outgoing message) {
        ArrayDeque<Outgoing> queue = message.channel == 5 ? touches
                : message.channel == 3 ? navigationReplies : message.channel == 4 ? voiceReplies : outgoing;
        synchronized (queue) {
            if (!alive.get()) return;
            if (queue.size() >= OUTGOING_CAPACITY) {
                // Preserve every gesture transition and prefer the newest actual MOVE.
                java.util.Iterator<Outgoing> iterator = queue.iterator();
                while (iterator.hasNext()) {
                    if (!iterator.next().move) continue;
                    iterator.remove();
                    discardedMoves.incrementAndGet();
                    break;
                }
            }
            if (queue.size() < OUTGOING_CAPACITY) {
                queue.addLast(message);
                queue.notifyAll();
                return;
            }
            if (message.move) {
                discardedMoves.incrementAndGet();
                return;
            }
        }
        fail("手机暂时无法接收操作，请重新连接");
    }
    private void watchdog() {
        if (!alive.get()) return;
        long age = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - connectedNanos);
        long silence = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - lastReceiveNanos);
        checkRateTimeout();checkVideoRecovery(System.nanoTime());
        String timing=sourceClock.report(System.nanoTime());if(timing!=null)listener.log(timing);
        if(!alive.get())return;
        if (!protocolAccepted && age > 18) fail("手机未回复协议协商。请确认 CarLife 的无线连接提示和版本。");
        else if(config.profile.modern()&&!videoInitRequested&&age>35)fail(!featuresSent?"3.2 手机未请求能力配置":!identityAccepted?"3.2 手机未返回有效身份确认":"3.2 加密协商没有完成");
        else if (videoPackets == 0 && age > 35) fail("连接已建立，但手机未发送画面。请确认来源端支持传统 CarLife 无线投屏，并查看手机提示。");
        else if (silence > 35 && !videoPaused && !awaitingVideo) fail("手机已超过 35 秒没有发送数据，请检查热点和来源端应用。", videoPackets > 0);
    }
    private static boolean networkFailure(Exception e) {
        return e instanceof java.io.EOFException || e instanceof java.net.SocketException
                || e instanceof java.net.SocketTimeoutException;
    }
    public void fail(String reason) { fail(reason, false); }
    private void fail(String reason, boolean retryable) {
        if (!alive.compareAndSet(true, false)) return;
        retryableFailure = retryable;
        synchronized (sockets) {
            for (Socket socket : sockets) if (socket != null) try { socket.close(); } catch (IOException ignored) {}
        }
        synchronized (outgoing) { outgoing.clear(); outgoing.notifyAll(); }
        synchronized (touches) { touches.clear(); touches.notifyAll(); }
        synchronized (navigationReplies) { navigationReplies.clear(); navigationReplies.notifyAll(); }
        synchronized (voiceReplies) { voiceReplies.clear(); voiceReplies.notifyAll(); }
        timer.shutdownNow(); workers.shutdownNow(); listener.disconnected(reason);
    }
    @Override public void close() { fail("已断开连接"); }
    private static String describe(Exception e) {
        if (e instanceof java.io.EOFException) return "手机关闭了连接";
        String text = e.getMessage(); return text == null ? e.getClass().getSimpleName() : clean(text);
    }
    private static String clean(String value) {
        String cleaned = value.replaceAll("[\\p{Cntrl}]", " ");
        return cleaned.substring(0, Math.min(cleaned.length(), 180));
    }
}
