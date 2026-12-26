package net.rasanovum.viaromana.client.integration;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.rasanovum.rosetta.loaders.Platform;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.client.data.ClientGraphContext;
//? if has_xaero
import net.rasanovum.viaromana.client.integration.xaero.XaeroMapIntegration;
import net.rasanovum.viaromana.path.PathNetwork;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public final class ExternalMapIntegrationManager {
    private static final Map<String, BakedExternalMapIntegration> INTEGRATIONS = new LinkedHashMap<>();
    private static long lastPublishedRevision = Long.MIN_VALUE;

    private ExternalMapIntegrationManager() {}

    public static void initialize() {
        //? if has_xaero {
        if (Platform.INSTANCE.isModLoaded("xaeroworldmap")) {
            register(XaeroMapIntegration.INSTANCE);
        }
        //?}
    }

    public static void register(BakedExternalMapIntegration integration) {
        if (integration == null) return;
        BakedExternalMapIntegration previous = INTEGRATIONS.remove(integration.id());
        if (previous != null) previous.clear();
        INTEGRATIONS.put(integration.id(), integration);
        lastPublishedRevision = Long.MIN_VALUE;
        ViaRomana.LOGGER.debug("Registered external map integration: {}", integration.id());
    }

    public static void onClientTick() {
        if (INTEGRATIONS.isEmpty()) return;

        var player = Minecraft.getInstance().player;
        if (player != null) {
            var tile = ExternalMapPathTiles.PathTile.at(player.getBlockX(), player.getBlockZ());
            for (var integration : INTEGRATIONS.values()) integration.focus(tile);
        }
        ClientGraphContext context = ClientGraphContext.getInstance();
        long revision = PathNetwork.TYPE.revision();
        if (revision == lastPublishedRevision) {
            return;
        }

        ClientGraphContext.TopologyChanges changes = context.getTopologyChanges(lastPublishedRevision);
        ExternalMapOverlayData data = ExternalMapOverlayData.capture(
                changes.changedScopeIds(), changes.deletedScopeIds(), changes.fullClear());
        for (BakedExternalMapIntegration integration : INTEGRATIONS.values()) {
            try {
                integration.refresh(data);
            } catch (Exception e) {
                ViaRomana.LOGGER.warn("Failed to refresh {} external map overlays", integration.id(), e);
            }
        }
        lastPublishedRevision = revision;
    }

    public static void clear() {
        for (BakedExternalMapIntegration integration : INTEGRATIONS.values()) {
            try {
                integration.clear();
            } catch (RuntimeException exception) {
                ViaRomana.LOGGER.warn("Failed to clear {} external map overlays", integration.id(), exception);
            }
        }
        lastPublishedRevision = Long.MIN_VALUE;
    }
}
