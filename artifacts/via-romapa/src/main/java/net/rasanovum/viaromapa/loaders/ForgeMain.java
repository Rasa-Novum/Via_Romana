package net.rasanovum.viaromapa.loaders;

//? if forge {
/*import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.rasanovum.viaromapa.ViaRomapa;
import net.rasanovum.viaromapa.client.ViaRomapaClient;
//? if <1.19 {
import net.minecraftforge.client.ClientRegistry;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
//?} else {
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
//?}

@Mod(ViaRomapa.MOD_ID)
public final class ForgeMain {
    public ForgeMain() {
        ViaRomapa.initialize();
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ClientEvents.register(modBus);
        }
    }

    private static final class ClientEvents {
        private static void register(IEventBus modBus) {
            //? if <1.19 {
            modBus.addListener((FMLClientSetupEvent event) ->
                    event.enqueueWork(() -> ClientRegistry.registerKeyBinding(ViaRomapaClient.openMapKey())));
            //?} else {
            modBus.addListener((RegisterKeyMappingsEvent event) -> event.register(ViaRomapaClient.openMapKey()));
            //?}
        }
    }
}
*///?}
