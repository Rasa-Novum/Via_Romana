package net.rasanovum.cartography.loaders;

//? if fabric {
import net.fabricmc.api.ModInitializer;
import net.rasanovum.cartography.Cartography;

public final class CartographyFabric implements ModInitializer {
    @Override public void onInitialize() { Cartography.initialize(); }
}
//?}
