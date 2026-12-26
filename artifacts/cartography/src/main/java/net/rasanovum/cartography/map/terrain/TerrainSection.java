package net.rasanovum.cartography.map.terrain;

import net.rasanovum.cartography.map.TerrainSampleCodec;

/** Each wire group covers a 4x4 square of chunks within a region. */
public final class TerrainSection {
    public static final int BIOME = 0;
    public static final int WORLD_OVERVIEW = 1;
    public static final int FIRST_WORLD_GROUP = 2;
    public static final int GROUPS = 64;
    public static final int MAX_SECTION = FIRST_WORLD_GROUP + GROUPS - 1;
    public static final int MAX_BYTES = TerrainSampleCodec.MAX_SOURCE_BYTES + 128 + 1040;

    private TerrainSection() {}

    public static boolean valid(int section) {
        return section >= BIOME && section <= MAX_SECTION;
    }

    public static int group(int section) {
        if (section < FIRST_WORLD_GROUP || section > MAX_SECTION) {
            throw new IllegalArgumentException("Not a world group");
        }
        return section - FIRST_WORLD_GROUP;
    }
}
