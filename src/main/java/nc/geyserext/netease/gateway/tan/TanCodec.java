/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.gateway.tan;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Tan 协议基础二进制读写与 RoomTips 编码。
 */
public final class TanCodec {
    private TanCodec() {}

    public record RoomTips(String levelId, int gameType, String constantTestString,
                           short vioce, int protocolId, String versionString) {}

    public static final class Writer {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        public Writer u8(int value) { out.write(value & 0xff); return this; }
        public Writer i8(int value) { out.write(value & 0xff); return this; }
        public Writer u16(int value) {
            out.write((value >>> 8) & 0xff);
            out.write(value & 0xff);
            return this;
        }
        public Writer i16(int value) { return u16(value); }
        public Writer u32(long value) {
            out.write((int) ((value >>> 24) & 0xff));
            out.write((int) ((value >>> 16) & 0xff));
            out.write((int) ((value >>> 8) & 0xff));
            out.write((int) (value & 0xff));
            return this;
        }
        public Writer u64(long value) {
            out.write((int) ((value >>> 56) & 0xff));
            out.write((int) ((value >>> 48) & 0xff));
            out.write((int) ((value >>> 40) & 0xff));
            out.write((int) ((value >>> 32) & 0xff));
            out.write((int) ((value >>> 24) & 0xff));
            out.write((int) ((value >>> 16) & 0xff));
            out.write((int) ((value >>> 8) & 0xff));
            out.write((int) (value & 0xff));
            return this;
        }
        public Writer bool(boolean value) { return u8(value ? 1 : 0); }
        public Writer bytes(byte[] value) {
            out.write(value, 0, value.length);
            return this;
        }
        public Writer utf(String value) {
            byte[] bytes = value == null ? new byte[0] : value.getBytes(StandardCharsets.UTF_8);
            u16(bytes.length);
            bytes(bytes);
            return this;
        }
        public Writer u8String(String value) {
            byte[] bytes = value == null ? new byte[0] : value.getBytes(StandardCharsets.UTF_8);
            u8(bytes.length);
            bytes(bytes);
            return this;
        }
        public Writer roomTips(RoomTips tips) {
            Writer inner = new Writer();
            inner.utf(tips.levelId());
            inner.u8(tips.gameType());
            inner.utf(tips.constantTestString());
            inner.i16(tips.vioce());
            inner.u8(tips.protocolId());
            inner.utf(tips.versionString());
            byte[] data = inner.toByteArray();
            u16(data.length);
            bytes(data);
            return this;
        }
        public byte[] toByteArray() { return out.toByteArray(); }
    }

    public static final class Reader {
        private final byte[] data;
        private int pos;

        public Reader(byte[] data) {
            this.data = data == null ? new byte[0] : data;
        }

        public int remaining() { return data.length - pos; }
        public int position() { return pos; }

        public int u8() {
            require(1);
            return data[pos++] & 0xff;
        }
        public int i8() { return (byte) u8(); }
        public int u16() {
            require(2);
            int value = ((data[pos] & 0xff) << 8) | (data[pos + 1] & 0xff);
            pos += 2;
            return value;
        }
        public short i16() { return (short) u16(); }
        public long u32() {
            require(4);
            long value = ((long) (data[pos] & 0xff) << 24)
                | ((long) (data[pos + 1] & 0xff) << 16)
                | ((long) (data[pos + 2] & 0xff) << 8)
                | (data[pos + 3] & 0xff);
            pos += 4;
            return value;
        }
        public long u64() {
            require(8);
            long value = 0;
            for (int i = 0; i < 8; i++) value = (value << 8) | (data[pos + i] & 0xffL);
            pos += 8;
            return value;
        }
        public boolean bool() { return u8() != 0; }
        public byte[] bytes(int length) {
            require(length);
            byte[] out = new byte[length];
            System.arraycopy(data, pos, out, 0, length);
            pos += length;
            return out;
        }
        public String utf() {
            int length = u16();
            return new String(bytes(length), StandardCharsets.UTF_8);
        }
        public String u8String() {
            int length = u8();
            return new String(bytes(length), StandardCharsets.UTF_8);
        }
        public RoomTips roomTips() {
            int length = u16();
            byte[] raw = bytes(length);
            Reader inner = new Reader(raw);
            return new RoomTips(inner.utf(), inner.u8(), inner.utf(), inner.i16(), inner.u8(), inner.utf());
        }

        private void require(int n) {
            if (n < 0 || pos + n > data.length) {
                throw new IllegalArgumentException("Tan packet truncated: need " + n + " bytes at " + pos
                    + ", have " + data.length);
            }
        }
    }
}
