/* SPDX-License-Identifier: Apache-2.0 */
import com.sixcast.receiver.core.*;
import java.io.*;
import java.util.*;
import static java.util.Arrays.equals;

final class BootstrapTest {
    static final class Peer implements BootstrapProtocol.Listener {
        final List<Wire.Frame> sent = new ArrayList<>();
        final List<String> addresses = new ArrayList<>(), failures = new ArrayList<>();
        public void send(int type, byte[] body) { sent.add(new Wire.Frame(type, 0, body)); }
        public void status(String a, String b) {}
        public void log(String message) {}
        public void phoneAddress(String address) { addresses.add(address); }
        public void failed(String reason) { failures.add(reason); }
        int count(int type) { int n=0; for (Wire.Frame f: sent) if (f.type==type) n++; return n; }
    }
    static Wire.Frame f(int type) { return new Wire.Frame(type, 0, new byte[0]); }
    static Wire.Frame ip(String address) { return new Wire.Frame(0x100007, 0, new Proto.Builder().text(1,address).build()); }
    static BootstrapProtocol.Target target() { return new BootstrapProtocol.Target("Android_2e61", "192.168.49.1", 24); }
    static void run() throws Exception {
        goldenStream(); ordering(); boundaries(); deadlines(); cancellation();
    }
    static void goldenStream() throws Exception {
        // Independently encoded 8-byte MD frames, split to single-byte stream reads.
        byte[] requests = {0,0,0,0,0,16,0,1, 0,0,0,0,0,16,0,4};
        InputStream chunks = new FilterInputStream(new ByteArrayInputStream(requests)) {
            @Override public int read(byte[] b,int o,int n) throws IOException { return super.read(b,o,Math.min(n,1)); }
        };
        Peer peer=new Peer(); BootstrapProtocol p=new BootstrapProtocol(peer,0); p.networkReady(target(),0);
        p.receive(BootstrapProtocol.read(chunks),1); p.receive(BootstrapProtocol.read(chunks),2);
        CoreTest.check(peer.sent.size()==3,"CarLife requests produce capabilities, target, IP request");
        ByteArrayOutputStream encoded=new ByteArrayOutputStream();
        Wire.command(encoded,peer.sent.get(0).type,peer.sent.get(0).payload);
        CoreTest.check(Arrays.equals(encoded.toByteArray(),new byte[]{0,4,0,0,0,16,(byte)128,2,8,3,16,1}),"observed CarLife wireless-info bytes, not diagnostic HELLO");
        Wire.Frame target=peer.sent.get(1);
        CoreTest.check(target.type==0x108005 && Proto.parse(target.payload).text(1).equals("Android_2e61"),"actual P2P device name returned");
        CoreTest.check(Proto.parse(target.payload).text(4).isEmpty(),"no invented network credentials");
        CoreTest.check(peer.sent.get(2).type==0x108006 && peer.sent.get(2).payload.length==0,"HU requests IP with empty body");
        p.receive(ip("192.168.49.2"),10); p.receive(ip("192.168.49.2"),11);
        p.announcement("192.168.49.3"); p.tick(200000);
        CoreTest.check(peer.addresses.equals(Collections.singletonList("192.168.49.2")),"TCP handoff once; duplicate IP cannot restart established projection");
        CoreTest.check(peer.failures.isEmpty(),"completed bootstrap has no negotiation timeout"); p.close();
        CoreTest.rejects(()->BootstrapProtocol.read(new ByteArrayInputStream(new byte[]{16,1,0,0,0,16,0,1})),"4 KiB RFCOMM bound before allocation");
        CoreTest.rejects(()->BootstrapProtocol.read(new ByteArrayInputStream(new byte[]{0,0,0,1,0,16,0,1})),"invalid reserved header rejected");
        CoreTest.rejects(()->BootstrapProtocol.read(new ByteArrayInputStream(new byte[]{0,2,0,0,0,16,0,7,10})),"partial RFCOMM body at EOF rejected");
        CoreTest.rejects(()->BootstrapProtocol.read(new ByteArrayInputStream(new byte[]{0,0,0})),"partial RFCOMM header at EOF rejected");
    }
    static void ordering() throws Exception {
        Peer peer=new Peer(); BootstrapProtocol p=new BootstrapProtocol(peer,0);
        p.receive(f(0x100004),1);
        CoreTest.check(peer.sent.isEmpty(),"target request waits for actual group readiness");
        p.networkReady(target(),100); p.receive(f(0x100001),110); p.receive(f(0x100004),120);
        CoreTest.check(peer.count(0x108005)==2 && peer.count(0x108002)==1,"reordered and repeated requests answered");
        p.receive(ip(""),130); p.tick(4120);
        CoreTest.check(peer.addresses.isEmpty() && peer.count(0x108006)==3,"missing phone IP keeps bounded retry running");
        CoreTest.rejects(()->p.receive(new Wire.Frame(0x100007,0,new byte[]{10,9,1}),140),"malformed IP protobuf rejected");
        CoreTest.rejects(()->p.receive(ip("10.0.0.5"),150),"wrong network IP rejected");
        p.receive(ip("192.168.49.8"),4200);
        int sent=peer.sent.size(); p.tick(10000);
        CoreTest.check(peer.sent.size()==sent,"no IP polling after TCP handoff");
        Peer early=new Peer(); BootstrapProtocol q=new BootstrapProtocol(early,0); q.networkReady(target(),0);
        CoreTest.rejects(()->q.receive(ip("192.168.49.2"),1),"IP cannot precede target exchange");
        q.announcement("192.168.49.2");
        CoreTest.check(early.addresses.isEmpty(),"UDP cannot start a session before CarLife target exchange");
        q.receive(f(0x100004),2); q.transportClosed(); q.announcement("192.168.10.7");
        CoreTest.check(early.addresses.isEmpty(),"unrelated LAN announcement ignored");
        q.announcement("192.168.49.7"); q.announcement("192.168.49.8");
        CoreTest.check(early.addresses.equals(Collections.singletonList("192.168.49.7")),"P2P UDP can finish after phone closes Bluetooth during group join");
        CoreTest.check(early.failures.isEmpty(),"normal BT close after target does not discard a joining group");
    }
    static void boundaries() throws Exception {
        BootstrapProtocol.Target network=target();
        for(String wrong:new String[]{"127.0.0.1","0.0.0.0","224.0.0.1","255.255.255.255","169.254.1.2","192.168.49.0","192.168.49.255","192.168.49.1","192.168.50.2","example.com","192.168.49.256","192.168.49.2 ","::1"})
            CoreTest.check(!network.accepts(wrong),"reject unsafe/unrelated phone address: "+wrong);
        CoreTest.check(network.accepts("192.168.49.254"),"last valid subnet host accepted");
        BootstrapProtocol.Target narrow=new BootstrapProtocol.Target("RealName","10.8.1.5",30);
        CoreTest.check(narrow.accepts("10.8.1.6") && !narrow.accepts("10.8.1.7") && !narrow.accepts("10.8.1.2"),"actual prefix, not hardcoded /24");
        CoreTest.rejects(()->new BootstrapProtocol.Target("","192.168.49.1",24),"missing P2P device name rejected");
        CoreTest.rejects(()->new BootstrapProtocol.Target("x","192.168.49.1",0),"unbounded network rejected");
    }
    static void deadlines() throws Exception {
        Peer peer=new Peer(); BootstrapProtocol p=new BootstrapProtocol(peer,0); p.networkReady(target(),0);
        p.tick(14999); CoreTest.check(peer.failures.isEmpty(),"wait for initial phone request");
        p.tick(15000); p.tick(20000);
        CoreTest.check(peer.failures.size()==1 && peer.failures.get(0).contains("没有发送"),"initial request timeout exactly once");
        Peer other=new Peer(); BootstrapProtocol q=new BootstrapProtocol(other,0); q.networkReady(target(),0);
        for(int time=1;time<90000;time+=5000) { q.receive(f(0x100004),time); q.tick(time); }
        q.tick(90000);
        CoreTest.check(other.failures.size()==1 && other.failures.get(0).contains("90 秒"),"repeated target requests cannot extend overall deadline");
        Peer dropped=new Peer(); BootstrapProtocol r=new BootstrapProtocol(dropped,0); r.transportClosed();
        CoreTest.check(dropped.failures.size()==1,"BT close before target exchange fails explicitly");
    }
    static void cancellation() throws Exception {
        Peer peer=new Peer(); BootstrapProtocol p=new BootstrapProtocol(peer,0);
        p.receive(f(0x100004),1); p.close(); p.networkReady(target(),2); p.receive(f(0x100001),3); p.announcement("192.168.49.3"); p.tick(999999);
        CoreTest.check(peer.sent.isEmpty() && peer.addresses.isEmpty() && peer.failures.isEmpty(),"late callbacks after cancellation are inert");
        Peer fresh=new Peer(); BootstrapProtocol q=new BootstrapProtocol(fresh,0); q.networkReady(target(),0); q.receive(f(0x100004),1); q.receive(ip("192.168.49.2"),2);
        CoreTest.check(fresh.addresses.size()==1,"new attempt independently completes after cancellation");
    }
}
