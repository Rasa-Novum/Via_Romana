package net.rasanovum.viaromana.network.packets;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.rasanovum.rosetta.network.RosettaPacket;
import net.rasanovum.viaromana.core.LinkHandler;

public record SignUnlinkRequestC2S(BlockPos signPos) implements RosettaPacket {
    public SignUnlinkRequestC2S(FriendlyByteBuf buf) {
        this(buf.readBlockPos());
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeBlockPos(signPos);
    }

    public void handle(ServerLevel level, ServerPlayer player) {
        LinkHandler.unlinkSignFromNode(level, player, signPos);
    }
}
