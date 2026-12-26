package net.rasanovum.viaromana.network.packets;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.rasanovum.rosetta.network.RosettaPacket;

public record OpenWarpBlockScreenS2C(BlockPos blockPos) implements RosettaPacket {
    public OpenWarpBlockScreenS2C(FriendlyByteBuf buf) {
        this(buf.readBlockPos());
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeBlockPos(blockPos);
    }
}
