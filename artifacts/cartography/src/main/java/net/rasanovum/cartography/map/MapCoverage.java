package net.rasanovum.cartography.map;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.IntSupplier;

public record MapCoverage(int minX, int minZ, int maxX, int maxZ) {
    public static final int MAX_REGIONS = 65536;

    public static MapCoverage of(int minX, int minZ, int maxX, int maxZ) {
        if (minX > maxX || minZ > maxZ) {
            throw new IllegalArgumentException("Invalid map bounds");
        }
        int step = 8;
        int margin = 136; // Include the sampling halo in the authorized bounds.
        return new MapCoverage(
                Math.floorDiv(minX, step) * step - margin,
                Math.floorDiv(minZ, step) * step - margin,
                (Math.floorDiv(maxX, step) + 1) * step - 1 + margin,
                (Math.floorDiv(maxZ, step) + 1) * step - 1 + margin);
    }

    public long chunks() {
        return ((long) (maxX >> 4) - (minX >> 4) + 1) * ((long) (maxZ >> 4) - (minZ >> 4) + 1);
    }

    public long regions() {
        return ((long) (maxX >> 9) - (minX >> 9) + 1) * ((long) (maxZ >> 9) - (minZ >> 9) + 1);
    }

    public boolean intersectsRegion(int regionX, int regionZ) {
        return regionX >= (minX >> 9)
                && regionX <= (maxX >> 9)
                && regionZ >= (minZ >> 9)
                && regionZ <= (maxZ >> 9);
    }

    /** One bit per chunk avoids allocating a ChunkPos for every padded cell. */
    public BitSet chunks(int regionX, int regionZ) {
        BitSet chunks = new BitSet(1024);
        int minChunkX = Math.max(minX >> 4, regionX * 32);
        int maxChunkX = Math.min(maxX >> 4, regionX * 32 + 31);
        int minChunkZ = Math.max(minZ >> 4, regionZ * 32);
        int maxChunkZ = Math.min(maxZ >> 4, regionZ * 32 + 31);
        for (int z = minChunkZ; z <= maxChunkZ; z++) {
            int start = (z & 31) * 32 + (minChunkX & 31);
            if (minChunkX <= maxChunkX) {
                chunks.set(start, start + maxChunkX - minChunkX + 1);
            }
        }
        return chunks;
    }

    public static Set<Long> union(Collection<MapCoverage> coverages) {
        Set<Long> regions = new LinkedHashSet<>();
        enumerate(coverages, (coverage, key) -> regions.add(key), regions::size);
        return regions;
    }

    /** Stage the union locally so a failed limit check queues nothing. */
    static void enumerate(Collection<MapCoverage> coverages, BiConsumer<MapCoverage, Long> addRegion,
                          IntSupplier regionCount) {
        for (MapCoverage coverage : coverages) {
            if (coverage.regions() > MAX_REGIONS) {
                throw new IllegalArgumentException("Map extent exceeds the region inventory budget");
            }
            validateRegionRange(coverage);
            for (int z = coverage.minZ >> 9; z <= coverage.maxZ >> 9; z++) {
                for (int x = coverage.minX >> 9; x <= coverage.maxX >> 9; x++) {
                    addRegion.accept(coverage, MapRegionVersion.key(x, z));
                    if (regionCount.getAsInt() > MAX_REGIONS) {
                        throw new IllegalArgumentException("Dimension exceeds the region inventory budget");
                    }
                }
            }
        }
    }

    private static void validateRegionRange(MapCoverage coverage) {
        int minRegionX = coverage.minX >> 9;
        int maxRegionX = coverage.maxX >> 9;
        int minRegionZ = coverage.minZ >> 9;
        int maxRegionZ = coverage.maxZ >> 9;
        new MapRegionVersion(minRegionX, minRegionZ, 0, 0, false);
        new MapRegionVersion(maxRegionX, maxRegionZ, 0, 0, false);
    }
}
