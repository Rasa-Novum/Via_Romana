package net.rasanovum.cartography.map.storage;

import java.io.IOException;
import java.util.*;
import net.rasanovum.cartography.map.MapRegionVersion;
import net.rasanovum.cartography.map.TerrainSampleCodec;
import net.rasanovum.cartography.map.terrain.*;

public final class MapRegion {
    public static final int REGION_SHIFT = 5;
    public static final int REGION_SIZE = 1 << REGION_SHIFT;
    public static final int CHUNKS = REGION_SIZE * REGION_SIZE;
    public static final int MASK_BYTES = CHUNKS / 8;

    public final int x;
    public final int z;
    private final byte[][] biomeChunks = new byte[CHUNKS][];
    private final TerrainPyramid.Sum[][] biomeOverview = new TerrainPyramid.Sum[CHUNKS][];
    private final BitSet generated = new BitSet(CHUNKS);
    private WorldRegion worldRegion = new WorldRegion();
    private long sourceRevision;

    public MapRegion(int x, int z) {
        this.x = x;
        this.z = z;
    }

    public static int index(int chunkX, int chunkZ) {
        return (chunkX & 31) + (chunkZ & 31) * 32;
    }

    /** Full-resolution packed biome chunks. Ordinary generation never replaces a saved chunk. */
    public boolean setBiomeChunk(int chunkX, int chunkZ, byte[] pixels) {
        return setBiomeChunk(chunkX, chunkZ, pixels, false);
    }

    public boolean setBiomeChunk(int chunkX, int chunkZ, byte[] pixels, boolean replace) {
        int index = index(chunkX, chunkZ);
        if (pixels == null) return false;
        if (pixels.length != TerrainSampleCodec.CHUNK_COLOR_BYTES) throw new IllegalArgumentException("Invalid biome raster");
        if (generated.get(index) && (!replace || Arrays.equals(biomeChunks[index], pixels))) return false;
        biomeChunks[index] = pixels.clone();
        biomeOverview[index] = null;
        generated.set(index);
        sourceRevision = WorldRegion.advance(sourceRevision);
        return true;
    }

    byte[] biomeChunk(int chunk) { return biomeChunks[chunk]; }

    public byte[] getBiomeChunk(int chunkX, int chunkZ) {
        byte[] pixels = biomeChunk(index(chunkX, chunkZ));
        return pixels == null ? null : pixels.clone();
    }

    TerrainPyramid.Sum biomeCell(int chunk, int quadrant) {
        byte[] pixels = biomeChunks[chunk];
        if (pixels == null) return TerrainPyramid.Sum.EMPTY;
        var sums = biomeOverview[chunk];
        if (sums == null) biomeOverview[chunk] = sums = TerrainPyramid.overview(pixels, PackedMapColor::sample);
        return sums[quadrant];
    }

    public boolean setWorldChunk(int chunkX, int chunkZ, byte[] pixels) {
        return worldRegion.set(index(chunkX, chunkZ), pixels);
    }

    public byte[] getWorldChunk(int chunkX, int chunkZ) {
        byte[] pixels = worldRegion.chunk(index(chunkX, chunkZ));
        return pixels == null ? null : pixels.clone();
    }

    public boolean hasBiomeChunk(int index) {
        return generated.get(index);
    }

    public boolean hasWorldChunk(int index) {
        return worldRegion.has(index);
    }

    public long sourceRevision() {
        return sourceRevision;
    }

    public long terrainRevision() {
        return worldRegion.empty() ? 0 : worldRegion.revision();
    }

    /** Keep coverage and IDs between jobs, then decode chunks on demand. */
    public Index index() {
        return new Index(sourceRevision(), terrainRevision(), (BitSet) generated.clone(), worldRegion.coverage());
    }

    public record Index(long source, long terrain, BitSet generated, BitSet charted) {
        public MapRegionVersion version(int x, int z) {
            return new MapRegionVersion(x, z, terrain, source, generated.cardinality() == CHUNKS);
        }
    }

    byte[] encodeBiomeRegion() throws IOException {
        return sourceRevision == 0
                ? null
                : TerrainSectionCodec.encodeSparse(sourceRevision, generated,
                        MASK_BYTES, 0, TerrainSampleCodec.CHUNK_COLOR_BYTES, null,
                        (output, chunk) -> output.put(biomeChunks[chunk]));
    }

    WorldRegion worldRegion() {
        return worldRegion;
    }

    void retainSections(boolean source, boolean terrain) {
        if (!source) {
            sourceRevision = 0;
            generated.clear();
            Arrays.fill(biomeChunks, null);
            Arrays.fill(biomeOverview, null);
        }
        if (!terrain) worldRegion = new WorldRegion();
    }

    static MapRegion fromSections(int x, int z, byte[] encodedBiome, WorldRegion worldRegion) throws IOException {
        var region = new MapRegion(x, z);
        if (encodedBiome != null) {
            region.sourceRevision = TerrainSectionCodec.revision(encodedBiome);
            var sparse = TerrainSectionCodec.decodeSparse(encodedBiome, MASK_BYTES, 0, TerrainSampleCodec.CHUNK_COLOR_BYTES);
            region.generated.or(sparse.coverage());
            if (region.generated.isEmpty()) throw new IOException("Missing generated coverage");
            for (int chunk = region.generated.nextSetBit(0); chunk >= 0; chunk = region.generated.nextSetBit(chunk + 1)) {
                region.biomeChunks[chunk] = new byte[TerrainSampleCodec.CHUNK_COLOR_BYTES];
                sparse.input().get(region.biomeChunks[chunk]);
            }
        }
        region.worldRegion = worldRegion;
        return region;
    }

}
