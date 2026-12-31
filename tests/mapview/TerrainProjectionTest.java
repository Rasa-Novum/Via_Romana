package net.rasanovum.cartography.map.storage;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import net.rasanovum.cartography.map.MapRegionVersion;
import net.rasanovum.cartography.map.terrain.*;

final class TerrainProjectionTest {
    static byte[] chunk(int packed) {
        byte[] data = new byte[384];
        Arrays.fill(data, 0, 256, (byte) packed);
        return data;
    }

    static Map<Long, MapRegionVersion> manifest(MapRegion region) {
        return Map.of(MapRegionVersion.key(region.x, region.z), region.index().version(region.x, region.z));
    }

    public static void main(String[] args) throws IOException {
        Path dir = Files.createTempDirectory("terrain-projection-");
        Path file = dir.resolve("cache.mv");
        UUID world = UUID.randomUUID();
        var region = new MapRegion(-1, 2);
        region.setBiomeChunk(-32, 64, raster(1, 2, 3, 4));
        region.setWorldChunk(-32, 64, chunk(40));
        var root = new TerrainPyramid.Key(-1, 2, 9);
        try (var client = new TerrainProjection(file, world, 1, 8L * TerrainPyramid.RegionMip.DECODED_BYTES)) {
            client.authorize(1, manifest(region), true);
            assert cell(client, root).resolved().known() == 0;
            assert !client.acceptRegionSection(1, 3, 4, region.encodeBiomeRegion(), false);
            assert !client.acceptRegionSection(0, -1, 2, region.encodeBiomeRegion(), false);
            assert !client.acceptWorldGroup(1, -1, 2, 0, region.worldRegion().encodeGroup(0));
            assert client.acceptRegionSection(1, -1, 2, region.encodeBiomeRegion(), false);
            assert cell(client, root).biome().known() == 256;
            assert client.acceptRegionSection(1, -1, 2, region.worldRegion().encodeOverview(), true);
            assert cell(client, root).resolved().known() == 256;
            assert cell(client, root).resolved().observed() == 256;
            verifyBulkReads(client, region);
            assert client.acceptWorldGroup(1, -1, 2, 0, region.worldRegion().encodeGroup(0));
            byte[] stale = region.worldRegion().encodeGroup(0);
            region.setWorldChunk(-32, 64, chunk(60));
            var old = cell(client, root);
            client.authorize(1, manifest(region), false);
            assert cell(client, root).equals(old);
            assert !client.acceptWorldGroup(1, -1, 2, 0, stale);
            assert client.acceptRegionSection(1, -1, 2, region.worldRegion().encodeOverview(), true);
            assert !client.acceptWorldGroup(1, -1, 2, 0, stale);
            assert !cell(client, root).equals(old);
            client.authorize(1, Map.of(), false);
            assert cell(client, root).resolved().known() == 0;
        }
        try (var client = new TerrainProjection(file, world, 1, 8L * TerrainPyramid.RegionMip.DECODED_BYTES)) {
            client.authorize(2, manifest(region), true);
            assert cell(client, root).resolved().observed() == 256;
            // A reset may change world coverage while preserving the cached biome coverage.
            region.setWorldChunk(-32, 64, chunk(80));
            client.authorize(3, manifest(region), true);
            assert cell(client, root).resolved().observed() == 0;
            region.setBiomeChunk(-32, 64, raster(5, 6, 7, 8), true);
            client.authorize(3, manifest(region), false);
            assert client.acceptRegionSection(3, -1, 2, region.encodeBiomeRegion(), false);
            assert cell(client, root).resolved().observed() == 0 : "A later biome update revived stale world coverage";
            assert client.acceptRegionSection(3, -1, 2, region.worldRegion().encodeOverview(), true);
            assert cell(client, root).resolved().observed() == 256;
            var current = region.index().version(region.x, region.z);
            var different = new MapRegionVersion(current.x(), current.z(), current.terrain() + 1, current.source() + 1, false);
            client.authorize(4, Map.of(different.key(), different), true);
            assert cell(client, root).resolved().known() == 0 : "An unmatched epoch retained stale aggregate coverage";
            client.authorize(5, manifest(region), true);
            assert cell(client, root).resolved().observed() == 256 : "Exact cached coverage failed to reopen";
        }
        // A derived revision rebuild keeps canonical packed colors and world coverage unchanged.
        try (var client = new TerrainProjection(file, world, 2,
                8L * TerrainPyramid.RegionMip.DECODED_BYTES)) {
            client.authorize(4, manifest(region), true);
            assert cell(client, root).biome().known() == 256;
            assert cell(client, root).resolved().observed() == 256;
        }
        exactRegionMips(dir.resolve("region-mips.mv"), world);
        stagesAndBudgets(dir.resolve("staging.mv"), world);
        proceduralCoarseAppearance(dir.resolve("appearance.mv"), world);
        colourTransitions(dir.resolve("transitions.mv"), world);
        System.out.println(
                "TerrainProjectionTest passed: authorized sections, independent overview, stale world groups, ordinary replacement, revocation, epoch reset, palette invalidation");
    }
    private static void exactRegionMips(Path file, UUID world) throws IOException {
        var west = new MapRegion(-1, -1);
        var east = new MapRegion(0, -1);
        var manifest = new HashMap<Long, MapRegionVersion>();
        for (var region : List.of(west, east)) {
            for (int chunk : new int[]{ 0, 1, 31, 32, 511, 512, 1023 }) {
                int x = region.x * 32 + (chunk & 31);
                int z = region.z * 32 + (chunk >>> 5);
                region.setBiomeChunk(x, z, raster(24, 49, 75, 110));
                if (chunk % 2 == 0) {
                    byte[] observed = chunk(48);
                    Arrays.fill(observed, 256, 384, (byte) 0xb3);
                    region.setWorldChunk(x, z, observed);
                }
            }
            manifest.putAll(manifest(region));
        }
        long budget = TerrainPyramid.RegionMip.DECODED_BYTES;
        try (var client = new TerrainProjection(file, world, 1, budget)) {
            client.authorize(1, manifest, true);
            for (var region : List.of(west, east)) {
                assert client.acceptRegionSection(1, region.x, region.z, region.encodeBiomeRegion(), false);
                assert client.acceptRegionSection(1, region.x, region.z, region.worldRegion().encodeOverview(), true);
            }
            verifyExact(client, west);
            verifyExact(client, east);
            assert client.decodedBytes() == budget;

            // East remains hot; a single leaf replacement must preserve unrelated siblings.
            byte[] updated = chunk(88);
            Arrays.fill(updated, 256, 384, (byte) 0xef);
            east.setWorldChunk(0, -32, updated);
            manifest.putAll(manifest(east));
            client.authorizeDelta(1, manifest(east).values(), List.of());
            assert client.acceptRegionSection(1, 0, -1, east.worldRegion().encodeOverview(), true);
            verifyExact(client, east);
            verifyExact(client, west);
            assert client.decodedBytes() == budget;
        }
        try (var client = new TerrainProjection(file, world, 1, budget)) {
            client.authorize(2, manifest, true);
            assert client.decodedBytes() == 0;
            for (int level : new int[]{ 7, 8, 9 }) {
                int edge = 1 << (9 - level);
                var cells = client.cellGrid(-edge, -edge, edge * 2, edge, level, () -> true);
                for (int z = 0; z < edge; z++) {
                    for (int x = 0; x < edge * 2; x++) {
                        MapRegion region = x < edge ? west : east;
                        var expected = exact(region, x % edge, z, level);
                        var actual = cells[z * edge * 2 + x];
                        assert expected.equals(actual == null ? TerrainPyramid.Cell.EMPTY : actual);
                    }
                }
            }
            assert client.decodedBytes() == 0 : "Wide reads loaded canonical local mips";
            verifyExact(client, east);
            assert client.decodedBytes() == budget;
            client.authorize(2, manifest(west), false);
            assert client.decodedBytes() == 0 : "Revocation retained a local mip";
            assert cell(client, new TerrainPyramid.Key(0, -4, 7)).equals(TerrainPyramid.Cell.EMPTY);
            verifyExact(client, west);
        }
    }

    private static void verifyExact(TerrainProjection client, MapRegion region) throws IOException {
        for (int level = 3; level <= 9; level++) {
            int edge = 1 << (9 - level);
            var cells = client.cellGrid(region.x * edge, region.z * edge, edge, edge, level, () -> true);
            for (int z = 0; z < edge; z++) {
                for (int x = 0; x < edge; x++) {
                    var actual = cells[z * edge + x];
                    assert exact(region, x, z, level).equals(actual == null ? TerrainPyramid.Cell.EMPTY : actual)
                            : "Region mip lost exact coverage at level " + level;
                }
            }
        }
    }

    // Independent brute-force reduction of canonical eight-block cells, not an aggregate self-comparison.
    private static TerrainPyramid.Cell exact(MapRegion region, int x, int z, int level) {
        if (level == 3) {
            int chunk = (z >> 1) * 32 + (x >> 1);
            int quadrant = (z & 1) * 2 + (x & 1);
            return TerrainPyramid.Cell.resolveRaster(region.biomeCell(chunk, quadrant),
                    region.worldRegion().cell(chunk, quadrant));
        }
        int span = 1 << (level - 4);
        var expected = TerrainPyramid.Cell.EMPTY;
        for (int cz = z * span; cz < (z + 1) * span; cz++) {
            for (int cx = x * span; cx < (x + 1) * span; cx++) {
                int chunk = cz * 32 + cx;
                for (int q = 0; q < 4; q++) {
                    expected = expected.plus(TerrainPyramid.Cell.resolveRaster(
                            region.biomeCell(chunk, q), region.worldRegion().cell(chunk, q)));
                }
            }
        }
        return expected;
    }

    private static TerrainPyramid.Cell cell(TerrainProjection client, TerrainPyramid.Key key) throws IOException {
        var value = client.cellGrid(key.x(), key.z(), 1, 1, key.level(), () -> true)[0];
        return value == null ? TerrainPyramid.Cell.EMPTY : value;
    }

    private static void verifyBulkReads(TerrainProjection client, MapRegion region) throws IOException {
        for (int level : new int[]{ 3, 4, 6, 8, 9, 12 }) {
            int x0 = (-512 >> level) - 2;
            int z0 = (1024 >> level) - 2;
            int width = 11;
            int height = 9;
            var cells = client.cellGrid(x0, z0, width, height, level, () -> true);
            var expected = new TerrainPyramid.Cell[cells.length];
            Arrays.fill(expected, TerrainPyramid.Cell.EMPTY);
            // This fixture contains only the first chunk of the region.
            for (int q = 0; q < 4; q++) {
                int x = ((region.x * 512 + (q & 1) * 8) >> level) - x0;
                int z = ((region.z * 512 + (q >> 1) * 8) >> level) - z0;
                int index = z * width + x;
                expected[index] = expected[index].plus(TerrainPyramid.Cell.resolveRaster(
                        region.biomeCell(0, q), region.worldRegion().cell(0, q)));
            }
            for (int i = 0; i < cells.length; i++) {
                assert expected[i].equals(cells[i] == null ? TerrainPyramid.Cell.EMPTY : cells[i])
                        : "Bulk aggregate differs from canonical read at LOD " + level;
            }
        }
        byte[][] chunks = client.chunkGrid(-32, 64, 1, 1, false, () -> true);
        assert chunks != null && chunks[0] != null && (chunks[0][0] & 255) == 1 && (chunks[0][15] & 255) == 2;
    }

    private static void stagesAndBudgets(Path file, UUID world) throws IOException {
        var region = new MapRegion(-1, 0);
        region.setBiomeChunk(-32, 0, raster(40, 40, 40, 40));
        region.setWorldChunk(-32, 0, chunk(40));
        try (var client = new TerrainProjection(file, world, 1, 8L * TerrainPyramid.RegionMip.DECODED_BYTES)) {
            client.authorize(1, manifest(region), true);
            assert client.acceptRegionSection(1, -1, 0, region.encodeBiomeRegion(), false);
            assert client.acceptRegionSection(1, -1, 0, region.worldRegion().encodeOverview(), true);
            assert client.acceptWorldGroup(1, -1, 0, 0, region.worldRegion().encodeGroup(0));
            var stage = new net.rasanovum.cartography.map.TerrainTileStage(client);
            var key = TerrainTile.Key.at(-512, 0, 0);
            var tile = stage.prepare(key, () -> true);
            int at = tile.index(-512, 0);
            assert tile.populated() && (tile.resolved()[at] >>> 24) == 255;
            assert (tile.fields()[at] >>> 24) == 255;
            assert tile.feather(at) == 0 : "World coverage boundary was not feathered";
            assert tile.resolved()[tile.index(-496, 0)] == 0 : "Unknown footprint is not coverage";
            assert tile.biome()[at] == packedColor(40);
            assert tile.resolved()[at] == packedColor(40);
            var coarse = stage.prepare(TerrainTile.Key.at(-512, 0, 4), () -> true);
            assert coarse.populated();
            long before = client.cacheBytes();
            assert client.trimCache(Long.MAX_VALUE, 0, ignored -> true).isEmpty();
            assert client.cacheBytes() < before;
            assert client.missingWorldGroups(manifest(region).values().iterator().next(), 1L) == 1L;
            assert cell(client, new TerrainPyramid.Key(-1, 0, 9)).resolved().known() == 256;
            assert client.trimCache(0, 0, ignored -> false).equals(manifest(region).keySet());
            assert cell(client, new TerrainPyramid.Key(-1, 0, 9)).resolved().known() == 0;
            assert client.cacheLimited();
            // Pure-biome regions must be evicted before older world regions.
            var biomeOnly = new MapRegion(2, 0);
            biomeOnly.setBiomeChunk(64, 0, raster(40, 40, 40, 40));
            var both = new LinkedHashMap<>(manifest(region));
            both.putAll(manifest(biomeOnly));
            client.authorize(2, both, true);
            assert client.acceptRegionSection(2, -1, 0, region.encodeBiomeRegion(), false);
            assert client.acceptRegionSection(2, -1, 0, region.worldRegion().encodeOverview(), true);
            assert client.acceptRegionSection(2, 2, 0, biomeOnly.encodeBiomeRegion(), false);
            long worldBytes = client.cacheBytes() - 1;
            var evicted = client.trimCache(worldBytes, Long.MAX_VALUE, ignored -> false);
            assert evicted.equals(manifest(biomeOnly).keySet()) : "Expected biome-only region to evict before world region";
            assert cell(client, new TerrainPyramid.Key(-1, 0, 9)).resolved().observed() == 256;
        }
    }
    private static void colourTransitions(Path file, UUID world) throws IOException {
        var region = new MapRegion(0, 0);
        for (int z = 0; z < 5; z++) {
            for (int x = 0; x < 5; x++) {
                region.setBiomeChunk(x, z, raster(41, 41, 41, 41));
                region.setWorldChunk(x, z, chunk(x < 2 ? 42 : x < 3 ? 84 : 48));
            }
        }
        try (var client = new TerrainProjection(file, world, 1, 8L * TerrainPyramid.RegionMip.DECODED_BYTES)) {
            client.authorize(1, manifest(region), true);
            assert client.acceptRegionSection(1, 0, 0, region.encodeBiomeRegion(), false);
            assert client.acceptRegionSection(1, 0, 0, region.worldRegion().encodeOverview(), true);
            for (int group : new int[]{ 0, 1, 8, 9 })
                assert client.acceptWorldGroup(1, 0, 0, group, region.worldRegion().encodeGroup(group));
            var stage = new net.rasanovum.cartography.map.TerrainTileStage(client);
            var tile = stage.prepare(TerrainTile.Key.at(0, 0, 0), () -> true);
            assert tile.resolved()[tile.index(24, 24)] == packedColor(42);
            assert tile.resolved()[tile.index(40, 24)] == packedColor(84);
            assert tile.resolved()[tile.index(56, 24)] == packedColor(48);
            assert tile.feather(tile.index(0, 0)) == 0;
            float midFeather = tile.feather(tile.index(16, 40));
            assert midFeather > 0 && midFeather < 1 : "Expected gradual 32-block inward feather, got " + midFeather;
            assert tile.feather(tile.index(40, 40)) == 1;
            // Biome-only pixel outside the world square must also have feather == 0 so cloud water blending stays continuous.
            region.setBiomeChunk(5, 2, raster(41, 41, 41, 41));
            client.authorize(2, manifest(region), false);
            assert client.acceptRegionSection(2, 0, 0, region.encodeBiomeRegion(), false);
            var extended = stage.prepare(TerrainTile.Key.at(0, 0, 0), () -> true);
            assert extended.feather(extended.index(84, 40)) == 0 : "Biome-only pixel had non-zero feather";
        }
    }

    private static void proceduralCoarseAppearance(Path file, UUID world) throws IOException {
        var region = new MapRegion(0, 0);
        for (int z = 0; z < 32; z++) {
            for (int x = 0; x < 32; x++) region.setBiomeChunk(x, z, raster(48, 20, 48, 20));
        }
        for (int z = 0; z < 3; z++) {
            for (int x = 0; x < 3; x++) region.setWorldChunk(x, z, chunk(40));
        }
        try (var client = new TerrainProjection(file, world, 1, 8L * TerrainPyramid.RegionMip.DECODED_BYTES)) {
            client.authorize(1, manifest(region), true);
            assert client.acceptRegionSection(1, 0, 0, region.encodeBiomeRegion(), false);
            assert client.acceptRegionSection(1, 0, 0, region.worldRegion().encodeOverview(), true);
            var stage = new net.rasanovum.cartography.map.TerrainTileStage(client);
            for (int level : new int[]{ 3, 4 }) {
                long[] times = new long[9];
                for (int i = -3; i < times.length; i++) {
                    long t = System.nanoTime();
                    var warm = stage.prepare(TerrainTile.Key.at(0, 0, level), () -> true);
                    assert warm.populated();
                    if (i >= 0) times[i] = System.nanoTime() - t;
                }
                Arrays.sort(times);
                System.out.printf("LOD %d warm stage median: %.3f ms%n", level, times[times.length / 2] / 1e6);
                long start = System.nanoTime();
                var tile = stage.prepare(TerrainTile.Key.at(0, 0, level), () -> true);
                assert tile.populated() : "Coarse LOD lost canonical colors";
                int observed = tile.index(24, 24);
                assert (tile.fields()[observed] >>> 24) == 255;
                assert tile.resolved()[observed] != tile.biome()[observed] : "Procedure overwrote observed terrain";
                System.out.printf("LOD %d tile preparation: %.1f ms (one synthetic known region)%n",
                        level, (System.nanoTime() - start) / 1e6);
            }
        }
    }
    private static int packedColor(int id) {
        int rgb = PackedMapColor.rgb(id);
        return 0xff000000 | rgb >>> 16 | rgb & 0xff00 | (rgb & 255) << 16;
    }

    private static byte[] raster(int... quadrants) {
        byte[] pixels = new byte[256];
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                pixels[z * 16 + x] = (byte) quadrants[(z / 8) * 2 + x / 8];
            }
        }
        return pixels;
    }
}
