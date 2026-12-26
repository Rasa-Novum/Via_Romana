package net.rasanovum.viaromana.client.integration;

import com.mojang.blaze3d.platform.NativeImage;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.List;
import java.util.Set;
import net.rasanovum.rosetta.util.ClientCompat;
import net.rasanovum.viaromana.client.map.PathMapStyle;
import net.rasanovum.viaromana.map.PathRasterizer;
import net.rasanovum.viaromana.util.SyncedPngTextures;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public final class ExternalMapPathTiles {
    private static final int PATH_TILE_SIZE_BLOCKS = 512;
    private static final double PATH_RADIUS_PIXELS = 0.85;
    private static final int PATH_ALPHA = (int) (PathMapStyle.PATH_OPACITY * 255.0f);
    private static final int PATH_COLOR = SyncedPngTextures.nativeColor(PathMapStyle.PATH_COLOR, PATH_ALPHA);

    private ExternalMapPathTiles() {}

    public static Set<PathTile> changedTiles(
            List<PathRasterizer.Segment> previous, List<PathRasterizer.Segment> current) {
        Set<PathRasterizer.Segment> changed = new HashSet<>(current);
        changed.removeAll(previous);
        Set<PathRasterizer.Segment> removed = new HashSet<>(previous);
        removed.removeAll(current);
        changed.addAll(removed);
        Set<PathTile> tiles = new HashSet<>();
        changed.forEach(segment -> forEachOccupiedTile(segment, tiles::add));
        return tiles;
    }

    public static List<BakedPathTile> bakeTiles(
            List<PathRasterizer.Segment> segments, Set<PathTile> tiles) {
        if (segments.isEmpty() || tiles.isEmpty()) return List.of();

        Map<PathTile, List<PathRasterizer.Segment>> buckets = new HashMap<>();
        for (PathRasterizer.Segment segment : segments) {
            forEachOccupiedTile(segment, tile -> {
                if (tiles.contains(tile)) {
                    buckets.computeIfAbsent(tile, ignored -> new ArrayList<>()).add(segment);
                }
            });
        }
        List<BakedPathTile> baked = new ArrayList<>();
        try {
            for (PathTile tile : tiles) {
                List<PathRasterizer.Segment> tileSegments = buckets.get(tile);
                if (tileSegments == null) continue;
                int y = tileSegments.stream()
                        .mapToInt(segment -> Math.max(segment.p1().getY(), segment.p2().getY())).max().orElseThrow();
                PathBounds bounds = tile.bounds(y);
                NativeImage image = bakeImage(tileSegments, bounds);
                if (image != null) baked.add(new BakedPathTile(tile, bounds, image));
            }
        } catch (RuntimeException | Error failure) {
            baked.forEach(BakedPathTile::closeUnclaimed);
            throw failure;
        }
        return baked;
    }

    private static NativeImage bakeImage(List<PathRasterizer.Segment> segments, PathBounds bounds) {
        int width = bounds.width();
        int height = bounds.height();
        NativeImage image = new NativeImage(NativeImage.Format.RGBA, width, height, true);
        boolean visible = false;
        try {
            for (PathRasterizer.Segment segment : segments) {
                // Align block centres with pixel centres.
                double ax = (double) segment.p1().getX() - bounds.minX();
                double ay = (double) segment.p1().getZ() - bounds.minZ();
                double dx = (double) segment.p2().getX() - segment.p1().getX();
                double dy = (double) segment.p2().getZ() - segment.p1().getZ();
                double lengthSquared = dx * dx + dy * dy;
                int minX = Math.max(0, (int) Math.floor(Math.min(ax, ax + dx) - PATH_RADIUS_PIXELS));
                int maxX = Math.min(width - 1, (int) Math.ceil(Math.max(ax, ax + dx) + PATH_RADIUS_PIXELS));
                int minY = Math.max(0, (int) Math.floor(Math.min(ay, ay + dy) - PATH_RADIUS_PIXELS));
                int maxY = Math.min(height - 1, (int) Math.ceil(Math.max(ay, ay + dy) + PATH_RADIUS_PIXELS));
                for (int y = minY; y <= maxY; y++) {
                    for (int x = minX; x <= maxX; x++) {
                        double t = lengthSquared == 0
                                ? 0
                                : Math.max(0, Math.min(1, ((x - ax) * dx + (y - ay) * dy) / lengthSquared));
                        double ex = x - ax - t * dx;
                        double ey = y - ay - t * dy;
                        if (ex * ex + ey * ey <= PATH_RADIUS_PIXELS * PATH_RADIUS_PIXELS) {
                            ClientCompat.nativeImageSetPixel(image, x, y, PATH_COLOR);
                            visible = true;
                        }
                    }
                }
            }
        } catch (RuntimeException | Error failure) {
            image.close();
            throw failure;
        }
        if (visible) return image;
        image.close();
        return null;
    }

    static void forEachOccupiedTile(PathRasterizer.Segment segment, Consumer<PathTile> action) {
        int minTileX = floorTile(firstPixel(Math.min(segment.p1().getX(), segment.p2().getX())));
        int maxTileX = floorTile(lastPixel(Math.max(segment.p1().getX(), segment.p2().getX())));
        int minTileZ = floorTile(firstPixel(Math.min(segment.p1().getZ(), segment.p2().getZ())));
        int maxTileZ = floorTile(lastPixel(Math.max(segment.p1().getZ(), segment.p2().getZ())));
        for (int tileX = minTileX; tileX <= maxTileX; tileX++) {
            for (int tileZ = minTileZ; tileZ <= maxTileZ; tileZ++) {
                action.accept(new PathTile(tileX, tileZ));
            }
        }
    }

    private static int floorTile(int blockCoord) { return Math.floorDiv(blockCoord, PATH_TILE_SIZE_BLOCKS); }

    private static int firstPixel(int endpoint) { return (int) Math.ceil(endpoint - PATH_RADIUS_PIXELS); }

    private static int lastPixel(int endpoint) { return (int) Math.floor(endpoint + PATH_RADIUS_PIXELS); }

    public static final class BakedPathTile {
        private final PathTile tile;
        private final PathBounds bounds;
        private NativeImage image;

        public BakedPathTile(PathTile tile, PathBounds bounds, NativeImage image) {
            this.tile = tile;
            this.bounds = bounds;
            this.image = image;
        }

        public PathTile tile() { return tile; }
        public PathBounds bounds() { return bounds; }
        public NativeImage image() { return image; }

        public void claim() {
            image = null;
        }

        public void closeUnclaimed() {
            if (image != null) {
                image.close();
                image = null;
            }
        }
    }

    public record PathBounds(int minX, int minZ, int maxX, int maxZ, int y) {
        public int width() { return maxX - minX + 1; }

        public int height() { return maxZ - minZ + 1; }
    }

    public record PathTile(int x, int z) {
        static PathTile at(int blockX, int blockZ) {
            return new PathTile(floorTile(blockX), floorTile(blockZ));
        }

        long distanceSquared(PathTile other) {
            long dx = (long) x - other.x;
            long dz = (long) z - other.z;
            return dx * dx + dz * dz;
        }

        private PathBounds bounds(int y) {
            int minX = x * PATH_TILE_SIZE_BLOCKS;
            int minZ = z * PATH_TILE_SIZE_BLOCKS;
            return new PathBounds(
                    minX,
                    minZ,
                    minX + PATH_TILE_SIZE_BLOCKS - 1,
                    minZ + PATH_TILE_SIZE_BLOCKS - 1,
                    y);
        }
    }
}
