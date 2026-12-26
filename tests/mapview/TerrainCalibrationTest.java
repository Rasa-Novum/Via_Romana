package net.rasanovum.cartography.client.gui;

import java.util.*;
import java.util.concurrent.CompletableFuture;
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
        assert TerrainTileRegistry.targetLevel(0, 0, 2560, 1440, 0) == 0;
        assert TerrainTileRegistry.targetLevel(-2560, -1440, 2560, 1440, 0) == 1;
        saturatedZoom();
        returnView();
        cancelObsoleteZoom();
        openingTarget();
        resetResidency();
        System.out.println("TerrainCalibrationTest passed: fixed physical density, hysteresis and bounded tile target");
    }
    private static void resetResidency() {
        int size = TerrainTile.STORED_EDGE * TerrainTile.STORED_EDGE;
        int[] known = new int[size], fields = new int[size];
        Arrays.fill(known, 0xff123456);
        var registry = new TerrainTileRegistry(() -> true, key ->
                CompletableFuture.completedFuture(new TerrainTile.Pixels(key, known, known, fields, null, true)), 96);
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
        var registry = new TerrainTileRegistry(() -> true, key ->
                CompletableFuture.completedFuture(new TerrainTile.Pixels(key, known, known, fields, null, true)), 96);
        long[] scope = {0,0,8192,8192};
        for (int frame = 0; frame < 90; frame++) {
            registry.select(0,0,8192,8192,3,scope,null,3,false);
            Minecraft.getInstance().drain();
        }
        // Exhaust residency with fine pages while keeping the return view.
        for (int z=0; z<8192; z+=2048) for (int x=0; x<8192; x+=2048) {
            for (int frame=0; frame<45; frame++) {
                registry.select(x,z,x+2048,z+2048,0,scope,null,0,false);
                Minecraft.getInstance().drain();
            }
        }
        var selection = registry.select(0,0,8192,8192,3,scope,null,3,false);
        assert selection.targetReady() && !selection.slices().isEmpty();
        for (int z=0; z<8192; z+=512) for (int x=0; x<8192; x+=512) {
            final int wx=x,wz=z;
            assert selection.slices().stream().anyMatch(slice ->
                    slice.footprint().intersects(wx,wz,wx+1L,wz+1L) && slice.representation().level() == 3)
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
        long[] explored = {0,0,32768,32768};
        registry.select(0,0,1024,1024,0,explored,null,0,false);
        var previous = new LinkedHashMap<>(jobs);
        assert previous.keySet().stream().anyMatch(key -> key.level() < 9);
        registry.select(16384,16384,17408,17408,0,explored,
                new long[]{0,0,16384,16384},4,false);
        Minecraft.getInstance().drain();
        registry.select(16384,16384,17408,17408,0,explored,
                new long[]{0,0,16384,16384},4,false);
        Minecraft.getInstance().drain();
        assert previous.entrySet().stream().filter(e -> e.getKey().level() < 9)
                .allMatch(e -> e.getValue().isCancelled()) : "Stale close-up work survived a new camera destination";
        registry.select(16384,16384,17408,17408,0,explored,
                new long[]{0,0,16384,16384},4,false);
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
        long[] bounds = {0,0,8192,8192};
        var first = registry.select(0,0,8192,8192,3,bounds,null,3,true);
        assert !first.targetReady();
        assert requested.stream().allMatch(key -> key.level() == 4) : "Cold opening did not stage the bounded overview";
        TerrainTileRegistry.Selection selection = first;
        for (int i=0; i<30 && !selection.targetReady(); i++) {
            Minecraft.getInstance().drain();
            selection = registry.select(0,0,8192,8192,3,bounds,null,3,true);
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
    private static void saturatedZoom() {
        int size = TerrainTile.STORED_EDGE * TerrainTile.STORED_EDGE;
        int[] known = new int[size], fields = new int[size];
        Arrays.fill(known, 0xff123456);
        var registry = new TerrainTileRegistry(() -> true, key ->
                CompletableFuture.completedFuture(new TerrainTile.Pixels(key, known, known, fields, null, true)), 96);
        long[] explored = {0, 0, 8192, 8192};
        // Fill a 96-slot cache with adjacent previously visible fine tiles.
        for (int z = 0; z < 8192; z += 2048) {
            for (int x = 0; x < 8192; x += 2048) {
                for (int frame = 0; frame < 45; frame++) {
                    registry.select(x,z,x+2048,z+2048,0,explored,null,0,false);
                    Minecraft.getInstance().drain();
                }
            }
        }
        assert registry.residentTiles() == 96;
        TerrainTileRegistry.Selection selection = null;
        for (int frame = 0; frame < 80; frame++) {
            selection = registry.select(0,0,8192,8192,2,explored,null,2,false);
            Minecraft.getInstance().drain();
            TerrainPageTable.Table table = TerrainPageTable.build(selection.slices());
            // Every promised world sample remains covered through the handoff.
            for (int z=0;z<8192;z+=512) for(int x=0;x<8192;x+=512) {
                int count = 0;
                for (var slice:selection.slices()) {
                    if(slice.footprint().intersects(x,z,x+1L,z+1L)) count++;
                }
                assert count == 1 : "Saturated zoom lost or overlapped coverage at "+x+","+z;
                int node = lookup(table, x >> 8, z >> 8);
                for (var slice : selection.slices()) if (slice.footprint().intersects(x,z,x+1L,z+1L)) {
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
