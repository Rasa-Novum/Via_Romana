import java.util.*;
import net.rasanovum.cartography.map.terrain.*;
import net.rasanovum.cartography.map.terrain.TerrainPyramid.*;

/** Synthetic prototype only: no disk format, networking, tile renderer, or production lifecycle. */
final class RegionMipPrototype {
    static final int[] SRGB = new int[TerrainPyramid.LINEAR_MAX + 1];
    static {
        for (int i = 0; i < SRGB.length; i++) {
            double linear = i / (double) TerrainPyramid.LINEAR_MAX;
            SRGB[i] = (int) Math.round(255 * (linear <= .0031308 ? linear * 12.92 : 1.055 * Math.pow(linear, 1 / 2.4) - .055));
        }
    }
    static int fraction(long value, long total) {
        return total == 0 ? 0 : (int) Math.min(255, Math.round(value * 255.0 / total));
    }
    static int color(Sum sum, long area) {
        if (sum.known() == 0) return 0;
        int alpha = Math.max(1, fraction(sum.known(), area));
        return SRGB[(int) ((sum.r() + sum.known() / 2) / sum.known())]
                | SRGB[(int) ((sum.g() + sum.known() / 2) / sum.known())] << 8
                | SRGB[(int) ((sum.b() + sum.known() / 2) / sum.known())] << 16 | alpha << 24;
    }
    // Three words match the stage's biome, resolved and field planes.
    static int[] display(Cell c, int level) {
        if (c.resolved().known() == 0) return new int[3];
        Sum a = c.biome();
        Sum h = c.resolved();
        int ca = color(a, 1L << (2 * level));
        int ch = h.observed() == 0 ? ca : color(h, 1L << (2 * level));
        int fields = fraction(h.water(), h.known()) | fraction(a.water(), a.known()) << 8
                | (int) Math.round(h.displayedLight() * 17) << 16
                | fraction(h.observed(), h.known()) << 24;
        return new int[]{ ca, ch, fields };
    }
    static final class Region {
        // 1024+256+64+16+4 cells, three words per cell.
        final int[][] mip = new int[5][];
        final byte[] feather = new byte[1024];
        final BitSet complete = new BitSet(1024);
        final Cell root;
        Region(Cell[] chunks) {
            Cell[] cells = chunks;
            int edge = 32;
            for (int level = 4; level <= 8; level++) {
                int[] packed = mip[level - 4] = new int[cells.length * 3];
                for (int i = 0; i < cells.length; i++) {
                    Cell c = cells[i];
                    int[] words = display(c, level);
                    System.arraycopy(words, 0, packed, i * 3, 3);
                    if (level == 4) {
                        feather[i] = (byte) fraction(c.resolved().observed(), 256);
                        complete.set(i, c.resolved().known() > 0 && c.resolved().observed() == c.resolved().known());
                    }
                }
                int nextEdge = edge / 2;
                Cell[] next = new Cell[nextEdge * nextEdge];
                for (int z = 0; z < nextEdge; z++) for (int x = 0; x < nextEdge; x++) {
                    int i = z * 2 * edge + x * 2;
                    next[z * nextEdge + x] = cells[i].plus(cells[i + 1]).plus(cells[i + edge]).plus(cells[i + edge + 1]);
                }
                cells = next;
                edge = nextEdge;
            }
            root = cells[0];
        }
        int word(int level, int x, int z, int plane) {
            int edge = 1 << (9 - level);
            return mip[level - 4][(z * edge + x) * 3 + plane];
        }
        int bytes() {
            int bytes = feather.length + 128;
            for (int[] data : mip) bytes += data.length * Integer.BYTES;
            return bytes;
        }
    }
    static final class MemoryStore implements TerrainHierarchy.Store {
        final Map<TerrainHierarchy.BlockKey, byte[]> blocks = new HashMap<>();
        final Map<Key, Cell> roots = new HashMap<>();
        public byte[] load(TerrainHierarchy.BlockKey key) { return blocks.get(key); }
        public void save(TerrainHierarchy.BlockKey key, byte[] block) {
            if (block == null) blocks.remove(key);
            else blocks.put(key, block);
        }
        public Map<Key, Cell> regions() { return Map.copyOf(roots); }
        public void saveRegion(Key key, Cell cell) {
            if (cell.equals(Cell.EMPTY)) roots.remove(key);
            else roots.put(key, cell);
        }
    }
    static final class MipStore implements RegionMipStoragePrototype.Store {
        final Map<Key, byte[]> local = new HashMap<>(), roots = new HashMap<>();
        public byte[] local(Key key) { return local.get(key); }
        public void local(Key key, byte[] value) {
            if (value == null) local.remove(key);
            else local.put(key, value);
        }
        public Map<Key, byte[]> roots() { return Map.copyOf(roots); }
        public void root(Key key, byte[] value) {
            if (value == null) roots.remove(key);
            else roots.put(key, value);
        }
    }
    static Cell chunk(Random random) {
        Cell result = Cell.EMPTY;
        for (int q = 0; q < 4; q++) {
            Sample a = random.nextInt(4) == 0 ? null : new Sample(random.nextInt(1 << 24), random.nextBoolean(), 0);
            Sum h = random.nextInt(3) == 0
                    ? Sum.sample(new Sample(random.nextInt(1 << 24), random.nextBoolean(), random.nextInt(16)), 64, true)
                    : Sum.EMPTY;
            result = result.plus(Cell.resolve(a, h));
        }
        return result;
    }
    static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
    static long time(Runnable action) {
        long start = System.nanoTime();
        action.run();
        return System.nanoTime() - start;
    }
    // Minimal session model only: proves intended generation/revocation policy, not concurrent protocol behavior.
    static final class Session {
        final Map<Key, Long> permitted = new HashMap<>();
        final Map<Key, Long> projected = new HashMap<>();
        final TerrainPyramid.Pyramid tree = new TerrainPyramid.Pyramid(9, TerrainPyramid.MAX_LEVEL);
        long epoch;
        void start(long next, Map<Key, Long> versions, Map<Key, Region> cached) {
            epoch = next;
            for (Key key : List.copyOf(projected.keySet())) tree.set(key, Cell.EMPTY);
            projected.clear();
            permitted.clear();
            permitted.putAll(versions);
            for (var entry : versions.entrySet())
                if (cached.containsKey(entry.getKey()) && entry.getValue().equals(cacheRevision.get(entry.getKey()))) {
                    projected.put(entry.getKey(), entry.getValue());
                    tree.set(entry.getKey(), cached.get(entry.getKey()).root);
                }
        }
        final Map<Key, Long> cacheRevision = new HashMap<>();
        void update(Key key, long revision) { permitted.put(key, revision); }
        void revoke(Key key) { permitted.remove(key); projected.remove(key); tree.set(key, Cell.EMPTY); }
        boolean accept(long deliveryEpoch, Key key, long revision, Region value) {
            if (deliveryEpoch != epoch || !Objects.equals(permitted.get(key), revision)) return false;
            projected.put(key, revision);
            cacheRevision.put(key, revision);
            tree.set(key, value.root);
            return true;
        }
    }
    public static void main(String[] args) throws Exception {
        Random random = new Random(64831);
        var hierarchy = new TerrainHierarchy(new MemoryStore(), 1, 32L * TerrainBlock.DECODED_BYTES);
        var regions = new LinkedHashMap<Key, Region>();
        for (int rz = -1; rz <= 0; rz++) for (int rx = -1; rx <= 0; rx++) {
            Cell[] chunks = new Cell[1024];
            var changes = new HashMap<Key, Cell>();
            for (int z = 0; z < 32; z++) for (int x = 0; x < 32; x++) {
                Cell c = chunks[z * 32 + x] = chunk(random);
                changes.put(new Key(rx * 32 + x, rz * 32 + z, 4), c);
            }
            hierarchy.update(changes);
            regions.put(new Key(rx, rz, 9), new Region(chunks));
        }
        hierarchy.flush();
        var mipStore = new MipStore();
        var mipStorage = new RegionMipStoragePrototype(mipStore, 2 * RegionMipStoragePrototype.LOCAL_BYTES);
        for (var entry : regions.entrySet()) mipStorage.put(entry.getKey(), 17, 23, entry.getValue());
        mipStorage = new RegionMipStoragePrototype(mipStore, 2 * RegionMipStoragePrototype.LOCAL_BYTES);
        for (var entry : regions.entrySet()) {
            Key key = entry.getKey();
            Region region = entry.getValue();
            require(mipStorage.roots.get(key).biomeRevision() == 17 && mipStorage.roots.get(key).worldRevision() == 23, "root revisions");
            require(mipStorage.upper.get(key).equals(region.root), "reopen root");
            for (int level = 4; level <= 8; level++) {
                int edge = 1 << (9 - level);
                for (int z = 0; z < edge; z++) for (int x = 0; x < edge; x++) {
                    for (int plane = 0; plane < 3; plane++)
                        require(mipStorage.word(key, level, x, z, plane) == region.word(level, x, z, plane), "reopen display");
                    if (level == 4) {
                        int i = z * edge + x;
                        require(mipStorage.feather(key, x, z) == (region.feather[i] & 255), "reopen feather");
                        require(mipStorage.complete(key, x, z) == region.complete.get(i), "reopen complete");
                    }
                }
            }
            require(mipStorage.decoded.size() <= 2, "decoded cache bound");
        }
        Key removedKey = regions.keySet().iterator().next();
        mipStorage.remove(removedKey);
        require(mipStorage.upper.get(removedKey).equals(Cell.EMPTY) && !mipStore.roots.containsKey(removedKey), "persisted revoke");
        Key sessionKey = regions.keySet().iterator().next();
        Region sessionRegion = regions.get(sessionKey);
        var session = new Session();
        session.start(1, Map.of(sessionKey, 1L), regions);
        require(session.accept(1, sessionKey, 1, sessionRegion), "initial accept");
        session.update(sessionKey, 2);
        require(session.tree.get(sessionKey).equals(sessionRegion.root), "same epoch retains display");
        require(!session.accept(1, sessionKey, 1, sessionRegion), "stale revision rejected");
        session.start(2, Map.of(sessionKey, 2L), regions);
        require(session.tree.get(sessionKey).equals(Cell.EMPTY), "new epoch rejects stale cache");
        require(!session.accept(1, sessionKey, 2, sessionRegion), "old epoch rejected");
        require(session.accept(2, sessionKey, 2, sessionRegion), "current accept");
        session.revoke(sessionKey);
        require(session.tree.get(sessionKey).equals(Cell.EMPTY), "revoke removes root");
        require(!session.accept(2, sessionKey, 2, sessionRegion), "revoked rejected");
        long checked = 0;
        for (var e : regions.entrySet()) {
            int rx = e.getKey().x(), rz = e.getKey().z();
            Region region = e.getValue();
            require(region.root.equals(hierarchy.get(e.getKey())), "root");
            for (int level = 4; level <= 8; level++) {
                int edge = 1 << (9 - level);
                for (int z = 0; z < edge; z++) for (int x = 0; x < edge; x++) {
                    Cell c = hierarchy.get(new Key(rx * edge + x, rz * edge + z, level));
                    int[] expected = display(c, level);
                    for (int plane = 0; plane < 3; plane++) require(region.word(level, x, z, plane) == expected[plane], "display");
                    if (level == 4) {
                        int i = z * edge + x;
                        require((region.feather[i] & 255) == fraction(c.resolved().observed(), 256), "feather");
                        require(region.complete.get(i) == (c.resolved().known() > 0 && c.resolved().observed() == c.resolved().known()),
                                "complete");
                    }
                    checked++;
                }
            }
        }
        // Timings compare in-memory per-cell queries, not disk or actual tile staging.
        long[] sums = new long[2];
        for (int level = 6; level <= 9; level++) {
            final int l = level;
            int edge = 1 << (9 - l);
            for (int trial = 0; trial < 3; trial++) {
                long oldTime = time(() -> {
                    try {
                        for (int repeat = 0; repeat < 100; repeat++)
                            for (var e : regions.entrySet())
                                for (int z = 0; z < edge; z++)
                                    for (int x = 0; x < edge; x++)
                                        sums[0] += hierarchy.get(new Key(e.getKey().x() * edge + x, e.getKey().z() * edge + z, l))
                                                .resolved().known();
                    } catch (Exception ex) {
                        throw new RuntimeException(ex);
                    }
                });
                long newTime = time(() -> {
                    for (int repeat = 0; repeat < 100; repeat++)
                        for (Region region : regions.values())
                            for (int z = 0; z < edge; z++)
                                for (int x = 0; x < edge; x++)
                                    sums[1] += l == 9 ? region.root.resolved().known() : region.word(l, x, z, 1);
                });
                if (trial == 2)
                    System.out.printf("L%d current=%.3fms packed=%.3fms (%d cell reads each)%n", l, oldTime / 1e6, newTime / 1e6,
                            100 * regions.size() * edge * edge);
            }
        }
        // Read equivalent square grid through the actual batched hierarchy API.
        for (int level = 6; level <= 9; level++) {
            final int queryLevel = level;
            int edge = 1 << (9 - level);
            int width = edge * 2;
            Cell[] grid = new Cell[width * width];
            long[] querySums = new long[2];
            long current = time(() -> {
                try {
                    for (int repeat = 0; repeat < 100; repeat++) {
                        Arrays.fill(grid, null);
                        hierarchy.readGrid(-edge, -edge, width, width, queryLevel, grid, () -> true);
                        for (Cell cell : grid) if (cell != null) querySums[0] += display(cell, queryLevel)[1];
                    }
                } catch (Exception ex) {
                    throw new RuntimeException(ex);
                }
            });
            long packed = time(() -> {
                for (int repeat = 0; repeat < 100; repeat++) for (Region region : regions.values()) {
                    if (queryLevel == 9) querySums[1] += display(region.root, queryLevel)[1];
                    else for (int z = 0; z < edge; z++) for (int x = 0; x < edge; x++) querySums[1] += region.word(queryLevel, x, z, 1);
                }
            });
            require(querySums[0] == querySums[1], "grid display checksum");
            System.out.printf("L%d grid+resolved-color current=%.3fms packed=%.3fms (%d cells each)%n", level, current / 1e6, packed / 1e6,
                    100 * width * width);
        }
        // Synthetic cache only models byte-bounded decoded mip entries; backing bytes share one template.
        Region template = regions.values().iterator().next();
        var raw = java.nio.ByteBuffer.allocate(template.bytes());
        for (int[] words : template.mip) for (int word : words) raw.putInt(word);
        raw.put(template.feather);
        byte[] flags = template.complete.toByteArray();
        raw.put(flags);
        byte[] packedBytes = raw.array();
        long encodeStart = System.nanoTime();
        byte[] encoded = null;
        for (int i = 0; i < 100; i++) encoded = TerrainSectionCodec.encode(1, packedBytes);
        long encodeTime = System.nanoTime() - encodeStart;
        long decodeStart = System.nanoTime();
        for (int i = 0; i < 100; i++) require(Arrays.equals(packedBytes, TerrainSectionCodec.decode(encoded, packedBytes.length)), "codec");
        long decodeTime = System.nanoTime() - decodeStart;
        System.out.printf("100 synthetic packed records codec raw=%d compressed=%d encode=%.3fms decode=%.3fms (no roots or disk)%n",
                packedBytes.length, encoded.length, encodeTime / 1e6, decodeTime / 1e6);
        int budget = template.bytes() * 64;
        var lru = new LinkedHashMap<Integer, byte[]>(128, .75f, true);
        long sparseTime = time(() -> {
            for (int i = 0; i < 10000; i++) {
                byte[] decoded = new byte[template.bytes()];
                lru.put(i, decoded);
                while (lru.size() * template.bytes() > budget) lru.remove(lru.keySet().iterator().next());
            }
        });
        require(lru.size() * template.bytes() <= budget, "budget");
        Cell[] updateCells = new Cell[1024];
        for (int i = 0; i < updateCells.length; i++) updateCells[i] = chunk(random);
        var updateHierarchy = new TerrainHierarchy(new MemoryStore(), 1, 32L * TerrainBlock.DECODED_BYTES);
        var initial = new HashMap<Key, Cell>();
        for (int i = 0; i < 1024; i++) initial.put(new Key(i % 32, i / 32, 4), updateCells[i]);
        updateHierarchy.update(initial);
        long incrementalNanos = 0, rebuildNanos = 0;
        for (int repeat = 0; repeat < 100; repeat++) {
            int index = repeat % 1024;
            Cell changed = chunk(random);
            updateCells[index] = changed;
            long start = System.nanoTime();
            updateHierarchy.update(Map.of(new Key(index % 32, index / 32, 4), changed));
            incrementalNanos += System.nanoTime() - start;
            start = System.nanoTime();
            Region rebuilt = new Region(updateCells);
            rebuildNanos += System.nanoTime() - start;
            require(rebuilt.root.equals(updateHierarchy.get(new Key(0, 0, 9))), "single-chunk update root");
        }
        System.out.printf("100 one-chunk updates incremental=%.3fms full-region-mips=%.3fms (no encoding or disk)%n",
                incrementalNanos / 1e6, rebuildNanos / 1e6);
        var sparse = new TerrainPyramid.Pyramid(9, TerrainPyramid.MAX_LEVEL);
        long insertTime = time(() -> {
            for (int i = 0; i < 10000; i++) {
                int x = (i % 100 - 50) * 100;
                int z = (i / 100 - 50) * 100;
                sparse.set(new Key(x, z, 9), template.root);
            }
        });
        int[] visited = new int[1];
        long visitTime = time(
                () -> sparse.visit(new Bounds(-3_000_000, -3_000_000, 3_000_000, 3_000_000), 9, (key, value) -> visited[0]++));
        require(visited[0] == 10000, "sparse visit");
        System.out.printf("10000 sparse root inserts=%.3fms upper tree nodes=%d full sparse visit=%.3fms visited=%d%n", insertTime / 1e6,
                sparse.size(), visitTime / 1e6, visited[0]);
        System.out.printf(
                "parity=%d cells signed 4 regions, packed=%d bytes/region, synthetic 10000 sparse cache admissions=%.3fms resident=%d budget=%d checksum=%d/%d%n",
                checked, template.bytes(), sparseTime / 1e6, lru.size() * template.bytes(), budget, sums[0], sums[1]);
    }
}
