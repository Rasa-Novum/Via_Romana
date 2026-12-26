package net.rasanovum.viaromana.network.packets;

import net.minecraft.network.FriendlyByteBuf;
import net.rasanovum.rosetta.network.RosettaPacket;

public record OpenGroupLedgerS2C() implements RosettaPacket {
    public OpenGroupLedgerS2C(FriendlyByteBuf buf) { this(); }
    public void write(FriendlyByteBuf buf) {}
}
