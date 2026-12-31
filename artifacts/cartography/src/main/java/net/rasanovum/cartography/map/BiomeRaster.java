package net.rasanovum.cartography.map;

import static net.rasanovum.cartography.map.LandDistanceField.MAX_DIST;

public final class BiomeRaster {
    public static final double SUBMERGED_DEPTH_THRESHOLD = -0.03;
    private static final int VORONOI_CELL = 24;
    private static final double INV_8 = 1.0 / 8.0;
    private static final double INV_16 = 1.0 / 16.0;
    private static final double INV_32 = 1.0 / 32.0;
    private static final double INV_64 = 1.0 / 64.0;
    private static final int WATER_COLOR_ID = 12;
    private final BiomePalette palette;
    private Palette materialPalette;
    private long materialRevision = -1;

    public record Palette(int[] biomes, short[][] swatches) {
        int biome(short sample) { return biomes[BiomePalette.idOf(sample)]; }

        int swatch(int id, int x, int z) {
            return swatches[id][(z & 31) * 32 + (x & 31)] & 65535;
        }
    }
    public record Input(int x, int z, int edge, int sampleX, int sampleZ, int sampleEdge,
            int[] samples, Palette palette) {
        Input withSamples(int[] data, Palette materials) {
            return new Input(x, z, edge, sampleX, sampleZ, sampleEdge, data, materials);
        }
    }

    @FunctionalInterface
    public interface Sampler { int sample(int blockX, int blockZ); }

    public BiomeRaster(BiomePalette palette) { this.palette = palette; }

    public Input gpuInput(int x, int z, int edge) {
        return paddedInput(x, z, edge, materialPalette());
    }

    private static Input paddedInput(int x, int z, int edge, Palette materials) {
        return new Input(x, z, edge, (x >> 3) - 8, (z >> 3) - 8, edge / 8 + 17, null, materials);
    }

    public Input prepare(int x, int z, int edge, Sampler sampler) {
        Input input = paddedInput(x, z, edge, null);
        int sampleX = input.sampleX();
        int sampleZ = input.sampleZ();
        int sampleEdge = input.sampleEdge();
        int[] samples = new int[sampleEdge * sampleEdge];
        var nextRow = new java.util.concurrent.atomic.AtomicInteger();
        ServerMaps.runParallel(sampleEdge, () -> {
            int sz;
            while ((sz = nextRow.getAndIncrement()) < sampleEdge) {
                for (int sx = 0; sx < sampleEdge; sx++) {
                    int index = sz * sampleEdge + sx;
                    int id = sampler.sample((sampleX + sx) * 8 + 4, (sampleZ + sz) * 8 + 4);
                    var entry = palette.entry(id & BiomePalette.MAX_ID);
                    if ((id & BiomePalette.SUBMERGED_BIT) == 0 && entry == null) id = 0;
                    samples[index] = id;
                }
            }
        });
        Palette materials = materialPalette();
        prepareCoast(samples, sampleEdge, materials);
        markUniform(samples, sampleEdge);
        return input.withSamples(samples, materials);
    }

    private static void prepareCoast(int[] samples, int sampleEdge, Palette palette) {
        byte[] distances = new byte[samples.length];
        for (int i = 0; i < samples.length; i++) {
            int id = samples[i];
            boolean land = id != 0 && (id & BiomePalette.SUBMERGED_BIT) == 0
                    && id < palette.swatches().length && (palette.biome((short) id) & 0xff00) == 0;
            distances[i] = (byte) (land ? 0 : MAX_DIST);
        }
        LandDistanceField.propagate(distances, sampleEdge, sampleEdge);
        for (int i = 0; i < samples.length; i++) samples[i] |= (distances[i] & 255) << 16;
    }

    private static void markUniform(int[] samples, int sampleEdge) {
        for (int sz = 2; sz < sampleEdge - 1; sz++) {
            for (int sx = 2; sx < sampleEdge - 1; sx++) {
                int index = sz * sampleEdge + sx;
                int first = samples[index - 2 * sampleEdge - 2] & 65535;
                boolean water = (samples[index - 2 * sampleEdge - 2] >>> 16 & 255) != 0;
                boolean uniform = first != 0;
                for (int dz = -2; dz < 2 && uniform; dz++) {
                    for (int dx = -2; dx < 2; dx++) {
                        int at = index + dz * sampleEdge + dx;
                        if ((samples[at] & 65535) != first || water && (samples[at] >>> 16 & 255) != MAX_DIST) {
                            uniform = false;
                            break;
                        }
                    }
                }
                if (uniform) samples[index] |= 1 << 24;
            }
        }
    }

    /** Include the CPU fallback's eight-block coastal padding. */
    public static byte[] renderExact(Input input, short[] exact) {
        int nativeEdge = input.sampleEdge() * 8;
        if (exact.length != nativeEdge * nativeEdge) return null;
        int[] samples = new int[input.sampleEdge() * input.sampleEdge()];
        for (int z = 0; z < input.sampleEdge(); z++) {
            for (int x = 0; x < input.sampleEdge(); x++) {
                samples[z * input.sampleEdge() + x] = exact[(z * 8 + 4) * nativeEdge + x * 8 + 4] & 65535;
            }
        }
        prepareCoast(samples, input.sampleEdge(), input.palette());
        var coast = input.withSamples(samples, input.palette());
        int offsetX = input.x() - input.sampleX() * 8;
        int offsetZ = input.z() - input.sampleZ() * 8;
        byte[] pixels = new byte[input.edge() * input.edge()];
        var nextRow = new java.util.concurrent.atomic.AtomicInteger();
        ServerMaps.runParallel(input.edge(), () -> {
            var sampler = new ColourSampler(coast);
            int z;
            while ((z = nextRow.getAndIncrement()) < input.edge()) {
                for (int x = 0; x < input.edge(); x++) {
                    short id = exact[(offsetZ + z) * nativeEdge + offsetX + x];
                    pixels[z * input.edge() + x] = (byte) sampler.exactColour(id, input.x() + x, input.z() + z);
                }
            }
        });
        return pixels;
    }

    public byte[] cpuChunk(Input input, int chunkX, int chunkZ) {
        byte[] pixels = new byte[256];
        var sampler = new ColourSampler(input);
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                pixels[z * 16 + x] = (byte) sampler.packedColour(chunkX * 16 + x, chunkZ * 16 + z);
            }
        }
        return pixels;
    }

    public static byte[] chunk(Input input, byte[] raster, int chunkX, int chunkZ) {
        int x = chunkX * 16 - input.x();
        int z = chunkZ * 16 - input.z();
        byte[] pixels = new byte[256];
        for (int row = 0; row < 16; row++) {
            System.arraycopy(raster, (z + row) * input.edge() + x, pixels, row * 16, 16);
        }
        return pixels;
    }

    private synchronized Palette materialPalette() {
        long revision = palette.revision();
        int size = palette.size();
        if (materialPalette != null && revision == materialRevision) return materialPalette;
        int[] biomes = new int[256 * 128];
        short[][] swatches = new short[size + 1][];
        for (int id = 1; id <= size; id++) {
            var biome = palette.entry(id);
            if (biome.hasSwatch()) {
                short[] pixels = new short[BiomePalette.SWATCH_PIXELS];
                for (int z = 0; z < 32; z++) {
                    for (int x = 0; x < 32; x++) {
                        int packed = biome.packedSwatchColor(x, z);
                        boolean solid = isSolidFeature(biome, x, z, packed >>> 2, 31);
                        pixels[z * 32 + x] = (short) (packed | (solid ? 255 << 8 : 0));
                    }
                }
                swatches[id] = pixels;
            }
            biomes[id] = (biome.fallbackMapColor() & 255) | (biome.aquatic() ? 255 << 8 : 0);
        }
        materialRevision = revision;
        materialPalette = new Palette(biomes, swatches);
        return materialPalette;
    }

    static final class ColourSampler {
        private final Input input;
        private final Palette palette;
        private int voronoiCellX = Integer.MIN_VALUE;
        private int voronoiCellZ = Integer.MIN_VALUE;
        private final float[] siteX = new float[9];
        private final float[] siteZ = new float[9];
        private final int[] siteHash = new int[9];

        ColourSampler(Input input) {
            this.input = input;
            this.palette = input.palette();
        }

        private int index(int x, int z) {
            return (z - input.sampleZ()) * input.sampleEdge() + x - input.sampleX();
        }

        private short raw(int x, int z) { return (short) input.samples()[index(x, z)]; }

        private int distance(int x, int z) { return input.samples()[index(x, z)] >>> 16 & 255; }

        private short uniform(int x, int z) {
            int sample = input.samples()[index(x, z)];
            return (sample & 1 << 24) != 0 ? (short) sample : 0;
        }

        private boolean water(short sample) {
            return BiomePalette.isSubmerged(sample) || (palette.biome(sample) & 0xff00) != 0;
        }

        int packedColour(int x, int z) {
            short sample = uniform(x >> 3, z >> 3);
            if (sample != 0) {
                int packed = surfaceColour(sample, x, z);
                return (packed >>> 2) == WATER_COLOR_ID ? (WATER_COLOR_ID << 2) | (water(sample) ? 0 : 2) : packed;
            }
            return interpolatedColour(x, z, false);
        }

        int exactColour(short sample, int x, int z) {
            int packed = surfaceColour(sample, x, z);
            if ((packed >>> 2) != WATER_COLOR_ID) return packed;
            if (distance(x >> 3, z >> 3) == MAX_DIST) return WATER_COLOR_ID << 2;
            return interpolatedColour(x, z, true);
        }

        // Interpolate water depth only. Each block already has an exact biome ID.
        private int interpolatedColour(int x, int z, boolean exact) {
            double gx = (x - 4.0 + warp(x, z, 17)) * INV_8;
            double gz = (z - 4.0 + warp(x, z, 71)) * INV_8;
            int cx = (int) Math.floor(gx);
            int cz = (int) Math.floor(gz);
            float fx = (float) (gx - cx);
            float fz = (float) (gz - cz);
            if (!exact) {
                int packed = surfaceColour(blendedSample(x, z, cx, cz, fx, fz), x, z);
                if ((packed >>> 2) != WATER_COLOR_ID) return packed;
            }
            return waterColour(cx, cz, fx, fz, x, z);
        }

        private int surfaceColour(short sample, int x, int z) {
            boolean submerged = BiomePalette.isSubmerged(sample);
            int biome = palette.biome(sample);
            int ground = biome & 255;
            int id = BiomePalette.idOf(sample);
            boolean aquatic = (biome & 0xff00) != 0;
            int packed = submerged
                    ? 48
                    : id < palette.swatches().length && palette.swatches()[id] != null
                            ? sampleMacroCell(id, x, z, ground)
                            : ground;
            if ((packed >>> 2) != WATER_COLOR_ID && sample != 0 && !submerged && !aquatic
                    && (packed >>> 2) == (ground >>> 2) && (packed & 3) == 1) {
                int height = syntheticHeight(x, z);
                int slope = Integer.compare(height, syntheticHeight(x, z - 1));
                packed = (ground & ~3) | (slope + 1);
            }
            return packed;
        }

        private int waterColour(int cx, int cz, float fx, float fz, int x, int z) {
            int d00 = distance(cx, cz);
            int d10 = distance(cx + 1, cz);
            int d01 = distance(cx, cz + 1);
            int d11 = distance(cx + 1, cz + 1);
            if (d00 == MAX_DIST && d10 == MAX_DIST && d01 == MAX_DIST && d11 == MAX_DIST) {
                return 48;
            }
            float w00 = (1 - fx) * (1 - fz);
            float w10 = fx * (1 - fz);
            float w01 = (1 - fx) * fz;
            float w11 = fx * fz;
            short b00 = raw(cx, cz);
            short b10 = raw(cx + 1, cz);
            short b01 = raw(cx, cz + 1);
            short b11 = raw(cx + 1, cz + 1);
            float availableWeight = (b00 != 0 ? w00 : 0) + (b10 != 0 ? w10 : 0)
                    + (b01 != 0 ? w01 : 0) + (b11 != 0 ? w11 : 0);
            float waterWeight = (b00 != 0 && d00 != 0 ? w00 : 0) + (b10 != 0 && d10 != 0 ? w10 : 0)
                    + (b01 != 0 && d01 != 0 ? w01 : 0) + (b11 != 0 && d11 != 0 ? w11 : 0);
            waterWeight = availableWeight > 0 ? waterWeight / availableWeight : 1;
            float distance = d00 * w00 + d10 * w10 + d01 * w01 + d11 * w11;
            double depth = 0.45 * (waterWeight - 0.5) + 0.27 * (distance - 1)
                    + 0.24 * (noise(x, z, INV_32, 421) - 0.5);
            double shade = Math.max(0.0, Math.min(1.0, depth)) + ((x + z) & 1) * 0.15;
            int brightness = shade < 0.3 ? 2 : shade > 0.7 ? 0 : 1;
            return (WATER_COLOR_ID << 2) | brightness;
        }

        private short blendedSample(int x, int z, int cx, int cz, float fx, float fz) {
            short b00 = raw(cx, cz);
            short b10 = raw(cx + 1, cz);
            short b01 = raw(cx, cz + 1);
            short b11 = raw(cx + 1, cz + 1);
            if (b00 == b10 && b00 == b01 && b00 == b11) {
                return b00 != 0 ? b00 : raw(x >> 3, z >> 3);
            }
            float u = smooth(fx);
            float v = smooth(fz);
            float w00 = (1 - u) * (1 - v);
            float w10 = u * (1 - v);
            float w01 = (1 - u) * v;
            float w11 = u * v;
            short best = b00;
            float weight = b00 == 0
                    ? -1
                    : w00 + (b00 == b10 ? w10 : 0) + (b00 == b01 ? w01 : 0)
                            + (b00 == b11 ? w11 + diagonalBias(water(b00), b00, b10, b01) : 0);
            if (b10 != 0 && b10 != b00) {
                float next = w10 + (b10 == b01 ? w01 + diagonalBias(water(b10), b10, b00, b11) : 0)
                        + (b10 == b11 ? w11 : 0);
                if (next > weight) {
                    best = b10;
                    weight = next;
                }
            }
            if (b01 != 0 && b01 != b00 && b01 != b10) {
                float next = w01 + (b01 == b11 ? w11 : 0);
                if (next > weight) {
                    best = b01;
                    weight = next;
                }
            }
            if (b11 != 0 && b11 != b00 && b11 != b10 && b11 != b01 && w11 > weight) {
                best = b11;
            }
            return best;
        }

        private int sampleMacroCell(int id, int x, int z, int ground) {
            int cellX = Math.floorDiv(x, VORONOI_CELL);
            int cellZ = Math.floorDiv(z, VORONOI_CELL);
            if (cellX != voronoiCellX || cellZ != voronoiCellZ) {
                voronoiCellX = cellX;
                voronoiCellZ = cellZ;
                int k = 0;
                for (int dz = -1; dz <= 1; dz++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int hash = hash(cellX + dx, cellZ + dz, 197);
                        siteX[k] = dx * VORONOI_CELL + VORONOI_CELL / 2 + (hash & 255) * (18.0f / 255) - 9;
                        siteZ[k] = dz * VORONOI_CELL + VORONOI_CELL / 2 + ((hash >>> 8) & 255) * (18.0f / 255) - 9;
                        siteHash[k] = hash;
                        k++;
                    }
                }
            }
            int localX = x - cellX * VORONOI_CELL;
            int localZ = z - cellZ * VORONOI_CELL;
            float nearest = Float.POSITIVE_INFINITY;
            float secondNearest = Float.POSITIVE_INFINITY;
            int site = 0;
            int secondSite = 0;
            for (int k = 0; k < 9; k++) {
                float deltaX = localX - siteX[k];
                float deltaZ = localZ - siteZ[k];
                float distance = deltaX * deltaX + deltaZ * deltaZ;
                if (distance < nearest) {
                    secondNearest = nearest;
                    secondSite = site;
                    nearest = distance;
                    site = siteHash[k];
                } else if (distance < secondNearest) {
                    secondNearest = distance;
                    secondSite = siteHash[k];
                }
            }
            int mask = BiomePalette.SWATCH_EDGE - 1;
            int sx = swatchX(site, x, mask);
            int sz = swatchZ(site, z, mask);
            int packed = palette.swatch(id, sx, sz);
            int pixel = packed & 255;
            int groundId = ground >>> 2;
            int flatGround = (ground & ~3) | 1;
            if ((pixel >>> 2) == groundId) {
                if (Math.sqrt(secondNearest) - Math.sqrt(nearest) < 4.5) {
                    int secondX = swatchX(secondSite, x, mask);
                    int secondZ = swatchZ(secondSite, z, mask);
                    int neighbour = palette.swatch(id, secondX, secondZ);
                    int neighbourId = (neighbour & 255) >>> 2;
                    if (neighbourId != groundId && (neighbour & 0xff00) != 0) {
                        return neighbour & 255;
                    }
                }
                if ((pixel & 3) == 0) {
                    int northZ = (sz - 1) & mask;
                    int north = palette.swatch(id, sx, northZ);
                    int northId = (north & 255) >>> 2;
                    if (northId != groundId && (north & 0xff00) == 0
                            && dropScatteredFeature(x, z - 1)) {
                        return flatGround;
                    }
                }
                return pixel;
            }
            if ((packed & 0xff00) == 0 && dropScatteredFeature(x, z)) {
                return flatGround;
            }
            return pixel;
        }
    }

    private static int swatchX(int site, int x, int mask) {
        int offsetX = (site >>> 16) & mask;
        boolean flipX = ((site >>> 26) & 1) != 0;
        return ((flipX ? -x : x) + offsetX) & mask;
    }

    private static int swatchZ(int site, int z, int mask) {
        int offsetZ = (site >>> 21) & mask;
        return (z + offsetZ) & mask;
    }

    private static float diagonalBias(boolean water, short sample, short sideA, short sideB) {
        return water && sample != sideA && sample != sideB ? 0.04f : 0;
    }

    private static float warp(int x, int z, int salt) {
        return 7.0f * (noise(x, z, INV_16, salt) - 0.5f) + 3.0f * (noise(x, z, INV_8, salt + 1) - 0.5f);
    }

    private static boolean isSolidFeature(BiomePalette.Entry biome, int sx, int sz, int featureId, int mask) {
        int northZ = (sz - 1) & mask;
        int southZ = (sz + 1) & mask;
        boolean north = sameFeature(biome, sx, northZ, featureId);
        boolean south = sameFeature(biome, sx, southZ, featureId);
        if (!north && !south) {
            return false;
        }
        int westX = (sx - 1) & mask;
        if (sameFeature(biome, westX, sz, featureId)
                && (north && sameFeature(biome, westX, northZ, featureId)
                        || south && sameFeature(biome, westX, southZ, featureId))) {
            return true;
        }
        int eastX = (sx + 1) & mask;
        return sameFeature(biome, eastX, sz, featureId)
                && (north && sameFeature(biome, eastX, northZ, featureId)
                        || south && sameFeature(biome, eastX, southZ, featureId));
    }

    private static boolean sameFeature(BiomePalette.Entry biome, int sx, int sz, int featureId) {
        return (biome.packedSwatchColor(sx, sz) >>> 2) == featureId;
    }

    private static boolean dropScatteredFeature(int x, int z) {
        float patch = 0.65f * noise(x, z, INV_64, 311) + 0.35f * noise(x, z, INV_32, 313);
        float t = Math.max(0.0f, Math.min(1.0f, (patch - 0.42f) / 0.38f));
        return unitHash(x, z, 317) > smooth(t);
    }

    private static int syntheticHeight(int x, int z) {
        double wx = x + 10.0 * (noise(x, z, INV_32, 411) - 0.5);
        double wz = z + 10.0 * (noise(x, z, INV_32, 413) - 0.5);
        return Math.round(6.5f * noise(wx, wz, INV_64, 401)
                + 3.2f * noise(wx, wz, INV_32, 403)
                + 1.2f * noise(wx, wz, INV_16, 407));
    }

    private static float noise(double x, double z, double invWavelength, int salt) {
        double gx = x * invWavelength;
        double gz = z * invWavelength;
        int cellX = (int) Math.floor(gx);
        int cellZ = (int) Math.floor(gz);
        float fx = smooth((float) (gx - cellX));
        float fz = smooth((float) (gz - cellZ));
        float top = mix(unitHash(cellX, cellZ, salt), unitHash(cellX + 1, cellZ, salt), fx);
        float bottom = mix(unitHash(cellX, cellZ + 1, salt), unitHash(cellX + 1, cellZ + 1, salt), fx);
        return mix(top, bottom, fz);
    }

    static float smooth(float t) {
        return t * t * (3 - 2 * t);
    }

    static float unitHash(int x, int z, int salt) {
        return (hash(x, z, salt) >>> 8) * (1.0f / 0x1000000);
    }

    private static int hash(int x, int z, int salt) {
        int value = x * 0x9e3779b9 + z * 0x632be59b + salt * 0x85157af5;
        value = (value ^ (value >>> 16)) * 0x7feb352d;
        value = (value ^ (value >>> 15)) * 0x846ca68b;
        return value ^ (value >>> 16);
    }

    private static float mix(float a, float b, float t) {
        return a + (b - a) * t;
    }
}
