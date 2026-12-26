package net.rasanovum.nexus;

/** BlockPos packs signed X, Z and Y from high to low in 26, 26 and 12 bits. */
public final class PackedPosition {
    private PackedPosition() {}

    public static int x(long position) { return (int) (position >> 38); }

    public static int y(long position) { return (int) (position << 52 >> 52); }

    public static int z(long position) { return (int) (position << 26 >> 38); }

    public static long of(int x, int y, int z) {
        return ((long) x & 0x3FFFFFFL) << 38 | ((long) z & 0x3FFFFFFL) << 12 | (y & 0xFFFL);
    }

    public static long chunk(int x, int z) { return (x & 0xFFFFFFFFL) | ((long) z << 32); }

    public static long chunk(long position) { return chunk(x(position) >> 4, z(position) >> 4); }

    public static double distanceSquared(long a, long b) { return distanceSquared(x(a), y(a), z(a), b); }

    public static double distanceSquared(int x, int y, int z, long b) {
        double dx = x - x(b);
        double dy = y - y(b);
        double dz = z - z(b);
        return dx * dx + dy * dy + dz * dz;
    }
}
