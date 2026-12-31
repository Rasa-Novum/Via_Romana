package net.rasanovum.cartography.map.terrain;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntFunction;
import java.util.function.BiConsumer;

/** Signed world cells keep exact sums until display quantization. */
public final class TerrainPyramid {
    public static final int NATIVE_LEVEL = 3;
    public static final int CHUNK_LEVEL = 4;
    public static final int REGION_LEVEL = 9;
    public static final int MAX_LEVEL = 26;
    public static final int LINEAR_MAX = 2047;
    private static final int[] LINEAR = new int[256];

    static {
        for (int i = 0; i < LINEAR.length; i++) {
            double s = i / 255.0;
            LINEAR[i] = (int) Math.round(LINEAR_MAX * (s <= 0.04045
                    ? s / 12.92
                    : Math.pow((s + 0.055) / 1.055, 2.4)));
        }
    }

    public record Sample(int rgb, boolean water, int light) {
        public Sample {
            if (rgb < 0 || rgb > 0xffffff || light < 0 || light > 15) {
                throw new IllegalArgumentException("Invalid sample");
            }
        }
    }

    public static int linear(int channel) { return LINEAR[channel]; }

    // Even the largest linear channel sum (2047 * 2^52) fits in a signed long.
    public record Sum(long known, long r, long g, long b, long water,
            long observed, long light, int maxLight) {
        public static final Sum EMPTY = new Sum(0, 0, 0, 0, 0, 0, 0, 0);

        public Sum {
            if (known < 0 || known > (1L << (2 * MAX_LEVEL)) || observed < 0 || observed > known
                    || r < 0 || r > known * LINEAR_MAX || g < 0 || g > known * LINEAR_MAX
                    || b < 0 || b > known * LINEAR_MAX || water < 0 || water > known
                    || maxLight < 0 || maxLight > 15 || light < maxLight || light > observed * maxLight) {
                throw new IllegalArgumentException("Invalid aggregate");
            }
        }

        public static Sum sample(Sample sample, int area, boolean observed) {
            if (sample == null) return EMPTY;
            int rgb = sample.rgb();
            return new Sum(area, (long) LINEAR[rgb >>> 16] * area,
                    (long) LINEAR[(rgb >>> 8) & 255] * area, (long) LINEAR[rgb & 255] * area,
                    sample.water() ? area : 0, observed ? area : 0,
                    observed ? (long) sample.light() * area : 0, observed ? sample.light() : 0);
        }

        public Sum plus(Sum other) {
            return new Sum(Math.addExact(known, other.known), Math.addExact(r, other.r),
                    Math.addExact(g, other.g), Math.addExact(b, other.b),
                    water + other.water, observed + other.observed, light + other.light,
                    Math.max(maxLight, other.maxLight));
        }

        public double displayedLight() {
            return observed == 0 ? 0 : 0.25 * maxLight + 0.75 * light / observed;
        }
    }

    // Keep biome data for reveal without counting it twice in the resolved surface.
    public record Cell(Sum biome, Sum resolved) {
        public static final Cell EMPTY = new Cell(Sum.EMPTY, Sum.EMPTY);

        public Cell {
            if (biome.observed != 0 || biome.known > resolved.known || resolved.observed == 0 && !biome.equals(resolved))
                throw new IllegalArgumentException("Incoherent coverage");
        }

        public Cell plus(Cell other) {
            if (resolved.known() == 0) return other;
            if (other.resolved.known() == 0) return this;
            return new Cell(biome.plus(other.biome), resolved.plus(other.resolved));
        }

        public static Cell resolve(Sample biome, Sum world) {
            return resolveRaster(Sum.sample(biome, 64, false), world);
        }

        public static Cell resolveRaster(Sum fallback, Sum world) {
            if (world.known() != 0 && (world.known() != 64 || world.observed() != 64)) {
                throw new IllegalArgumentException("Incomplete world sample");
            }
            return new Cell(fallback, world.known() == 0 ? fallback : world);
        }
    }

    public record Key(int x, int z, int level) {
        public Key {
            if (level < NATIVE_LEVEL || level > MAX_LEVEL) throw new IllegalArgumentException("Level");
            long size = 1L << level;
            if ((long) x * size < Integer.MIN_VALUE || ((long) x + 1) * size > (1L << 31)
                    || (long) z * size < Integer.MIN_VALUE || ((long) z + 1) * size > (1L << 31)) {
                throw new IllegalArgumentException("Outside signed world");
            }
        }

        public static Key atBlock(int x, int z, int level) {
            return new Key(Math.floorDiv(x, 1 << level), Math.floorDiv(z, 1 << level), level);
        }

        public Key parent() {
            return new Key(Math.floorDiv(x, 2), Math.floorDiv(z, 2), level + 1);
        }

        public Key child(int quadrant) {
            if (quadrant < 0 || quadrant > 3) throw new IllegalArgumentException("Quadrant");
            return new Key(2 * x + (quadrant & 1), 2 * z + (quadrant >>> 1), level - 1);
        }
    }

    public record Bounds(long x0, long z0, long x1, long z1) {
        public Bounds {
            if (x0 >= x1 || z0 >= z1 || x0 < Integer.MIN_VALUE || z0 < Integer.MIN_VALUE
                    || x1 > (1L << 31) || z1 > (1L << 31))
                throw new IllegalArgumentException("World bounds");
        }

        public boolean intersects(Key key) {
            long span = 1L << key.level;
            long x = key.x * span;
            long z = key.z * span;
            return x < x1 && z < z1 && x + span > x0 && z + span > z0;
        }
    }

    /** Each worker owns its pyramid and updates only the affected branch. */
    public static final class Pyramid {
        private final int leafLevel;
        private final int topLevel;
        private final Map<Key, Cell> cells = new HashMap<>();

        public Pyramid(int leafLevel, int topLevel) {
            if (leafLevel < NATIVE_LEVEL || topLevel > MAX_LEVEL || leafLevel > topLevel) {
                throw new IllegalArgumentException("Levels");
            }
            this.leafLevel = leafLevel;
            this.topLevel = topLevel;
        }

        public Cell get(Key key) {
            return cells.getOrDefault(key, Cell.EMPTY);
        }

        public int size() {
            return cells.size();
        }

        public void visit(Bounds bounds, int level, BiConsumer<Key, Cell> consumer) {
            if (level < leafLevel || level > topLevel) throw new IllegalArgumentException("Query level");
            long span = 1L << topLevel;
            for (long z = Math.floorDiv(bounds.z0, span); z <= Math.floorDiv(bounds.z1 - 1, span); z++) {
                for (long x = Math.floorDiv(bounds.x0, span); x <= Math.floorDiv(bounds.x1 - 1, span); x++) {
                    visit(new Key((int) x, (int) z, topLevel), bounds, level, consumer);
                }
            }
        }

        private void visit(Key key, Bounds bounds, int level, BiConsumer<Key, Cell> consumer) {
            if (!bounds.intersects(key)) return;
            Cell cell = get(key);
            if (cell.resolved.known == 0) return;
            if (key.level == level) {
                consumer.accept(key, cell);
            } else {
                for (int i = 0; i < 4; i++) visit(key.child(i), bounds, level, consumer);
            }
        }

        public boolean set(Key leaf, Cell value) {
            if (leaf.level != leafLevel) throw new IllegalArgumentException("Not a leaf");
            if (value.resolved.known > (1L << (2 * leafLevel))) throw new IllegalArgumentException("Leaf coverage");
            if (get(leaf).equals(value)) return false;
            Key key = leaf;
            while (true) {
                if (value.equals(Cell.EMPTY)) cells.remove(key);
                else cells.put(key, value);
                if (key.level == topLevel) return true;
                key = key.parent();
                Cell reduced = Cell.EMPTY;
                for (int quadrant = 0; quadrant < 4; quadrant++) {
                    reduced = reduced.plus(get(key.child(quadrant)));
                }
                if (reduced.equals(get(key))) return true;
                value = reduced;
            }
        }
    }

    /** Breadth-first order keeps the root and levels 8 and 7 in a contiguous on-disk prefix. */
    public static final class RegionMip {
        private static final int STRIDE = 13 * Integer.BYTES;
        private static final int CELLS = 1365;
        public static final int DECODED_BYTES = CELLS * STRIDE;
        public static final int SUMMARY_BYTES = 21 * STRIDE;
        private final ByteBuffer data = ByteBuffer.allocate(DECODED_BYTES);

        private static int index(int x, int z, int level) {
            int index = 0;
            for (int bit = REGION_LEVEL - level - 1; bit >= 0; bit--) {
                index = 4 * index + 1 + ((x >> bit) & 1) + 2 * ((z >> bit) & 1);
            }
            return index;
        }

        public Cell get(int x, int z, int level) {
            return read(data, index(x, z, level));
        }

        public static Cell summary(ByteBuffer data, int x, int z, int level) {
            return read(data, index(x, z, level));
        }

        public byte[] summary() {
            return Arrays.copyOf(data.array(), SUMMARY_BYTES);
        }

        private static Cell read(ByteBuffer data, int index) {
            int offset = index * STRIDE;
            if (data.getInt(offset + 5 * Integer.BYTES) == 0) return Cell.EMPTY;
            return new Cell(readSum(data, offset, false), readSum(data, offset + 5 * Integer.BYTES, true));
        }

        private static Sum readSum(ByteBuffer data, int offset, boolean withLight) {
            return new Sum(data.getInt(offset), data.getInt(offset + 4),
                    data.getInt(offset + 8), data.getInt(offset + 12), data.getInt(offset + 16),
                    withLight ? data.getInt(offset + 20) : 0,
                    withLight ? data.getInt(offset + 24) : 0,
                    withLight ? data.getInt(offset + 28) : 0);
        }

        private void write(int index, Cell cell) {
            data.position(index * STRIDE);
            Sum a = cell.biome();
            Sum b = cell.resolved();
            data.putInt(Math.toIntExact(a.known())).putInt(Math.toIntExact(a.r()))
                    .putInt(Math.toIntExact(a.g())).putInt(Math.toIntExact(a.b())).putInt(Math.toIntExact(a.water()));
            data.putInt(Math.toIntExact(b.known())).putInt(Math.toIntExact(b.r()))
                    .putInt(Math.toIntExact(b.g())).putInt(Math.toIntExact(b.b())).putInt(Math.toIntExact(b.water()))
                    .putInt(Math.toIntExact(b.observed())).putInt(Math.toIntExact(b.light())).putInt(b.maxLight());
        }

        private Cell reduce(int index) {
            int child = 4 * index + 1;
            return read(data, child).plus(read(data, child + 1))
                    .plus(read(data, child + 2)).plus(read(data, child + 3));
        }

        public RegionMip(IntFunction<Cell> chunks) {
            for (int chunk = 0; chunk < 1024; chunk++) {
                Cell value = chunks.apply(chunk);
                if (value.resolved().known() != 0) write(index(chunk & 31, chunk >>> 5, CHUNK_LEVEL), value);
            }
            for (int i = (CELLS - 1) / 4 - 1; i >= 0; i--) {
                Cell value = reduce(i);
                if (value.resolved().known() != 0) write(i, value);
            }
        }

        /** Stop at the first unchanged ancestor. A leaf has at most five. */
        public void set(int chunk, Cell value) {
            int index = index(chunk & 31, chunk >>> 5, CHUNK_LEVEL);
            while (!value.equals(read(data, index))) {
                write(index, value);
                if (index == 0) break;
                index = (index - 1) / 4;
                value = reduce(index);
            }
        }
    }

    public static Sum[] overview(byte[] data, IntFunction<Sample> colors) {
        boolean observed = data.length == 384;
        if (!observed && data.length != 256) throw new IllegalArgumentException("Chunk size");
        var sums = new Sum[4];
        for (int quadrant = 0; quadrant < 4; quadrant++) {
            long r = 0;
            long g = 0;
            long b = 0;
            long water = 0;
            long light = 0;
            int maxLight = 0;
            int startX = (quadrant & 1) * 8;
            int startZ = (quadrant >>> 1) * 8;
            for (int z = startZ; z < startZ + 8; z++) {
                for (int x = startX; x < startX + 8; x++) {
                    int i = z * 16 + x;
                    Sample color = Objects.requireNonNull(colors.apply(data[i] & 255));
                    r += LINEAR[color.rgb >>> 16];
                    g += LINEAR[color.rgb >>> 8 & 255];
                    b += LINEAR[color.rgb & 255];
                    if (color.water) water++;
                    int blockLight = observed ? data[256 + i / 2] >>> ((i & 1) * 4) & 15 : 0;
                    light += blockLight;
                    maxLight = Math.max(maxLight, blockLight);
                }
            }
            sums[quadrant] = new Sum(64, r, g, b, water, observed ? 64 : 0, light, maxLight);
        }
        return sums;
    }
}
