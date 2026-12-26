package net.rasanovum.cartography.client.map;

import java.util.List;
import java.util.Objects;
import java.util.stream.IntStream;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.rosetta.util.RegistryCompat;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public record MapViewportConfig(
        int margin,
        Camera camera,
        boolean animateReveal,
        Background background,
        float edgeFadeRatio,
        boolean coverViewport,
        float opacity) {
    public MapViewportConfig {
        Objects.requireNonNull(camera, "camera");
        Objects.requireNonNull(background, "background");
        opacity = Math.max(0.0f, Math.min(1.0f, Float.isFinite(opacity) ? opacity : 1.0f));
    }

    public static MapViewportConfig fitted() {
        return fitted(Background.none());
    }

    public static MapViewportConfig fitted(Background background) {
        return new MapViewportConfig(40, Camera.free(), true, background, 0.15f, false, 1.0f);
    }

    public static MapViewportConfig minimap(double focusX, double focusZ, float zoom) {
        return minimap(focusX, focusZ, zoom, Background.none(), 0.25f);
    }

    public static MapViewportConfig minimap(
            double focusX, double focusZ, float zoom, Background background, float fadeSize) {
        return new MapViewportConfig(0, Camera.follow(focusX, focusZ, zoom), false, background, fadeSize, false, 1.0f);
    }

    public static MapViewportConfig embeddedCover(int margin, Background background, float fadeSize) {
        return new MapViewportConfig(margin, Camera.free(), false, background, fadeSize, true, 1.0f);
    }

    public static MapViewportConfig embeddedCover(int margin, float fadeSize) {
        return embeddedCover(margin, Background.none(), fadeSize);
    }

    public MapViewportConfig withOpacity(float opacity) {
        return new MapViewportConfig(
                margin, camera, animateReveal, background, edgeFadeRatio, coverViewport, opacity);
    }

    public int contentPadding() {
        return background instanceof Background.FixedTiles fixed ? fixed.padding() : 0;
    }

    public float revealProgress(float normalizedProgress) {
        return animateReveal ? normalizedProgress : 1.0f;
    }

    /** Supply four corners and at least one edge and centre tile. */
    public record TileSet(
            List<ResourceLocation> corners, List<ResourceLocation> edges, List<ResourceLocation> centers, int tilePixels) {
        public TileSet {
            corners = List.copyOf(corners);
            edges = List.copyOf(edges);
            centers = List.copyOf(centers);
            if (corners.size() < 4 || edges.isEmpty() || centers.isEmpty() || tilePixels <= 0) {
                throw new IllegalArgumentException("TileSet requires 4 corners, edges, centers, and positive tilePixels");
            }
        }

        public static TileSet numbered(String basePath, int corners, int edges, int centers, int tilePixels) {
            return new TileSet(
                    numberedLocations(basePath, "corner-", corners),
                    numberedLocations(basePath, "edge-", edges),
                    numberedLocations(basePath, "center-", centers),
                    tilePixels);
        }

        private static List<ResourceLocation> numberedLocations(String basePath, String prefix, int count) {
            return IntStream.range(1, count + 1)
                    .mapToObj(i -> RegistryCompat.getLocation(basePath + prefix + i + ".png"))
                    .toList();
        }
    }

    public sealed interface Camera permits Camera.Free, Camera.Follow, Camera.World {
        static Camera free() {
            return Free.INSTANCE;
        }

        static Camera follow(double x, double z, float zoom) {
            return new Follow(x, z, zoom);
        }

        static Camera world(double x, double z, double pixelsPerBlock) {
            return world(x, z, pixelsPerBlock, x, z, pixelsPerBlock, false);
        }

        static Camera world(double x, double z, double pixelsPerBlock,
                double targetX, double targetZ, double targetPixelsPerBlock, boolean easing) {
            return new World(x, z, pixelsPerBlock, targetX, targetZ, targetPixelsPerBlock, easing);
        }

        record World(double x, double z, double scale, double targetX, double targetZ,
                     double targetScale, boolean easing) implements Camera {}

        enum Free implements Camera {
            INSTANCE
        }

        record Follow(double x, double z, float zoom) implements Camera {}
    }

    public sealed interface Background permits Background.None, Background.Tiled, Background.FixedTiles {
        static Background none() {
            return None.INSTANCE;
        }

        static Background tiled(TileSet tiles) {
            return new Tiled(tiles);
        }

        static Background fixedTiles(TileSet tiles, int count, int padding) {
            return new FixedTiles(tiles, count, padding);
        }

        enum None implements Background {
            INSTANCE
        }

        record Tiled(TileSet tiles) implements Background {
            public Tiled {
                Objects.requireNonNull(tiles, "tiles");
            }
        }

        record FixedTiles(TileSet tiles, int count, int padding) implements Background {
            public FixedTiles {
                Objects.requireNonNull(tiles, "tiles");
                count = Math.max(3, count);
                padding = Math.max(0, padding);
            }
        }
    }
}
