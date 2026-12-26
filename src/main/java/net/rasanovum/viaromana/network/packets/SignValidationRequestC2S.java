package net.rasanovum.viaromana.network.packets;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.rasanovum.rosetta.network.RosettaNetwork;
import net.rasanovum.rosetta.network.RosettaPacket;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.path.PathNetwork;

public record SignValidationRequestC2S(BlockPos nodePos) implements RosettaPacket {
    public SignValidationRequestC2S(FriendlyByteBuf buf) {
        this(buf.readBlockPos());
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeBlockPos(nodePos);
    }

    public void handle(ServerLevel level, ServerPlayer player) {
        boolean isValid = PathNetwork.TYPE.server(level).node(nodePos.asLong()).isPresent();
        if (!isValid) ViaRomana.LOGGER.debug("Validation failed for destination at {}", nodePos);
        RosettaNetwork.sendToPlayer(new SignValidationResponseS2C(nodePos, isValid), player);
    }
}
