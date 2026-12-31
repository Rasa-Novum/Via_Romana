package net.rasanovum.cartography.client.gui;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.rasanovum.cartography.map.TerrainScale;
import net.rasanovum.cartography.map.terrain.TerrainTile;

public final class TerrainCalibrationTest {
    public static void main(String[] args) {
        double threshold = 0.4;
        assert TerrainScale.detailLevelForScale(4.0, -1, threshold) == 0;
        for (int level = 0; level < 10; level++) {
            double boundary = Math.scalb(threshold, -level);
            assert TerrainScale.detailLevelForScale(boundary * 1.01, -1, threshold) == level;
            assert TerrainScale.detailLevelForScale(boundary * 0.99, -1, threshold) == level + 1;
            assert TerrainScale.detailLevelForScale(boundary * 0.95, level, threshold) == level;
            assert TerrainScale.detailLevelForScale(boundary * 0.89, level, threshold) == level + 1;
            assert TerrainScale.detailLevelForScale(boundary * 1.05, level + 1, threshold) == level + 1;
            assert TerrainScale.detailLevelForScale(boundary * 1.11, level + 1, threshold) == level;
        }
        targetLevels(14, 0, 1);
        targetLevels(2, 2, 3);
        atlasGrowth();
        warmupQueue();
        saturatedZoom();
        for (int rows : new int[]{ 2, 3, 4, 5, 8, 14 }) cappedZoom(rows);
        returnView();
        cancelObsoleteZoom();
        openingTarget();
        resetResidency();
        System.out.println("TerrainCalibrationTest passed: fixed physical density, hysteresis and bounded tile target");
    }
    private static void targetLevels(int rows, int near, int far) {
        var registry = new TerrainTileRegistry(() -> true, key -> new CompletableFuture<>(), 192);
        registry.setMaxRows(rows);
        assert registry.select(0, 0, 2560, 1440, 0, null, null, 0, false).target() == near;
        assert registry.select(-2560, -1440, 2560, 1440, 0, null, null, 0, false).target() == far;
        registry.reset(true);
        Minecraft.getInstance().drain();
    }

    private static void warmupQueue() {
        int[] pixels = new int[TerrainTile.STORED_EDGE * TerrainTile.STORED_EDGE];
        List<TerrainTile.Key> requests = new ArrayList<>();
        var registry = new TerrainTileRegistry(() -> true, key -> {
            requests.add(key);
            return CompletableFuture.completedFuture(new TerrainTile.Pixels(key, pixels, pixels, pixels, null, true));
        }, 192);
        int[] plans = { 0 };
        Supplier<Set<TerrainTile.Key>> plan = () -> {
            plans[0]++;
            Set<TerrainTile.Key> keys = new LinkedHashSet<>();
            registry.addWarmupKeys(keys, 256, 0, 512, 256, 0, 2);
            registry.addWarmupKeys(keys, 0, 0, 768, 256, 0, 2);
            return keys;
        };
        registry.warm(plan);
        registry.warm(plan);
        assert plans[0] == 1 && requests.size() == 1 && registry.stagingCount() == 1;
        Minecraft.getInstance().drain();
        registry.warm(plan);
        assert requests.equals(List.of(new TerrainTile.Key(1, 0, 0), new TerrainTile.Key(0, 0, 0)));
        assert registry.residentTiles() == 1 && !registry.warmupDone();
        Minecraft.getInstance().drain();
        registry.warm(plan);
        assert registry.residentTiles() == 2 && registry.warmupDone() && plans[0] == 1;
        registry.resetWarmup();
        registry.warm(plan);
        assert plans[0] == 2 && requests.size() == 2 && registry.warmupDone();
        registry.reset(false);
        registry.warm(plan);
        registry.reset(false);
        Minecraft.getInstance().drain();
        assert !registry.warmupDone() && registry.residentTiles() == 0 && registry.stagingCount() == 0;
        registry.warm(plan);
        assert plans[0] == 4 && requests.size() == 4;
        registry.reset(true);
        Minecraft.getInstance().drain();
    }

    private static void resetResidency() {
        int size = TerrainTile.STORED_EDGE * TerrainTile.STORED_EDGE;
        int[] known = new int[size], fields = new int[size];
        Arrays.fill(known, 0xff123456);
        var registry = new TerrainTileRegistry(() -> true,
                key -> CompletableFuture.completedFuture(new TerrainTile.Pixels(key, known, known, fields, null, true)), 96);
        var first = registry.select(0, 0, 256, 256, 0, null, null, 0, true);
        Minecraft.getInstance().drain();
        first = registry.select(0, 0, 256, 256, 0, null, null, 0, true);
        assert first.targetReady() && first.slices().size() == 1;
        var stale = first.slices().get(0);
        registry.reset(false);
        assert registry.residentTiles() == 0 && !registry.current(stale);
        var cold = registry.select(0, 0, 256, 256, 0, null, null, 0, true);
        assert cold.slices().isEmpty() && !cold.targetReady() : "An old epoch was rendered from a reusable atlas";
        Minecraft.getInstance().drain();
        var rebuilt = registry.select(0, 0, 256, 256, 0, null, null, 0, true);
        assert rebuilt.targetReady() && rebuilt.slices().size() == 1;
        assert !registry.current(stale) && registry.current(rebuilt.slices().get(0));
        registry.reset(true);
    }

    private static void returnView() {
        int size = TerrainTile.STORED_EDGE * TerrainTile.STORED_EDGE;
        int[] known = new int[size], fields = new int[size];
        Arrays.fill(known, 0xff123456);
        var registry = new TerrainTileRegistry(() -> true,
                key -> CompletableFuture.completedFuture(new TerrainTile.Pixels(key, known, known, fields, null, true)), 96);
        long[] scope = { 0, 0, 8192, 8192 };
        for (int frame = 0; frame < 90; frame++) {
            registry.select(0, 0, 8192, 8192, 3, scope, null, 3, false);
            Minecraft.getInstance().drain();
        }
        // Exhaust residency with fine pages while keeping the return view.
        for (int z = 0; z < 8192; z += 2048) for (int x = 0; x < 8192; x += 2048) {
            for (int frame = 0; frame < 45; frame++) {
                registry.select(x, z, x + 2048, z + 2048, 0, scope, null, 0, false);
                Minecraft.getInstance().drain();
            }
        }
        var selection = registry.select(0, 0, 8192, 8192, 3, scope, null, 3, false);
        assert selection.targetReady() && !selection.slices().isEmpty();
        for (int z = 0; z < 8192; z += 512) for (int x = 0; x < 8192; x += 512) {
            final int wx = x, wz = z;
            assert selection.slices().stream()
                    .anyMatch(slice -> slice.footprint().intersects(wx, wz, wx + 1L, wz + 1L) && slice.representation().level() == 3)
                    : "Returning to scope fell back to a world root";
        }
        registry.reset(true);
    }

    private static void cancelObsoleteZoom() {
        var jobs = new LinkedHashMap<TerrainTile.Key, CompletableFuture<TerrainTile.Pixels>>();
        var registry = new TerrainTileRegistry(() -> true, key -> {
            var future = new CompletableFuture<TerrainTile.Pixels>();
            jobs.put(key, future);
            return future;
        }, 96);
        long[] explored = { 0, 0, 32768, 32768 };
        registry.select(0, 0, 1024, 1024, 0, explored, null, 0, false);
        var previous = new LinkedHashMap<>(jobs);
        assert previous.keySet().stream().anyMatch(key -> key.level() < 9);
        registry.select(16384, 16384, 17408, 17408, 0, explored,
                new long[]{ 0, 0, 16384, 16384 }, 4, false);
        Minecraft.getInstance().drain();
        registry.select(16384, 16384, 17408, 17408, 0, explored,
                new long[]{ 0, 0, 16384, 16384 }, 4, false);
        Minecraft.getInstance().drain();
        assert previous.entrySet().stream().filter(e -> e.getKey().level() < 9)
                .allMatch(e -> e.getValue().isCancelled()) : "Stale close-up work survived a new camera destination";
        registry.select(16384, 16384, 17408, 17408, 0, explored,
                new long[]{ 0, 0, 16384, 16384 }, 4, false);
        assert jobs.keySet().stream().anyMatch(key -> key.level() == 4)
                : "Zoom-out destination was not staged before intermediate LODs";
        registry.reset(true);
    }

    private static void openingTarget() {
        int size = TerrainTile.STORED_EDGE * TerrainTile.STORED_EDGE;
        int[] known = new int[size], fields = new int[size];
        Arrays.fill(known, 0xff123456);
        var requested = new ArrayList<TerrainTile.Key>();
        var registry = new TerrainTileRegistry(() -> true, key -> {
            requested.add(key);
            return CompletableFuture.completedFuture(new TerrainTile.Pixels(key, known, known, fields, null, true));
        }, 96);
        long[] bounds = { 0, 0, 8192, 8192 };
        var first = registry.select(0, 0, 8192, 8192, 3, bounds, null, 3, true);
        assert !first.targetReady();
        assert requested.stream().allMatch(key -> key.level() == 4) : "Cold opening did not stage the bounded overview";
        TerrainTileRegistry.Selection selection = first;
        for (int i = 0; i < 30 && !selection.targetReady(); i++) {
            Minecraft.getInstance().drain();
            selection = registry.select(0, 0, 8192, 8192, 3, bounds, null, 3, true);
        }
        assert selection.targetReady() && selection.slices().size() == 4;
        assert selection.slices().stream().allMatch(slice -> slice.representation().level() == 4);
        for (int i = 0; i < 30; i++) {
            Minecraft.getInstance().drain();
            selection = registry.select(0, 0, 8192, 8192, 3, bounds, null, 3, false);
            assert !selection.slices().isEmpty() : "Refinement dropped the opening overview";
            if (selection.targetReady()) break;
        }
        assert selection.targetReady() && selection.slices().size() == 16;
        assert selection.slices().stream().allMatch(slice -> slice.representation().level() == 3);
        int staged = requested.size();
        var warm = registry.select(0, 0, 8192, 8192, 3, bounds, null, 3, true);
        assert warm.targetReady() && warm.target() == 3 && requested.size() == staged;
        registry.reset(true);
    }

    private static int lookup(TerrainPageTable.Table table, int tileX, int tileZ) {
        int root = table.rootLevel();
        int bound = 1 << root;
        if (tileX < -bound || tileX >= bound || tileZ < -bound || tileZ >= bound) return 0;
        int[] nodes = table.nodes();
        int index = (tileX < 0 ? 0 : 1) | (tileZ < 0 ? 0 : 2);
        for (int depth = root; depth >= 0; depth--) {
            int value = nodes[index];
            if (value >>> 24 != 1) return value;
            if (depth == 0) break;
            index = (value & 65535) + ((tileX >> (depth - 1)) & 1) + 2 * ((tileZ >> (depth - 1)) & 1);
        }
        return 0;
    }
    private static void atlasGrowth() {
        int initial = MapRgbaTexture.live;
        int edge = TerrainTile.STORED_EDGE;
        int[] pixels = new int[edge * edge];
        var atlas = new TerrainAtlas(192);
        atlas.ensurePlanes();
        assert atlas.warmupLimit() == 27 && atlas.capacity() == 192;
        assert atlas.plane(0).height == 2 * edge;
        for (int i = 0; i <= 192; i++) {
            int slot = atlas.allocate();
            assert slot == i;
            pixels[0] = i + 1;
            var tile = new TerrainTile.Pixels(new TerrainTile.Key(i, 0, 0), pixels, pixels, pixels, pixels, true);
            if (i == 28) {
                MapRgbaTexture.failCopy = 3;
                try {
                    atlas.upload(slot, tile, true);
                    throw new AssertionError("Copy failure was ignored");
                } catch (IllegalStateException expected) {
                    assert atlas.plane(0).height == 2 * edge && MapRgbaTexture.live == initial + 4;
                }
            }
            atlas.upload(slot, tile, true);
            for (int plane = 0; plane < 4; plane++) {
                var texture = atlas.plane(plane);
                assert texture.width == 14 * edge;
                assert texture.height == (i < 28 ? 2 : i < 56 ? 4 : i < 112 ? 8 : 14) * edge;
                for (int old = 0; old <= i; old++) {
                    assert texture.pixels.get((old / 14 * texture.width + old % 14) * edge) == old + 1;
                }
            }
        }
        atlas.reset(false);
        assert atlas.allocate() == 0 && atlas.plane(0).height == 14 * edge;
        atlas.free(0);
        atlas.setMaxRows(2);
        assert atlas.capacity() == 27 && atlas.warmupLimit() == 13 && atlas.plane(0) == null;
        atlas.reset(true);
        assert MapRgbaTexture.live == initial;
        atlas.ensurePlanes();
        assert atlas.plane(0).height == 2 * edge;
        atlas.reset(true);
    }

    private static void cappedZoom(int rows) {
        int[] pixels = new int[TerrainTile.STORED_EDGE * TerrainTile.STORED_EDGE];
        var registry = new TerrainTileRegistry(() -> true, key -> CompletableFuture.completedFuture(
                new TerrainTile.Pixels(key, pixels, pixels, pixels, pixels, true,
                        new TerrainTile.Metadata(key, new java.util.BitSet(), null, true))),
                192);
        registry.setMaxRows(rows);
        long[] area = { -8192, -8192, 8192, 8192 };
        for (int i = 0; i < 48; i++) {
            int x = (i % 5 - 2) * 1024;
            int radius = 512 << (i % 4);
            TerrainTileRegistry.Selection view = null;
            for (int frame = 0; frame < 200; frame++) {
                view = registry.select(x - radius, -radius, x + radius, radius, i % 3, area, null, 0, false);
                Minecraft.getInstance().drain();
                if (view.targetReady() && registry.stagingCount() == 0) break;
            }
            assert view.targetReady() && registry.stagingCount() == 0 : "stalled at " + rows + " rows, zoom " + i;
            assert registry.residentTiles() <= Math.min(192, rows * 14 - 1);
            assert registry.atlas().plane(0).height <= rows * TerrainTile.STORED_EDGE;
        }
        registry.reset(true);
    }

    private static void saturatedZoom() {
        int size = TerrainTile.STORED_EDGE * TerrainTile.STORED_EDGE;
        int[] known = new int[size], fields = new int[size];
        Arrays.fill(known, 0xff123456);
        var registry = new TerrainTileRegistry(() -> true,
                key -> CompletableFuture.completedFuture(new TerrainTile.Pixels(key, known, known, fields, null, true)), 96);
        long[] explored = { 0, 0, 8192, 8192 };
        // Fill a 96-slot cache with adjacent previously visible fine tiles.
        for (int z = 0; z < 8192; z += 2048) {
            for (int x = 0; x < 8192; x += 2048) {
                for (int frame = 0; frame < 45; frame++) {
                    registry.select(x, z, x + 2048, z + 2048, 0, explored, null, 0, false);
                    Minecraft.getInstance().drain();
                }
            }
        }
        assert registry.residentTiles() == 96;
        TerrainTileRegistry.Selection selection = null;
        for (int frame = 0; frame < 80; frame++) {
            selection = registry.select(0, 0, 8192, 8192, 2, explored, null, 2, false);
            Minecraft.getInstance().drain();
            TerrainPageTable.Table table = TerrainPageTable.build(selection.slices());
            // Every promised world sample remains covered through the handoff.
            for (int z = 0; z < 8192; z += 512) for (int x = 0; x < 8192; x += 512) {
                int count = 0;
                for (var slice : selection.slices()) {
                    if (slice.footprint().intersects(x, z, x + 1L, z + 1L)) count++;
                }
                assert count == 1 : "Saturated zoom lost or overlapped coverage at " + x + "," + z;
                int node = lookup(table, x >> 8, z >> 8);
                for (var slice : selection.slices()) if (slice.footprint().intersects(x, z, x + 1L, z + 1L)) {
                    assert (node & 65535) == slice.slot() + 1 && (node >>> 16 & 255) == slice.representation().level();
                }
            }
        }
        int target = selection.target();
        assert selection.slices().stream().allMatch(slice -> slice.representation().level() == target)
                : "All pinned fallbacks prevented target publication";
        assert registry.stagingCount() == 0;
        registry.reset(true);
    }
}
