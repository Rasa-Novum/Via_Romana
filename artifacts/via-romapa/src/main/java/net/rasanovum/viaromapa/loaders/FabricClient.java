package net.rasanovum.viaromapa.loaders;

//? if fabric {
import net.fabricmc.api.ClientModInitializer;
//? if >=26.1 {
/*import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
*///?} else {
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
//?}
import net.rasanovum.viaromapa.client.ViaRomapaClient;

public final class FabricClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        //? if >=26.1 {
        /*KeyMappingHelper.registerKeyMapping(ViaRomapaClient.openMapKey());
        *///?} else {
        KeyBindingHelper.registerKeyBinding(ViaRomapaClient.openMapKey());
        //?}
    }
}
//?}
