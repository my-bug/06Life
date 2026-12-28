/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

/** Conservative reader for the explicit VUI picture reordering limit in H.264 SPS. */
public final class AvcReorder {
    private AvcReorder() { }

    public static boolean explicitlyZero(byte[] nal) {
        if (nal == null || nal.length < 8 || nal.length > 8192) return false;
        int header = nal[2] == 1 ? 3 : 4;
        if ((nal[header] & 0x9f) != 7) return false;
        byte[] rbsp = new byte[nal.length - header - 1];
        int used = 0, zeros = 0;
        for (int i = header + 1; i < nal.length; i++) {
            int b = nal[i] & 255;
            if (zeros == 2 && b == 3) {
                if (i + 1 == nal.length || (nal[i + 1] & 255) > 3) return false;
                zeros = 0;
                continue;
            }
            rbsp[used++] = nal[i];
            zeros = b == 0 ? zeros + 1 : 0;
        }
        try { return readSps(new Cursor(rbsp, used * 8)); }
        catch (IllegalArgumentException invalid) { return false; }
    }

    // H.264 7.3.2.1 and Annex E. Avoid tuning for profiles and syntax we do not interpret.
    private static boolean readSps(Cursor s) {
        int profile = s.read(8);
        s.skip(16);
        if (s.ue() > 31) return false; // seq_parameter_set_id
        if (profile == 100) {
            if (s.ue() != 1 || s.ue() != 0 || s.ue() != 0) return false; // 8-bit 4:2:0
            s.skip(1);
            if (s.flag()) return false; // scaling matrix
        } else if (profile != 66 && profile != 77 && profile != 88) return false;
        if (s.ue() > 12) return false; // log2_max_frame_num_minus4
        int pocType = s.ue();
        if (pocType == 0) {
            if (s.ue() > 12) return false;
        } else if (pocType != 2) return false;
        int references = s.ue();
        if (references > 16) return false;
        s.skip(1);
        if (s.ue() > 256 || s.ue() > 256 || !s.flag()) return false; // progressive only
        s.skip(1);
        if (s.flag()) s.skipCodes(4);
        return s.flag() && readVui(s, references);
    }

    private static boolean readVui(Cursor s, int references) {
        if (s.flag() && s.read(8) == 255) s.skip(32); // extended aspect ratio
        if (s.flag()) s.skip(1); // overscan
        if (s.flag()) {
            s.skip(4); // video_format and range
            if (s.flag()) s.skip(24);
        }
        if (s.flag()) s.skipCodes(2); // chroma sample location
        if (s.flag()) s.skip(65); // timing
        if (s.flag() || s.flag()) return false; // no HRD syntax on this path
        s.skip(1); // pic_struct_present_flag
        if (!s.flag()) return false; // bitstream_restriction_flag
        s.skip(1);
        s.skipCodes(4);
        if (s.ue() != 0) return false; // max_num_reorder_frames
        int buffering = s.ue();
        if (buffering < references || buffering > 16 || !s.flag()) return false;
        while (s.index < s.end) if (s.flag()) return false;
        return true;
    }

    private static final class Cursor {
        final byte[] bytes;
        final int end;
        int index;
        Cursor(byte[] bytes, int end) { this.bytes = bytes; this.end = end; }
        int read(int bits) {
            int value = 0;
            for (int i = 0; i < bits; i++) {
                if (index == end) throw new IllegalArgumentException();
                value = (value << 1) | ((bytes[index / 8] >> (7 - index % 8)) & 1);
                index++;
            }
            return value;
        }
        boolean flag() { return read(1) != 0; }
        int ue() {
            int count = 0;
            while (!flag()) if (++count > 22) throw new IllegalArgumentException();
            return (1 << count) - 1 + read(count);
        }
        void skip(int bits) {
            if (bits > end - index) throw new IllegalArgumentException();
            index += bits;
        }
        void skipCodes(int count) { for (int i = 0; i < count; i++) ue(); }
    }
}
