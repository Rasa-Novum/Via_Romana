package net.rasanovum.cartography.map.terrain;

import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.function.*;
import java.util.zip.*;

/** Disk and network share the same size limits and section checksum. */
public final class TerrainSectionCodec {
    public static final int MAX_OVERVIEW = 128 + 64 * Long.BYTES + 1024 * 40;
    public static final int MAX_FINE = 2 + 16 * 384;
    private static final int HEADER = Long.BYTES + 2 * Integer.BYTES;

    private TerrainSectionCodec() {}

    public record SparseRaster(BitSet coverage, ByteBuffer input) {}

    public static byte[] encodeSparse(long revision, BitSet coverage, int maskBytes, int headerBytes,
                                      int rasterBytes, Consumer<ByteBuffer> header,
                                      BiConsumer<ByteBuffer, Integer> raster) throws IOException {
        var raw = ByteBuffer.allocate(maskBytes + headerBytes + coverage.cardinality() * rasterBytes);
        raw.put(Arrays.copyOf(coverage.toByteArray(), maskBytes));
        if (header != null) header.accept(raw);
        for (int chunk = coverage.nextSetBit(0); chunk >= 0; chunk = coverage.nextSetBit(chunk + 1)) {
            raster.accept(raw, chunk);
        }
        return encode(revision, raw.array());
    }

    public static SparseRaster decodeSparse(byte[] encoded, int maskBytes, int headerBytes,
                                            int rasterBytes) throws IOException {
        int prefix = maskBytes + headerBytes;
        byte[] raw = decode(encoded, prefix + maskBytes * 8 * rasterBytes);
        if (raw.length < prefix) throw new IOException("Incomplete sparse raster");
        var coverage = BitSet.valueOf(Arrays.copyOf(raw, maskBytes));
        if (raw.length != prefix + coverage.cardinality() * rasterBytes) throw new IOException("Invalid sparse raster coverage");
        return new SparseRaster(coverage, ByteBuffer.wrap(raw, maskBytes, raw.length - maskBytes));
    }

    public static byte[] encode(long revision, byte[] raw) throws IOException {
        if (revision <= 0) throw new IllegalArgumentException("Missing section revision");
        var bytes = new ByteArrayOutputStream();
        var crc = new CRC32();
        var header = new DataOutputStream(bytes);
        header.writeLong(revision);
        header.writeInt(raw.length);
        crc.update(bytes.toByteArray());
        crc.update(raw);
        header.writeInt((int) crc.getValue());
        var deflater = new Deflater(Deflater.BEST_SPEED);
        try (var output = new DeflaterOutputStream(bytes, deflater)) {
            output.write(raw);
        } finally {
            deflater.end();
        }
        return bytes.toByteArray();
    }

    public static long revision(byte[] value) throws IOException {
        if (value == null || value.length < HEADER) throw new IOException("Incomplete terrain section");
        long revision = ByteBuffer.wrap(value).getLong();
        if (revision <= 0) throw new IOException("Invalid terrain revision");
        return revision;
    }

    public static byte[] decode(byte[] value, int maxRaw) throws IOException {
        revision(value);
        if (maxRaw < 0 || value.length > (long) maxRaw + HEADER + 1024) {
            throw new IOException("Oversized terrain section");
        }
        var header = ByteBuffer.wrap(value);
        header.getLong();
        int size = header.getInt();
        int expected = header.getInt();
        if (size < 0 || size > maxRaw) throw new IOException("Invalid section length");
        byte[] data = inflate(value, HEADER, size);
        if (data.length != size) throw new IOException("Invalid terrain section length");
        var checksum = new CRC32();
        checksum.update(value, 0, HEADER - Integer.BYTES);
        checksum.update(data);
        if ((int) checksum.getValue() != expected) throw new IOException("Terrain section checksum mismatch");
        return data;
    }

    public static byte[] inflate(byte[] compressed, int offset, int maxSize) throws IOException {
        if (offset < 0 || offset > compressed.length || maxSize < 0
                || compressed.length - offset > (long) maxSize + 1024) {
            throw new IOException("Oversized compressed terrain data");
        }
        var inflater = new Inflater();
        try {
            inflater.setInput(compressed, offset, compressed.length - offset);
            byte[] output = new byte[maxSize + 1];
            int length = inflater.inflate(output);
            if (length > maxSize || !inflater.finished() || inflater.getRemaining() != 0) {
                throw new IOException("Invalid compressed terrain data");
            }
            return Arrays.copyOf(output, length);
        } catch (DataFormatException error) {
            throw new IOException("Malformed compressed terrain data", error);
        } finally {
            inflater.end();
        }
    }
}
