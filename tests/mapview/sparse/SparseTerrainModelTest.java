import net.rasanovum.cartography.map.terrain.TerrainPyramid;
import java.util.*;

final class SparseTerrainModelTest {
    private static final TerrainPyramid.Sample BLACK = new TerrainPyramid.Sample(0, false, 0);
    private static final TerrainPyramid.Sample BLUE = new TerrainPyramid.Sample(0x1545cc, true, 0);

    public static void main(String[] args) {
        randomizedReduction();
        extremeBounds();
        System.out.println("Sparse terrain model: coverage, randomized reduction and bounds checks passed");
    }

    private static void randomizedReduction() {
        var tree = new TerrainPyramid.Pyramid(3, 26);
        var reference = new HashMap<TerrainPyramid.Key, TerrainPyramid.Cell>();
        Random random = new Random(917003);
        for (int i = 0; i < 1700; i++) {
            var key = TerrainPyramid.Key.atBlock(random.nextInt(256) - 128,
                    random.nextInt(256) - 128, 3);
            var approx = random.nextBoolean() ? BLACK : BLUE;
            var observed = random.nextBoolean()
                    ? TerrainPyramid.Sum.EMPTY
                    : TerrainPyramid.Sum.sample(new TerrainPyramid.Sample(
                            random.nextInt(1 << 24), random.nextBoolean(), random.nextInt(16)), 64, true);
            var cell = random.nextInt(5) == 0
                    ? TerrainPyramid.Cell.EMPTY
                    : TerrainPyramid.Cell.resolve(random.nextBoolean() ? approx : null, observed);
            boolean changed = !reference.getOrDefault(key, TerrainPyramid.Cell.EMPTY).equals(cell);
            check(tree.set(key, cell) == changed, "change detection");
            if (cell.equals(TerrainPyramid.Cell.EMPTY)) reference.remove(key);
            else reference.put(key, cell);
            for (int level = 3; level <= 26; level++) {
                int shift = level - 3;
                var parent = new TerrainPyramid.Key(key.x() >> shift, key.z() >> shift, level);
                var expected = TerrainPyramid.Cell.EMPTY;
                for (var item : reference.entrySet()) {
                    if (item.getKey().x() >> shift == parent.x() && item.getKey().z() >> shift == parent.z()) {
                        expected = expected.plus(item.getValue());
                    }
                }
                check(tree.get(parent).equals(expected), "exact incremental sum at " + parent);
            }
        }
        var reversed = new TerrainPyramid.Pyramid(3, 26);
        var shuffled = new ArrayList<>(reference.entrySet());
        Collections.shuffle(shuffled, random);
        for (var item : shuffled) reversed.set(item.getKey(), item.getValue());
        for (int z : new int[]{ -1, 0 }) {
            for (int x : new int[]{ -1, 0 }) {
                var root = new TerrainPyramid.Key(x, z, 26);
                check(tree.get(root).equals(reversed.get(root)), "arrival order");
            }
        }
        for (var key : reference.keySet()) tree.set(key, TerrainPyramid.Cell.EMPTY);
        check(tree.size() == 0, "pruned empty branches");
    }

    private static void extremeBounds() {
        var white = new TerrainPyramid.Sample(0xffffff, true, 15);
        var sum = TerrainPyramid.Sum.sample(white, 64, true);
        for (int level = 3; level < 26; level++) sum = sum.plus(sum).plus(sum).plus(sum);
        check(sum.known() == 1L << 52, "maximum area");
        check(sum.r() == 2047L * (1L << 52) && sum.r() > 0, "maximum linear sum");
        check(sum.light() == 15L * (1L << 52), "maximum light sum");
        var tree = new TerrainPyramid.Pyramid(3, 26);
        var key = TerrainPyramid.Key.atBlock(-20_000_001, 20_000_001, 3);
        tree.set(key, TerrainPyramid.Cell.resolve(BLUE, TerrainPyramid.Sum.EMPTY));
        var root = TerrainPyramid.Key.atBlock(-20_000_001, 20_000_001, 26);
        check(tree.get(root).resolved().known() == 64, "sparse subpixel coverage");
        check(tree.get(root).resolved().r() == 64L * TerrainPyramid.linear(0x15), "sparse straight colour");
        check(TerrainPyramid.Key.atBlock(-1, -1, 3).equals(new TerrainPyramid.Key(-1, -1, 3)),
                "negative floor division");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
