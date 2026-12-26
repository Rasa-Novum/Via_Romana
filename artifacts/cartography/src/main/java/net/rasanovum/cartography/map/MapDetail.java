package net.rasanovum.cartography.map;

import java.util.BitSet;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public final class MapDetail {
    private static final MapDetail EMPTY = new MapDetail();

    private final Map<Long, BitSet> regions = new LinkedHashMap<>();
    private int minChunkX = Integer.MAX_VALUE;
    private int minChunkZ = Integer.MAX_VALUE;
    private int maxChunkX = Integer.MIN_VALUE;
    private int maxChunkZ = Integer.MIN_VALUE;

    public static MapDetail empty() {
        return EMPTY;
    }

    public boolean isEmpty() {
        return regions.isEmpty();
    }

    public MapDetail addChunk(int chunkX, int chunkZ) {
        if (this == EMPTY) {
            throw new UnsupportedOperationException("Cannot mutate MapDetail.empty()");
        }
        regions.computeIfAbsent(MapRegionVersion.key(chunkX >> 5, chunkZ >> 5), ignored -> new BitSet(1024))
                .set((chunkX & 31) + (chunkZ & 31) * 32);
        if (chunkX < minChunkX) minChunkX = chunkX;
        if (chunkZ < minChunkZ) minChunkZ = chunkZ;
        if (chunkX > maxChunkX) maxChunkX = chunkX;
        if (chunkZ > maxChunkZ) maxChunkZ = chunkZ;
        return this;
    }

    public MapDetail addSquare(int centerChunkX, int centerChunkZ, int chunkRadius) {
        int radius = Math.max(0, chunkRadius);
        for (int z = centerChunkZ - radius; z <= centerChunkZ + radius; z++) {
            for (int x = centerChunkX - radius; x <= centerChunkX + radius; x++) {
                addChunk(x, z);
            }
        }
        return this;
    }

    public MapDetail addAll(MapDetail other) {
        if (this == EMPTY) {
            throw new UnsupportedOperationException("Cannot mutate MapDetail.empty()");
        }
        if (other == null || other.isEmpty()) {
            return this;
        }
        other.regions.forEach((key, bits) ->
                regions.computeIfAbsent(key, ignored -> new BitSet(1024)).or(bits));
        if (other.minChunkX < minChunkX) minChunkX = other.minChunkX;
        if (other.minChunkZ < minChunkZ) minChunkZ = other.minChunkZ;
        if (other.maxChunkX > maxChunkX) maxChunkX = other.maxChunkX;
        if (other.maxChunkZ > maxChunkZ) maxChunkZ = other.maxChunkZ;
        return this;
    }

    public MapCoverage enclosing(MapCoverage base) {
        if (isEmpty()) {
            return base;
        }
        int minX = minChunkX << 4;
        int minZ = minChunkZ << 4;
        int maxX = (maxChunkX << 4) + 15;
        int maxZ = (maxChunkZ << 4) + 15;
        if (base != null) {
            minX = Math.min(minX, base.minX());
            minZ = Math.min(minZ, base.minZ());
            maxX = Math.max(maxX, base.maxX());
            maxZ = Math.max(maxZ, base.maxZ());
        }
        return MapCoverage.of(minX, minZ, maxX, maxZ);
    }

    Map<Long, BitSet> regions() {
        return Collections.unmodifiableMap(regions);
    }
}
