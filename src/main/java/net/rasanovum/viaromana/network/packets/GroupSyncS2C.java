package net.rasanovum.viaromana.network.packets;

import java.util.List;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.rasanovum.nexus.minecraft.NetworkCodec;
import net.rasanovum.rosetta.network.PacketCollections;
import net.rasanovum.rosetta.network.PacketPages;
import net.rasanovum.rosetta.network.RosettaPacket;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.api.group.Group;
import net.rasanovum.viaromana.group.GroupRegistry;
import org.jetbrains.annotations.Nullable;

public record GroupSyncS2C(
        ResourceKey<Level> dimension, Mode mode, @Nullable UUID deletedId, List<Group> groups)
        implements
            RosettaPacket {
    public enum Mode {
        SNAPSHOT, UPSERT, DELETE
    }

    public GroupSyncS2C(FriendlyByteBuf buf) {
        this(
                readDimension(buf),
                buf.readEnum(Mode.class),
                PacketCollections.readNullable(buf, in -> in.readUUID()),
                PacketCollections.read(buf, GroupRegistry.MAX_GROUPS, Group.CODEC::read));
    }

    private static ResourceKey<Level> readDimension(FriendlyByteBuf buf) {
        NetworkCodec.bounded(buf.readableBytes(), PacketPages.MAX_BYTES);
        return RegistryCompat.dimensionKey(buf.readResourceLocation());
    }

    public void write(FriendlyByteBuf buf) {
        int start = buf.writerIndex();
        NetworkCodec.bounded(groups.size(), GroupRegistry.MAX_GROUPS);
        buf.writeResourceLocation(RegistryCompat.keyLocation(dimension));
        buf.writeEnum(mode);
        PacketCollections.writeNullable(buf, deletedId, (out, id) -> out.writeUUID(id));
        PacketCollections.write(buf, groups, Group.CODEC::write);
        NetworkCodec.bounded(buf.writerIndex() - start, PacketPages.MAX_BYTES);
    }
}
