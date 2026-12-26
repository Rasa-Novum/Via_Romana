package net.rasanovum.cartography.map;

import net.rasanovum.cartography.map.terrain.TerrainTile;

public final class TerrainScale {
    private static final int MAX_VIEW_LEVEL = TerrainTile.MAX_LEVEL;

    private TerrainScale() {}

    public static final double DEFAULT_TRANSITION = 0.4;
    public static final double MIN_TRANSITION = 0.2;
    public static final double MAX_TRANSITION = 1.0;

    public static int detailLevelForScale(double physicalPixelsPerBlock, int previous, double transition) {
        double density = Math.max(1e-9, physicalPixelsPerBlock);
        double threshold = Math.max(MIN_TRANSITION, Math.min(MAX_TRANSITION, transition));
        int level = Math.max(0, Math.min(MAX_VIEW_LEVEL, previous));
        if (previous < 0) {
            while (level < MAX_VIEW_LEVEL && Math.scalb(density, level) < threshold) level++;
            return level;
        }
        while (level > 0 && Math.scalb(density, level - 1) > threshold * 1.1) level--;
        while (level < MAX_VIEW_LEVEL && Math.scalb(density, level) < threshold * 0.9) level++;
        return level;
    }
}
