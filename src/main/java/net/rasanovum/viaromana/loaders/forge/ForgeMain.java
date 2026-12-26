package net.rasanovum.viaromana.loaders.forge;

//? if forge {
/*import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.rasanovum.rosetta.registry.RegistrationContext;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.init.StatInit;

@Mod(ViaRomana.MODID)
public final class ForgeMain {
    public ForgeMain() {
        IEventBus modEventBus = FMLJavaModLoadingContext.get().getModEventBus();
        ViaRomana.bootstrap(RegistrationContext.create(modEventBus), true, false);
        modEventBus.addListener(ForgeMain::onCommonSetup);
    }

    private static void onCommonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(StatInit::initialize);
    }
}
*///?}
