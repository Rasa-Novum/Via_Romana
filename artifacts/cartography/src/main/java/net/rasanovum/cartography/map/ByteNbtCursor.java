package net.rasanovum.cartography.map;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

final class ByteNbtCursor {
    static final int TAG_END = 0;
    static final int TAG_BYTE = 1;
    static final int TAG_SHORT = 2;
    static final int TAG_INT = 3;
    static final int TAG_LONG = 4;
    static final int TAG_FLOAT = 5;
    static final int TAG_DOUBLE = 6;
    static final int TAG_BYTE_ARRAY = 7;
    static final int TAG_STRING = 8;
    static final int TAG_LIST = 9;
    static final int TAG_COMPOUND = 10;
    static final int TAG_INT_ARRAY = 11;
    static final int TAG_LONG_ARRAY = 12;

    private static final int MAX_DEPTH = 512;

    final byte[] buf;
    final int end;
    int pos;
    int tagType;
    int nameOff;
    int nameLen;

    ByteNbtCursor(byte[] buf, int start, int end) {
        this.buf = buf;
        this.pos = start;
        this.end = end;
    }

    static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }

    void readRootCompoundHeader() throws IOException {
        if (pos + 3 > end || buf[pos++] != TAG_COMPOUND) {
            throw new IOException("Invalid chunk NBT root");
        }
        advance(readU16());
    }

    boolean nextEntry() throws IOException {
        int type = readByte() & 0xFF;
        tagType = type;
        if (type == TAG_END) {
            return false;
        }
        int len = readU16();
        nameOff = pos;
        nameLen = len;
        advance(len);
        return true;
    }

    boolean matches(byte[] asciiKey) {
        return equalsAscii(buf, nameOff, nameLen, asciiKey);
    }

    String entryName() {
        return new String(buf, nameOff, nameLen, StandardCharsets.UTF_8);
    }

    String readString() throws IOException {
        int len = readU16();
        int off = pos;
        advance(len);
        return new String(buf, off, len, StandardCharsets.UTF_8);
    }

    boolean readStringMatches(byte[] first, byte[] second) throws IOException {
        int len = readU16();
        int off = pos;
        advance(len);
        return equalsAscii(buf, off, len, first) || equalsAscii(buf, off, len, second);
    }

    byte readByte() throws IOException {
        if (pos >= end) {
            throw new IOException("Truncated NBT data");
        }
        return buf[pos++];
    }

    int readU16() throws IOException {
        if (pos + 2 > end) {
            throw new IOException("Truncated NBT unsigned short");
        }
        int value = ((buf[pos] & 0xFF) << 8) | (buf[pos + 1] & 0xFF);
        pos += 2;
        return value;
    }

    int readI32() throws IOException {
        if (pos + 4 > end) {
            throw new IOException("Truncated NBT int");
        }
        int value = readIntUnchecked(buf, pos);
        pos += 4;
        return value;
    }

    /** Skip a non-compound list in full so the next tag stays aligned. */
    int startCompoundList(int depth) throws IOException {
        int elemType = readByte() & 0xFF;
        int count = readI32();
        if (count < 0) {
            throw new IOException("Negative NBT list size");
        }
        if (elemType == TAG_COMPOUND) {
            return count;
        }
        skipListBody(elemType, count, depth);
        return 0;
    }

    int skipArray(int elemShift) throws IOException {
        return advanceElements(readI32(), elemShift, "Truncated NBT array");
    }

    private int advanceElements(int count, int elemShift, String error) throws IOException {
        long byteLen = (long) count << elemShift;
        if (count < 0 || byteLen > end - pos) {
            throw new IOException(error);
        }
        pos += (int) byteLen;
        return (int) byteLen;
    }

    void advance(int bytes) throws IOException {
        if (bytes < 0 || bytes > end - pos) {
            throw new IOException("Truncated NBT data");
        }
        pos += bytes;
    }

    void skipValue(int depth) throws IOException {
        skip(tagType, depth);
    }

    void skip(int type, int depth) throws IOException {
        if (depth > MAX_DEPTH) {
            throw new IOException("Exceeded maximum NBT depth");
        }
        switch (type) {
            case TAG_BYTE -> advance(1);
            case TAG_SHORT -> advance(2);
            case TAG_INT, TAG_FLOAT -> advance(4);
            case TAG_LONG, TAG_DOUBLE -> advance(8);
            case TAG_BYTE_ARRAY -> skipArray(0);
            case TAG_STRING -> advance(readU16());
            case TAG_LIST -> skipListBody(readByte() & 0xFF, readI32(), depth);
            case TAG_COMPOUND -> {
                while (nextEntry()) {
                    skip(tagType, depth + 1);
                }
            }
            case TAG_INT_ARRAY -> skipArray(2);
            case TAG_LONG_ARRAY -> skipArray(3);
            default -> throw new IOException("Unknown NBT tag type " + type);
        }
    }

    private void skipListBody(int elemType, int count, int depth) throws IOException {
        if (count <= 0) {
            return;
        }
        int fixedShift = switch (elemType) {
            case TAG_BYTE -> 0;
            case TAG_SHORT -> 1;
            case TAG_INT, TAG_FLOAT -> 2;
            case TAG_LONG, TAG_DOUBLE -> 3;
            default -> -1;
        };
        if (fixedShift >= 0) {
            advanceElements(count, fixedShift, "Truncated fixed-size NBT list");
            return;
        }
        for (int i = 0; i < count; i++) {
            skip(elemType, depth + 1);
        }
    }

    static long[] readLongArrayUnchecked(byte[] buf, int arrayOff) {
        int count = readIntUnchecked(buf, arrayOff);
        long[] values = new long[count];
        for (int i = 0, p = arrayOff + 4; i < count; i++, p += 8) {
            values[i] = readLongUnchecked(buf, p);
        }
        return values;
    }

    static int readIntUnchecked(byte[] buf, int off) {
        return ((buf[off] & 0xFF) << 24)
                | ((buf[off + 1] & 0xFF) << 16)
                | ((buf[off + 2] & 0xFF) << 8)
                | (buf[off + 3] & 0xFF);
    }

    static long readLongUnchecked(byte[] buf, int off) {
        return (((long) readIntUnchecked(buf, off)) << 32)
                | (readIntUnchecked(buf, off + 4) & 0xFFFFFFFFL);
    }

    private static boolean equalsAscii(byte[] buf, int off, int len, byte[] expected) {
        if (len != expected.length) {
            return false;
        }
        for (int i = 0; i < len; i++) {
            if (buf[off + i] != expected[i]) {
                return false;
            }
        }
        return true;
    }
}
