package net.rasanovum.nexus.minecraft.loaders;

//? if fabric {
import net.fabricmc.api.ModInitializer;
import net.rasanovum.nexus.minecraft.NetworkRuntime;

public final class NexusFabric implements ModInitializer {
    @Override public void onInitialize() { NetworkRuntime.initialize(); }
}
//?}
