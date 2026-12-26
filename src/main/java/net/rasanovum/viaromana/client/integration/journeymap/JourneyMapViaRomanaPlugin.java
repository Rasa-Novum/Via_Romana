package net.rasanovum.viaromana.client.integration.journeymap;

//? if >=26.1 {
import journeymap.api.v2.client.IClientAPI;
import journeymap.api.v2.client.IClientPlugin;
//?} else if >=1.21 {
import journeymap.api.v2.client.IClientAPI;
import journeymap.api.v2.client.IClientPlugin;
import journeymap.api.v2.common.JourneyMapPlugin;
//?} else {
/*import journeymap.client.api.ClientPlugin;
import journeymap.client.api.IClientAPI;
import journeymap.client.api.IClientPlugin;
import journeymap.client.api.event.ClientEvent;
*///?}
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.client.integration.ExternalMapIntegrationManager;

//? if >=26.2 {
/*@journeymap.api.v2.common.JourneyMapPlugin(apiVersion = "2.0.0-SNAPSHOT")
*///?} else if >=26.1 {
/*@journeymap.api.v2.client.JourneyMapPlugin(apiVersion = "2.0.0-SNAPSHOT")
*///?} else if >=1.21 {
@JourneyMapPlugin(apiVersion = "2.0.0-SNAPSHOT", dependencies = "journeymap")
//?}
//? if <1.21
/*@ClientPlugin*/
@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public final class JourneyMapViaRomanaPlugin implements IClientPlugin {
    @Override
    public String getModId() {
        return ViaRomana.MODID;
    }

    @Override
    public void initialize(IClientAPI jmClientApi) {
        ExternalMapIntegrationManager.register(new JourneyMapIntegration(jmClientApi));
    }

    //? if <1.21 {
    /*@Override
    public void onEvent(ClientEvent event) {
    }
    *///?}
}
