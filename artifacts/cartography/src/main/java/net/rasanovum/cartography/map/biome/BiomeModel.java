package net.rasanovum.cartography.map.biome;

/** Seeded climate data must stay local to the integrated server. */
public record BiomeModel(
        String graph,
        int[] noise,
        int[] tree,
        int sampleY,
        long zoomSeed,
        float lowDepthShift,
        float highDepthShift,
        boolean water,
        String waterDepthGraph,
        int seaLevel) {
    public static final int TREE_WORDS = 9;

    public int nodes() {
        return tree.length / TREE_WORDS;
    }

    public int quartY() {
        return (sampleY - 2) >> 2;
    }
}
