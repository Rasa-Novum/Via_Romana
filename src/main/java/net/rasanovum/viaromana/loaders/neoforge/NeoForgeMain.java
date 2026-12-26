package net.rasanovum.viaromana.loaders.neoforge;

//? if neoforge {
/*import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.rasanovum.rosetta.registry.RegistrationContext;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.init.StatInit;

@Mod(ViaRomana.MODID)
public final class NeoForgeMain {
    public NeoForgeMain(IEventBus modEventBus) {
        //? if >=26.1
        /^ViaRomana.bootstrap(RegistrationContext.create(modEventBus), false, false);^/
        //? if <26.1
        ViaRomana.bootstrap(RegistrationContext.create(modEventBus), true, false);
        modEventBus.addListener(NeoForgeMain::onCommonSetup);
    }

    private static void onCommonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(StatInit::initialize);
        //? if >=26.1
        /^event.enqueueWork(ViaRomana::initializeConfig);^/
    }
}
*///?}
