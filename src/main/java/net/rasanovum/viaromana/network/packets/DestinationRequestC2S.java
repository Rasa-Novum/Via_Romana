package net.rasanovum.viaromana.network.packets;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.rasanovum.rosetta.network.RosettaPacket;
import net.rasanovum.viaromana.travel.TravelService;

public record DestinationRequestC2S(BlockPos sourceSignPos, boolean autoWalkRequested) implements RosettaPacket {
    public DestinationRequestC2S(FriendlyByteBuf buf) {
        this(buf.readBlockPos(), buf.readBoolean());
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeBlockPos(sourceSignPos);
        buf.writeBoolean(autoWalkRequested);
    }

    public void handle(ServerLevel level, ServerPlayer player) {
        TravelService.handleDestinationRequest(player, sourceSignPos, autoWalkRequested);
    }
}
