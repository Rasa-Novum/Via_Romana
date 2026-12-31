package net.rasanovum.viaromana;

import com.google.common.collect.Lists;
import eu.midnightdust.lib.config.MidnightConfig;
import java.util.List;
import net.rasanovum.rosetta.config.ServerSetting;

public class ViaRomanaConfig extends MidnightConfig {
    public static final String CHARTING = "charting";
    public static final String MAP = "map";
    public static final String TRAVEL = "travel";
    public static final String VISUALS = "visuals";

    public static final String DISABLED_DESCRIPTION = "\n • Server Managed";

    @ServerSetting(disabledDescription = DISABLED_DESCRIPTION)
    @Entry(category = CHARTING, min = 1, max = 8, isSlider = true)
    public static volatile int infrastructure_check_radius = 2;

    @ServerSetting(disabledDescription = DISABLED_DESCRIPTION)
    @Entry(category = CHARTING, min = 0f, max = 1f, isSlider = true)
    public static volatile float path_quality_threshold = 0.3f;

    @ServerSetting(disabledDescription = DISABLED_DESCRIPTION)
    @Entry(category = CHARTING, min = 1, max = 16, isSlider = true)
    public static volatile int node_distance_minimum = 4;

    @ServerSetting(disabledDescription = DISABLED_DESCRIPTION)
    @Entry(category = CHARTING, min = 2, max = 32, isSlider = true)
    public static volatile int node_distance_maximum = 8;

    @ServerSetting(disabledDescription = DISABLED_DESCRIPTION)
    @Entry(category = CHARTING, min = 1, max = 16, isSlider = true)
    public static volatile int node_utility_distance = 3;

    @ServerSetting(disabledDescription = DISABLED_DESCRIPTION)
    @Entry(category = CHARTING)
    public static volatile List<String> path_block_ids = Lists.newArrayList(
            "minecraft:dirt_path",
            //? if >=1.19
            "minecraft:packed_mud",
            "minecraft:coarse_dirt", "minecraft:rooted_dirt");

    @ServerSetting(disabledDescription = DISABLED_DESCRIPTION)
    @Entry(category = CHARTING)
    public static volatile List<String> path_block_tags = Lists.newArrayList();

    @ServerSetting(disabledDescription = DISABLED_DESCRIPTION)
    @Entry(category = CHARTING)
    public static volatile List<String> path_block_strings = Lists.newArrayList(
            "sandstone",
            "polished",
            "cobble",
            "brick",
            "smooth",
            "basalt",
            "path",
            "concrete",
            "pavement",
            "glazed",
            "tile",
            "_wall",
            "_fence",
            "_slab",
            "_stairs",
            "_wool",
            "_carpet",
            "_plank",
            "_log",
            "_wood",
            "rail",
            "_button",
            "_pressure_plate");

    @ServerSetting(disabledDescription = DISABLED_DESCRIPTION)
    @Entry(category = CHARTING)
    public static volatile List<String> block_string_blacklist =
            Lists.newArrayList("diagonalwalls:", "diagonalfences:", "diagonalwindows:");

    @ServerSetting(disabledDescription = DISABLED_DESCRIPTION)
    @Entry(category = CHARTING)
    public static volatile List<String> invalid_dimensions = Lists.newArrayList();

    @ServerSetting(requireCheats = true, disabledDescription = DISABLED_DESCRIPTION)
    @Entry(category = CHARTING)
    public static volatile boolean remove_node_on_invalid_path = false;

    @Comment(category = CHARTING)
    public static Comment charting_footer;

    @ServerSetting(disabledDescription = DISABLED_DESCRIPTION)
    @Entry(category = TRAVEL)
    public static volatile List<String> invalid_entities = Lists.newArrayList();

    @ServerSetting(disabledDescription = DISABLED_DESCRIPTION)
    @Entry(category = TRAVEL)
    public static volatile List<String> warp_block_ids = Lists.newArrayList(
            "via_romana:warp_block",
            //? if >=1.21 {
            "supplementaries:way_sign_wall",
            //?} else if >=1.20 {
            /*"supplementaries:sign_post_wall",
            *///?}
            "supplementaries:doormat"
    );

    @ServerSetting(disabledDescription = DISABLED_DESCRIPTION)
    @Entry(category = TRAVEL)
    public static volatile List<String> warp_block_tags = Lists.newArrayList("minecraft:all_signs");

    @ServerSetting(disabledDescription = DISABLED_DESCRIPTION)
    @Entry(category = TRAVEL, min = 0, max = 10, isSlider = true)
    public static volatile int travel_cost = 0;

    @ServerSetting(disabledDescription = DISABLED_DESCRIPTION)
    @Entry(category = TRAVEL, min = 0, max = 10, isSlider = true)
    public static volatile int distance_cost_minimum_levels = 1;

    public enum TravelMode { TELEPORT, IMMERSIVE, NONE }

    @ServerSetting(disabledDescription = DISABLED_DESCRIPTION)
    @Entry(category = TRAVEL)
    public static volatile TravelMode travel_mode = TravelMode.TELEPORT;

    @ServerSetting(disabledDescription = DISABLED_DESCRIPTION)
    @Entry(category = TRAVEL, min = 0, max = 120, isSlider = true)
    public static volatile int travel_fatigue = 6;

    @ServerSetting(disabledDescription = DISABLED_DESCRIPTION)
    @Entry(category = TRAVEL, min = 0, max = 100, isSlider = true)
    public static volatile int path_speed_boost = 40;

    @Comment(category = TRAVEL)
    public static Comment travel_footer;

    @ServerSetting(disabledDescription = DISABLED_DESCRIPTION)
    @Entry(category = MAP, min = 2, max = 32, isSlider = true)
    public static volatile int fog_of_war_distance = 10;

    @Entry(category = MAP, min = 0.5f, max = 10f, isSlider = true)
    public static float spline_animation_time = 2.0f;

    @Entry(category = MAP, min = 2, max = 14, isSlider = true)
    public static int map_atlas_max_rows = 14;

    @ServerSetting(disabledDescription = DISABLED_DESCRIPTION)
    @Entry(category = MAP, min = 0, max = 60, isSlider = true)
    public static volatile int map_refresh_interval = 10;

    @ServerSetting(disabledDescription = DISABLED_DESCRIPTION)
    @Entry(category = MAP)
    public static volatile boolean display_all_blocks = true;

    @ServerSetting(disabledDescription = DISABLED_DESCRIPTION)
    @Entry(category = MAP)
    public static volatile List<String> map_color_overrides = Lists.newArrayList("minecraft:dirt_path=13");

    @ServerSetting(disabledDescription = DISABLED_DESCRIPTION)
    @Entry(category = MAP)
    public static volatile boolean remote_map_access = true;

    @Comment(category = MAP)
    public static Comment map_footer;

    @Entry(category = VISUALS, min = 0f, max = 1f, isSlider = true)
    public static float node_vignette_opacity = 1.0f;

    @Entry(category = VISUALS, min = 0.0f, max = 1.5f, isSlider = true, precision = 20)
    public static float cloud_density = 0.85f;

    @Entry(category = VISUALS, min = 0.25f, max = 1.0f, isSlider = true, precision = 20)
    public static float cloud_render_scale = 1.0f;

    @Entry(category = VISUALS, min = 0.2f, max = 1.0f, isSlider = true, precision = 20)
    public static float map_lod_threshold = 0.4f;

    @ServerSetting(disabledDescription = DISABLED_DESCRIPTION)
    @Entry(category = VISUALS)
    public static volatile boolean enable_teleport_particles = true;

    @Entry(category = VISUALS)
    public static boolean enable_sign_particles = true;

    @Entry(category = VISUALS)
    public static boolean enable_custom_cursor = true;

    @ServerSetting(disabledDescription = DISABLED_DESCRIPTION)
    @Entry(category = VISUALS)
    public static volatile boolean no_gui_charting = false;

    @Entry(category = VISUALS)
    public static LoggingEnum logging_enum = LoggingEnum.NONE;

    public enum LoggingEnum {
        NONE,
        ADMIN,
        DEBUG
    }
}
