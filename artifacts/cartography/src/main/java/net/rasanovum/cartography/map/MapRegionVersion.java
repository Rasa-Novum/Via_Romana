package net.rasanovum.cartography.map;

import net.minecraft.network.FriendlyByteBuf;

public record MapRegionVersion(int x, int z, long terrain, long source, boolean complete) {
    public MapRegionVersion {
        if (Math.abs((long) x) > 60000
                || Math.abs((long) z) > 60000
                || terrain < 0
                || source < 0) {
            throw new IllegalArgumentException("Invalid map region");
        }
    }

    public long key() {
        return key(x, z);
    }

    public static long key(int x, int z) {
        return (x & 0xffffffffL) | ((long) z << 32);
    }

    public MapRegionVersion(FriendlyByteBuf buffer) {
        this(buffer.readInt(), buffer.readInt(), buffer.readLong(), buffer.readLong(), buffer.readBoolean());
    }

    public void write(FriendlyByteBuf buffer) {
        buffer.writeInt(x);
        buffer.writeInt(z);
        buffer.writeLong(terrain);
        buffer.writeLong(source);
        buffer.writeBoolean(complete);
    }
}
