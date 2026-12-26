package net.rasanovum.viaromana.path;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.rasanovum.viaromana.util.SyncedPngChannel;

public final class DestinationIconAssets {
    private static final SyncedPngChannel CHANNEL = new SyncedPngChannel(
            "destination_icons",
            "destination icon",
            DestinationIcon::replaceServerIcons,
            DestinationIcon::replaceClientIcons);

    private DestinationIconAssets() {}

    public static void register() {
        CHANNEL.register();
    }

    public static void load(MinecraftServer server) {
        CHANNEL.load(server);
    }

    public static void clearServerState() {
        CHANNEL.clearServerState();
    }

    static boolean isIconKey(ResourceLocation key) {
        return CHANNEL.isKey(key);
    }
}
