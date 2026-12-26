package net.rasanovum.viaromapa.loaders;

//? if fabric {
import net.fabricmc.api.ModInitializer;
import net.rasanovum.viaromapa.ViaRomapa;

public final class FabricMain implements ModInitializer {
    @Override
    public void onInitialize() {
        ViaRomapa.initialize();
    }
}
//?}
