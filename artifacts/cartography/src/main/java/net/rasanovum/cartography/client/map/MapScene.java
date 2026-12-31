package net.rasanovum.cartography.client.map;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.rasanovum.cartography.map.MapArea;
import net.rasanovum.cartography.map.TerrainClearing;

/** Empty clearings reveal all detail. Nonpositive wave IDs reveal immediately. */
@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public record MapScene(MapArea area, Paths paths, List<BlockPos> clearings, List<MapVectorLayer> vectors) {
    public static final float CLEARING_INNER_RADIUS = TerrainClearing.INNER_RADIUS;
    public static final float MIN_CLEARING_DISTANCE = TerrainClearing.MIN_DISTANCE;

    public MapScene {
        clearings = List.copyOf(clearings);
        vectors = List.copyOf(vectors);
    }

    public MapScene(MapArea area, List<Line> lines, List<BlockPos> clearings, Map<BlockPos, Integer> waves, List<MapVectorLayer> vectors) {
        this(area,
                new FixedPaths(List.copyOf(lines), Map.copyOf(waves), waves.isEmpty() ? 1 : Math.max(1, Collections.max(waves.values()))),
                clearings, vectors);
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

    public Predicate<BlockPos> revealedAt(float progress) {
        int threshold = progress >= 1 ? Integer.MAX_VALUE : Math.max(0, (int) (progress * paths.maxWave()));
        return pos -> paths.revealed(pos, threshold);
    }

    @FunctionalInterface
    public interface LineConsumer {
        void accept(Segment segment, int waveA, int waveB);
    }

    /** Immutable geometry. {@code visit} takes a wave number and {@code MapScene.revealedAt} takes normalized progress. */
    public interface Paths {
        int maxWave();
        int size();
        boolean revealed(BlockPos pos, int threshold);
        void visit(float wave, LineConsumer consumer);
    }

    private record FixedPaths(List<Line> lines, Map<BlockPos, Integer> waves, int maxWave) implements Paths {
        public int size() { return lines.size(); }

        public boolean revealed(BlockPos pos, int threshold) {
            Integer wave = waves.get(pos);
            return wave != null && wave <= threshold;
        }

        public void visit(float wave, LineConsumer consumer) {
            for (Line line : lines) {
                if (wave > Math.min(line.waveA(), line.waveB())) consumer.accept(line, line.waveA(), line.waveB());
            }
        }
    }

    public static float clearingRadius(float clearingDistance) {
        return TerrainClearing.radius(clearingDistance);
    }

    public record Line(
            BlockPos a, BlockPos b, int waveA, int waveB, boolean dashed, double dashDistance, int color) implements Segment {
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
    }

    public interface Segment {
        BlockPos a();
        BlockPos b();
        boolean dashed();
        double dashDistance();
        default int color() { return Line.DEFAULT_COLOR; }

        default int dashPhase(double scale, float radius, float start) {
            // Match the shader period in map_path_body.glsl even when the reveal clips the start.
            double length = Math.hypot((double) b().getX() - a().getX(), (double) b().getZ() - a().getZ());
            double period = Math.max(10.0, radius * 8.0);
            double distance = (dashDistance() + length * start) * scale;
            return (int) Math.round((distance % period + period) % period / period * 254.0);
        }
    }
}
