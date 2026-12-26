package net.rasanovum.cartography.map;

/** Each chunk stores 256 colour bytes, then paired light nibbles with the even pixel low. */
public final class TerrainSampleCodec {
    public static final int MAX_SOURCE_BYTES = 512 * 512;
    public static final int CHUNK_COLOR_BYTES = 256;
    public static final int CHUNK_LIGHT_BYTES = 128;
    public static final int CHUNK_BYTES = CHUNK_COLOR_BYTES + CHUNK_LIGHT_BYTES;

    private TerrainSampleCodec() {}

    public static int getNibble(byte[] data, int offset, int index) {
        return (data[offset + (index >> 1)] >>> ((index & 1) << 2)) & 0xF;
    }

    public static void setNibble(byte[] data, int offset, int index, int value) {
        int byteIndex = offset + (index >> 1);
        int shift = (index & 1) << 2;
        data[byteIndex] = (byte) ((data[byteIndex] & ~(0xF << shift)) | ((value & 0xF) << shift));
    }

}
