package net.rasanovum.cartography.map;

import java.io.IOException;
import java.util.function.BooleanSupplier;
import java.util.concurrent.CancellationException;
import net.rasanovum.cartography.map.storage.TerrainProjection;
import net.rasanovum.cartography.map.terrain.*;
import net.rasanovum.cartography.map.terrain.TerrainPyramid.*;

public final class TerrainTileStage {
    private static final int MIXED_FAMILY = 257;
    private static final int[] EMPTY_PLANE = new int[TerrainTile.STORED_EDGE * TerrainTile.STORED_EDGE];
    private static final int[] SRGB = new int[TerrainPyramid.LINEAR_MAX + 1];
    static {
        for (int i = 0; i < SRGB.length; i++) {
            double linear = i / (double) TerrainPyramid.LINEAR_MAX;
            SRGB[i] = (int) Math.round(255 * (linear <= .0031308
                    ? linear * 12.92
                    : 1.055 * Math.pow(linear, 1 / 2.4) - .055));
        }
    }

    private final TerrainProjection projection;
    public TerrainTileStage(TerrainProjection projection) {
        this.projection = projection;
    }

    public TerrainTile.Pixels prepare(TerrainTile.Key key, BooleanSupplier current) throws IOException {
        int edge = TerrainTile.STORED_EDGE;
        int step = key.step();
        int gutter = TerrainTile.GUTTER;
        int x0 = Math.toIntExact(key.originX() - (long) gutter * step);
        int z0 = Math.toIntExact(key.originZ() - (long) gutter * step);
        CellGrid cells = new CellGrid(projection, x0, z0, edge, step,
                Math.max(TerrainPyramid.NATIVE_LEVEL, key.level()), current);
        if (!cells.populated(key)) {
            return new TerrainTile.Pixels(key, EMPTY_PLANE, EMPTY_PLANE, EMPTY_PLANE,
                    key.level() <= 4 ? EMPTY_PLANE : null, false);
        }
        int[] biome = new int[edge * edge];
        int[] resolved = new int[edge * edge];
        int[] fields = new int[edge * edge];
        int[] transition = key.level() <= 4 ? new int[edge * edge] : null;
        FieldGrid water = key.level() < 6
                ? new FieldGrid(projection, x0, z0, edge, step, 6, TerrainTileStage::waterFields, false, current)
                : null;
        FieldGrid worldCoverage = null;
        boolean hasWorld = false;
        long area = (long) step * step;
        for (int z = 0; z < edge; z++) {
            if ((z & 7) == 0 && !current.getAsBoolean()) throw new CancellationException();
            int worldZ = z0 + z * step;
            for (int x = 0; x < edge; x++) {
                int worldX = x0 + x * step;
                int index = z * edge + x;
                Cell cell = cells.get(worldX, worldZ);
                if (cell.resolved().known() == 0) continue;
                Sum biomeSum = cell.biome();
                Sum resolvedSum = cell.resolved();
                biome[index] = color(biomeSum, area);
                resolved[index] = resolvedSum.observed() == 0 ? biome[index] : color(resolvedSum, area);
                if (transition != null) {
                    if (resolvedSum.observed() == resolvedSum.known() && biomeSum.known() != 0) {
                        if (worldCoverage == null) {
                            worldCoverage = new FieldGrid(projection, x0, z0, edge, step, 4,
                                    sample -> fraction(sample.resolved().observed(), 256), true, current);
                        }
                        transition[index] = feather(worldCoverage, worldX, worldZ, step);
                    } else if (resolvedSum.observed() != 0) {
                        transition[index] = 255;
                    }
                }
                int waterFields = water == null ? waterFields(cell) : water.sample(worldX, worldZ, step);
                fields[index] = waterFields | (int) Math.round(resolvedSum.displayedLight() * 17) << 16
                        | fraction(resolvedSum.observed(), resolvedSum.known()) << 24;
                if (x >= gutter && z >= gutter && x < edge - gutter && z < edge - gutter) {
                    hasWorld |= resolvedSum.observed() != 0;
                }
            }
        }
        TerrainTile.Metadata metadata = null;
        if (transition != null) {
            if (hasWorld) cells.prepareDescriptors();
            int size = edge + 4;
            int rx0 = x0 - 2 * step;
            int rz0 = z0 - 2 * step;
            int[] biomeFine = key.level() <= 2
                    ? reduceNative(projection, rx0, rz0, size, step,
                            false, biome, null, null, current)
                    : null;
            if (hasWorld) {
                int[] worldFine = key.level() <= 2
                        ? reduceNative(projection, rx0, rz0, size, step,
                                true, resolved, fields, biome, current)
                        : null;
                for (int z = 0; z < edge; z++) {
                    if ((z & 7) == 0 && !current.getAsBoolean()) throw new CancellationException();
                    for (int x = 0; x < edge; x++) {
                        int index = z * edge + x;
                        if (fields[index] >>> 24 == 0) resolved[index] = biome[index];
                        transition[index] = transition(cells, worldFine, biomeFine, size,
                                x0, z0, x, z, step, transition[index]);
                    }
                }
                if (worldFine != null) {
                    metadata = TerrainTile.metadata(key, resolved, fields, transition, index -> {
                        int sample = worldFine[(index / edge + 2) * size + index % edge + 2];
                        return count(sample) == 0 ? (fields[index] >>> 16 & 255) / 17f : light(sample);
                    });
                }
            } else {
                // Biome-only tiles have no separate world layer in the atlas.
                System.arraycopy(biome, 0, resolved, 0, resolved.length);
            }
        }
        return new TerrainTile.Pixels(key, biome, resolved, fields, transition, true, metadata);
    }

    // Pack the first ID plus one (257 for mixed families), coverage counts and light statistics.
    private static int[] reduceNative(TerrainProjection projection, int rx0, int rz0, int size, int step, boolean world, int[] colors, int[] fields, int[] biome, BooleanSupplier current) throws IOException {
        int fineEdge = size * step;
        int cx0 = rx0 >> 4;
        int cz0 = rz0 >> 4;
        int cw = ((rx0 + fineEdge - 1) >> 4) - cx0 + 1;
        int ch = ((rz0 + fineEdge - 1) >> 4) - cz0 + 1;
        byte[][] chunks = projection.chunkGrid(cx0, cz0, cw, ch, world, current);
        if (chunks == null) return null;
        int[] summaries = new int[size * size];
        int edge = size - 4;
        for (int z = 0; z < size; z++) {
            if ((z & 7) == 0 && !current.getAsBoolean()) throw new CancellationException();
            int bz = rz0 + z * step;
            int row = ((bz >> 4) - cz0) * cw - cx0;
            int lz = bz & 15;
            for (int x = 0; x < size; x++) {
                int bx = rx0 + x * step;
                byte[] chunk = chunks[row + (bx >> 4)];
                if (chunk == null) continue;
                int lx = bx & 15;
                int count = 0;
                int water = 0;
                int family = 0;
                int firstId = 0;
                long r = 0;
                long g = 0;
                long b = 0;
                int maxLight = 0;
                int totalLight = 0;
                for (int dz = 0; dz < step; dz++) {
                    int base = (lz + dz) * 16 + lx;
                    for (int dx = 0; dx < step; dx++) {
                        int idx = base + dx;
                        int id = chunk[idx] & 255;
                        if (count == 0) {
                            firstId = id;
                            family = id + 1;
                        } else if (family != MIXED_FAMILY && (family - 1) >>> 2 != id >>> 2) {
                            family = MIXED_FAMILY;
                        }
                        count++;
                        Sample sample = PackedMapColor.sample(id);
                        if (sample.water()) water++;
                        r += TerrainPyramid.linear(sample.rgb() >>> 16);
                        g += TerrainPyramid.linear(sample.rgb() >>> 8 & 255);
                        b += TerrainPyramid.linear(sample.rgb() & 255);
                        if (world) {
                            int value = chunk[256 + idx / 2] >>> ((idx & 1) * 4) & 15;
                            if (value > maxLight) maxLight = value;
                            totalLight += value;
                        }
                    }
                }
                int summary = family | count << 9 | water << 14 | maxLight << 19 | totalLight << 23;
                summaries[z * size + x] = summary;
                if (x < 2 || z < 2 || x >= size - 2 || z >= size - 2) continue;
                int index = (z - 2) * edge + x - 2;
                int rgb;
                if (count == 1) {
                    int color = PackedMapColor.rgb(firstId);
                    rgb = color >>> 16 | color & 0xff00 | (color & 255) << 16;
                } else {
                    rgb = packedColor(r, g, b, count);
                }
                if (fields == null) {
                    colors[index] = rgb | colors[index] & 0xff000000;
                } else {
                    colors[index] = fields[index] >>> 24 == 0 ? biome[index] : rgb | 0xff000000;
                    fields[index] = fields[index] & 0xffff | unorm(light(summary) / 15f) << 16 | 0xff000000;
                }
            }
        }
        return summaries;
    }

    private static int count(int sample) { return sample >>> 9 & 31; }
    private static int water(int sample) { return sample >>> 14 & 31; }
    private static int packedId(int sample) {
        int family = sample & 511;
        return family == 0 || family == MIXED_FAMILY ? -1 : family - 1;
    }
    private static float light(int sample) {
        return .25f * (sample >>> 19 & 15) + .75f * (sample >>> 23 & 255) / count(sample);
    }

    private static int nativeSample(int[] raster, int size, int x, int z) {
        return raster == null ? 0 : raster[(z + 2) * size + x + 2];
    }

    private static boolean isWater(int sample, int fallback) {
        return count(sample) == 0 ? fallback > 127 : water(sample) * 2 > count(sample);
    }

    private static float waterDepth(int sample, int fallback) {
        if (count(sample) == 0) return fallback / 255f;
        int id = packedId(sample);
        if (id < 0) return water(sample) / (float) count(sample);
        if (id >>> 2 != 12) return 0;
        return switch (id & 3) {
            case 1 -> .925f;
            case 2 -> .85f;
            default -> 1f;
        };
    }

    private static int transition(CellGrid cells, int[] world, int[] biome, int size, int x0, int z0, int x, int z, int step, int feather) {
        int worldX = x0 + x * step;
        int worldZ = z0 + z * step;
        int descriptor = cells.descriptor(worldX, worldZ);
        int flags = descriptor >>> 24 & 3;
        if (flags != 3) return (flags & 2) != 0 ? 255 : 0;
        int worldSample = nativeSample(world, size, x, z);
        int biomeSample = nativeSample(biome, size, x, z);
        int biomeId = packedId(biomeSample);
        boolean worldWater = isWater(worldSample, descriptor >>> 16 & 255);
        boolean biomeWater = isWater(biomeSample, descriptor & 255);
        if (worldWater == biomeWater) {
            int worldId = packedId(worldSample);
            if (worldWater || biomeId >= 0 && worldId >= 0 && biomeId >>> 2 == worldId >>> 2) return feather;
            float threshold = .06f + .88f * (.60f * blendNoise(worldX, worldZ, step, 32, 531)
                    + .40f * blendNoise(worldX, worldZ, step, 16, 533));
            return feather | unorm(threshold) << 8;
        }
        float worldWeight = 0;
        float biomeWeight = 0;
        float worldSum = 0;
        float biomeSum = 0;
        int stride = step == 1 ? 2 : 1;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                float weight = dx == 0 && dz == 0 ? 2f : dx == 0 || dz == 0 ? 1f : .75f;
                int tx = x + dx * stride;
                int tz = z + dz * stride;
                int d = cells.descriptor(x0 + tx * step, z0 + tz * step);
                if ((d >>> 24 & 2) != 0) {
                    worldSum += weight * waterDepth(nativeSample(world, size, tx, tz), d >>> 16 & 255);
                    worldWeight += weight;
                }
                if ((d >>> 24 & 1) != 0) {
                    biomeSum += weight * waterDepth(nativeSample(biome, size, tx, tz), d & 255);
                    biomeWeight += weight;
                }
            }
        }
        float biomeField = biomeWeight > 0 ? biomeSum / biomeWeight : biomeWater ? 1f : 0f;
        float worldField = worldWeight > 0 ? worldSum / worldWeight : biomeField;
        int mode = worldWater ? 253 : biomeId >= 0 && (biomeId & 3) == 0 ? 255 : 254;
        return feather | mode << 8 | unorm(worldField) << 16 | unorm(biomeField) << 24;
    }

    private static float blendNoise(int x, int z, int step, int wavelength, int salt) {
        int cx = Math.floorDiv(x, wavelength);
        int cz = Math.floorDiv(z, wavelength);
        float fx = (Math.floorMod(x, wavelength) + step * .5f) / wavelength;
        float fz = (Math.floorMod(z, wavelength) + step * .5f) / wavelength;
        cx += (int) fx;
        cz += (int) fz;
        fx = BiomeRaster.smooth(fx - (int) fx);
        fz = BiomeRaster.smooth(fz - (int) fz);
        return mix(mix(BiomeRaster.unitHash(cx, cz, salt), BiomeRaster.unitHash(cx + 1, cz, salt), fx),
                mix(BiomeRaster.unitHash(cx, cz + 1, salt), BiomeRaster.unitHash(cx + 1, cz + 1, salt), fx), fz);
    }

    private static int unorm(float value) { return (int) Math.rint(value * 255f); }

    private static float mix(float a, float b, float t) { return a * (1f - t) + b * t; }

    private static final class CellGrid {
        private final int x0;
        private final int z0;
        private final int width;
        private final int level;
        private final Cell[] cells;
        private int[] descriptors;

        CellGrid(TerrainProjection projection, int x, int z, int edge, int step, int level, BooleanSupplier current) throws IOException {
            this.level = level;
            x0 = (x - 2 * step) >> level;
            z0 = (z - 2 * step) >> level;
            width = ((x + (edge + 1) * step) >> level) - x0 + 1;
            int height = ((z + (edge + 1) * step) >> level) - z0 + 1;
            cells = projection.cellGrid(x0, z0, width, height, level, current);
        }

        private int index(int x, int z) {
            return ((z >> level) - z0) * width + (x >> level) - x0;
        }

        Cell get(int x, int z) {
            Cell cell = cells[index(x, z)];
            return cell == null ? Cell.EMPTY : cell;
        }

        boolean populated(TerrainTile.Key key) {
            int first = index((int) key.originX(), (int) key.originZ());
            int edge = (int) (key.span() >> level);
            for (int z = 0; z < edge; z++) {
                for (int x = 0; x < edge; x++) {
                    Cell cell = cells[first + z * width + x];
                    if (cell != null && cell.resolved().known() != 0) return true;
                }
            }
            return false;
        }

        void prepareDescriptors() {
            descriptors = new int[cells.length];
            for (int i = 0; i < cells.length; i++) {
                if (cells[i] != null) descriptors[i] = TerrainTileStage.descriptor(cells[i]);
            }
        }

        int descriptor(int x, int z) { return descriptors[index(x, z)]; }
    }

    private static int descriptor(Cell cell) {
        Sum biome = cell.biome();
        Sum resolved = cell.resolved();
        int flags = (biome.known() > 0 ? 1 : 0) | (resolved.observed() == resolved.known() && resolved.known() > 0 ? 2 : 0);
        return fraction(biome.water(), biome.known()) | fraction(resolved.water(), resolved.known()) << 16 | flags << 24;
    }

    private static int waterFields(Cell cell) {
        return fraction(cell.resolved().water(), cell.resolved().known())
                | fraction(cell.biome().water(), cell.biome().known()) << 8;
    }

    private static int feather(FieldGrid coverage, int x, int z, int step) {
        double t = Math.max(0, Math.min(1, 2 * (coverage.sample(x, z, step) & 255) / 255.0 - 1));
        return (int) Math.round(255 * t * t * (3 - 2 * t));
    }

    /** Anchor both transitions to the same world grid so they stay aligned while panning. */
    private static final class FieldGrid {
        private final int minX;
        private final int minZ;
        private final int width;
        private final int[] values;
        private final int spacing;
        private final int scale;

        FieldGrid(TerrainProjection projection, int x0, int z0, int edge, int step, int level, java.util.function.ToIntFunction<Cell> field, boolean blur, BooleanSupplier current) throws IOException {
            spacing = 1 << level;
            scale = spacing * 2;
            minX = Math.floorDiv(2 * x0 + step - spacing, scale);
            minZ = Math.floorDiv(2 * z0 + step - spacing, scale);
            int maxX = Math.floorDiv(2 * (x0 + (edge - 1) * step) + step - spacing, scale) + 1;
            int maxZ = Math.floorDiv(2 * (z0 + (edge - 1) * step) + step - spacing, scale) + 1;
            width = maxX - minX + 1;
            int height = maxZ - minZ + 1;
            int pad = blur ? 2 : 0;
            int rawWidth = width + 2 * pad;
            int rawHeight = height + 2 * pad;
            Cell[] cells = projection.cellGrid(minX - pad, minZ - pad, rawWidth, rawHeight, level, current);
            int[] raw = new int[rawWidth * rawHeight];
            for (int i = 0; i < cells.length; i++) {
                if (cells[i] != null) raw[i] = field.applyAsInt(cells[i]);
            }
            if (!blur) {
                values = raw;
                return;
            }
            // The separable [1, 4, 6, 4, 1] / 16 kernel feathers about 32 blocks inward.
            int[] horiz = new int[width * rawHeight];
            for (int z = 0; z < rawHeight; z++) {
                int srcRow = z * rawWidth;
                int dstRow = z * width;
                for (int x = 0; x < width; x++) {
                    int s = srcRow + x + pad;
                    int sum = raw[s - 2] + 4 * raw[s - 1] + 6 * raw[s] + 4 * raw[s + 1] + raw[s + 2];
                    horiz[dstRow + x] = (sum + 8) >>> 4;
                }
            }
            values = new int[width * height];
            for (int z = 0; z < height; z++) {
                int dstRow = z * width;
                int r0 = z * width;
                int r1 = (z + 1) * width;
                int r2 = (z + 2) * width;
                int r3 = (z + 3) * width;
                int r4 = (z + 4) * width;
                for (int x = 0; x < width; x++) {
                    int sum = horiz[r0 + x] + 4 * horiz[r1 + x] + 6 * horiz[r2 + x]
                            + 4 * horiz[r3 + x] + horiz[r4 + x];
                    values[dstRow + x] = (sum + 8) >>> 4;
                }
            }
        }

        int sample(int worldX, int worldZ, int step) {
            int x = 2 * worldX + step - spacing;
            int z = 2 * worldZ + step - spacing;
            int i = (Math.floorDiv(z, scale) - minZ) * width + Math.floorDiv(x, scale) - minX;
            int fx = Math.floorMod(x, scale);
            int fz = Math.floorMod(z, scale);
            int a = values[i];
            int b = values[i + 1];
            int c = values[i + width];
            int d = values[i + width + 1];
            return blend(a, b, c, d, fx, fz, 0) | blend(a, b, c, d, fx, fz, 8) << 8;
        }

        private int blend(int a, int b, int c, int d, int fx, int fz, int shift) {
            int top = (a >> shift & 255) * (scale - fx) + (b >> shift & 255) * fx;
            int bottom = (c >> shift & 255) * (scale - fx) + (d >> shift & 255) * fx;
            return (int) Math.round((top * (scale - fz) + bottom * fz) / (double) (scale * scale));
        }
    }

    private static int fraction(long value, long total) {
        return total == 0 ? 0 : (int) Math.min(255, Math.round(value * 255.0 / total));
    }

    private static int color(Sum sum, long area) {
        if (sum.known() == 0) return 0;
        int coverage = Math.max(1, fraction(sum.known(), area));
        return packedColor(sum.r(), sum.g(), sum.b(), sum.known()) | coverage << 24;
    }

    private static int packedColor(long red, long green, long blue, long known) {
        return srgb(red, known) | srgb(green, known) << 8 | srgb(blue, known) << 16;
    }

    private static int srgb(long sum, long known) {
        return SRGB[(int) ((sum + known / 2) / known)];
    }
}
