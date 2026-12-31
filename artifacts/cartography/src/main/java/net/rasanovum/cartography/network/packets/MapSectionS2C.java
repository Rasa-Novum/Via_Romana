package net.rasanovum.cartography.network.packets;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.Level;
import net.rasanovum.cartography.map.storage.ClientMapManager;
import net.rasanovum.cartography.map.terrain.TerrainSection;
import net.rasanovum.rosetta.network.RosettaPacket;

public record MapSectionS2C(long epoch, long batch, int x, int z, int section, long revision,
        int total, int offset, byte[] data) implements RosettaPacket {
    public static final int FRAGMENT = 24 * 1024;

    public MapSectionS2C {
        if (epoch <= 0 || batch <= 0 || total < 0 || total > TerrainSection.MAX_BYTES
                || offset < 0 || offset > total || data.length > FRAGMENT || data.length > total - offset
                || Math.abs((long) x) > 60000 || Math.abs((long) z) > 60000
                || (total == 0
                        ? section != -1 || offset != 0 || data.length != 0
                        : !TerrainSection.valid(section) || revision <= 0 || data.length == 0)) {
            throw new IllegalArgumentException("Invalid terrain section fragment");
        }
    }

    public static MapSectionS2C finished(long epoch, long batch) {
        return new MapSectionS2C(epoch, batch, 0, 0, -1, 0, 0, 0, new byte[0]);
    }

    public MapSectionS2C(FriendlyByteBuf buffer) {
        this(buffer.readLong(), buffer.readLong(), buffer.readInt(), buffer.readInt(), buffer.readVarInt(),
                buffer.readLong(), buffer.readVarInt(), buffer.readVarInt(), buffer.readByteArray(FRAGMENT));
    }

    public void write(FriendlyByteBuf buffer) {
        buffer.writeLong(epoch);
        buffer.writeLong(batch);
        buffer.writeInt(x);
        buffer.writeInt(z);
        buffer.writeVarInt(section);
        buffer.writeLong(revision);
        buffer.writeVarInt(total);
        buffer.writeVarInt(offset);
        buffer.writeByteArray(data);
    }

    public void handle(Level level) {
        if (level != null && level.isClientSide()) {
            ClientMapManager.getInstance().acceptSection(this);
        }
    }
}
