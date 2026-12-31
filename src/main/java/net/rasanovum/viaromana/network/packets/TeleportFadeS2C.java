package net.rasanovum.viaromana.network.packets;

import net.minecraft.network.FriendlyByteBuf;
import net.rasanovum.rosetta.network.RosettaPacket;

public record TeleportFadeS2C(int fadeUpTicks, int holdTicks, int fadeDownTicks, int footstepInterval)
        implements
            RosettaPacket {
    public TeleportFadeS2C(FriendlyByteBuf buf) {
        this(buf.readInt(), buf.readInt(), buf.readInt(), buf.readInt());
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeInt(fadeUpTicks);
        buf.writeInt(holdTicks);
        buf.writeInt(fadeDownTicks);
        buf.writeInt(footstepInterval);
    }
}
