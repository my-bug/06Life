/* SPDX-License-Identifier: Apache-2.0 */
import com.sixcast.receiver.core.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

final class AutoConnectTest {
    private static final String PHONE = "192.168.43.185", OTHER = "192.168.43.186";
    private static void check(boolean value, String message) { CoreTest.check(value,message); }
    static void run() throws Exception {
        singlePhone(); choosing(); staleAndLifecycle(); retries(); udpToSession(); failureKinds();
        check(!Discovery.isAnnouncement(null,1) && !Discovery.isAnnouncement(new byte[1],2), "invalid broadcast lengths cannot start a connection");
    }
    private static void singlePhone() {
        AutoConnect auto = new AutoConnect(); auto.enter(true);
        auto.found(PHONE,1000); auto.found(PHONE,2000);
        check(auto.take(2999)==null,"collect a short window before selecting a phone");
        check(PHONE.equals(auto.take(3000)),"one broadcasting phone connects automatically without a second click");
        for(int i=0;i<100;i++)auto.found(PHONE,3001+i);
        check(auto.take(9000)==null && auto.candidates(9000).isEmpty(),"duplicate beacons cannot create another live session");
        auto.pause(); auto.found(PHONE,10000);
        check(auto.take(12000)==null,"manual disconnect stays paused despite ongoing phone broadcasts");
        auto.resume();auto.found(PHONE,13000);
        check(PHONE.equals(auto.take(15000)),"explicit resume accepts a fresh phone announcement");
        auto.leave();auto.enter(false);auto.found(PHONE,16000);
        check(auto.candidates(18000).size()==1 && auto.take(18000)==null,"disabled auto-connect still permits manual discovery");
        auto.enabled(true);auto.found(PHONE,19000);
        check(PHONE.equals(auto.take(21000)),"enabling auto-connect restores automatic dialing");
    }
    private static void choosing() {
        AutoConnect auto=new AutoConnect();auto.enter(true);
        auto.found(PHONE,1000);auto.found(OTHER,2000);
        check(auto.choosing() && auto.take(3000)==null,"two phones require explicit choice");
        auto.found(PHONE,7000);
        check(auto.candidates(9000).size()==1 && auto.take(9000)==null,"an expired competitor cannot silently pick the remaining phone");
        auto.begin();auto.found(OTHER,10000);
        check(auto.take(12000)==null,"manual phone selection reserves the session against discovery races");
        auto.resume();auto.found(PHONE,13000);
        check(PHONE.equals(auto.take(15000)),"rescan can resolve a previous multiple-phone choice");
        auto.leave();auto.enter(true);
        for(int i=0;i<20;i++)auto.found("192.168.43."+(i+1),20000);
        check(auto.candidates(22000).size()==8 && auto.take(22000)==null,"candidate list stays bounded and never auto-selects after overflow");
    }
    private static void staleAndLifecycle() {
        AutoConnect auto=new AutoConnect();auto.enter(true);auto.found(PHONE,1000);
        check(auto.take(8000)==null,"old announcements cannot trigger a connection after network loss");
        auto.found(PHONE,9000);
        check(auto.take(10000)==null && PHONE.equals(auto.take(11000)),"a fresh burst has a new collection window");
        auto.leave();auto.found(PHONE,12000);
        check(auto.take(15000)==null,"background callbacks cannot start connections");
        auto.enter(true);
        check(auto.take(17000)==null,"reopening does not reuse a stale phone address");
        auto.found(PHONE,18000);
        check(PHONE.equals(auto.take(20000)),"reopened foreground accepts new broadcasts");
    }
    private static void retries() {
        AutoConnect auto=new AutoConnect();auto.enter(true);auto.found(PHONE,0);auto.take(2000);
        auto.failed(3000,true);auto.found(PHONE,3100);
        check(auto.take(5999)==null && PHONE.equals(auto.take(6000)),"transient failure waits before retrying a freshly announced phone");
        auto.failed(7000,true);auto.found(PHONE,10000);
        check(auto.take(12999)==null && PHONE.equals(auto.take(13000)),"second transient failure uses a longer retry delay");
        auto.failed(14000,true);auto.found(PHONE,15000);
        check(auto.paused() && auto.take(20000)==null,"three failed attempts pause instead of reconnecting indefinitely");
        auto.resume();auto.found(PHONE,21000);auto.take(23000);auto.failed(24000,false);auto.found(PHONE,25000);
        check(auto.paused() && auto.take(30000)==null,"protocol refusal and phone exit pause immediately");
        auto.resume();auto.found(PHONE,31000);auto.take(33000);auto.failed(34000,true);auto.found(PHONE,35000);auto.take(37000);
        auto.connected(38000);auto.failed(54000,true);auto.found(PHONE,54100);
        check(PHONE.equals(auto.take(57000)),"a stable successful session resets the transient failure backoff");
        auto.leave();auto.enter(true);auto.found(PHONE,60000);auto.take(62000);auto.failed(63000,true);
        check(auto.take(100000)==null,"retry never dials a cached address without another phone broadcast");
    }
    private static void udpToSession() throws Exception {
        InetAddress loop=InetAddress.getLoopbackAddress();int first,second;
        try(DatagramSocket a=new DatagramSocket(0,loop);DatagramSocket b=new DatagramSocket(0,loop)) { first=a.getLocalPort();second=b.getLocalPort(); }
        BlockingQueue<String> found=new LinkedBlockingQueue<>();
        Discovery discovery=new Discovery(first,second);
        try(DatagramSocket phoneUdp=new DatagramSocket(0,loop);CoreTest.Phone phone=new CoreTest.Phone()) {
            discovery.start(new Discovery.Listener(){public void found(String host){found.offer(host);}public void note(String message){throw new AssertionError(message);}});
            byte[] noise="not a phone".getBytes(StandardCharsets.UTF_8);
            phoneUdp.send(new DatagramPacket(noise,noise.length,loop,first));
            check(found.poll(100,TimeUnit.MILLISECONDS)==null,"unrelated UDP packets never reach automatic dialing");
            byte[] beacon="CarlifeHost".getBytes(StandardCharsets.UTF_8);
            phoneUdp.send(new DatagramPacket(beacon,beacon.length,loop,first));
            String host=found.poll(3,TimeUnit.SECONDS);
            check(host!=null && InetAddress.getByName(host).isLoopbackAddress(),"real UDP discovery supplies the phone address");
            AutoConnect auto=new AutoConnect();auto.enter(true);auto.found(host,0);
            phoneUdp.send(new DatagramPacket(beacon,beacon.length,loop,second));
            String repeated=found.poll(3,TimeUnit.SECONDS);
            check(host.equals(repeated),"both discovery ports identify the same sender");
            auto.found(repeated,1500);
            String target=auto.take(2000);CoreTest.Events events=new CoreTest.Events();
            CarLifeSession session=new CarLifeSession(new CarLifeSession.Config(target,"automatic-test",30,phone.ports),Socket::new,events);
            try {
                session.start();phone.accept();phone.until(0,0x18001);
                phone.command(0x10002,new Proto.Builder().number(1,1).build());phone.until(0,0x18007);
                phone.command(0x1004b,new Proto.Builder().number(1,1).build());CoreTest.await(events.authenticated,"automatic connection still performs phone identity confirmation");
                phone.command(0x10008,new Proto.Builder().number(1,1280).number(2,720).number(3,30).build());phone.until(0,0x18009);
                phone.media(1,0x20001,new byte[]{0,0,0,1,0x65,1});CoreTest.await(events.video,"UDP announcement leads through six real sockets to video without manual connect");
                auto.found(host,3000);check(auto.take(6000)==null,"ongoing announcements do not replace the authenticated session");
            } finally {session.close();}
            discovery.close();
            try(DatagramSocket rebound=new DatagramSocket(first,loop)) {check(rebound.isBound(),"discovery socket is released on stop");}
        } finally {discovery.close();}
    }
    private static void failureKinds() throws Exception {
        try(CoreTest.Phone phone=new CoreTest.Phone()) {
            CoreTest.Events events=new CoreTest.Events();
            CarLifeSession session=new CarLifeSession(new CarLifeSession.Config("127.0.0.1","retry-test",30,phone.ports),Socket::new,events);
            try {session.start();phone.accept();phone.until(0,0x18001);phone.sockets[0].close();
                CoreTest.await(events.ended,"transport EOF closes the session");check(session.retryableFailure(),"transport closure permits bounded reconnect");
            } finally {session.close();}
        }
        try(CoreTest.Phone phone=new CoreTest.Phone()) {
            CoreTest.Events events=new CoreTest.Events();
            CarLifeSession session=new CarLifeSession(new CarLifeSession.Config("127.0.0.1","phone-exit-test",30,phone.ports),Socket::new,events);
            try {session.start();phone.accept();phone.until(0,0x18001);phone.command(0x10059,Wire.EMPTY);
                CoreTest.await(events.ended,"phone-requested exit closes the session");check(!session.retryableFailure(),"phone-requested exit never triggers automatic reconnect");
            } finally {session.close();}
        }
    }
}
