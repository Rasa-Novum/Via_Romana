package net.rasanovum.viaromana.loaders.fabric;

//? if fabric {
import net.fabricmc.api.ModInitializer;
import net.rasanovum.rosetta.registry.RegistrationContext;
import net.rasanovum.viaromana.ViaRomana;

public final class FabricMain implements ModInitializer {
    @Override
    public void onInitialize() {
        ViaRomana.bootstrap(RegistrationContext.create(), true, true);
    }
}
//?}
