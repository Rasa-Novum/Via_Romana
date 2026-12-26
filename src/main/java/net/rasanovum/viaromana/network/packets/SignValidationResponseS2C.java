package net.rasanovum.viaromana.network.packets;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.rasanovum.rosetta.network.RosettaPacket;

public record SignValidationResponseS2C(BlockPos nodePos, boolean isValid) implements RosettaPacket {
    public SignValidationResponseS2C(FriendlyByteBuf buf) {
        this(buf.readBlockPos(), buf.readBoolean());
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeBlockPos(nodePos);
        buf.writeBoolean(isValid);
    }
}
