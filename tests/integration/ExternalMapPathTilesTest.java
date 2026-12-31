import static net.rasanovum.viaromana.client.integration.ExternalMapPathTiles.bakeTiles;
import static net.rasanovum.viaromana.client.integration.ExternalMapPathTiles.changedTiles;

import com.mojang.blaze3d.platform.NativeImage;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.rasanovum.rosetta.util.ClientCompat;
import net.rasanovum.viaromana.client.integration.ExternalMapPathTiles;
import net.rasanovum.viaromana.map.PathRasterizer;

public final class ExternalMapPathTilesTest {
    public static void main(String[] args) {
        visiblePixelsAndUnchangedSegments();
        var path = new ArrayList<PathRasterizer.Segment>(network(segment(0, 0, 3, 0))) {
            @Override
            public boolean contains(Object segment) {
                throw new AssertionError("Tile comparison scanned the segment list for membership");
            }
        };
        check(changedTiles(path, path).isEmpty(), "Equal paths dirtied tiles");
        tilePixelOwnership();
        dirtyTileIncludesUnchangedSegments();
        claimTransfersOwnership();
        laterTileFailureClosesEarlierAndCurrentImages();
        System.out.println("ExternalMapPathTilesTest passed");
    }

    private static void visiblePixelsAndUnchangedSegments() {
        List<PathRasterizer.Segment> network = network(segment(0, 0, 3, 0));
        Set<ExternalMapPathTiles.PathTile> changed = changedTiles(List.of(), network);
        check(changed.size() == 1, "One path occupies one tile");
        List<ExternalMapPathTiles.BakedPathTile> baked = bakeTiles(network, changed);
        check(baked.size() == 1, "Visible segment yields one tile");
        NativeImage image = baked.get(0).image();
        check(image.getPixel(0, 0) == 0xFFFFFFFF, "Path pixel has expected ABGR color and alpha");
        check(image.getPixel(1, 1) == 0, "Path is centered on the block pixel");
        check(image.getPixel(40, 40) == 0, "Uncovered pixels remain transparent");
        check(changedTiles(network, network(segment(0, 0, 3, 0))).isEmpty(),
                "Equal segments have no dirty tiles");
        baked.get(0).closeUnclaimed();
        check(image.isClosed(), "Unclaimed visible image closes");
    }

    private static void tilePixelOwnership() {
        var low = segment(10, 10, 13, 10);
        var high = new PathRasterizer.Segment(new BlockPos(10, 128, 12), new BlockPos(13, 140, 12));
        var elevations = network(low, high);
        var tiles = bakeTiles(elevations, changedTiles(List.of(), elevations));
        check(tiles.size() == 1 && tiles.get(0).bounds().y() == 140, "One X/Z cell has one image across elevations");
        tiles.forEach(ExternalMapPathTiles.BakedPathTile::closeUnclaimed);
        var raised = network(new PathRasterizer.Segment(new BlockPos(10, 90, 10), new BlockPos(13, 90, 10)), high);
        check(changedTiles(elevations, raised).equals(Set.of(new ExternalMapPathTiles.PathTile(0, 0))),
                "Height edits replace the existing 2D tile");

        for (int boundary : new int[]{ -1, 511 }) {
            var crossing = segment(boundary - 2, boundary - 1, boundary + 2, boundary + 1);
            var endpoint = segment(boundary, boundary, boundary, boundary);
            var below = new PathRasterizer.Segment(new BlockPos(boundary - 1, 40, boundary), new BlockPos(boundary + 3, 40, boundary));
            var before = network(crossing, endpoint, below);
            var baked = bakeTiles(before, changedTiles(List.of(), before));
            check(pixels(baked).equals(reference(before, boundary - 5, boundary + 6)),
                    "Tiled pixels must match a single raster across " + boundary);
            Map<ExternalMapPathTiles.PathTile, ExternalMapPathTiles.BakedPathTile> retained = new HashMap<>();
            baked.forEach(tile -> retained.put(tile.tile(), tile));
            var after = network(below);
            Set<ExternalMapPathTiles.PathTile> dirty = changedTiles(before, after);
            for (var tile : dirty) {
                var removed = retained.remove(tile);
                if (removed != null) removed.closeUnclaimed();
            }
            bakeTiles(after, dirty).forEach(tile -> retained.put(tile.tile(), tile));
            check(pixels(List.copyOf(retained.values())).equals(reference(after, boundary - 5, boundary + 6)),
                    "Border deletion must leave no duplicated or stale pixels at " + boundary);
            retained.values().forEach(ExternalMapPathTiles.BakedPathTile::closeUnclaimed);
        }
    }

    private static void dirtyTileIncludesUnchangedSegments() {
        var longPath = segment(-513, 0, 513, 0);
        var removed = segment(0, 2, 3, 2);
        var before = network(longPath, removed);
        var after = network(longPath);
        var dirty = changedTiles(before, after);
        check(dirty.equals(Set.of(new ExternalMapPathTiles.PathTile(0, 0))), "Only the removed path's tile is dirty");
        var baked = bakeTiles(after, dirty);
        check(baked.size() == 1 && baked.get(0).tile().equals(new ExternalMapPathTiles.PathTile(0, 0)),
                "Dirty-only bake retains the unchanged long crossing segment");
        check(baked.get(0).image().getPixel(0, 0) == 0xFFFFFFFF
                && baked.get(0).image().getPixel(511, 0) == 0xFFFFFFFF
                && baked.get(0).image().getPixel(0, 2) == 0,
                "Crossing pixels survive and removed path pixels clear");
        baked.forEach(ExternalMapPathTiles.BakedPathTile::closeUnclaimed);
    }

    private static Map<Long, Integer> pixels(List<ExternalMapPathTiles.BakedPathTile> tiles) {
        Map<Long, Integer> pixels = new HashMap<>();
        for (var tile : tiles) {
            var bounds = tile.bounds();
            check(bounds.width() == 512 && bounds.height() == 512, "Tiles have non-overlapping fixed extents");
            for (int z = 0; z < bounds.height(); z++) {
                for (int x = 0; x < bounds.width(); x++) {
                    int color = tile.image().getPixel(x, z);
                    if (color != 0) {
                        long key = key(bounds.minX() + x, bounds.minZ() + z);
                        check(pixels.put(key, color) == null, "A world pixel must have exactly one owner");
                    }
                }
            }
        }
        return pixels;
    }

    private static Map<Long, Integer> reference(List<PathRasterizer.Segment> segments, int min, int max) {
        Map<Long, Integer> pixels = new HashMap<>();
        for (var segment : segments) {
            double ax = segment.p1().getX() + 0.5;
            double az = segment.p1().getZ() + 0.5;
            double dx = segment.p2().getX() - segment.p1().getX();
            double dz = segment.p2().getZ() - segment.p1().getZ();
            double length = dx * dx + dz * dz;
            for (int z = min; z <= max; z++) {
                for (int x = min; x <= max; x++) {
                    double t = length == 0 ? 0 : Math.max(0, Math.min(1, ((x + 0.5 - ax) * dx + (z + 0.5 - az) * dz) / length));
                    double ex = x + 0.5 - ax - t * dx;
                    double ez = z + 0.5 - az - t * dz;
                    if (ex * ex + ez * ez <= 0.85 * 0.85) {
                        pixels.put(key(x, z), 0xFFFFFFFF);
                    }
                }
            }
        }
        return pixels;
    }

    private static long key(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }

    private static void claimTransfersOwnership() {
        List<PathRasterizer.Segment> network = network(segment(0, 0, 3, 0));
        ExternalMapPathTiles.BakedPathTile tile = bakeTiles(network, changedTiles(List.of(), network)).get(0);
        NativeImage image = tile.image();
        tile.claim();
        tile.closeUnclaimed();
        check(!image.isClosed(), "Claimed image remains owned by map API");
        image.close();
        check(image.isClosed(), "Owner may release claimed image");
    }

    private static void laterTileFailureClosesEarlierAndCurrentImages() {
        List<PathRasterizer.Segment> network = network(
                segment(0, 0, 3, 0), segment(513, 0, 516, 0));
        Set<ExternalMapPathTiles.PathTile> changed = changedTiles(List.of(), network);
        check(changed.size() == 2, "Two separated segments occupy two tiles");
        int before = NativeImage.created().size();
        ClientCompat.failWritesToImage(NativeImage.nextId() + 1);
        try {
            bakeTiles(network, changed);
            throw new AssertionError("Expected synthetic write failure");
        } catch (IllegalStateException expected) {
            check(expected.getMessage().equals("synthetic pixel write failure"), "Failure propagates");
        } finally {
            ClientCompat.clearFailure();
        }
        check(NativeImage.created().size() == before + 2, "Both tile images were allocated");
        check(NativeImage.created().get(before).isClosed(), "First completed image closes after later failure");
        check(NativeImage.created().get(before + 1).isClosed(), "Current failed image closes");
    }

    private static PathRasterizer.Segment segment(int x1, int z1, int x2, int z2) {
        return new PathRasterizer.Segment(new BlockPos(x1, 64, z1), new BlockPos(x2, 64, z2));
    }

    private static List<PathRasterizer.Segment> network(PathRasterizer.Segment... segments) {
        return List.of(segments);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
