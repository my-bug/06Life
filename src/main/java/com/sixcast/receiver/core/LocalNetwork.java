/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;

/** Select a directly attached IPv4 subnet without assuming that Wi-Fi is the destination. */
public final class LocalNetwork {
    private LocalNetwork() {}
    public static final class Link {
        public final String name;
        public final InetAddress address;
        public final int prefix;
        public Link(String name, InetAddress address, int prefix) {
            this.name = name; this.address = address; this.prefix = prefix;
        }
    }
    public static Link select(InetAddress peer, Iterable<Link> links) {
        if (!(peer instanceof Inet4Address) || peer.isAnyLocalAddress()
                || peer.isLoopbackAddress() || peer.isMulticastAddress()) return null;
        int target = value(peer), longest = -1;
        Link best = null; boolean ambiguous = false;
        for (Link link : links) {
            if (link == null || link.name == null || !(link.address instanceof Inet4Address)
                    || link.prefix < 1 || link.prefix > 32 || link.address.isLoopbackAddress()
                    || link.address.isAnyLocalAddress() || link.address.isMulticastAddress()
                    || link.address.equals(peer)) continue;
            int mask = -1 << (32 - link.prefix);
            if ((target & mask) != (value(link.address) & mask)) continue;
            // Network/broadcast addresses are not peers; /31 point-to-point links are valid.
            int host = target & ~mask;
            if (link.prefix < 31 && (host == 0 || host == ~mask)) continue;
            if (link.prefix > longest) {
                best = link; longest = link.prefix; ambiguous = false;
            } else if (link.prefix == longest && !best.name.equals(link.name)) ambiguous = true;
        }
        // Let Android resolve overlapping interfaces instead of choosing by enumeration order.
        return ambiguous ? null : best;
    }
    private static int value(InetAddress address) {
        byte[] b = address.getAddress();
        return (b[0] & 255) << 24 | (b[1] & 255) << 16 | (b[2] & 255) << 8 | b[3] & 255;
    }
    public static CarLifeSession.SocketFactory bind(CarLifeSession.SocketFactory factory, InetAddress local) {
        return () -> {
            Socket socket = factory.create();
            try { socket.bind(new InetSocketAddress(local, 0)); return socket; }
            catch (IOException | RuntimeException error) {
                try { socket.close(); } catch (IOException closeError) { error.addSuppressed(closeError); }
                throw error;
            }
        };
    }
}
