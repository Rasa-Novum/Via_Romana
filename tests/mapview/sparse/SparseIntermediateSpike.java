import net.rasanovum.cartography.map.terrain.TerrainBlock;
import net.rasanovum.cartography.map.terrain.TerrainPyramid;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import org.h2.mvstore.MVMap;
import org.h2.mvstore.MVStore;

/** Persist exact sparse intermediate blocks to eliminate cold L4-L8 region fan-out. */
final class SparseIntermediateSpike {
    static final int EDGE = TerrainBlock.EDGE;

    record Coord(int x, int z) {}

    static final class Level {
        final int level;
        final MVMap<Long, byte[]> map;
        Coord coord;
        TerrainBlock block;
        long bytes;

        Level(int level, MVStore store) {
            this.level = level;
            map = store.openMap("intermediate-" + level);
        }

        void put(int regionX, int regionZ, TerrainPyramid.Cell[] sums) throws IOException {
            int side = 512 >> level;
            int x = regionX * side;
            int z = regionZ * side;
            Coord at = new Coord(Math.floorDiv(x, EDGE), Math.floorDiv(z, EDGE));
            if (!at.equals(coord)) {
                flush();
                coord = at;
                block = new TerrainBlock();
            }
            int startX = Math.floorMod(x, EDGE);
            int startZ = Math.floorMod(z, EDGE);
            for (int row = 0; row < side; row++) {
                for (int col = 0; col < side; col++) block.set(startX + col, startZ + row, sums[row * side + col]);
            }
        }

        void flush() throws IOException {
            if (block != null) {
                long key = SectionStoreSpike.morton(coord.x, coord.z);
                if (map.containsKey(key)) throw new IOException("Noncontiguous input ordering");
                byte[] encoded = block.encode(1);
                map.put(key, encoded);
                bytes += encoded.length;
            }
            block = null;
        }
    }

    static TerrainPyramid.Cell[] fromV6(ByteBuffer record) {
        record.position(24);
        byte[] generated = new byte[128];
        record.get(generated);
        byte[] observed = new byte[128];
        record.get(observed);
        int length = record.getShort() & 65535;
        byte[] source = new byte[length];
        record.get(source);
        var payload = ByteBuffer.wrap(source);
        int ids = payload.getShort() & 65535;
        int[] palette = new int[ids];
        for (int i = 0; i < ids; i++) palette[i] = payload.getShort() & 65535;
        var known = BitSet.valueOf(generated);
        var charted = BitSet.valueOf(observed);
        var sums = new TerrainPyramid.Cell[4096];
        Map<Integer, TerrainPyramid.Cell> sampleCache = new HashMap<>();
        for (int i = 0; i < 4096; i++) {
            int index = ids <= 256 ? payload.get() & 255 : payload.getShort() & 65535;
            int chunk = (i / 128) * 32 + (i % 64) / 2;
            if (!known.get(chunk)) sums[i] = TerrainPyramid.Cell.EMPTY;
            else
                sums[i] = sampleCache.computeIfAbsent(palette[index], id -> TerrainPyramid.Cell.resolve(
                        new TerrainPyramid.Sample(id * 0x8273b1 & 0xffffff, (id & 32768) != 0, 0),
                        TerrainPyramid.Sum.EMPTY));
        }
        for (int chunk = charted.nextSetBit(0); chunk >= 0; chunk = charted.nextSetBit(chunk + 1)) {
            byte[] detail = new byte[384];
            record.get(detail);
            var overview = TerrainPyramid.overview(detail, SectionStoreSpike::color);
            for (int q = 0; q < 4; q++) {
                int index = ((chunk / 32 * 2 + (q >>> 1)) * 64 + chunk % 32 * 2 + (q & 1));
                sums[index] = new TerrainPyramid.Cell(sums[index].biome(), overview[q]);
            }
        }
        return sums;
    }

    static TerrainPyramid.Cell[] reduce(TerrainPyramid.Cell[] child) {
        int edge = (int) Math.sqrt(child.length);
        int half = edge / 2;
        var parent = new TerrainPyramid.Cell[half * half];
        for (int z = 0; z < half; z++) {
            for (int x = 0; x < half; x++) {
                int index = z * 2 * edge + x * 2;
                parent[z * half + x] = child[index].plus(child[index + 1])
                        .plus(child[index + edge]).plus(child[index + edge + 1]);
            }
        }
        return parent;
    }

    public static void main(String[] args) throws IOException {
        Path target = Path.of(args[1]);
        if (Files.exists(target)) throw new IOException("Existing benchmark store");
        long start = System.nanoTime();
        try (var input = new RandomAccessFile(args[0], "r");
                var store = SectionStoreSpike.open(target)) {
            var offsets = new TreeMap<Long, Long>();
            while (input.getFilePointer() < input.length()) {
                long offset = input.getFilePointer();
                int size = input.readInt();
                int x = input.readInt();
                int z = input.readInt();
                offsets.put(SectionStoreSpike.morton(x, z), offset);
                input.seek(offset + 4 + size);
            }
            Level[] levels = new Level[5];
            for (int i = 0; i < levels.length; i++) levels[i] = new Level(4 + i, store);
            var global = new TerrainPyramid.Pyramid(9, 26);
            int count = 0;
            for (long offset : offsets.values()) {
                input.seek(offset);
                byte[] raw = new byte[input.readInt()];
                input.readFully(raw);
                var data = ByteBuffer.wrap(raw);
                int x = data.getInt(), z = data.getInt();
                var sums = fromV6(data);
                for (Level level : levels) {
                    sums = reduce(sums);
                    level.put(x, z, sums);
                }
                sums = reduce(sums);
                global.set(new TerrainPyramid.Key(x, z, 9), sums[0]);
                if (++count % 1024 == 0) {
                    store.commit();
                    store.sync();
                }
            }
            long bytes = 0;
            for (Level level : levels) {
                level.flush();
                bytes += level.bytes;
                System.out.printf(Locale.ROOT, "level=%d records=%d compressedMiB=%.2f%n",
                        level.level, level.map.size(), level.bytes / 1048576.0);
            }
            store.commit();
            store.sync();
            System.out.printf(Locale.ROOT, "regions=%d buildMs=%.1f totalIntermediateMiB=%.2f globalNodes=%d%n",
                    count, (System.nanoTime() - start) / 1e6, bytes / 1048576.0, global.size());
            for (Level level : levels) {
                var keys = new ArrayList<>(level.map.keySet());
                long[] times = new long[100];
                int[] populated = { 0 };
                for (int i = 0; i < times.length; i++) {
                    long t = System.nanoTime();
                    var block = TerrainBlock.decode(level.map.get(keys.get(i % keys.size())), 1);
                    times[i] = System.nanoTime() - t;
                    for (int z = 0; z < EDGE; z++)
                        for (int x = 0; x < EDGE; x++) if (block.get(x, z).resolved().known() != 0) populated[0]++;
                }
                Arrays.sort(times);
                System.out.printf(Locale.ROOT, "step=%d blockEdge=%d lookupDecodeP50Ms=%.3f p99Ms=%.3f populated=%d%n",
                        1 << level.level, EDGE, times[50] / 1e6, times[99] / 1e6, populated[0]);
            }
        }
        System.out.printf(Locale.ROOT, "allocatedMiB=%.2f%n", Files.size(target) / 1048576.0);
    }
}
