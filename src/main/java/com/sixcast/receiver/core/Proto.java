/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The small protobuf subset used by CarLife. Unknown fields are skipped, not guessed. */
public final class Proto {
    private Proto() {}
    public static final class Builder {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        public Builder number(int field, long value) {
            varint(out, ((long) field) << 3); varint(out, value); return this;
        }
        public Builder text(int field, String value) {
            return bytes(field, value.getBytes(StandardCharsets.UTF_8));
        }
        public Builder bytes(int field, byte[] value) {
            varint(out, (((long) field) << 3) | 2); varint(out, value.length);
            out.write(value, 0, value.length); return this;
        }
        public byte[] build() { return out.toByteArray(); }
    }
    private static void varint(ByteArrayOutputStream out, long value) {
        while ((value & ~127L) != 0) { out.write((int) (value & 127) | 128); value >>>= 7; }
        out.write((int) value);
    }
    public static final class Message {
        private final Map<Integer, List<Object>> fields = new HashMap<>();
        private void add(int key, Object value) {
            List<Object> list = fields.get(key);
            if (list == null) { list = new ArrayList<>(); fields.put(key, list); }
            list.add(value);
        }
        /** Only field IDs for optional navigation diagnostics. Never retain road text or icons. */
        public String fieldIds() {
            if(fields.size()>32)return "32+";
            return new java.util.TreeSet<>(fields.keySet()).toString();
        }
        public long number(int key, long fallback) {
            List<Object> list = fields.get(key);
            if (list == null || !(list.get(0) instanceof Long)) return fallback;
            return (Long) list.get(0);
        }
        public byte[] bytes(int key) {
            List<Object> list = fields.get(key);
            if (list == null || !(list.get(0) instanceof byte[])) return new byte[0];
            return (byte[]) list.get(0);
        }
        public String text(int key) { return new String(bytes(key), StandardCharsets.UTF_8); }
        public List<byte[]> messages(int key) {
            List<byte[]> result = new ArrayList<>(); List<Object> list = fields.get(key);
            if (list != null) for (Object v : list) if (v instanceof byte[]) result.add((byte[]) v);
            return result;
        }
    }
    public static Message parse(byte[] bytes) throws IOException {
        Message msg = new Message(); int[] position = {0}; int count = 0;
        while (position[0] < bytes.length) {
            if (++count > 4096) throw new IOException("protobuf 字段过多");
            long tag = readVarint(bytes, position);
            long field = tag >>> 3;
            if (field <= 0 || field > 0x1fffffff) throw new IOException("protobuf 字段编号无效");
            int key = (int) field, type = (int) (tag & 7);
            if (type == 0) msg.add(key, readVarint(bytes, position));
            else if (type == 2) {
                long size = readVarint(bytes, position);
                if (size < 0 || size > bytes.length - position[0]) throw new IOException("protobuf 长度无效");
                byte[] value = new byte[(int) size];
                System.arraycopy(bytes, position[0], value, 0, value.length);
                position[0] += value.length; msg.add(key, value);
            } else if (type == 1 || type == 5) {
                int size = type == 1 ? 8 : 4;
                if (bytes.length - position[0] < size) throw new IOException("protobuf 数据截断");
                position[0] += size;
            } else throw new IOException("不支持的 protobuf 字段类型 " + type);
        }
        return msg;
    }
    private static long readVarint(byte[] bytes, int[] position) throws IOException {
        long value = 0;
        for (int i = 0; i < 10; i++) {
            if (position[0] == bytes.length) throw new IOException("protobuf varint 截断");
            int b = bytes[position[0]++] & 255;
            if (i == 9 && (b & 254) != 0) throw new IOException("protobuf varint 溢出");
            value |= ((long) (b & 127)) << (i * 7);
            if ((b & 128) == 0) return value;
        }
        throw new IOException("protobuf varint 无效");
    }
}
