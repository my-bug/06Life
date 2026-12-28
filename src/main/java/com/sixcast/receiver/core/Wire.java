/* SPDX-License-Identifier: Apache-2.0
 * CarLife frame layout reference: Copyright 2017 The Baidu Authors, Apache-2.0.
 */
package com.sixcast.receiver.core;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public final class Wire {
    public static final int MAX_COMMAND = 65535;
    public static final int MAX_VIDEO = 4 * 1024 * 1024;
    public static final int MAX_AUDIO = 256 * 1024;
    public static final byte[] EMPTY = new byte[0];
    private Wire() {}
    public static final class Frame {
        public final int type;
        public final long timestamp;
        public final byte[] payload;
        public Frame(int type, long timestamp, byte[] payload) {
            this.type = type; this.timestamp = timestamp; this.payload = payload;
        }
    }
    public static Frame command(InputStream input) throws IOException {
        DataInputStream in = input instanceof DataInputStream ? (DataInputStream) input : new DataInputStream(input);
        int size = in.readUnsignedShort(); in.readUnsignedShort();
        int type = in.readInt(); byte[] body = new byte[size]; in.readFully(body);
        return new Frame(type, 0, body);
    }
    public static Frame media(InputStream input, int max) throws IOException {
        DataInputStream in = input instanceof DataInputStream ? (DataInputStream) input : new DataInputStream(input);
        int size = in.readInt(); long timestamp = in.readInt() & 0xffffffffL; int type = in.readInt();
        if (size < 0 || size > max) throw new IOException("媒体包长度超出限制: " + size);
        byte[] body = new byte[size]; in.readFully(body); return new Frame(type, timestamp, body);
    }
    public static void command(OutputStream output, int type, byte[] body) throws IOException {
        if (body.length > MAX_COMMAND) throw new IOException("控制包过大");
        byte[] packet = new byte[8 + body.length];
        packet[0] = (byte) (body.length >>> 8);
        packet[1] = (byte) body.length;
        packet[4] = (byte) (type >>> 24);
        packet[5] = (byte) (type >>> 16);
        packet[6] = (byte) (type >>> 8);
        packet[7] = (byte) type;
        System.arraycopy(body, 0, packet, 8, body.length);
        output.write(packet);
        output.flush();
    }
    private static void putInt(byte[] out,int offset,int value){for(int i=0;i<4;i++)out[offset+i]=(byte)(value >>> (24-i*8));}
    public static void media(OutputStream output, int type, long timestamp, byte[] body) throws IOException {
        byte[] header=new byte[12];
        putInt(header,0,body.length);putInt(header,4,(int)timestamp);putInt(header,8,type);
        output.write(header);if(body.length>0)output.write(body);output.flush();
    }
}
