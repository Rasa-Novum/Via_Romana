package net.rasanovum.cartography.client.map;

import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.rasanovum.cartography.map.MapArea;
import net.rasanovum.cartography.map.TerrainClearing;

/** Empty clearings reveal all detail. Nonpositive wave IDs reveal immediately. */
@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public record MapScene(MapArea area, List<Line> lines, List<BlockPos> clearings, Map<BlockPos, Integer> waves, List<MapVectorLayer> vectors) {
    public static final float CLEARING_INNER_RADIUS = TerrainClearing.INNER_RADIUS;
    public static final float MIN_CLEARING_DISTANCE = TerrainClearing.MIN_DISTANCE;

    public MapScene {
        lines = List.copyOf(lines);
        clearings = List.copyOf(clearings);
        waves = Map.copyOf(waves);
        vectors = List.copyOf(vectors);
    }

    public MapScene(MapArea area, List<Line> lines, List<BlockPos> clearings, Map<BlockPos, Integer> waves) {
        this(area, lines, clearings, waves, List.of());
    }

    public MapScene(MapArea area) {
        this(area, List.of(), List.of(), Map.of());
    }

    public static MapScene world(ResourceKey<Level> dimension) {
        return new MapScene(MapArea.world(dimension));
    }

    public static float clearingRadius(float clearingDistance) {
        return TerrainClearing.radius(clearingDistance);
    }

    public record Line(
            BlockPos a, BlockPos b, int waveA, int waveB, boolean dashed, double dashDistance, int color) {
        /** Sentinel meaning inherit {@link MapStyle#lineColor()}. */
        public static final int DEFAULT_COLOR = -1;

        public Line(BlockPos a, BlockPos b, int waveA, int waveB) {
            this(a, b, waveA, waveB, false, 0, DEFAULT_COLOR);
        }

        public Line(BlockPos a, BlockPos b, int waveA, int waveB, boolean dashed, double dashDistance) {
            this(a, b, waveA, waveB, dashed, dashDistance, DEFAULT_COLOR);
        }

        public Line withColor(int rgb) {
            return new Line(a, b, waveA, waveB, dashed, dashDistance, rgb & 0xFFFFFF);
        }

        public int dashPhase(double scale, float radius, float start) {
            // Match the shader period in map_path_body.glsl even when the reveal clips the start.
            double length = Math.hypot((double) b.getX() - a.getX(), (double) b.getZ() - a.getZ());
            double period = Math.max(10.0, radius * 8.0);
            double distance = (dashDistance + length * start) * scale;
            return (int) Math.round((distance % period + period) % period / period * 254.0);
        }
    }
}
