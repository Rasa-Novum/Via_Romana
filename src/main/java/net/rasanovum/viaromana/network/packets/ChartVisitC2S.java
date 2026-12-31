package net.rasanovum.viaromana.network.packets;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.rasanovum.rosetta.network.RosettaPacket;
import net.rasanovum.viaromana.network.ServerRequestValidator;

public record ChartVisitC2S(Kind kind, BlockPos node, BlockPos sign) implements RosettaPacket {
    public enum Kind {
        START, SAMPLE, SIGN, CANCEL
    }

    public ChartVisitC2S(FriendlyByteBuf buffer) {
        this(buffer.readEnum(Kind.class), buffer.readBlockPos(), buffer.readBlockPos());
    }

    public void write(FriendlyByteBuf buffer) {
        buffer.writeEnum(kind);
        buffer.writeBlockPos(node);
        buffer.writeBlockPos(sign);
    }

    public void handle(ServerLevel level, ServerPlayer player) {
        ServerRequestValidator.visit(level, player, this);
    }
}
