package net.rasanovum.viaromana.addons.builtin.destination.teleportmap;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.cartography.util.PerformanceEvent;
import net.rasanovum.rosetta.util.ClientCompat;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.api.client.travel.DestinationPicker;
import net.rasanovum.viaromana.api.client.travel.DestinationPickerContext;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public final class TeleportMapDestinationPicker implements DestinationPicker {
    private static final ResourceLocation ID = RegistryCompat.getLocation("via_romana:teleport_map");

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public void open(DestinationPickerContext context) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) return;
        long openedAt = ViaRomanaConfig.logging_enum == ViaRomanaConfig.LoggingEnum.DEBUG ? System.nanoTime() : 0L;
        try (PerformanceEvent event = PerformanceEvent.start("map.open")) {
            ClientCompat.setScreen(minecraft, new TeleportMapScreen(context, openedAt));
        }
    }
}
