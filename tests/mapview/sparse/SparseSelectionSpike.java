import net.rasanovum.cartography.map.terrain.TerrainPyramid;
import java.util.*;

/** Logical disjoint selection proof: residency is supplied, not used to alter target scale. */
final class SparseSelectionSpike {
    record Slice(TerrainPyramid.Key footprint, TerrainPyramid.Key representation) {}

    static List<Slice> select(TerrainPyramid.Pyramid tree, Set<TerrainPyramid.Key> ready,
                              TerrainPyramid.Bounds bounds, int target) {
        var branches = new HashSet<TerrainPyramid.Key>();
        for (var key : ready) {
            while (key.level() < TerrainPyramid.MAX_LEVEL) {
                key = key.parent();
                if (!branches.add(key)) break;
            }
        }
        var slices = new ArrayList<Slice>();
        long rootSize = 1L << TerrainPyramid.MAX_LEVEL;
        for (long z = Math.floorDiv(bounds.z0(), rootSize); z <= Math.floorDiv(bounds.z1() - 1, rootSize); z++) {
            for (long x = Math.floorDiv(bounds.x0(), rootSize); x <= Math.floorDiv(bounds.x1() - 1, rootSize); x++) {
                select(tree, ready, branches, new TerrainPyramid.Key((int) x, (int) z,
                        TerrainPyramid.MAX_LEVEL), null, bounds, target, slices);
            }
        }
        return slices;
    }

    private static void select(TerrainPyramid.Pyramid tree, Set<TerrainPyramid.Key> ready,
                               Set<TerrainPyramid.Key> branches, TerrainPyramid.Key key,
                               TerrainPyramid.Key fallback, TerrainPyramid.Bounds bounds,
                               int target, List<Slice> output) {
        if (!bounds.intersects(key) || tree.get(key).resolved().known() == 0) return;
        if (ready.contains(key)) fallback = key;
        // Below the desired resolution, only descend if there is no usable coarser representation.
        boolean needsRefinement = key.level() > target || fallback == null;
        if (needsRefinement && branches.contains(key)) {
            for (int q = 0; q < 4; q++) {
                select(tree, ready, branches, key.child(q), fallback, bounds, target, output);
            }
        } else if (fallback != null) {
            output.add(new Slice(key, fallback));
        }
    }

    static boolean contains(TerrainPyramid.Key area, TerrainPyramid.Key child) {
        int shift = area.level() - child.level();
        return shift >= 0 && (child.x() >> shift) == area.x() && (child.z() >> shift) == area.z();
    }

    static void checkCoverage(Set<TerrainPyramid.Key> leaves, Set<TerrainPyramid.Key> ready,
                              TerrainPyramid.Bounds bounds, List<Slice> slices) {
        for (int i = 0; i < slices.size(); i++) {
            var a = slices.get(i);
            if (!ready.contains(a.representation()) || !contains(a.representation(), a.footprint())) {
                throw new AssertionError("Invalid resident reference");
            }
            for (int j = 0; j < i; j++) {
                var b = slices.get(j);
                if (contains(a.footprint(), b.footprint()) || contains(b.footprint(), a.footprint())) {
                    throw new AssertionError("Overlapping draws");
                }
            }
        }
        for (var leaf : leaves) {
            if (!bounds.intersects(leaf)) continue;
            int draws = 0;
            for (var slice : slices) {
                if (contains(slice.footprint(), leaf)) draws++;
            }
            if (draws != 1) throw new AssertionError("Missing or overlapping drawable coverage: " + leaf);
        }
    }

    public static void main(String[] args) {
        var tree = new TerrainPyramid.Pyramid(9, 26);
        var random = new Random(99267);
        Set<TerrainPyramid.Key> leaves = new HashSet<>();
        var sum = TerrainPyramid.Sum.sample(SparseHierarchySpike.LAND, 512 * 512, false);
        var value = new TerrainPyramid.Cell(sum, sum);
        while (leaves.size() < 1500) {
            boolean scattered = leaves.size() < 500;
            int extent = scattered ? 20_000_000 : 16_384;
            var leaf = TerrainPyramid.Key.atBlock(random.nextInt(extent * 2) - extent,
                    random.nextInt(extent * 2) - extent, 9);
            if (leaves.add(leaf)) tree.set(leaf, value);
        }
        var roots = new HashSet<TerrainPyramid.Key>();
        for (var leaf : leaves) {
            var key = leaf;
            while (key.level() < 26) key = key.parent();
            roots.add(key);
        }
        var resident = new LinkedHashSet<>(roots);
        var all = new ArrayList<>(leaves);
        int maxSlices = 0;
        long framesNanos = 0;
        for (int step = 0; step < 1000; step++) {
            // Arrival and eviction between frames, never while either view is submitting.
            for (int upload = 0; upload < random.nextInt(6); upload++) {
                var key = all.get(random.nextInt(all.size()));
                int level = 9 + random.nextInt(17);
                while (key.level() < level) key = key.parent();
                resident.remove(key);
                resident.add(key);
                while (resident.size() > 48) {
                    var victim = resident.stream().filter(k -> !roots.contains(k)).findFirst().orElseThrow();
                    resident.remove(victim);
                }
            }
            for (int view = 0; view < 2; view++) {
                int target = 9 + random.nextInt(18);
                long span = 1L << Math.min(26, target + 3);
                var focus = all.get(random.nextInt(all.size()));
                long x = 512L * focus.x();
                long z = 512L * focus.z();
                var bounds = new TerrainPyramid.Bounds(x - span / 2, z - span / 2, x + span / 2, z + span / 2);
                long t = System.nanoTime();
                List<Slice> slices = select(tree, resident, bounds, target);
                framesNanos += System.nanoTime() - t;
                checkCoverage(leaves, resident, bounds, slices);
                maxSlices = Math.max(maxSlices, slices.size());
            }
        }
        // Revoke leaves: no stale root contributes coverage in the logical tree after reset.
        for (var leaf : leaves) tree.set(leaf, TerrainPyramid.Cell.EMPTY);
        if (!select(tree, resident, new TerrainPyramid.Bounds(-20_000_000, -20_000_000, 20_000_000, 20_000_000), 9).isEmpty()) {
            throw new AssertionError("Reset retained terrain");
        }
        System.out.printf(Locale.ROOT, "frames=1000 concurrentViews=2 slots=48 maxSlices=%d meanSelectionMs=%.3f%n",
                maxSlices, framesNanos / 2000e6);
    }
}
