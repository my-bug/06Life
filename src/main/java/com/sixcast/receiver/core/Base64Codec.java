/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

/** Avoids the Android 8-only java.util.Base64 dependency. */
public final class Base64Codec {
    private static final String ABC = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    private Base64Codec() {}
    public static String encode(byte[] data) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < data.length; i += 3) {
            int n = (data[i] & 255) << 16;
            if (i + 1 < data.length) n |= (data[i + 1] & 255) << 8;
            if (i + 2 < data.length) n |= data[i + 2] & 255;
            out.append(ABC.charAt((n >>> 18) & 63)).append(ABC.charAt((n >>> 12) & 63));
            out.append(i + 1 < data.length ? ABC.charAt((n >>> 6) & 63) : '=');
            out.append(i + 2 < data.length ? ABC.charAt(n & 63) : '=');
        }
        return out.toString();
    }
    public static byte[] decode(String text) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int bits = 0, value = 0, padding = 0, chars = 0; boolean ended = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i); if (c == ' ' || c == '\r' || c == '\n' || c == '\t') continue;
            chars++;
            if (c == '=') { ended = true; padding++; if (padding > 2) throw new IOException("Base64 填充无效"); continue; }
            int v = ABC.indexOf(c);
            if (ended || v < 0) throw new IOException("Base64 内容无效");
            value = (value << 6) | v; bits += 6;
            if (bits >= 8) { bits -= 8; out.write((value >>> bits) & 255); }
        }
        if ((chars % 4) == 1 || (padding > 0 && chars % 4 != 0) || (value & ((1 << bits) - 1)) != 0)
            throw new IOException("Base64 尾部无效");
        return out.toByteArray();
    }
}
