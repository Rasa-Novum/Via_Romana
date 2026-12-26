package net.rasanovum.cartography.map;

/** Chamfer weights are 2 for axial steps and 3 for diagonals. */
public final class LandDistanceField {
    public static final int MAX_DIST = 8;

    private LandDistanceField() {}

    public static void propagate(byte[] distances, int width, int height) {
        propagate(distances, width, height, 1);
        propagate(distances, width, height, -1);
    }

    private static void propagate(byte[] landDist, int sampleWidth, int height, int step) {
        int startX = step > 0 ? 0 : sampleWidth - 1;
        int startZ = step > 0 ? 0 : height - 1;
        for (int z = startZ; z >= 0 && z < height; z += step) {
            int previousRow = (z - step) * sampleWidth;
            for (int x = startX; x >= 0 && x < sampleWidth; x += step) {
                int index = z * sampleWidth + x;
                int distance = landDist[index];
                if (distance == 0) {
                    continue;
                }
                if (x != startX) {
                    distance = Math.min(distance, landDist[index - step] + 2);
                }
                if (z != startZ) {
                    distance = Math.min(distance, landDist[previousRow + x] + 2);
                    if (x > 0) {
                        distance = Math.min(distance, landDist[previousRow + x - 1] + 3);
                    }
                    if (x + 1 < sampleWidth) {
                        distance = Math.min(distance, landDist[previousRow + x + 1] + 3);
                    }
                }
                landDist[index] = (byte) distance;
            }
        }
    }
}
