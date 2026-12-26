package net.rasanovum.cartography.map.storage;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.rasanovum.cartography.map.terrain.PackedMapColor;
import net.rasanovum.cartography.map.terrain.TerrainPyramid;
import net.rasanovum.cartography.map.terrain.TerrainSectionCodec;

final class WorldRegion {
    static final int GROUPS = 64;
    static final int GROUP_CHUNKS = 16;
    static final int CHUNK_BYTES = 384;
    private static final int OVERVIEW_CELL_BYTES = 10;
    private static final int OVERVIEW_CHUNK_BYTES = 4 * OVERVIEW_CELL_BYTES;
    private final long[] groupRevision = new long[GROUPS];
    private final BitSet charted = new BitSet(1024);
    private final byte[][][] groups = new byte[GROUPS][][];
    private byte[] overview;
    private long revision;

    static int groupIndex(int chunk) {
        return (chunk >>> 5) / 4 * 8 + (chunk & 31) / 4;
    }

    static int localIndex(int chunk) {
        return ((chunk >>> 5) & 3) * 4 + (chunk & 3);
    }

    static int chunkIndex(int group, int local) {
        return (group / 8 * 4 + local / 4) * 32 + group % 8 * 4 + local % 4;
    }

    static long advance(long old) {
        return old == 0 ? ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE / 2) : Math.incrementExact(old);
    }

    long revision() { return revision; }
    long groupRevision(int group) { return groupRevision[group]; }
    boolean has(int chunk) { return charted.get(chunk); }
    BitSet coverage() { return (BitSet) charted.clone(); }
    boolean empty() { return charted.isEmpty(); }

    byte[] chunk(int index) {
        byte[][] group = groups[groupIndex(index)];
        return group == null ? null : group[localIndex(index)];
    }

    boolean set(int index, byte[] pixels) {
        if (pixels != null && pixels.length != CHUNK_BYTES) throw new IllegalArgumentException("Invalid chunk pixels");
        if (Arrays.equals(chunk(index), pixels)) return false;
        long next = advance(revision);
        install(index, pixels, next);
        revision = next;
        return true;
    }

    private void install(int index, byte[] pixels, long next) {
        int group = groupIndex(index);
        int local = localIndex(index);
        byte[][] data = groups[group];
        if (pixels == null) {
            if (data != null) {
                data[local] = null;
                charted.clear(index);
                if (overview != null) {
                    Arrays.fill(overview, index * OVERVIEW_CHUNK_BYTES, (index + 1) * OVERVIEW_CHUNK_BYTES, (byte) 0);
                }
                boolean populated = false;
                for (byte[] chunk : data) populated |= chunk != null;
                if (!populated) groups[group] = null;
            }
        } else {
            if (data == null) groups[group] = data = new byte[GROUP_CHUNKS][];
            if (overview == null) overview = new byte[1024 * OVERVIEW_CHUNK_BYTES];
            var sums = TerrainPyramid.overview(pixels, PackedMapColor::sample);
            var output = ByteBuffer.wrap(overview, index * OVERVIEW_CHUNK_BYTES, OVERVIEW_CHUNK_BYTES);
            for (var sum : sums) writeCell(output, sum);
            data[local] = pixels.clone();
            charted.set(index);
        }
        groupRevision[group] = groups[group] == null ? 0 : next;
    }

    // Low to high, RGB sums take 17 bits each, water 7 and max light 4. Total light follows as a short.
    private static void writeCell(ByteBuffer output, TerrainPyramid.Sum sum) {
        long packed = sum.r() | sum.g() << 17 | sum.b() << 34 | sum.water() << 51 | (long) sum.maxLight() << 58;
        output.putLong(packed).putShort((short) sum.light());
    }

    static TerrainPyramid.Sum readCell(ByteBuffer source) {
        long packed = source.getLong();
        if (packed >>> 62 != 0) throw new IllegalArgumentException("Invalid overview cell");
        return new TerrainPyramid.Sum(64, packed & 131071, packed >>> 17 & 131071, packed >>> 34 & 131071,
                packed >>> 51 & 127, 64, source.getShort() & 65535, (int) (packed >>> 58 & 15));
    }

    TerrainPyramid.Sum cell(int chunk, int quadrant) {
        if (!charted.get(chunk)) return TerrainPyramid.Sum.EMPTY;
        if (quadrant < 0 || quadrant > 3) throw new IllegalArgumentException("Overview quadrant");
        return readCell(ByteBuffer.wrap(overview, chunk * OVERVIEW_CHUNK_BYTES + quadrant * OVERVIEW_CELL_BYTES,
                OVERVIEW_CELL_BYTES));
    }

    byte[] encodeOverview() throws IOException {
        if (revision == 0) return null;
        return TerrainSectionCodec.encodeSparse(revision, charted, MapRegion.MASK_BYTES,
                GROUPS * Long.BYTES, OVERVIEW_CHUNK_BYTES,
                output -> {
                    for (long version : groupRevision) output.putLong(version);
                }, (output, chunk) -> output.put(overview, chunk * OVERVIEW_CHUNK_BYTES, OVERVIEW_CHUNK_BYTES));
    }

    byte[] encodeGroup(int group) throws IOException {
        byte[][] data = groups[group];
        if (data == null) return null;
        var coverage = new BitSet(GROUP_CHUNKS);
        for (int i = 0; i < GROUP_CHUNKS; i++) {
            if (data[i] != null) coverage.set(i);
        }
        return TerrainSectionCodec.encodeSparse(groupRevision[group], coverage, GROUP_CHUNKS / 8,
                0, CHUNK_BYTES, null, (output, chunk) -> output.put(data[chunk]));
    }

    static WorldRegion decodeOverview(byte[] encoded) throws IOException {
        var result = new WorldRegion();
        if (encoded == null) return result;
        result.revision = TerrainSectionCodec.revision(encoded);
        var sparse = TerrainSectionCodec.decodeSparse(encoded, MapRegion.MASK_BYTES, GROUPS * Long.BYTES, OVERVIEW_CHUNK_BYTES);
        var input = sparse.input();
        result.charted.or(sparse.coverage());
        for (int group = 0; group < GROUPS; group++) {
            long version = input.getLong();
            boolean known = false;
            for (int local = 0; local < GROUP_CHUNKS; local++) known |= result.charted.get(chunkIndex(group, local));
            if (version < 0 || version > result.revision || (version != 0) != known) {
                throw new IOException("Invalid world group revision");
            }
            result.groupRevision[group] = version;
        }
        if (!result.charted.isEmpty()) result.overview = new byte[1024 * OVERVIEW_CHUNK_BYTES];
        try {
            for (int chunk = result.charted.nextSetBit(0); chunk >= 0; chunk = result.charted.nextSetBit(chunk + 1)) {
                input.get(result.overview, chunk * OVERVIEW_CHUNK_BYTES, OVERVIEW_CHUNK_BYTES);
                var cells = ByteBuffer.wrap(result.overview, chunk * OVERVIEW_CHUNK_BYTES, OVERVIEW_CHUNK_BYTES);
                for (int cell = 0; cell < 4; cell++) readCell(cells);
            }
        } catch (IllegalArgumentException error) {
            throw new IOException("Invalid world overview aggregate", error);
        }
        return result;
    }

    boolean acceptGroup(int group, byte[] encoded) throws IOException {
        long expected = groupRevision[group];
        if (expected == 0 || TerrainSectionCodec.revision(encoded) != expected) return false;
        var sparse = TerrainSectionCodec.decodeSparse(encoded, GROUP_CHUNKS / 8, 0, CHUNK_BYTES);
        var data = new byte[GROUP_CHUNKS][];
        for (int i = 0; i < GROUP_CHUNKS; i++) {
            boolean known = sparse.coverage().get(i);
            if (charted.get(chunkIndex(group, i)) != known) throw new IOException("Invalid world group coverage");
            if (known) {
                data[i] = new byte[CHUNK_BYTES];
                sparse.input().get(data[i]);
            }
        }
        groups[group] = data;
        return true;
    }
}
