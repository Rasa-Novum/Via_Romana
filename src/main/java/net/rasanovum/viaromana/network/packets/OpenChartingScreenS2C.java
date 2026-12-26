package net.rasanovum.viaromana.network.packets;

import net.minecraft.network.FriendlyByteBuf;
import net.rasanovum.rosetta.network.RosettaPacket;

public record OpenChartingScreenS2C() implements RosettaPacket {
    public OpenChartingScreenS2C(FriendlyByteBuf buf) { this(); }
    public void write(FriendlyByteBuf buf) {}
}
