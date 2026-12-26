package net.rasanovum.viaromana.api.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;

public interface ChartingMode {
    ResourceLocation id();

    default boolean canStart(ClientLevel level, LocalPlayer player) {
        return true;
    }

    void start(ClientLevel level, LocalPlayer player);

    void tick(ClientLevel level, LocalPlayer player);

    void finish(ClientLevel level, LocalPlayer player);

    void cancel(ClientLevel level, LocalPlayer player, boolean showMessage);
}
