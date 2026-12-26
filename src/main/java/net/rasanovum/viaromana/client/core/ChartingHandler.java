package net.rasanovum.viaromana.client.core;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.rasanovum.nexus.minecraft.NetworkEdits;
import net.rasanovum.viaromana.ViaRomanaPermissions;
import net.rasanovum.viaromana.addons.builtin.pathedit.BuiltInPathEditActions;
import net.rasanovum.viaromana.api.client.ChartingMode;
import net.rasanovum.viaromana.client.ClientAddonRegistry;
import net.rasanovum.viaromana.client.HudMessageManager;
import net.rasanovum.viaromana.client.data.ClientGraphContext;

public final class ChartingHandler {
    private ChartingHandler() {}

    public static void onClientTick() {
        ClientLevel level = Minecraft.getInstance().level;
        LocalPlayer player = Minecraft.getInstance().player;

        ChartingMode mode = ClientAddonRegistry.chartingMode();
        if (mode != null) mode.tick(level, player);
    }

    public static void start(ClientLevel level, LocalPlayer player) {
        if (ClientGraphContext.getInstance().getCharting().isPending()) return;
        ChartingMode mode = ClientAddonRegistry.chartingMode();
        if (!ViaRomanaPermissions.has(player, ViaRomanaPermissions.CHARTING)) {
            HudMessageManager.queueMessage("message.via_romana.charting_permission_denied");
            return;
        }
        if (mode == null || !mode.canStart(level, player)) return;
        mode.start(level, player);
    }

    public static void editPath(BuiltInPathEditActions.Operation operation) {
        var charting = ClientGraphContext.getInstance().getCharting();
        if (charting.isPending() || charting.isActive()) return;
        NetworkEdits.submit(BuiltInPathEditActions.EDIT, operation, ignored -> {});
    }

    public static void finish(ClientLevel level, LocalPlayer player) {
        ChartingMode mode = ClientAddonRegistry.chartingMode();
        if (mode != null) mode.finish(level, player);
    }

    public static void cancel(ClientLevel level, LocalPlayer player, boolean showMessage) {
        ChartingMode mode = ClientAddonRegistry.chartingMode();
        if (mode != null) mode.cancel(level, player, showMessage);
    }
}
