package net.rasanovum.viaromana.client;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.rasanovum.rosetta.network.RosettaNetwork;
import net.rasanovum.rosetta.util.ClientCompat;
import net.rasanovum.viaromana.addons.builtin.destination.teleportmap.TeleportMapScreen;
import net.rasanovum.viaromana.api.client.travel.DestinationOption;
import net.rasanovum.viaromana.api.client.travel.DestinationPickerContext;
import net.rasanovum.viaromana.client.gui.ChartingScreen;
import net.rasanovum.viaromana.client.gui.GroupManagementScreen;
import net.rasanovum.viaromana.client.gui.WarpBlockScreen;
import net.rasanovum.viaromana.group.GroupStore;
import net.rasanovum.viaromana.network.PacketRegistration;
import net.rasanovum.viaromana.network.packets.DestinationResponseS2C;
import net.rasanovum.viaromana.network.packets.GroupSyncS2C;
import net.rasanovum.viaromana.network.packets.OpenChartingScreenS2C;
import net.rasanovum.viaromana.network.packets.OpenGroupLedgerS2C;
import net.rasanovum.viaromana.network.packets.OpenWarpBlockScreenS2C;
import net.rasanovum.viaromana.network.packets.SignValidationResponseS2C;
import net.rasanovum.viaromana.network.packets.TeleportFadeS2C;

public final class ClientPacketHandlers {
    private ClientPacketHandlers() {}

    public static void register() {
        RosettaNetwork.Channel channel = PacketRegistration.channel();
        channel.clientHandler(OpenChartingScreenS2C.class, ClientPacketHandlers::openCharting);
        channel.clientHandler(OpenWarpBlockScreenS2C.class, ClientPacketHandlers::openWarpBlock);
        channel.clientHandler(TeleportFadeS2C.class, ClientPacketHandlers::startFade);
        channel.clientHandler(SignValidationResponseS2C.class, ClientPacketHandlers::handleSignValidation);
        channel.clientHandler(DestinationResponseS2C.class, ClientPacketHandlers::openDestinationPicker);
        channel.clientHandler(OpenGroupLedgerS2C.class, ClientPacketHandlers::openGroupLedger);
        channel.clientHandler(GroupSyncS2C.class, ClientPacketHandlers::applyGroupSync);
    }

    private static void openCharting(OpenChartingScreenS2C packet, Player player) {
        Component title = Component.translatable("gui.viaromana.charting_screen.title");
        ClientCompat.setScreen(Minecraft.getInstance(), new ChartingScreen(title));
    }

    private static void openWarpBlock(OpenWarpBlockScreenS2C packet, Player player) {
        ClientCompat.setScreen(Minecraft.getInstance(), new WarpBlockScreen(packet.blockPos()));
    }

    private static void openGroupLedger(OpenGroupLedgerS2C packet, Player player) {
        ClientCompat.setScreen(Minecraft.getInstance(), new GroupManagementScreen(null, null, null));
    }

    private static void startFade(TeleportFadeS2C packet, Player player) {
        FadeManager.startFade(packet.fadeUpTicks(), packet.holdTicks(), packet.fadeDownTicks(), packet.footstepInterval());
    }

    private static void handleSignValidation(SignValidationResponseS2C packet, Player player) {
        if (ClientCompat.screen(Minecraft.getInstance()) instanceof TeleportMapScreen screen) {
            screen.handleSignValidation(packet.nodePos(), packet.isValid());
        }
    }

    private static final List<DestinationOption> destinations = new ArrayList<>();
    private static UUID pendingNetwork;

    public static void clearDestinations() {
        pendingNetwork = null;
        destinations.clear();
    }

    private static void openDestinationPicker(DestinationResponseS2C packet, Player player) {
        if (Minecraft.getInstance().player != player) return;
        if (packet.offset() == 0) {
            clearDestinations();
            pendingNetwork = packet.networkId();
        }
        if (!packet.networkId().equals(pendingNetwork) || packet.offset() != destinations.size()
                || destinations.size() + packet.destinations().size() > DestinationResponseS2C.MAX_DESTINATIONS) {
            clearDestinations();
            return;
        }
        for (var d : packet.destinations()) {
            destinations.add(new DestinationOption(d.position(), d.name(), d.distance(), d.icon(), d.presentationPayloads()));
        }
        if (!packet.last()) return;
        var picker = new DestinationPickerContext(
                List.copyOf(destinations), packet.signPos(), packet.sourceNodePos(), packet.networkId());
        clearDestinations();
        ClientAddonRegistry.openDestinationPicker(picker);
    }

    private static void applyGroupSync(GroupSyncS2C packet, Player player) {
        var level = Minecraft.getInstance().level;
        if (level != null && level.dimension().equals(packet.dimension())) {
            GroupStore.applyClientSync(packet.dimension(), packet.mode(), packet.deletedId(), packet.groups());
        }
    }
}
