package net.rasanovum.cartography.network.packets;

import java.util.List;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.rasanovum.cartography.map.MapCoverage;
import net.rasanovum.cartography.map.MapRegionVersion;
import net.rasanovum.cartography.map.storage.ClientMapManager;
import net.rasanovum.rosetta.network.PacketCollections;
import net.rasanovum.rosetta.network.RosettaPacket;
import net.rasanovum.rosetta.util.RegistryCompat;

/** Zero parts marks a delta within the current epoch. */
public record MapManifestS2C(
        ResourceKey<Level> dimension,
        UUID world,
        long epoch,
        int part,
        int parts,
        boolean reset,
        List<MapRegionVersion> regions, List<Long> removed)
        implements
            RosettaPacket {
    public static final int PAGE_SIZE = 256;
    public static final int MAX_REGIONS = MapCoverage.MAX_REGIONS;

    public MapManifestS2C {
        if (regions.size() > PAGE_SIZE || removed.size() > PAGE_SIZE || parts < 0
                || (parts == 0
                        ? part != 0 || reset
                        : parts > MAX_REGIONS / PAGE_SIZE
                                || part < 0 || part >= parts || !removed.isEmpty())) {
            throw new IllegalArgumentException("Invalid map manifest");
        }
        regions = List.copyOf(regions);
        removed = List.copyOf(removed);
    }

    public boolean delta() { return parts == 0; }

    public MapManifestS2C(FriendlyByteBuf buffer) {
        this(
                RegistryCompat.dimensionKey(RegistryCompat.getLocation(buffer.readUtf())),
                buffer.readUUID(),
                buffer.readLong(),
                buffer.readVarInt(),
                buffer.readVarInt(),
                buffer.readBoolean(),
                PacketCollections.read(buffer, PAGE_SIZE, MapRegionVersion::new),
                PacketCollections.read(buffer, PAGE_SIZE, FriendlyByteBuf::readLong));
    }

    public void write(FriendlyByteBuf buffer) {
        buffer.writeUtf(RegistryCompat.keyLocation(dimension).toString());
        buffer.writeUUID(world);
        buffer.writeLong(epoch);
        buffer.writeVarInt(part);
        buffer.writeVarInt(parts);
        buffer.writeBoolean(reset);
        PacketCollections.write(buffer, regions, (out, region) -> region.write(out));
        PacketCollections.write(buffer, removed, (out, key) -> out.writeLong(key));
    }

    public void handle(Level level, Player player) {
        if (level != null && level.isClientSide() && level.dimension().equals(dimension)) {
            ClientMapManager.getInstance().acceptManifest(this);
        }
    }
}
