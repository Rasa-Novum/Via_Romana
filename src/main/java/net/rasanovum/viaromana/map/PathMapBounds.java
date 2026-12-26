package net.rasanovum.viaromana.map;

import java.util.Collection;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.rasanovum.cartography.map.*;
import net.rasanovum.viaromana.path.ScopeNetwork;

public record PathMapBounds(BlockPos minBlock, BlockPos maxBlock) {
    public MapCoverage coverage() {
        return MapCoverage.of(minBlock.getX(), minBlock.getZ(), maxBlock.getX(), maxBlock.getZ());
    }

    public static final float MAP_BOUNDS_PADDING_PERCENTAGE = 0.1f;
    public static final int MAP_BOUNDS_MIN_PADDING = 16;

    public static int calculateUniformPadding(int contentWidth, int contentHeight) {
        int maxDim = Math.max(contentWidth, contentHeight);
        return Math.max(MAP_BOUNDS_MIN_PADDING, (int) (maxDim * MAP_BOUNDS_PADDING_PERCENTAGE));
    }

    public static PathMapBounds calculateMapBounds(Collection<Long> nodeLongs) {
        if (nodeLongs == null || nodeLongs.isEmpty()) return null;

        return paddedBounds(ScopeNetwork.fromPacked(nodeLongs));
    }

    public static PathMapBounds calculateMapBounds(BlockPos min, BlockPos max) {
        int padding = calculateUniformPadding(max.getX() - min.getX(), max.getZ() - min.getZ());
        BlockPos paddedMin = new BlockPos(min.getX() - padding, min.getY(), min.getZ() - padding);
        BlockPos paddedMax = new BlockPos(max.getX() + padding, max.getY(), max.getZ() + padding);
        return new PathMapBounds(paddedMin, paddedMax);
    }

    public static PathMapBounds boundsForScope(ScopeNetwork scope) {
        return paddedBounds(scope.bounds());
    }

    public static PathMapBounds paddedBounds(BoundingBox box) {
        return calculateMapBounds(
                new BlockPos(box.minX(), box.minY(), box.minZ()),
                new BlockPos(box.maxX(), box.maxY(), box.maxZ()));
    }

    public static MapArea areaForScope(ResourceKey<Level> dimension, ScopeNetwork scope) {
        PathMapBounds bounds = boundsForScope(scope);
        return new MapArea(
                dimension,
                scope.id(),
                bounds.minBlock().getX(),
                bounds.minBlock().getZ(),
                bounds.maxBlock().getX(),
                bounds.maxBlock().getZ());
    }
}
