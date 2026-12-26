package net.rasanovum.viaromana.client.map;

import net.rasanovum.cartography.client.map.MapStyle;
import net.rasanovum.cartography.client.map.MapViewportConfig;
import net.rasanovum.viaromana.ViaRomanaConfig;

public final class PathMapStyle {
    public static final int PATH_COLOR = 0xFFFFFF;
    public static final float PATH_OPACITY = 1.0f;
    public static final float EDGE_GRAIN = 1.0f;
    public static final MapViewportConfig.TileSet PARCHMENT_TILES = MapViewportConfig.TileSet.numbered(
            "via_romana:textures/screens/background_tile/", 4, 12, 4, 32);
    public static final MapViewportConfig.Background PARCHMENT_BACKGROUND =
            MapViewportConfig.Background.tiled(PARCHMENT_TILES);
    private static final float MAP_OPACITY = 0.6f;
    private static final boolean WEATHER_RENDERING = true;

    private static MapStyle current;

    private PathMapStyle() {}

    public static MapStyle get() {
        int clearingDistance = ViaRomanaConfig.fog_of_war_distance;
        float cloudDensity = MapStyle.sanitizeCloudDensity(ViaRomanaConfig.cloud_density);
        float cloudRenderScale = MapStyle.sanitizeCloudRenderScale(ViaRomanaConfig.cloud_render_scale);
        float lodThreshold = MapStyle.sanitizeLodThreshold(ViaRomanaConfig.map_lod_threshold);
        if (current == null
                || current.clearingDistance() != clearingDistance
                || current.cloudDensity() != cloudDensity
                || current.cloudRenderScale() != cloudRenderScale
                || current.lodThreshold() != lodThreshold) {
            current = new MapStyle(MAP_OPACITY, cloudDensity, PATH_COLOR,
                    PATH_OPACITY, clearingDistance, WEATHER_RENDERING, EDGE_GRAIN,
                    cloudRenderScale, lodThreshold);
        }
        return current;
    }
}
