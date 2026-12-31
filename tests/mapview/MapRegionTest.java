import java.io.*;
import java.nio.file.*;
import java.util.*;
import net.rasanovum.cartography.map.MapRegionVersion;
import net.rasanovum.cartography.map.TerrainSampleCodec;
import net.rasanovum.cartography.map.storage.MapRegion;
import net.rasanovum.cartography.map.storage.TerrainServerStore;

/** Actual source and derivative files: independent identities, recovery, crash ordering and reader ownership. */
public final class MapRegionTest {
    public static void main(String[] args) throws Exception {
        try (var batch = new TerrainServerStore(Files.createTempDirectory("terrain-batch-rollback-"))) {
            var first = new MapRegion(0, 0);
            first.setBiomeChunk(0, 0, new byte[256]);
            try {
                batch.saveSources(List.of(first, new MapRegion(100000, 0)));
                throw new AssertionError("Invalid batch accepted");
            } catch (IllegalArgumentException expected) {
                assert batch.loadIndex(10).isEmpty() : "Failed batch left its first region readable";
            }
            var second = new MapRegion(1, 0);
            second.setBiomeChunk(32, 0, new byte[256]);
            assert batch.saveSources(List.of(second)).commits() == 1;
            assert batch.loadIndex(10).keySet().equals(Set.of(MapRegionVersion.key(1, 0)))
                    : "A later commit accidentally persisted a failed batch";
            assert batch.saveSources(List.of(second)).commits() == 0;
        }
        MapRegion coarse = new MapRegion(0, 0);
        assert coarse.setBiomeChunk(0, 0, new byte[256], true);
        long coarseRevision = coarse.sourceRevision();
        assert !coarse.setBiomeChunk(0, 0, new byte[256], true) && coarse.sourceRevision() == coarseRevision
                : "Identical coarse reprofile must not advance the revision";
        assert coarse.setBiomeChunk(0, 0, raster(48, 49, 50, 51), true) && coarse.sourceRevision() == coarseRevision + 1;
        Path directory = Files.createTempDirectory(Path.of("."), "region-persistence-");
        TerrainServerStore store = new TerrainServerStore(directory);
        MapRegion region = new MapRegion(-1, 2);
        assert region.setBiomeChunk(-32, 64, raster(48, 49, 50, 51));
        assert region.setBiomeChunk(-31, 64, new byte[256]);
        assert region.hasBiomeChunk(1) : "Unknown biome coverage is generated coverage";
        long biomeRevision = region.sourceRevision();
        assert !region.setBiomeChunk(-32, 64, raster(52, 52, 52, 52)) : "Generated biome must be immutable";
        assert region.sourceRevision() == biomeRevision;
        byte[] originalChunk = chartedChunk(40);
        TerrainSampleCodec.setNibble(originalChunk, TerrainSampleCodec.CHUNK_COLOR_BYTES, 0, 11);
        TerrainSampleCodec.setNibble(originalChunk, TerrainSampleCodec.CHUNK_COLOR_BYTES, 1, 14);
        region.setWorldChunk(-32, 64, originalChunk);
        long worldRevision = region.terrainRevision();
        store.saveSources(List.of(region));
        byte[] source = store.readSection(-1, 2, 0, biomeRevision);
        byte[] worldOverview = store.readSection(-1, 2, 1, worldRevision);
        byte[] worldGroup = store.readSection(-1, 2, 2, worldRevision);
        assert source != null && worldOverview != null && worldGroup != null;
        assert store.readSection(-1, 2, 3, worldRevision) == null;
        region = store.readOrCreate(-1, 2);
        assert region.hasBiomeChunk(1) && region.sourceRevision() == biomeRevision;
        assert Arrays.equals(region.getBiomeChunk(-32, 64), raster(48, 49, 50, 51));
        assert Arrays.equals(region.getWorldChunk(-32, 64), originalChunk);
        var index = store.loadIndex(1);
        assert index.keySet().equals(Set.of(MapRegionVersion.key(-1, 2)));
        region.setWorldChunk(-32, 64, chartedChunk(80));
        long crashWorldRevision = region.terrainRevision();
        store.saveSources(List.of(region));
        assert Arrays.equals(store.readSection(-1, 2, 0, biomeRevision), source);
        assert store.readSection(-1, 2, 1, worldRevision) == null;
        assert store.readSection(-1, 2, 2, worldRevision) == null;
        assert !Arrays.equals(store.readSection(-1, 2, 1, crashWorldRevision), worldOverview);
        assert !Arrays.equals(store.readSection(-1, 2, 2, crashWorldRevision), worldGroup);
        store.close();
        store = new TerrainServerStore(directory);
        region = store.readOrCreate(-1, 2);
        assert region.terrainRevision() == crashWorldRevision;
        assert region.getWorldChunk(-32, 64)[0] == 80;

        // A rejected source install must preserve the previous complete record.
        store.close();
        region.setWorldChunk(-32, 64, chartedChunk(100));
        try {
            store.saveSources(List.of(region));
            throw new AssertionError("Closed store accepted a source overwrite");
        } catch (IOException expected) {
        }
        store = new TerrainServerStore(directory);
        assert store.readOrCreate(-1, 2).getWorldChunk(-32, 64)[0] == 80;
        store.close();
        System.out.println(
                "MapRegionTest passed: durable sources, immutable biome, empty coverage, section identities, atomic replacement, reopen");
    }

    private static byte[] chartedChunk(int color) {
        byte[] chunk = new byte[TerrainSampleCodec.CHUNK_BYTES];
        Arrays.fill(chunk, 0, TerrainSampleCodec.CHUNK_COLOR_BYTES, (byte) color);
        return chunk;
    }

    private static byte[] raster(int... quadrants) {
        byte[] pixels = new byte[256];
        for (int z = 0; z < 16; z++)
            for (int x = 0; x < 16; x++)
                pixels[z * 16 + x] = (byte) quadrants[(z / 8) * 2 + x / 8];
        return pixels;
    }
}
