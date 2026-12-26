package net.rasanovum.cartography.map;

import java.util.List;
import net.minecraft.core.BlockPos;

public record TerrainClearing(List<BlockPos> centres, float distance) {
    public static final TerrainClearing NONE = new TerrainClearing(List.of(), 0.0f);
    public static final float INNER_RADIUS = 8.0f;
    public static final float MIN_DISTANCE = 0.25f;

    public TerrainClearing {
        centres = centres == null || centres.isEmpty() ? List.of() : List.copyOf(centres);
        distance = centres.isEmpty() ? 0.0f : Math.max(MIN_DISTANCE, distance);
    }

    public static float radius(float clearingDistance) {
        return INNER_RADIUS + 16.0f * Math.max(MIN_DISTANCE, clearingDistance);
    }
}

