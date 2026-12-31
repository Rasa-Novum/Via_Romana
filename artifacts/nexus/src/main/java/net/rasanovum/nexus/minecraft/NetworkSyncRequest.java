package net.rasanovum.nexus.minecraft;

import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.rasanovum.rosetta.network.RosettaPacket;

public record NetworkSyncRequest(ResourceLocation networkId, ResourceKey<Level> dimension, UUID session)
        implements
            RosettaPacket {
    public static NetworkSyncRequest read(FriendlyByteBuf buffer) {
        return new NetworkSyncRequest(
                buffer.readResourceLocation(),
                NetworkRuntime.readDimension(buffer),
                buffer.readUUID());
    }

    public void write(FriendlyByteBuf buffer) {
        buffer.writeResourceLocation(networkId);
        NetworkRuntime.writeDimension(buffer, dimension);
        buffer.writeUUID(session);
    }

    public void handle(Level level, Player player) {
        if (player instanceof ServerPlayer serverPlayer) {
            MinecraftNetwork<?, ?> network = NetworkRuntime.find(networkId);
            if (network == null) {
                NetworkRuntime.LOGGER.debug("Ignoring graph request for unknown network {}", networkId);
                return;
            }
            network.subscribe(serverPlayer, dimension, session);
        }
    }
}
