package net.rasanovum.cartography.map;

import net.minecraft.world.level.block.state.BlockState;

final class CeilingColumnScanner {
    static final int SOLID_WALL_Y = Integer.MIN_VALUE;
    private static final int MIN_CAVITY_HEIGHT = 3;
    private static final int MAX_FLUID_DEPTH = 8;

    private CeilingColumnScanner() {}

    static Heights scan(ChunkPixelRenderer.BlockProvider blocks, int minY, int maxY, int logicalHeight) {
        int topY = Math.min(maxY, minY + logicalHeight) - 1;
        int wallY = minY + Math.max(0, topY - minY) / 2;
        int[] surface = new int[256];
        int[] fluid = new int[256];
        int[] floor = new int[256];
        for (int index = 0; index < 256; index++) {
            int x = index & 15;
            int z = index >> 4;
            int surfaceY = findSurface(blocks, x, z, minY, topY);
            surface[index] = surfaceY;
            // A wall has no surface height. Use the sample height channel for its interior block.
            int sampleY = surfaceY == SOLID_WALL_Y ? wallY : surfaceY;
            fluid[index] = sampleY;
            floor[index] = surfaceY == SOLID_WALL_Y ? sampleY : findFloor(blocks, x, z, minY, surfaceY);
        }
        return new Heights(surface, fluid, floor);
    }

    private static int findSurface(ChunkPixelRenderer.BlockProvider blocks, int x, int z, int minY, int topY) {
        int air = 0;
        int fallback = SOLID_WALL_Y;
        int y = topY;
        while (y >= minY) {
            int sectionY = y >> 4;
            int bottomY = Math.max(minY, sectionY << 4);
            boolean uniform = blocks.canSkipSection(sectionY);
            while (y >= bottomY) {
                int run = uniform ? y - bottomY + 1 : 1;
                BlockState state = blocks.get(x, y, z);
                if (state == null || state.isAir()) {
                    air += run;
                } else {
                    if (air >= MIN_CAVITY_HEIGHT) return y;
                    if (air > 0 && fallback == SOLID_WALL_Y) fallback = y;
                    air = 0;
                }
                y -= run;
            }
        }
        return fallback;
    }

    private static int findFloor(ChunkPixelRenderer.BlockProvider blocks, int x, int z, int minY, int surfaceY) {
        if (blocks.get(x, surfaceY, z).getFluidState().isEmpty()) return surfaceY;
        int limit = Math.max(minY, surfaceY - MAX_FLUID_DEPTH);
        for (int y = surfaceY - 1; y >= limit; y--) {
            BlockState state = blocks.get(x, y, z);
            if (state == null || state.isAir() || !state.getFluidState().isEmpty()) continue;
            //? if <1.20 {
            /*if (state.getMaterial().isSolid()) return y;
            *///?} else {
            if (state.isSolid()) return y;
            //?}
        }
        return limit;
    }

    record Heights(int[] surface, int[] fluid, int[] floor) {}
}
