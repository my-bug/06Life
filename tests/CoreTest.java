/* SPDX-License-Identifier: Apache-2.0 */
import com.sixcast.receiver.core.*;
import com.sixcast.receiver.BuildConfig;
import java.io.*;
import java.net.*;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

public final class CoreTest {
    static int checks;
    static void check(boolean condition, String message) { checks++; if (!condition) throw new AssertionError(message); }
    interface Throwing { void run() throws Exception; }
    static void rejects(Throwing action, String message) throws Exception {
        boolean rejected = false; try { action.run(); } catch (IOException | IllegalArgumentException e) { rejected = true; }
        check(rejected, message);
    }
    static void await(CountDownLatch latch, String description) throws Exception {
        check(latch.await(5, TimeUnit.SECONDS), description);
    }
    public static void main(String[] args) throws Exception {
        ClusterTest.run(); PrairieTest.run(); ProjectionPerformanceTest.run(); HomeActionsTest.run(); VehicleTest.run(); AutoConnectTest.run(); VideoProjectionTest.run(); LocalNetworkTest.run(); IdleHidTest.run(); BootstrapTest.run(); protobuf(); frames(); anchorFrames(); base64(); validation(); crypto(); socketRoutes();
        GestureTransportTest.run(); AacAdtsTest.run(); Protocol32Test.run();
        session(false, false); session(true, false); session(false, true); protocolReject();
        authenticationReject(new Proto.Builder().number(1,0).build(), "拒绝车机身份");
        authenticationReject(new byte[0], "缺少有效结果");
        authenticationReject(new Proto.Builder().number(1,2).build(), "缺少有效结果");
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (liveWorkers() > 0 && System.nanoTime() < until) Thread.sleep(20);
        check(liveWorkers() == 0, "all session workers terminate after close");
        System.out.println("PASS " + checks + " assertions; clear/encrypted six-channel loopback sessions, rejection, cancellation, framing, protobuf, crypto, touch, vehicle policies, keys, audio focus, background retry and cleanup.");
    }
    static int liveWorkers() {
        int count = 0;
        for (Thread t : Thread.getAllStackTraces().keySet())
            if (t.isAlive() && (t.getName().startsWith("06Life-session") || t.getName().startsWith("06Life-watchdog") || t.getName().startsWith("06Life-discovery-"))) count++;
        return count;
    }
    static void socketRoutes() throws Exception {
        AtomicInteger preferred = new AtomicInteger(), fallback = new AtomicInteger(), notices = new AtomicInteger();
        SocketRoute route = new SocketRoute(() -> {
            preferred.incrementAndGet(); throw new IOException("network binding denied");
        }, () -> { fallback.incrementAndGet(); return new Socket(); }, notices::incrementAndGet);
        for (int i = 0; i < 6; i++) route.create().close();
        check(preferred.get() == 1 && fallback.get() == 6, "binding failure keeps remaining channels on system route");
        check(notices.get() == 1, "fallback logged once per session");
        SocketRoute security = new SocketRoute(() -> { throw new SecurityException("restricted network"); },
                Socket::new, () -> {});
        security.create().close(); check(true, "restricted binding uses permitted system route");
        IOException denied = new IOException("system route also denied");
        SocketRoute both = new SocketRoute(() -> { throw new IOException("wifi denied"); },
                () -> { throw denied; }, () -> {});
        try { both.create(); throw new AssertionError("denied system route must fail"); }
        catch (IOException actual) {
            check(actual == denied && actual.getSuppressed().length == 1, "system policy failure remains visible");
        }
        SocketRoute successful = new SocketRoute(Socket::new, () -> { throw new IOException("should not fall back"); },
                () -> { throw new AssertionError("unexpected fallback"); });
        successful.create().close(); check(true, "working preferred route retained");
    }
    static void protobuf() throws Exception {
        byte[] data = new Proto.Builder().number(1, 1280).number(2, -1).text(3, "地图与音乐")
                .bytes(4, new Proto.Builder().number(1, 5).build()).bytes(4, new byte[0]).build();
        Proto.Message p = Proto.parse(data);
        check(p.number(1, 0) == 1280 && p.number(2, 0) == -1, "protobuf signed/unsigned varints");
        check(p.text(3).equals("地图与音乐") && p.messages(4).size() == 2, "utf8 and repeated values");
        check(Proto.parse(p.messages(4).get(0)).number(1, 0) == 5, "nested protobuf");
        check(p.number(5, 17) == 17, "absent fields default");
        rejects(() -> Proto.parse(new byte[]{8, (byte)128}), "truncated varint rejected");
        rejects(() -> Proto.parse(new byte[]{10, 4, 1}), "truncated bytes rejected");
        rejects(() -> Proto.parse(new byte[]{0}), "zero field rejected");
        rejects(() -> Proto.parse(new byte[]{11}), "unsupported group rejected");
        rejects(() -> Proto.parse(new byte[]{9, 0}), "truncated fixed64 rejected");
        byte[] tooLong = new byte[12]; Arrays.fill(tooLong, (byte)128); tooLong[0] = 8;
        rejects(() -> Proto.parse(tooLong), "overflow varint rejected");
        rejects(() -> Proto.parse(new byte[]{(byte)136,(byte)128,(byte)128,(byte)128,(byte)128,1,0}), "oversized tag cannot wrap to valid field");
    }
    static void frames() throws Exception {
        byte[] payload = {1,2,3,4}; ByteArrayOutputStream out = new ByteArrayOutputStream();
        Wire.command(out, 0x18007, payload);
        check(Arrays.equals(out.toByteArray(), new byte[]{0,4,0,0,0,1,(byte)128,7,1,2,3,4}), "published command header layout");
        InputStream chunks = new FilterInputStream(new ByteArrayInputStream(out.toByteArray())) {
            @Override public int read(byte[] b, int o, int n) throws IOException { return super.read(b,o,Math.min(1,n)); }
        };
        Wire.Frame f = Wire.command(chunks); check(f.type == 0x18007 && Arrays.equals(payload,f.payload), "fragmented TCP command");
        final int[] writes = {0};
        ByteArrayOutputStream single = new ByteArrayOutputStream() {
            @Override public synchronized void write(byte[] data, int offset, int length) {
                writes[0]++;
                super.write(data, offset, length);
            }
            @Override public synchronized void write(int value) {
                writes[0]++;
                super.write(value);
            }
        };
        Wire.command(single, 0x68001, payload);
        check(writes[0] == 1 && Wire.command(new ByteArrayInputStream(single.toByteArray())).type == 0x68001,
                "one complete touch packet per socket write");
        out.reset(); Wire.media(out, 0x20001, 0xffffffffL, payload);
        f = Wire.media(new ByteArrayInputStream(out.toByteArray()), 4);
        check(f.timestamp == 0xffffffffL && f.type == 0x20001, "media timestamp unsigned and correct header");
        final byte[] media = out.toByteArray();
        rejects(() -> Wire.media(new ByteArrayInputStream(media), 3), "video size cap");
        rejects(() -> Wire.command(new ByteArrayInputStream(new byte[]{0,4,0,0,0,1,0,1,1})), "EOF mid-command");
        rejects(() -> Wire.command(new ByteArrayOutputStream(), 1, new byte[65536]), "command size cap");
        byte[] negative = new byte[12]; Arrays.fill(negative,0,4,(byte)255);
        rejects(() -> Wire.media(new ByteArrayInputStream(negative), Wire.MAX_VIDEO), "negative media length");
        out.reset(); Wire.command(out, 1, new byte[0]); Wire.command(out, 2, payload);
        InputStream combined = new ByteArrayInputStream(out.toByteArray());
        check(Wire.command(combined).payload.length == 0 && Wire.command(combined).payload.length == 4, "coalesced TCP frames");
    }
    static void anchorFrames() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        AnchorProtocol.write(out, AnchorProtocol.HELLO, 0);
        check(Arrays.equals(out.toByteArray(), new byte[]{48,54,66,84,1,1,0,0,0,0}), "anchor wire format");
        AnchorProtocol.write(out, AnchorProtocol.PING, 17);
        AnchorProtocol.write(out, AnchorProtocol.PONG, 17);
        InputStream fragmented = new FilterInputStream(new ByteArrayInputStream(out.toByteArray())) {
            @Override public int read(byte[] b, int o, int n) throws IOException { return super.read(b,o,Math.min(1,n)); }
        };
        check(AnchorProtocol.read(fragmented).type == AnchorProtocol.HELLO, "fragmented hello");
        AnchorProtocol.Frame ping = AnchorProtocol.read(fragmented), pong = AnchorProtocol.read(fragmented);
        check(ping.type == AnchorProtocol.PING && ping.sequence == 17 && pong.type == AnchorProtocol.PONG && pong.sequence == 17,
                "coalesced anchor requests and replies");
        byte[] valid = Arrays.copyOf(out.toByteArray(),10);
        for (int i : new int[]{0,4,5}) {
            byte[] invalid = valid.clone(); invalid[i] = 99;
            rejects(() -> AnchorProtocol.read(new ByteArrayInputStream(invalid)), "unrecognized anchor protocol");
        }
        for (int size = 0; size < 10; size++) {
            byte[] partial = Arrays.copyOf(valid,size);
            rejects(() -> AnchorProtocol.read(new ByteArrayInputStream(partial)), "truncated anchor frame");
        }
        rejects(() -> AnchorProtocol.write(out,AnchorProtocol.HELLO,1), "hello has no sequence");
        rejects(() -> AnchorProtocol.write(out,AnchorProtocol.PING,-1), "negative sequence rejected");
        rejects(() -> AnchorProtocol.write(out,7,0), "invalid message type rejected");
        out.reset(); AnchorProtocol.write(out,AnchorProtocol.PING,Integer.MAX_VALUE);
        check(AnchorProtocol.read(new ByteArrayInputStream(out.toByteArray())).sequence == Integer.MAX_VALUE, "maximum sequence preserved");
    }
    static void base64() throws Exception {
        Random random = new Random(17);
        for (int n = 0; n < 128; n++) {
            byte[] bytes = new byte[n]; random.nextBytes(bytes); String encoded = Base64Codec.encode(bytes);
            check(encoded.equals(Base64.getEncoder().encodeToString(bytes)), "base64 reference encoder " + n);
            check(Arrays.equals(bytes,Base64Codec.decode(encoded)), "base64 roundtrip " + n);
        }
        rejects(() -> Base64Codec.decode("a"), "invalid base64 length");
        rejects(() -> Base64Codec.decode("#AAA"), "invalid base64 alphabet");
        rejects(() -> Base64Codec.decode("AB=="), "nonzero base64 tail");
    }
    static void validation() throws Exception {
        check(Discovery.parseAddress("192.168.43.1").getHostAddress().equals("192.168.43.1"), "hotspot address");
        rejects(() -> Discovery.parseAddress("example.com"), "no unexpected DNS requests");
        rejects(() -> Discovery.parseAddress("256.1.1.1"), "IP octet validation");
        rejects(() -> Discovery.parseAddress("0.0.0.0"), "unspecified address rejected");
        rejects(() -> Discovery.parseAddress("239.1.1.1"), "multicast target rejected");
        check(Discovery.isAnnouncement("CarlifeHost".getBytes("UTF-8"),11), "recognize sender announcement");
        check(!Discovery.isAnnouncement("random".getBytes("UTF-8"),6), "ignore unrelated broadcasts");
        check(TouchMap.coordinate(100,200,1280) == 640, "touch center");
        check(TouchMap.coordinate(-2,200,1280) == 0 && TouchMap.coordinate(201,200,1280) == 1279, "touch clamp");
        check(TouchMap.coordinate(10,0,1280) == 0, "touch empty layout");
    }
    static void crypto() throws Exception {
        SessionCrypto crypto = new SessionCrypto(); byte[] plain = {2,4,6,8};
        check(Arrays.equals(plain,crypto.encode(plain)), "plaintext session before negotiation");
        byte[] key = "0123456789abcdef".getBytes("UTF-8");
        PublicKey pub = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Base64Codec.decode(crypto.publicKey())));
        Cipher rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding"); rsa.init(Cipher.ENCRYPT_MODE,pub);
        crypto.acceptKey(Base64Codec.encode(rsa.doFinal(key)));
        check(crypto.enabled(), "negotiated AES enabled");
        Cipher aes = Cipher.getInstance("AES/ECB/PKCS5Padding"); aes.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(key,"AES"));
        byte[] expected = aes.doFinal(plain);
        check(Arrays.equals(expected,crypto.encode(plain)), "AES wire interoperability");
        check(Arrays.equals(plain,crypto.decode(expected)), "AES decode interoperability");
        check(crypto.encode(new byte[0]).length == 0, "empty handshake stays empty");
    }
    static class Events implements CarLifeSession.Listener {
        final CountDownLatch sized = new CountDownLatch(1), video = new CountDownLatch(1), audio = new CountDownLatch(2), ended = new CountDownLatch(1), authenticated = new CountDownLatch(1);
        final List<String> logs = new CopyOnWriteArrayList<>();
        final BlockingQueue<Boolean> projection = new LinkedBlockingQueue<>();
        final BlockingQueue<String> moduleEvents = new LinkedBlockingQueue<>(), mediaEvents = new LinkedBlockingQueue<>();
        public void moduleStatus(int id,int status){moduleEvents.offer(id+":"+status);}
        public void mediaInfo(String title,String artist,String album,long duration){mediaEvents.offer(title+":"+artist+":"+album+":"+duration);}
        public void mediaProgress(long position){mediaEvents.offer("progress:"+position);}
        final List<BlockingQueue<Wire.Frame>> audioChannels = Arrays.asList(
            new LinkedBlockingQueue<>(), new LinkedBlockingQueue<>(), new LinkedBlockingQueue<>());
        final BlockingQueue<Wire.Frame> audioFrames = audioChannels.get(0);
        final BlockingQueue<byte[]> videoFrames = new LinkedBlockingQueue<>();
        final AtomicInteger closes = new AtomicInteger(); volatile String reason = "";
        final int expectedWidth, expectedHeight;
        Events() { this(1280,720); }
        Events(int width,int height) { expectedWidth=width; expectedHeight=height; }
        volatile byte[] picture;volatile int videoFps;
        public void status(String a,String b) {}
        public void log(String s) { logs.add(s); if (s.contains("车机身份确认通过")) authenticated.countDown(); }
        public void videoSize(int w,int h,int fps) { if(w !=expectedWidth || h !=expectedHeight) throw new AssertionError("wrong negotiated video size"); videoFps=fps; sized.countDown(); }
        public void video(byte[] bytes,long t) { picture=bytes; videoFrames.offer(bytes); video.countDown(); }
        public void audio(int c,Wire.Frame frame) {
            audioChannels.get(c-2).offer(frame);
            if(c==2)audio.countDown();
        }
        public void projection(boolean visible) { projection.offer(visible); }
        public void disconnected(String s) { reason=s; closes.incrementAndGet(); ended.countDown(); }
    }
    static class Phone implements AutoCloseable {
        final ServerSocket[] servers = new ServerSocket[6]; final Socket[] sockets = new Socket[6]; final int[] ports = new int[6];
        SecretKeySpec aes;
        Phone() throws IOException {
            for(int i=0;i<6;i++){ servers[i]=new ServerSocket(0,1,InetAddress.getLoopbackAddress());servers[i].setSoTimeout(5000);ports[i]=servers[i].getLocalPort(); }
        }
        void accept() throws IOException { for(int i=0;i<6;i++){ sockets[i]=servers[i].accept();sockets[i].setSoTimeout(5000); } }
        byte[] transform(byte[] b,int mode) throws Exception {
            if(aes==null || b.length==0)return b;Cipher c=Cipher.getInstance("AES/ECB/PKCS5Padding");c.init(mode,aes);return c.doFinal(b);
        }
        Wire.Frame until(int channel,int expected) throws Exception {
            for(int i=0;i<24;i++){Wire.Frame f=Wire.command(sockets[channel].getInputStream());if(f.type==expected)return new Wire.Frame(f.type,0,transform(f.payload,Cipher.DECRYPT_MODE));}
            throw new AssertionError("missing command "+Integer.toHexString(expected));
        }
        void command(int type,byte[] body)throws Exception{Wire.command(sockets[0].getOutputStream(),type,transform(body,Cipher.ENCRYPT_MODE));}
        void media(int channel,int type,byte[] body)throws Exception{Wire.media(sockets[channel].getOutputStream(),type,400,transform(body,Cipher.ENCRYPT_MODE));}
        public void close(){for(Socket s:sockets)if(s!=null)try{s.close();}catch(Exception ignored){} for(ServerSocket s:servers)if(s!=null)try{s.close();}catch(Exception ignored){}}
    }
    static void session(boolean encrypted, boolean oversized) throws Exception {
        try(Phone phone=new Phone()) {
            Events events=new Events();
            CarLifeSession session=new CarLifeSession(new CarLifeSession.Config("127.0.0.1","test-only",30,phone.ports),Socket::new,events);
            try {
                session.start();phone.accept();
                Wire.Frame version=phone.until(0,0x18001);check(Proto.parse(version.payload).number(1,0)==1,"actual protocol version request");
                phone.command(0x10002,new Proto.Builder().number(1,1).build());
                Wire.Frame statistics=Wire.command(phone.sockets[0].getInputStream());
                check(statistics.type==0x18027,"statistics must precede device identity");
                Proto.Message identity=Proto.parse(statistics.payload);
                check(identity.text(4).equals("20022100"),"public example debug channel, not unassigned fallback");
                check(identity.text(2).equals(BuildConfig.VERSION_NAME) && identity.number(3,0)==BuildConfig.VERSION_CODE,"statistics version comes from build configuration");
                Wire.Frame hu=Wire.command(phone.sockets[0].getInputStream());
                check(hu.type==0x18003,"device identity follows statistics");
                Proto.Message huIdentity=Proto.parse(hu.payload);
                check(huIdentity.text(4).equals(BuildConfig.APP_NAME)&&huIdentity.text(13).equals(BuildConfig.APP_NAME)&&huIdentity.text(15).equals(BuildConfig.APP_NAME),"all HU branding follows project name");
                Proto.Message init=Proto.parse(phone.until(0,0x18007).payload);
                check(init.number(1,0)==1920 && init.number(2,0)==720 && init.number(3,0)==30,
                    "video init always requests 1920x720 at the selected rate");
                phone.command(0x10004,new Proto.Builder().text(1,"iOS").text(14,"test-phone").text(20,"test-sdk")
                        .text(16,"private-serial").text(22,"private-token").build());
                phone.command(0x1004b,new Proto.Builder().number(1,1).build());
                await(events.authenticated,"positive phone authentication is observed");
                check(events.logs.toString().contains("test-phone") && events.logs.toString().contains("test-sdk"),"source compatibility information logged");
                check(!events.logs.toString().contains("private-"),"source serial and token never logged");
                phone.command(0x10051,new byte[0]);
                Proto.Message features=Proto.parse(phone.until(0,0x18052).payload);
                check(features.number(1,0)==12 && features.messages(2).size()==12,"feature response count");
                java.util.Map<String,Long> configured=new java.util.HashMap<>();
                for(byte[] entry:features.messages(2)){Proto.Message item=Proto.parse(entry);configured.put(item.text(1),item.number(2,-1));}
                check(Long.valueOf(0).equals(configured.get("AAC_SUPPORT"))&&Long.valueOf(1).equals(configured.get("CONFIG_HAS_TTS_DONE")),"Honest PCM coverage and completion protocol negotiation");
                if(encrypted) {
                    phone.command(0x1006a,new byte[0]);
                    String encoded=Proto.parse(phone.until(0,0x1806b).payload).text(1);
                    PublicKey pub=KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Base64Codec.decode(encoded)));
                    Cipher rsa=Cipher.getInstance("RSA/ECB/PKCS1Padding");rsa.init(Cipher.ENCRYPT_MODE,pub);
                    byte[] key="1234567890abcdef".getBytes("UTF-8");
                    phone.command(0x1006c,new Proto.Builder().text(1,Base64Codec.encode(rsa.doFinal(key))).build());
                    phone.until(0,0x1806d);phone.aes=new SecretKeySpec(key,"AES");
                    phone.command(0x1006e,new byte[0]);
                    Proto.Message retry=Proto.parse(phone.until(0,0x18007).payload);
                    check(retry.number(1,0)==1920 && retry.number(2,0)==720 && retry.number(3,0)==30,
                        "encrypted reinitialization repeats the fixed video size");
                }
                phone.command(0x10008,new Proto.Builder().number(1,1280).number(2,720).number(3,30).build());
                await(events.sized,"video size callback");phone.until(0,0x18009);
                if(oversized) {
                    DataOutputStream bad=new DataOutputStream(phone.sockets[1].getOutputStream());
                    bad.writeInt(Wire.MAX_VIDEO+1);bad.writeLong(0);bad.flush();
                    await(events.ended,"oversized packet closes session");
                    check(events.reason.contains("长度"),"oversize reason surfaced");
                    check(!session.retryableFailure(),"invalid video framing never automatically redials");return;
                }
                byte[] picture={0,0,0,1,0x65,1,2,3};phone.media(1,0x20001,picture);
                phone.media(2,0x30001,new Proto.Builder().number(1,48000).number(2,2).number(3,16).build());
                phone.media(2,0x30006,new byte[]{1,2,3,4});
                await(events.video,"video delivered");await(events.audio,"PCM init and payload delivered");
                check(Arrays.equals(events.picture,picture),"video bytes survive socket/crypto path");
                audioLifecycleRoundTrip(phone,events);
                session.touch(0,100,50,200,100);
                Proto.Message touch=Proto.parse(phone.until(5,0x68001).payload);
                check(touch.number(1,-1)==0 && touch.number(2,0)==640 && touch.number(3,0)==360,"touch action and negotiated scaling");
                TouchGesture gesture = new TouchGesture();
                TouchGesture.Sink forward = event -> session.touch(event, 200, 100);
                int[] ids = {2, 7};
                float[] xs = {80, 160}, ys = {30, 75};
                gesture.event(0, 0, ids, xs, ys, 1, forward);
                gesture.event(5, 1, ids, xs, ys, 2, forward);
                xs[1] = 175; ys[1] = 80;
                gesture.event(2, 0, ids, xs, ys, 2, forward);
                gesture.cancel(forward);
                for (int[] expected : new int[][]{
                    {0,512,216,-1,-1}, {261,512,216,1024,540}, {2,512,216,1120,576},
                    {262,512,216,1120,576}, {3,512,216,-1,-1}
                }) {
                    Proto.Message point = Proto.parse(phone.until(5,0x68001).payload);
                    for (int field = 1; field <= 5; field++) {
                        check(point.number(field,-1) == expected[field - 1],
                                "single CarLife touch packet with two coordinate pairs, action=" + expected[0] + ", field=" + field);
                    }
                }
                session.resetVideoEncoder();
                check(phone.until(0,0x1800b).payload.length == 0, "video recovery uses CarLife encoder reset");
                for(int code:new int[]{1,9,11,15,16,31,32,33}){
                    session.hardKey(code);
                    check(Proto.parse(phone.until(5,0x68008).payload).number(1,-1)==code,"hardkey travels on touch channel, including encrypted sessions");
                }
                session.launch(2);phone.until(0,0x1801f);
                check(session.videoPackets()==1 && session.audioBytes()>4,"session counters");
                projectionRoundTrip(phone, session, events, picture);
                protocolCompletion(phone, session, events);
                if(encrypted) {
                    // Exercise the real watchdog without making the offline suite wait 35 seconds.
                    java.lang.reflect.Field last=CarLifeSession.class.getDeclaredField("lastReceiveNanos");
                    last.setAccessible(true);last.setLong(session,System.nanoTime()-TimeUnit.SECONDS.toNanos(37));
                    java.lang.reflect.Method watchdog=CarLifeSession.class.getDeclaredMethod("watchdog");watchdog.setAccessible(true);watchdog.invoke(session);
                    await(events.ended,"established session timeout closes sockets");
                    check(session.retryableFailure(),"established silent network failure enables bounded fresh-discovery retry");
                }else {session.close();await(events.ended,"explicit cancellation unblocks sockets");}
                check(!session.active() && events.closes.get()==1,"disconnect emitted exactly once");
            } finally {session.close();}
        }
    }
    static void audioLifecycleRoundTrip(Phone phone, Events events) throws Exception {
        byte[] cueFormat = new Proto.Builder().number(1,16000).number(2,1).number(3,16).build();
        byte[] cue = {0,100,0,-100};
        byte[] nextSong = {9,8,7,6};
        // Audio is concurrent across sockets. Arrival order is defined within each socket.
        phone.media(3,0x40001,cueFormat);
        phone.media(3,0x40003,cue);
        phone.media(2,0x30003,Wire.EMPTY);
        phone.media(4,0x50002,cueFormat);
        phone.media(4,0x50003,cue);
        phone.media(2,0x30002,Wire.EMPTY);
        phone.media(3,0x40002,Wire.EMPTY);
        phone.media(2,0x30004,Wire.EMPTY);
        phone.media(4,0x50006,Wire.EMPTY);
        phone.media(2,0x30006,nextSong);

        checkAudio(events,2,0x30001,new Proto.Builder().number(1,48000).number(2,2).number(3,16).build());
        checkAudio(events,2,0x30006,new byte[]{1,2,3,4});
        checkAudio(events,2,0x30003,Wire.EMPTY);
        checkAudio(events,2,0x30002,Wire.EMPTY);
        checkAudio(events,2,0x30004,Wire.EMPTY);
        checkAudio(events,2,0x30006,nextSong);
        checkAudio(events,3,0x40001,cueFormat);
        checkAudio(events,3,0x40003,cue);
        checkAudio(events,3,0x40002,Wire.EMPTY);
        checkAudio(events,4,0x50002,cueFormat);
        checkAudio(events,4,0x50003,cue);
        checkAudio(events,4,0x50006,Wire.EMPTY);
    }
    static void protocolCompletion(Phone phone, CarLifeSession session, Events events)throws Exception {
        phone.command(0x10026,new Proto.Builder().number(1,2)
                .bytes(2,new Proto.Builder().number(1,3).number(2,1).build())
                .bytes(2,new Proto.Builder().number(1,4).number(2,0).build()).build());
        check("3:1".equals(events.moduleEvents.poll(5,TimeUnit.SECONDS))&&"4:0".equals(events.moduleEvents.poll(5,TimeUnit.SECONDS)),"Repeated module status is dispatched");
        phone.command(0x10035,new Proto.Builder().text(2,"Song").text(3,"Artist").text(4,"Album").number(6,180).build());
        phone.command(0x10036,new Proto.Builder().number(1,1234).build());
        check("Song:Artist:Album:180000".equals(events.mediaEvents.poll(5,TimeUnit.SECONDS)),"Music metadata uses normal vehicle duration units");
        check("progress:1234".equals(events.mediaEvents.poll(5,TimeUnit.SECONDS)),"Music progress is expressed in milliseconds");
        phone.command(0x10031,new Proto.Builder().number(1,1).bytes(2,new Proto.Builder().number(1,1).build()).build());
        check(Proto.parse(phone.until(0,0x18032).payload).number(1,-1)==0,"Unknown car sensors explicitly refused without fake data");
        session.promptDone(3); session.promptDone(4);
        Wire.Frame nav=Wire.media(phone.sockets[3].getInputStream(),Wire.MAX_AUDIO);
        Wire.Frame vr=Wire.media(phone.sockets[4].getInputStream(),Wire.MAX_AUDIO);
        check(nav.type==0x48007&&nav.payload.length==0&&vr.type==0x58009&&vr.payload.length==0,"Prompt completion uses the corresponding media socket and 12-byte header");
        phone.command(0x10026,new byte[]{8,(byte)128});
        phone.command(0x10036,new Proto.Builder().number(1,5678).build());
        check("progress:5678".equals(events.mediaEvents.poll(5,TimeUnit.SECONDS))&&session.active(),"Malformed optional status does not interrupt projection");
    }
    static void checkAudio(Events events,int channel,int type,byte[] payload) throws InterruptedException {
        Wire.Frame frame=events.audioChannels.get(channel-2).poll(5,TimeUnit.SECONDS);
        check(frame!=null && frame.type==type && Arrays.equals(frame.payload,payload),
                "audio channel "+channel+" preserves order, type and bytes for "+Integer.toHexString(type));
    }
    static void projectionRoundTrip(Phone phone, CarLifeSession session, Events events, byte[] picture) throws Exception {
        events.audioFrames.clear(); events.videoFrames.clear();
        phone.command(0x10021, Wire.EMPTY);
        check(Boolean.FALSE.equals(events.projection.poll(5, TimeUnit.SECONDS)), "return-car notification reaches receiver UI");
        check(session.active() && events.closes.get()==0, "return-car keeps the six-channel session open");
        phone.command(0x10021, Wire.EMPTY);
        check(Boolean.FALSE.equals(events.projection.poll(5, TimeUnit.SECONDS)), "repeated go-to-desktop requests keep receiver home visible");
        byte[] pcm = {9,8,7,6};
        phone.media(2,0x30006,pcm);
        Wire.Frame backgroundAudio = events.audioFrames.poll(5,TimeUnit.SECONDS);
        check(backgroundAudio != null && Arrays.equals(backgroundAudio.payload,pcm), "music continues while receiver home is shown");
        phone.media(1,0x20002,Wire.EMPTY); phone.media(1,0x20001,Wire.EMPTY);
        phone.media(1,0x20001,picture);
        check(Arrays.equals(events.videoFrames.poll(5,TimeUnit.SECONDS),picture), "empty keepalives never enter the decoder");
        check(session.videoPackets()==2 && !events.logs.toString().contains("未识别的视频消息"), "background keepalives do not count as pictures or flood diagnostics");
        session.launch(0); phone.until(0,0x1801d);
        phone.command(0x1001b,Wire.EMPTY);
        check(Boolean.TRUE.equals(events.projection.poll(5,TimeUnit.SECONDS)), "foreground notification restores projection");
        phone.command(0x1001c,Wire.EMPTY);
        check(Boolean.FALSE.equals(events.projection.poll(5,TimeUnit.SECONDS)), "phone background notification also returns to receiver home");
        phone.command(0x10038,Wire.EMPTY); phone.until(0,0x18025);
        check(Boolean.TRUE.equals(events.projection.poll(5,TimeUnit.SECONDS)), "phone foreground request is acknowledged and restores receiver UI");
        check(session.active() && events.closes.get()==0, "return and resume never reconnect or close the session");
    }
    static void protocolReject() throws Exception {
        try(Phone phone=new Phone()) {
            Events events=new Events();CarLifeSession session=new CarLifeSession(new CarLifeSession.Config("127.0.0.1","test",30,phone.ports),Socket::new,events);
            try {session.start();phone.accept();phone.until(0,0x18001);phone.command(0x10002,new Proto.Builder().number(1,2).build());
                await(events.ended,"rejected protocol ends attempt");check(events.reason.contains("不接受"),"real compatibility error surfaced");
            }finally{session.close();}
        }
    }
    static void authenticationReject(byte[] result, String expected) throws Exception {
        try(Phone phone=new Phone()) {
            Events events=new Events();CarLifeSession session=new CarLifeSession(new CarLifeSession.Config("127.0.0.1","test",30,phone.ports),Socket::new,events);
            try {
                session.start();phone.accept();phone.until(0,0x18001);
                phone.command(0x10002,new Proto.Builder().number(1,1).build());phone.until(0,0x18007);
                phone.command(0x1004b,result);
                await(events.ended,"negative or malformed auth closes session");
                check(events.reason.contains(expected),"rejected identity distinguished from missing result");
                check(events.authenticated.getCount()==1 && !session.active(),"failed identity never reported as success");
                check(events.closes.get()==1,"authentication failure closes only once");
                check(!session.retryableFailure(),"identity rejection or missing result never automatically retries");
            } finally {session.close();}
        }
    }
}
