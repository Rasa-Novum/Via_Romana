package net.rasanovum.viaromapa.loaders;

//? if neoforge {
/*import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
//? if >=26.1
/^import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;^/
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.rasanovum.viaromapa.ViaRomapa;
import net.rasanovum.viaromapa.client.ViaRomapaClient;

@Mod(ViaRomapa.MOD_ID)
public final class NeoForgeMain {
    public NeoForgeMain(IEventBus modBus) {
        ViaRomapa.initialize();
        //? if >=26.1
        /^modBus.addListener((FMLCommonSetupEvent event) -> event.enqueueWork(ViaRomapa::initializeConfig));^/
        //? if >=26.1
        if (FMLEnvironment.getDist() == Dist.CLIENT) {
        //? if <26.1
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ClientEvents.register(modBus);
        }
    }

    private static final class ClientEvents {
        private static void register(IEventBus modBus) {
            modBus.addListener((RegisterKeyMappingsEvent event) -> event.register(ViaRomapaClient.openMapKey()));
        }
    }
}
*///?}
