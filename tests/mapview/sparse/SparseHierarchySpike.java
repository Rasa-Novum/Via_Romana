import net.rasanovum.cartography.map.terrain.TerrainPyramid;
import java.util.*;
import java.util.function.BiConsumer;

final class SparseHierarchySpike {
    static final TerrainPyramid.Sample LAND = new TerrainPyramid.Sample(0x358243, false, 0);
    static final TerrainPyramid.Sample WATER = new TerrainPyramid.Sample(0x164bbc, true, 12);
    static final int REGION_LEVEL = 9;
    static final int MAX_LEVEL = 26;

    private static long memory() throws InterruptedException {
        System.gc();
        Thread.sleep(100);
        return Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
    }

    static void scattered(int leafLevel) throws InterruptedException {
        var locations = new HashSet<TerrainPyramid.Key>();
        var random = new Random(1934);
        while (locations.size() < 5000) {
            locations.add(TerrainPyramid.Key.atBlock(
                    random.nextInt(40_000_000) - 20_000_000, random.nextInt(40_000_000) - 20_000_000, 9));
        }
        long before = memory();
        var tree = new TerrainPyramid.Pyramid(leafLevel, MAX_LEVEL);
        long area = 1L << (leafLevel * 2);
        int side = 1 << (REGION_LEVEL - leafLevel);
        long start = System.nanoTime();
        for (var region : locations) {
            for (int z = 0; z < side; z++) {
                for (int x = 0; x < side; x++) {
                    var sum = TerrainPyramid.Sum.sample(LAND, (int) area, false);
                    tree.set(new TerrainPyramid.Key(region.x() * side + x, region.z() * side + z,
                            leafLevel), new TerrainPyramid.Cell(sum, sum));
                }
            }
        }
        double buildMs = (System.nanoTime() - start) / 1e6;
        long used = memory() - before;
        long[] known = { 0 };
        tree.visit(new TerrainPyramid.Bounds(-20_001_000, -20_001_000, 20_001_000, 20_001_000), 12,
                (key, cell) -> known[0] += cell.resolved().known());
        long expected = 5000L * 512 * 512;
        if (known[0] != expected) throw new AssertionError("Scattered coverage " + known[0]);
        long[] times = new long[1000];
        int[] emitted = { 0 };
        for (int i = 0; i < times.length; i++) {
            int x = random.nextInt(40_000_000) - 20_000_000;
            int z = random.nextInt(40_000_000) - 20_000_000;
            start = System.nanoTime();
            tree.visit(new TerrainPyramid.Bounds(x, z, x + 512_000L, z + 512_000L), 12, (key, cell) -> emitted[0]++);
            times[i] = System.nanoTime() - start;
        }
        Arrays.sort(times);
        System.out.printf(Locale.ROOT, "leafBlocks=%d nodes=%d retainedHeapDeltaMiB=%.2f buildMs=%.1f queryP99Ms=%.3f emitted=%d%n",
                1 << leafLevel, tree.size(), used / 1048576.0, buildMs, times[990] / 1e6, emitted[0]);
    }

    static void localUpdates() {
        var local = new TerrainPyramid.Pyramid(3, REGION_LEVEL);
        var world = new TerrainPyramid.Pyramid(REGION_LEVEL, MAX_LEVEL);
        var region = new TerrainPyramid.Key(-7, 3, REGION_LEVEL);
        var approx = TerrainPyramid.Cell.resolve(LAND, TerrainPyramid.Sum.EMPTY);
        for (int z = 0; z < 64; z++) {
            for (int x = 0; x < 64; x++) {
                local.set(new TerrainPyramid.Key(region.x() * 64 + x, region.z() * 64 + z, 3), approx);
            }
        }
        world.set(region, local.get(region));
        var initial = world.get(region);
        var obs = TerrainPyramid.Cell.resolve(LAND, TerrainPyramid.Sum.sample(WATER, 64, true));
        var random = new Random(88);
        long[] times = new long[2000];
        for (int i = 0; i < times.length; i++) {
            int x = random.nextInt(32) * 2;
            int z = random.nextInt(32) * 2;
            long t = System.nanoTime();
            for (int q = 0; q < 4; q++) {
                local.set(new TerrainPyramid.Key(region.x() * 64 + x + (q & 1),
                        region.z() * 64 + z + (q >>> 1), 3), i % 2 == 0 ? obs : approx);
            }
            world.set(region, local.get(region));
            times[i] = System.nanoTime() - t;
        }
        // Fresh reference for native cells, not recursive rounded reductions.
        var reference = TerrainPyramid.Cell.EMPTY;
        for (int z = 0; z < 64; z++) {
            for (int x = 0; x < 64; x++) {
                reference = reference.plus(local.get(new TerrainPyramid.Key(
                        region.x() * 64 + x, region.z() * 64 + z, 3)));
            }
        }
        if (!reference.equals(world.get(region)) || !reference.biome().equals(initial.biome())
                || reference.resolved().known() != 512 * 512)
            throw new AssertionError("Local reduction");
        Arrays.sort(times);
        System.out.printf(Locale.ROOT, "localNodes=%d changedChunkBranchP99Ms=%.3f observedBlocks=%d%n",
                local.size(), times[1980] / 1e6, reference.resolved().observed());
    }

    public static void main(String[] args) throws InterruptedException {
        if (args.length == 0) localUpdates();
        else scattered(Integer.parseInt(args[0]));
    }
}
