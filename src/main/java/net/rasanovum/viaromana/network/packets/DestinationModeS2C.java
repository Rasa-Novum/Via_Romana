package net.rasanovum.viaromana.network.packets;

import net.minecraft.network.FriendlyByteBuf;
import net.rasanovum.rosetta.network.RosettaPacket;

/** Server-only addons can require server-side discovery even when the client has the whole graph. */
public record DestinationModeS2C(boolean localPicker) implements RosettaPacket {
    public DestinationModeS2C(FriendlyByteBuf buf) {
        this(buf.readBoolean());
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeBoolean(localPicker);
    }
}
