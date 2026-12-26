import net.rasanovum.cartography.map.terrain.TerrainPyramid;
import java.util.*;

/** Quantize only at the upload boundary; global tiles are 256 x 256, not single root aggregates. */
final class TerrainTextureSpike {
    static final int EDGE = 256;
    record Tile(int x, int z, int sampleLevel, byte[] biome, byte[] resolved, byte[] fields) {}

    static int floorLevel(TerrainPyramid.Bounds populated) {
        for (int level = 9; level <= 17; level++) {
            long span = 256L << level;
            long x = Math.floorDiv(populated.x1() - 1, span) - Math.floorDiv(populated.x0(), span) + 1;
            long z = Math.floorDiv(populated.z1() - 1, span) - Math.floorDiv(populated.z0(), span) + 1;
            if (x <= 2 && z <= 2) return level;
        }
        throw new IllegalArgumentException("Unsupported world extent");
    }

    static Tile tile(TerrainPyramid.Pyramid tree, int x, int z, int level) {
        byte[] biome = new byte[EDGE * EDGE * 4];
        byte[] resolved = new byte[biome.length];
        byte[] fields = new byte[biome.length];
        long span = EDGE * (1L << level);
        long left = x * span;
        long top = z * span;
        long area = 1L << (2 * level);
        tree.visit( new TerrainPyramid.Bounds(left, top, left + span, top + span), level,
                (key, cell) -> {
                    int px = Math.floorMod(key.x(), EDGE);
                    int pz = Math.floorMod(key.z(), EDGE);
                    int i = (pz * EDGE + px) * 4;
                    encode(biome, i, cell.biome(), area);
                    encode(resolved, i, cell.resolved(), area);
                    fields[i] = fraction(cell.resolved().water(), cell.resolved().known());
                    fields[i + 1] = fraction(cell.biome().water(), cell.biome().known());
                    fields[i + 2] = (byte) Math.round(cell.resolved().displayedLight() * 255 / 15);
                    fields[i + 3] = fraction(cell.resolved().observed(), cell.resolved().known());
                });
        return new Tile(x, z, level, biome, resolved, fields);
    }

    static void encode(byte[] data, int i, TerrainPyramid.Sum sum, long area) {
        if (sum.known() == 0) return;
        data[i] = srgb(sum.r(), sum.known());
        data[i + 1] = srgb(sum.g(), sum.known());
        data[i + 2] = srgb(sum.b(), sum.known());
        data[i + 3] = (byte) Math.max(1, fraction(sum.known(), area) & 255);
    }

    static byte fraction(long numerator, long denominator) {
        if (denominator == 0) return 0;
        return (byte) Math.round(255.0 * numerator / denominator);
    }

    static byte srgb(long sum, long count) {
        double linear = (double) sum / count / TerrainPyramid.LINEAR_MAX;
        double value = linear <= .0031308 ? linear * 12.92 : 1.055 * Math.pow(linear, 1 / 2.4) - .055;
        return (byte) Math.round(255 * value);
    }

    public static void main(String[] args) {
        var tree = new TerrainPyramid.Pyramid(9, 26);
        var black = new TerrainPyramid.Sample(0, false, 0);
        var sum = TerrainPyramid.Sum.sample(black, 512 * 512, false);
        var value = new TerrainPyramid.Cell(sum, sum);
        tree.set(new TerrainPyramid.Key(-1, -1, 9), value);
        var far = new TerrainPyramid.Key(-39063, 39062, 9);
        tree.set(far, value);
        var world = new TerrainPyramid.Bounds(-20_000_256, -512, 0, 20_000_256);
        int level = floorLevel(world);
        if (level != 17) throw new AssertionError("World floor level");
        Tile tile = tile(tree, -1, 0, level);
        int known = 0;
        for (int i = 0; i < tile.resolved.length; i += 4) {
            if ((tile.resolved[i + 3] & 255) > 0) {
                if ((tile.resolved[i + 3] & 255) != 1 || tile.resolved[i] != 0) {
                    throw new AssertionError("Sparse zero-colour presentation");
                }
                known++;
            }
        }
        if (known != 1) throw new AssertionError("Sparse pixel count");
        var local = new TerrainPyramid.Bounds(-37_000, -37_000, 37_000, 37_000);
        if (floorLevel(local) != 9) throw new AssertionError("Local floor");
        Tile localTile = tile(tree, -1, -1, 9);
        if ((localTile.resolved[localTile.resolved.length - 1] & 255) != 255) {
            throw new AssertionError("Local opaque zero colour");
        }
        System.out.println("Tile projection: local L9/global L17 floor, sparse nonzero alpha, zero-color validity passed.");
    }
}
