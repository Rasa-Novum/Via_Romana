package net.rasanovum.viaromana.api.client.travel;

import net.minecraft.resources.ResourceLocation;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public interface DestinationPicker {
    ResourceLocation id();

    default int priority() {
        return 0;
    }

    default boolean canOpen(DestinationPickerContext context) {
        return true;
    }

    void open(DestinationPickerContext context);
}
