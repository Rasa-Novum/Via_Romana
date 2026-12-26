package net.rasanovum.cartography.map.terrain;

import net.minecraft.world.level.material.MapColor;

public final class PackedMapColor {
    private static final TerrainPyramid.Sample[] COLORS = new TerrainPyramid.Sample[256];

    static {
        for (int i = 0; i < COLORS.length; i++) {
            int raw = MapColor.byId(i >>> 2).col;
            int brightness = switch (i & 3) {
                case 0 -> 180;
                case 1 -> 220;
                case 2 -> 255;
                default -> 135;
            };
            int r = (raw >>> 16 & 255) * brightness / 255;
            int g = (raw >>> 8 & 255) * brightness / 255;
            int b = (raw & 255) * brightness / 255;
            COLORS[i] = new TerrainPyramid.Sample(r << 16 | g << 8 | b, i >>> 2 == MapColor.WATER.id, 0);
        }
    }

    private PackedMapColor() {}

    public static int rgb(int packed) {
        return sample(packed).rgb();
    }

    public static TerrainPyramid.Sample sample(int packed) {
        return COLORS[packed & 255];
    }
}
