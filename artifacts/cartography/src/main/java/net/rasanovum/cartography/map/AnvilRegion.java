package net.rasanovum.cartography.map;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.zip.DataFormatException;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

import static net.rasanovum.cartography.map.ByteNbtCursor.readIntUnchecked;

/** Read-only region snapshot, or a location table plus positional reads for large files. */
final class AnvilRegion {
    private static final int MAX_CHUNK_NBT_BYTES = 8 * 1024 * 1024;
    private static final long MAX_DIRECT_MCA_BYTES = 16L * 1024 * 1024;
    private static final int ZLIB_COMPRESSION = 2;

    private final FileChannel file;
    private final long size;
    private final byte[] data;

    AnvilRegion(FileChannel file) throws IOException {
        this.file = file;
        size = file.size();
        data = readAt(file, 0, size <= MAX_DIRECT_MCA_BYTES ? (int) size : 4096).array();
        if (file.size() != size) throw new IOException("Region size changed during read");
    }

    record Chunk(byte[] bytes, int length) {}

    /** One decoder per worker. The returned bytes are valid only until its next read. */
    final class Decoder implements AutoCloseable {
        private final Inflater inflater = new Inflater();
        private byte[] scratch = new byte[65536];

        Chunk read(Path directory, int x, int z) throws IOException, DataFormatException {
            int location = readIntUnchecked(data, 4 * ((x & 31) + ((z & 31) << 5)));
            if (location == 0) return null;
            // Each location packs a 24-bit sector offset above an 8-bit sector count.
            long offset = (location >>> 8) * 4096L;
            int span = (location & 255) * 4096;
            // An open region's last sector may lack padding. Only the header and payload must fit.
            if (offset < 8192 || span == 0 || offset + 5 > size) throw new IOException("Invalid chunk sector");

            boolean direct = data.length == size;
            ByteBuffer header = direct ? ByteBuffer.wrap(data, (int) offset, 5) : readAt(file, offset, 5);
            int length = header.getInt();
            int format = header.get() & 255;
            if (length < 1 || length + 4L > span || offset + 4L + length > size) {
                throw new IOException("Invalid chunk length");
            }
            if ((format & 128) != 0) {
                if (length != 1) throw new IOException("Invalid external chunk length");
                Path external = directory.resolve("c." + x + "." + z + ".mcc");
                if (Files.size(external) > MAX_CHUNK_NBT_BYTES + 65536L) {
                    throw new IOException("External chunk exceeds the map input budget");
                }
                return readStream(Files.newInputStream(external), format & 127);
            }
            byte[] bytes = direct ? data : readAt(file, offset + 5, length - 1).array();
            int start = direct ? (int) offset + 5 : 0;
            if (format != ZLIB_COMPRESSION) {
                return readStream(new ByteArrayInputStream(bytes, start, length - 1), format);
            }
            Chunk chunk = inflateZlib(inflater, bytes, start, length - 1, scratch);
            if (chunk.bytes().length <= 262144) scratch = chunk.bytes();
            return chunk;
        }

        @Override
        public void close() { inflater.end(); }
    }

    private static Chunk readStream(InputStream source, int format) throws IOException {
        try (source; InputStream decoded = decompress(source, format)) {
            byte[] nbt = decoded.readNBytes(MAX_CHUNK_NBT_BYTES + 1);
            if (nbt.length > MAX_CHUNK_NBT_BYTES) throw new IOException("Chunk exceeds the map input budget");
            return new Chunk(nbt, nbt.length);
        }
    }

    private static Chunk inflateZlib(Inflater inflater, byte[] src, int off, int len, byte[] scratch)
            throws IOException, DataFormatException {
        inflater.reset();
        inflater.setInput(src, off, len);
        byte[] dst = scratch;
        int pos = 0;
        while (!inflater.finished()) {
            if (pos == dst.length) {
                if (dst.length >= MAX_CHUNK_NBT_BYTES) {
                    if (inflater.inflate(new byte[1]) != 0 || !inflater.finished()) {
                        throw new IOException("Chunk exceeds the map input budget");
                    }
                    break;
                }
                dst = Arrays.copyOf(dst, (int) Math.min(MAX_CHUNK_NBT_BYTES, (long) dst.length * 2));
            }
            int written = inflater.inflate(dst, pos, dst.length - pos);
            if (written == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                throw new IOException("Truncated zlib chunk payload");
            }
            pos += written;
        }
        return new Chunk(dst, pos);
    }

    private static ByteBuffer readAt(FileChannel file, long offset, int length) throws IOException {
        ByteBuffer result = ByteBuffer.allocate(length);
        while (result.hasRemaining()) {
            if (file.read(result, offset + result.position()) <= 0) throw new IOException("Truncated chunk");
        }
        return result.flip();
    }

    private static InputStream decompress(InputStream source, int format) throws IOException {
        return switch (format) {
            case 1 -> new GZIPInputStream(source);
            case ZLIB_COMPRESSION -> new InflaterInputStream(source);
            case 3 -> source;
            case 4 -> {
                // Older loaders may not ship the optional LZ4 block stream.
                try {
                    yield Class.forName("net.jpountz.lz4.LZ4BlockInputStream").asSubclass(InputStream.class)
                            .getConstructor(InputStream.class).newInstance(source);
                } catch (ReflectiveOperationException error) {
                    throw new IOException("LZ4 block reader unavailable", error);
                }
            }
            default -> throw new IOException("Unsupported chunk compression " + format);
        };
    }
}
