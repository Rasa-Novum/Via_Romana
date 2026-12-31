package net.rasanovum.viaromana.network.packets;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.rasanovum.rosetta.network.PacketCollections;
import net.rasanovum.rosetta.network.RosettaPacket;
import net.rasanovum.viaromana.travel.TravelService;

public record TeleportRequestC2S(BlockPos originSignPos, BlockPos destinationPos, boolean autoWalkRequested)
        implements
            RosettaPacket {
    public TeleportRequestC2S(FriendlyByteBuf buf) {
        this(PacketCollections.readNullable(buf, in -> in.readBlockPos()), buf.readBlockPos(), buf.readBoolean());
    }

    public void write(FriendlyByteBuf buf) {
        PacketCollections.writeNullable(buf, originSignPos, (out, pos) -> out.writeBlockPos(pos));
        buf.writeBlockPos(destinationPos);
        buf.writeBoolean(autoWalkRequested);
    }

    public void handle(ServerLevel level, ServerPlayer player) {
        TravelService.requestTravel(player, originSignPos, destinationPos, autoWalkRequested);
    }
}
