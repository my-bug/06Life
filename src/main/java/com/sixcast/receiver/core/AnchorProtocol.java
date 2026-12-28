/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Dedicated diagnostic protocol. Never sent to a CarLife or audio service. */
public final class AnchorProtocol {
    public static final String UUID = "f4b6c831-626a-4d90-a41c-06ca57000001";
    public static final int HELLO = 1, PING = 2, PONG = 3;
    private static final int MAGIC = 0x30364254; // 06BT
    private AnchorProtocol() {}
    public static final class Frame {
        public final int type, sequence;
        public Frame(int type, int sequence) { this.type = type; this.sequence = sequence; }
    }
    public static Frame read(InputStream input) throws IOException {
        DataInputStream in = new DataInputStream(input);
        if (in.readInt() != MAGIC || in.readUnsignedByte() != 1) throw new IOException("不是 06Life 蓝牙测试服务");
        int type = in.readUnsignedByte(), sequence = in.readInt();
        if (type < HELLO || type > PONG || sequence < 0 || (type == HELLO && sequence != 0))
            throw new IOException("蓝牙测试报文无效");
        return new Frame(type, sequence);
    }
    public static void write(OutputStream output, int type, int sequence) throws IOException {
        if (type < HELLO || type > PONG || sequence < 0 || (type == HELLO && sequence != 0))
            throw new IOException("蓝牙测试报文无效");
        DataOutputStream out = new DataOutputStream(output);
        out.writeInt(MAGIC); out.writeByte(1); out.writeByte(type); out.writeInt(sequence); out.flush();
    }
}
