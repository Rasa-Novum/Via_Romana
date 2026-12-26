package net.rasanovum.viaromana.network;

import java.util.function.Function;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.rasanovum.rosetta.network.RosettaNetwork;
import net.rasanovum.rosetta.network.RosettaPacket;
import net.rasanovum.rosetta.util.EntityCompat;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.network.packets.*;

public class PacketRegistration {
    private static final RosettaNetwork.Channel CHANNEL = RosettaNetwork.channel(ViaRomana.MODID);

    public static RosettaNetwork.Channel channel() {
        return CHANNEL;
    }

    public static void initCommon() {
        c2s("chart_visit_c2s", ChartVisitC2S.class, ChartVisitC2S::new, ChartVisitC2S::handle);
        c2s("pre_process_chunks_c2s", PreProcessChunksC2S.class, PreProcessChunksC2S::new, PreProcessChunksC2S::handle);
        c2s("destination_request_c2s", DestinationRequestC2S.class, DestinationRequestC2S::new, DestinationRequestC2S::handle);
        c2s("sign_link_request_c2s", SignLinkRequestC2S.class, SignLinkRequestC2S::new, SignLinkRequestC2S::handle);
        c2s("sign_validation_request_c2s", SignValidationRequestC2S.class, SignValidationRequestC2S::new, SignValidationRequestC2S::handle);
        c2s("teleport_request_c2s", TeleportRequestC2S.class, TeleportRequestC2S::new, TeleportRequestC2S::handle);
        c2s("sign_unlink_request_c2s", SignUnlinkRequestC2S.class, SignUnlinkRequestC2S::new, SignUnlinkRequestC2S::handle);
        c2s("group_mutation_c2s", GroupMutationC2S.class, GroupMutationC2S::new, GroupMutationC2S::handle);

        // Bind handlers in ClientPacketHandlers so dedicated servers never load screen classes.
        CHANNEL.clientbound("open_charting_screen_s2c", OpenChartingScreenS2C.class, OpenChartingScreenS2C::new);
        CHANNEL.clientbound("open_warp_block_screen_s2c", OpenWarpBlockScreenS2C.class, OpenWarpBlockScreenS2C::new);
        CHANNEL.clientbound("teleport_fade_s2c", TeleportFadeS2C.class, TeleportFadeS2C::new);
        CHANNEL.clientbound("sign_validation_response_s2c", SignValidationResponseS2C.class, SignValidationResponseS2C::new);
        CHANNEL.clientbound("destination_response_s2c", DestinationResponseS2C.class, DestinationResponseS2C::new);
        CHANNEL.clientbound("open_group_ledger_s2c", OpenGroupLedgerS2C.class, OpenGroupLedgerS2C::new);
        CHANNEL.clientbound("group_sync_s2c", GroupSyncS2C.class, GroupSyncS2C::new);
    }

    private static <P extends RosettaPacket> void c2s(
            String id, Class<P> type, Function<FriendlyByteBuf, P> reader, ServerHandler<P> handler) {
        CHANNEL.serverbound(id, type, reader, (packet, sender) -> {
            ServerLevel level = EntityCompat.getPlayerServerLevel(sender);
            if (level != null) handler.handle(packet, level, sender);
        });
    }

    @FunctionalInterface
    private interface ServerHandler<P> {
        void handle(P packet, ServerLevel level, ServerPlayer player);
    }
}
