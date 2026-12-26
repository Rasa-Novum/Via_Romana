package net.rasanovum.nexus.minecraft;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.rasanovum.rosetta.network.PacketCollections;
import net.rasanovum.rosetta.network.RosettaNetwork;
import net.rasanovum.rosetta.network.RosettaPacket;

public record WalkPathPacket(ResourceLocation owner, List<BlockPos> path, String driftMessage, String destination)
        implements RosettaPacket {
    public static final int MAX_POSITIONS = 65_536;

    public WalkPathPacket {
        NetworkCodec.bounded(path.size(), MAX_POSITIONS);
        path = path.stream().map(BlockPos::immutable).toList();
        driftMessage = driftMessage == null ? "" : driftMessage;
        destination = destination == null ? "" : destination;
    }

    public static void send(
            ServerPlayer player, ResourceLocation owner, List<BlockPos> path, String driftTranslationKey) {
        send(player, owner, path, driftTranslationKey, "");
    }

    public static void send(
            ServerPlayer player,
            ResourceLocation owner,
            List<BlockPos> path,
            String driftTranslationKey,
            String destination) {
        RosettaNetwork.sendToPlayer(new WalkPathPacket(owner, path, driftTranslationKey, destination), player);
    }

    public static WalkPathPacket read(FriendlyByteBuf buffer) {
        return new WalkPathPacket(
                buffer.readResourceLocation(),
                PacketCollections.read(buffer, MAX_POSITIONS, buf -> buf.readBlockPos()),
                buffer.readUtf(),
                buffer.readUtf());
    }

    public void write(FriendlyByteBuf buffer) {
        buffer.writeResourceLocation(owner);
        PacketCollections.write(buffer, path, (buf, pos) -> buf.writeBlockPos(pos));
        buffer.writeUtf(driftMessage);
        buffer.writeUtf(destination);
    }

    public void handle(Level level, Player player) {
        if (level != null && level.isClientSide()) Client.start(this);
    }

    private static final class Client {
        static void start(WalkPathPacket packet) {
            WalkingController.startWalking(
                    packet.owner(),
                    packet.path(),
                    Component.translatable(packet.driftMessage()),
                    packet.destination());
        }
    }
}
