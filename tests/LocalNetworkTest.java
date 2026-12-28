/* SPDX-License-Identifier: Apache-2.0 */
import com.sixcast.receiver.core.Discovery;
import com.sixcast.receiver.core.LocalNetwork;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketAddress;
import java.util.Arrays;
import java.util.Collections;

final class LocalNetworkTest {
    static InetAddress ip(String value) throws Exception { return Discovery.parseAddress(value); }
    static LocalNetwork.Link link(String name, String value, int prefix) throws Exception {
        return new LocalNetwork.Link(name, ip(value), prefix);
    }
    static void run() throws Exception {
        LocalNetwork.Link wifi = link("wlan0", "192.168.10.48", 24);
        LocalNetwork.Link hotspot = link("p2p0", "192.168.43.1", 24);
        CoreTest.check(LocalNetwork.select(ip("192.168.43.185"), Arrays.asList(wifi,hotspot)) == hotspot,
                "hotspot client uses downstream subnet while upstream Wi-Fi remains connected");
        CoreTest.check(LocalNetwork.select(ip("192.168.43.185"), Arrays.asList(hotspot,wifi)) == hotspot,
                "interface order does not change hotspot selection");
        CoreTest.check(LocalNetwork.select(ip("192.168.10.79"), Arrays.asList(hotspot,wifi)) == wifi,
                "same Wi-Fi client retains its matching network");
        CoreTest.check(LocalNetwork.select(ip("10.2.3.4"), Arrays.asList(wifi,hotspot)) == null,
                "unmatched peer uses system routing, not arbitrary Wi-Fi");
        CoreTest.check(LocalNetwork.select(ip("192.168.43.185"), Collections.emptyList()) == null,
                "missing interface information leaves routing to the system");
        for (String target : new String[]{"192.168.43.0","192.168.43.255","192.168.43.1"})
            CoreTest.check(LocalNetwork.select(ip(target), Arrays.asList(hotspot)) == null,
                    "network, broadcast and own address are not selected as a remote peer");
        LocalNetwork.Link broad = link("eth0","192.168.0.1",16);
        CoreTest.check(LocalNetwork.select(ip("192.168.43.185"), Arrays.asList(broad,hotspot)) == hotspot,
                "most specific attached subnet wins");
        LocalNetwork.Link overlap = link("eth1","192.168.43.2",24);
        CoreTest.check(LocalNetwork.select(ip("192.168.43.185"), Arrays.asList(hotspot,overlap)) == null,
                "ambiguous equal-prefix interfaces are resolved by Android");
        LocalNetwork.Link narrower = link("eth2","192.168.43.129",25);
        CoreTest.check(LocalNetwork.select(ip("192.168.43.185"), Arrays.asList(hotspot,overlap,narrower)) == narrower,
                "a more specific route resolves a broader ambiguity");
        LocalNetwork.Link subnet23 = link("ap0","172.20.10.1",23);
        CoreTest.check(LocalNetwork.select(ip("172.20.11.4"), Arrays.asList(subnet23)) == subnet23,
                "prefix lengths are not assumed to be /24");
        CoreTest.check(LocalNetwork.select(ip("172.20.12.4"), Arrays.asList(subnet23)) == null,
                "prefix boundary excludes adjacent subnet");
        LocalNetwork.Link pointToPoint = link("ppp0","10.1.1.0",31);
        CoreTest.check(LocalNetwork.select(ip("10.1.1.1"), Arrays.asList(pointToPoint)) == pointToPoint,
                "/31 peer remains a usable unicast endpoint");
        for (int prefix : new int[]{-1,0,33})
            CoreTest.check(LocalNetwork.select(ip("192.168.43.185"), Arrays.asList(link("ap0","192.168.43.1",prefix))) == null,
                    "invalid or default prefix does not claim every destination");
        CoreTest.check(LocalNetwork.select(InetAddress.getByName("::1"),Arrays.asList(hotspot)) == null,
                "IPv6 is not interpreted as an IPv4 subnet");
        InetAddress loop = ip("127.0.0.1");
        try (ServerSocket server = new ServerSocket(0,1,loop);
             Socket client = LocalNetwork.bind(Socket::new,loop).create()) {
            server.setSoTimeout(2000); client.setSoTimeout(2000);
            CoreTest.check(client.isBound() && loop.equals(client.getLocalAddress()),"socket binds the selected local address");
            client.connect(new InetSocketAddress(loop,server.getLocalPort()),2000);
            try (Socket accepted = server.accept()) {
                accepted.setSoTimeout(2000);client.getOutputStream().write(83);
                CoreTest.check(accepted.getInputStream().read()==83,"bound socket carries real loopback data");
            }
        }
        Socket denied = new Socket() {
            @Override public void bind(SocketAddress ignored) throws IOException { throw new IOException("binding denied"); }
        };
        try { LocalNetwork.bind(() -> denied,loop).create(); throw new AssertionError("binding failure must surface"); }
        catch (IOException expected) { CoreTest.check(denied.isClosed(),"failed binding closes the created socket"); }
    }
}
