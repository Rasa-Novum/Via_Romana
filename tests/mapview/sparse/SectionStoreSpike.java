import net.rasanovum.cartography.map.terrain.TerrainSectionCodec;
import net.rasanovum.cartography.map.terrain.TerrainPyramid;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import org.h2.mvstore.MVMap;
import org.h2.mvstore.MVStore;

/** Measures a shared section codec and indexed MVStore, not a production storage API. */
final class SectionStoreSpike {
    private static final int GROUP_EDGE = Integer.getInteger("sparse.groupEdge", 4);
    private static final int GROUP = GROUP_EDGE * GROUP_EDGE;
    private static final int GROUPS = 1024 / GROUP;
    private static final int OVERVIEW_BYTES_PER_CHUNK = 64;
    private static final int MAX_RAW = 128 + 1024 * OVERVIEW_BYTES_PER_CHUNK;
    private static final byte[] FULL_MASK = new byte[128];

    static {
        if (GROUP_EDGE != 2 && GROUP_EDGE != 4 && GROUP_EDGE != 8) throw new IllegalArgumentException("Group edge");
        Arrays.fill(FULL_MASK, (byte) 255);
    }

    record Sections(byte[] biome, byte[] overview, byte[][] fine) {}

    static byte[] encode(long revision, byte[] raw) throws IOException {
        return TerrainSectionCodec.encode(revision, raw);
    }

    static byte[] decode(byte[] value) throws IOException {
        return TerrainSectionCodec.decode(value, MAX_RAW);
    }

    static byte[] decode(byte[] value, int maxRaw) throws IOException {
        return TerrainSectionCodec.decode(value, maxRaw);
    }

    static long morton(int x, int z) {
        if (x < -65536 || x >= 65536 || z < -65536 || z >= 65536) throw new IllegalArgumentException();
        long a = x + 65536L;
        long b = z + 65536L;
        long key = 0;
        for (int i = 0; i < 17; i++) {
            key |= ((a >>> i) & 1) << (2 * i);
            key |= ((b >>> i) & 1) << (2 * i + 1);
        }
        return key;
    }

    // Synthetic color table solely for the storage experiment; actual MapColor/palette integration is a later gate.
    static TerrainPyramid.Sample color(int id) {
        int rgb = (id * 0x8273b1) & 0xffffff;
        return new TerrainPyramid.Sample(rgb, id >>> 2 == 12, 0);
    }

    static Sections sections(long biomeRev, long worldRev, byte[] biomeRaster, byte[] mask, byte[][] chunks) throws IOException {
        byte[] biome = biomeRev == 0 ? null : encode(biomeRev, biomeRaster);
        byte[] overview = null;
        byte[][] fine = new byte[GROUPS][];
        if (!BitSet.valueOf(mask).isEmpty()) {
            var overviewBytes = new ByteArrayOutputStream();
            var output = new DataOutputStream(overviewBytes);
            output.write(mask);
            for (int i = 0; i < chunks.length; i++) {
                if (chunks[i] == null) continue;
                var cells = TerrainPyramid.overview(chunks[i],
                        SectionStoreSpike::color);
                for (var cell : cells) {
                    if (Boolean.getBoolean("sparse.packedOverview")) {
                        long packed = cell.r() | (cell.g() << 17) | (cell.b() << 34)
                                | (cell.water() << 51) | ((long) cell.maxLight() << 58);
                        output.writeLong(packed);
                        output.writeShort((int) cell.light());
                    } else {
                        output.writeInt((int) cell.r());
                        output.writeInt((int) cell.g());
                        output.writeInt((int) cell.b());
                        output.writeByte((int) cell.water());
                        output.writeShort((int) cell.light());
                        output.writeByte(cell.maxLight());
                    }
                }
            }
            overview = encode(worldRev, overviewBytes.toByteArray());
            for (int group = 0; group < fine.length; group++) {
                long flags = 0;
                var bytes = new ByteArrayOutputStream();
                var groupOutput = new DataOutputStream(bytes);
                for (int i = 0; i < GROUP; i++) {
                    if (chunks[chunkIndex(group, i)] != null) flags |= 1L << i;
                }
                if (flags == 0) continue;
                for (int i = 0; i < (GROUP + 7) / 8; i++) groupOutput.writeByte((int) (flags >>> (8 * i)));
                for (int i = 0; i < GROUP; i++) {
                    if ((flags & 1L << i) != 0) groupOutput.write(chunks[chunkIndex(group, i)]);
                }
                fine[group] = encode(worldRev, bytes.toByteArray());
            }
        }
        return new Sections(biome, overview, fine);
    }

    static int chunkIndex(int group, int i) {
        int groupsPerRow = 32 / GROUP_EDGE;
        int x = group % groupsPerRow * GROUP_EDGE + i % GROUP_EDGE;
        int z = group / groupsPerRow * GROUP_EDGE + i / GROUP_EDGE;
        return z * 32 + x;
    }

    static MVStore open(Path target) {
        var store = new MVStore.Builder().fileName(target.toString()).cacheSize(32).autoCommitDisabled().open();
        if (Boolean.getBoolean("sparse.reuse")) {
            store.setRetentionTime(0);
            store.setVersionsToKeep(0);
        }
        return store;
    }

    static final class Write implements AutoCloseable {
        final MVStore store;
        final MVMap<Long, byte[]> biome;
        final MVMap<Long, byte[]> overview;
        final MVMap<Long, byte[]> fine;
        long logicalBytes;
        long regions;
        long start = System.nanoTime();
        long flushNanos;
        final List<Long> keys = new ArrayList<>();

        Write(Path target) {
            store = open(target);
            biome = store.openMap("approx");
            overview = store.openMap("overview");
            fine = store.openMap("fine");
        }

        void put(long key, Sections sections) {
            if (sections.biome != null) {
                biome.put(key, sections.biome);
                logicalBytes += sections.biome.length;
            }
            if (sections.overview != null) {
                overview.put(key, sections.overview);
                logicalBytes += sections.overview.length;
            }
            for (int i = 0; i < sections.fine.length; i++) {
                if (sections.fine[i] == null) continue;
                fine.put(key * GROUPS + i, sections.fine[i]);
                logicalBytes += sections.fine[i].length;
            }
            keys.add(key);
            if (++regions % 128 == 0) flush();
        }

        void flush() {
            long t = System.nanoTime();
            store.commit();
            store.sync();
            flushNanos += System.nanoTime() - t;
        }

        @Override
        public void close() {
            flush();
            System.out.printf(Locale.ROOT,
                    "regions=%d sections=%d/%d/%d logicalMiB=%.2f timeMs=%.1f flushMs=%.1f%n",
                    regions, biome.size(), overview.size(), fine.size(),
                    logicalBytes / 1048576.0, (System.nanoTime() - start) / 1e6, flushNanos / 1e6);
            if (Boolean.getBoolean("sparse.compact")) {
                long t = System.nanoTime();
                store.compactFile(2000);
                System.out.printf(Locale.ROOT, "compactionMs=%.1f%n", (System.nanoTime() - t) / 1e6);
            }
            store.close();
        }
    }

    static void real(Path fixture, Write write) throws IOException {
        try (var input = new DataInputStream(new BufferedInputStream(Files.newInputStream(fixture)))) {
            while (input.available() > 0) {
                int size = input.readInt();
                if (size < 282 || size > 410_000) throw new IOException("Fixture size");
                byte[] raw = input.readNBytes(size);
                if (raw.length != size) throw new EOFException();
                var record = ByteBuffer.wrap(raw);
                long key = morton(record.getInt(), record.getInt());
                long biomeRev = record.getLong();
                long worldRev = record.getLong();
                byte[] generated = new byte[128];
                record.get(generated);
                byte[] charted = new byte[128];
                record.get(charted);
                int source = record.getShort() & 65535;
                byte[] biome = Arrays.copyOf(generated, generated.length + source);
                record.get(biome, generated.length, source);
                byte[][] chunks = new byte[1024][];
                BitSet observed = BitSet.valueOf(charted);
                for (int i = observed.nextSetBit(0); i >= 0; i = observed.nextSetBit(i + 1)) {
                    chunks[i] = new byte[384];
                    record.get(chunks[i]);
                }
                if (record.hasRemaining()) throw new IOException("Trailing fixture data");
                write.put(key, sections(biomeRev, worldRev, biome, charted, chunks));
            }
        }
    }

    static Sections synthetic(int seed, boolean dense) throws IOException {
        var random = new Random(seed);
        byte[] source = Arrays.copyOf(FULL_MASK, 128 + 2 + 16 + 4096);
        var palette = ByteBuffer.wrap(source, 128, source.length - 128);
        palette.putShort((short) 8);
        for (int i = 0; i < 8; i++) palette.putShort((short) (1 + i));
        for (int z = 0; z < 64; z++) {
            for (int x = 0; x < 64; x++) palette.put((byte) ((x / 8 + z / 16 + seed) & 7));
        }
        if (!dense) return sections(1, 0, source, new byte[128], new byte[1024][]);
        byte[][] chunks = new byte[1024][384];
        for (int i = 0; i < chunks.length; i++) {
            byte[] chunk = chunks[i];
            int baseColor = 4 * (1 + (i / 32 / 4 + i % 32 / 4 + seed) % 30);
            for (int px = 0; px < 256; px++) {
                int block = random.nextInt(16) == 0 ? 4 * random.nextInt(32) : baseColor;
                chunk[px] = (byte) (block + random.nextInt(4));
            }
            // Most natural chunks are dark, with correlated light in developed patches.
            if (i % 19 == 0) {
                for (int px = 0; px < 128; px++) chunk[256 + px] = (byte) random.nextInt(256);
            }
        }
        return sections(1, 1, source, FULL_MASK, chunks);
    }

    static void synthetic(Write write, boolean dense, int count) throws IOException {
        Sections[] templates = new Sections[32];
        for (int i = 0; i < templates.length; i++) templates[i] = synthetic(10 + i, dense);
        var random = new Random(934);
        var seen = new HashSet<Long>();
        for (int i = 0; i < count; i++) {
            long key;
            do {
                key = dense
                        ? morton(i % 142 - 71, i / 142 - 71)
                        : morton(random.nextInt(78125) - 39062, random.nextInt(78125) - 39062);
            } while (!seen.add(key));
            write.put(key, templates[i % templates.length]);
        }
    }

    static void read(Path target, List<Long> keys) throws IOException {
        long t = System.nanoTime();
        try (var store = open(target)) {
            var biome = store.<Long, byte[]>openMap("approx");
            var overview = store.<Long, byte[]>openMap("overview");
            var fine = store.<Long, byte[]>openMap("fine");
            System.out.printf(Locale.ROOT, "processReopenMs=%.2f diskMiB=%.2f%n",
                    (System.nanoTime() - t) / 1e6, Files.size(target) / 1048576.0);
            var random = new Random(7);
            long bytes = 0;
            long[] times = new long[1000];
            for (int i = 0; i < times.length; i++) {
                long key = keys.get(random.nextInt(keys.size()));
                t = System.nanoTime();
                byte[] a = biome.get(key);
                byte[] o = overview.get(key);
                if (a != null) bytes += decode(a).length;
                if (o != null) bytes += decode(o).length;
                times[i] = System.nanoTime() - t;
            }
            Arrays.sort(times);
            System.out.printf(Locale.ROOT, "overviewLookupP50Ms=%.3f p99Ms=%.3f decodedMiB=%.2f fineReads=0%n",
                    times[500] / 1e6, times[990] / 1e6, bytes / 1048576.0);
            if (!fine.isEmpty()) {
                long first = fine.firstKey();
                var data = decode(fine.get(first));
                System.out.println("independentFineGroupDecodedBytes=" + data.length);
            }
        }
    }

    public static void main(String[] args) throws IOException {
        Path target = Path.of(args[1]);
        if (Files.exists(target)) throw new IOException("Refusing to overwrite existing benchmark store");
        List<Long> keys;
        try (var write = new Write(target)) {
            if (args[0].equals("real")) real(Path.of(args[2]), write);
            else synthetic(write, args[0].equals("dense"), Integer.parseInt(args[2]));
            keys = write.keys;
        }
        read(target, keys);
    }
}
