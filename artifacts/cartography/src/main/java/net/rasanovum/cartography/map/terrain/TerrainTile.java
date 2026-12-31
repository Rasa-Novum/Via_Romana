package net.rasanovum.cartography.map.terrain;

import java.util.BitSet;
import java.util.function.IntToDoubleFunction;

public final class TerrainTile {
    public static final int EDGE = 256;
    public static final int GUTTER = 2;
    public static final int STORED_EDGE = EDGE + 2 * GUTTER;
    public static final int MAX_LEVEL = 17;

    private TerrainTile() {}

    public record Key(int x, int z, int level) {
        public Key {
            if (level < 0 || level > MAX_LEVEL) throw new IllegalArgumentException("Tile level");
        }

        public long span() { return (long) EDGE << level; }
        public int step() { return 1 << level; }
        public long originX() { return x * span(); }
        public long originZ() { return z * span(); }

        public Key parent() {
            return new Key(Math.floorDiv(x, 2), Math.floorDiv(z, 2), level + 1);
        }

        public Key child(int quadrant) {
            return new Key(x * 2 + (quadrant & 1), z * 2 + (quadrant >>> 1), level - 1);
        }

        public static Key at(long x, long z, int level) {
            long span = (long) EDGE << level;
            return new Key((int) Math.floorDiv(x, span), (int) Math.floorDiv(z, span), level);
        }

        public boolean intersects(long x0, long z0, long x1, long z1) {
            return originX() < x1 && originZ() < z1 && originX() + span() > x0 && originZ() + span() > z0;
        }
    }

    public record Pixels(Key key, int[] biome, int[] resolved, int[] fields, int[] transition,
            boolean populated, Metadata metadata) {
        public Pixels(Key key, int[] biome, int[] resolved, int[] fields, int[] transition, boolean populated) {
            this(key, biome, resolved, fields, transition, populated, null);
        }

        public Pixels {
            int size = STORED_EDGE * STORED_EDGE;
            if (biome.length != size || resolved.length != size || fields.length != size
                    || transition != null && transition.length != size) {
                throw new IllegalArgumentException("Invalid terrain texture dimensions");
            }
        }

        public float feather(int index) {
            return transition == null ? 1 : (transition[index] & 255) / 255f;
        }

        public int index(long x, long z) { return cellIndex(key, x, z, GUTTER, STORED_EDGE); }

        public Metadata metadata() {
            return metadata != null
                    ? metadata
                    : TerrainTile.metadata(key, resolved, fields, transition,
                            index -> (fields[index] >>> 16 & 255) / 17f);
        }
    }

    public static Metadata metadata(Key key, int[] resolved, int[] fields, int[] transition, IntToDoubleFunction lightAt) {
        BitSet known = new BitSet(EDGE * EDGE);
        byte[] lights = null;
        boolean observed = false;
        for (int z = 0; z < EDGE; z++) {
            for (int x = 0; x < EDGE; x++) {
                int at = (z + GUTTER) * STORED_EDGE + x + GUTTER;
                if (resolved[at] >>> 24 == 0) continue;
                int index = z * EDGE + x;
                known.set(index);
                if (fields[at] >>> 24 == 0) continue;
                observed = true;
                float feather = transition == null ? 1 : (transition[at] & 255) / 255f;
                int value = Math.round((float) lightAt.applyAsDouble(at) * 17 * (fields[at] >>> 24) / 255f * feather);
                if (value != 0) {
                    if (lights == null) lights = new byte[EDGE * EDGE];
                    lights[index] = (byte) value;
                }
            }
        }
        return new Metadata(key, known, lights, observed);
    }

    /** Keep only the overlay lookup data after uploading the colour texture. */
    public record Metadata(Key key, BitSet known, byte[] lights, boolean observed) {
        public boolean known(long x, long z) {
            int i = cellIndex(key, x, z, 0, EDGE);
            return i >= 0 && known.get(i);
        }
        public float light(long x, long z) {
            int i = cellIndex(key, x, z, 0, EDGE);
            return i < 0 || lights == null ? 0 : (lights[i] & 255) / 17f;
        }
    }

    private static int cellIndex(Key key, long x, long z, int border, int stride) {
        long dx = Math.floorDiv(x - key.originX(), key.step());
        long dz = Math.floorDiv(z - key.originZ(), key.step());
        if (dx < 0 || dz < 0 || dx >= EDGE || dz >= EDGE) return -1;
        return (int) ((dz + border) * stride + dx + border);
    }
}
