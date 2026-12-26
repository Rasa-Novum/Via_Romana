package net.rasanovum.viaromana.network.packets;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.rasanovum.rosetta.network.RosettaPacket;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.core.LinkHandler;
import net.rasanovum.viaromana.path.LinkRequest;

public record SignLinkRequestC2S(LinkRequest linkData) implements RosettaPacket {
    public SignLinkRequestC2S(FriendlyByteBuf buf) {
        this(LinkRequest.CODEC.read(buf));
    }

    public void write(FriendlyByteBuf buf) {
        LinkRequest.CODEC.write(buf, linkData);
    }

    public void handle(ServerLevel level, ServerPlayer player) {
        if (!LinkHandler.linkSignToNode(level, player, linkData)) {
            ViaRomana.LOGGER.warn(
                    "Failed to link sign at {} to node at {} for player {}",
                    linkData.signPos(), linkData.nodePos(), player.getName().getString());
        }
    }
}
