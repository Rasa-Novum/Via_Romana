package net.rasanovum.viaromapa;

import eu.midnightdust.lib.config.MidnightConfig;

public class ViaRomapaConfig extends MidnightConfig {
    public static final String WORLD_MAP = "world_map";
    public static final String MINIMAP = "minimap";

    @Entry(category = WORLD_MAP, min = 0.0f, max = 1.5f, isSlider = true, precision = 20)
    public static float cloud_density = 0.85f;

    @Entry(category = WORLD_MAP, min = 0.25f, max = 1.0f, isSlider = true, precision = 20)
    public static float cloud_render_scale = 1.0f;

    @Entry(category = WORLD_MAP, min = 0.2f, max = 1.0f, isSlider = true, precision = 20)
    public static float map_lod_threshold = 0.4f;

    @Entry(category = WORLD_MAP)
    public static boolean weather_rendering = true;

    @Entry(category = WORLD_MAP)
    public static boolean show_coordinates_tooltip = true;

    @Entry(category = MINIMAP)
    public static boolean minimap_enabled = true;

    @Entry(category = MINIMAP, min = 0.5f, max = 4.0f, isSlider = true, precision = 20)
    public static float minimap_zoom_level = 1.25f;

    @Entry(category = MINIMAP, min = 64, max = 256, isSlider = true)
    public static int minimap_size = 128;

    @Entry(category = MINIMAP)
    public static MinimapCorner minimap_corner = MinimapCorner.TOP_RIGHT;

    public enum MinimapCorner {
        TOP_RIGHT,
        TOP_LEFT,
        BOTTOM_RIGHT,
        BOTTOM_LEFT
    }
}
