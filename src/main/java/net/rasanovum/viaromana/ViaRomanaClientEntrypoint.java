package net.rasanovum.viaromana;

import java.util.List;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.entity.player.Player;
import net.rasanovum.cartography.client.gui.MapRenderer;
import net.rasanovum.cartography.map.storage.ClientMapManager;
import net.rasanovum.nexus.minecraft.WalkingController;
import net.rasanovum.rosetta.client.render.GeometryBuffers;
import net.rasanovum.rosetta.entrypoint.RosettaClientEntrypoint;
import net.rasanovum.viaromana.client.ClientAddonRegistry;
import net.rasanovum.viaromana.client.ClientPacketHandlers;
import net.rasanovum.viaromana.client.FadeManager;
import net.rasanovum.viaromana.client.HudMessageManager;
import net.rasanovum.viaromana.client.core.ChartingHandler;
import net.rasanovum.viaromana.client.data.ClientGraphContext;
import net.rasanovum.viaromana.client.group.ClientEmblemManager;
import net.rasanovum.viaromana.client.integration.ExternalMapIntegrationManager;
import net.rasanovum.viaromana.client.map.ClientMapGraphAdapter;
import net.rasanovum.viaromana.client.map.PathMapStyle;
import net.rasanovum.viaromana.client.render.*;
import net.rasanovum.viaromana.core.SignInteract;
import net.rasanovum.viaromana.path.PathNetwork;
import net.rasanovum.viaromana.util.SyncedPngTextures;

public final class ViaRomanaClientEntrypoint implements RosettaClientEntrypoint {
    private static final GeometryBuffers WORLD_BUFFERS = new GeometryBuffers("Via Romana world overlays");

    public static GeometryBuffers worldBuffers() {
        return WORLD_BUFFERS;
    }

    @Override
    public void initialize() {
        ViaRomana.LOGGER.info("Initializing Via Romana Client");
        ClientPacketHandlers.register();
        MapRenderer.setWarmup(List.of(), ClientGraphContext.WARMUP_CONFIG, PathMapStyle::get);
        ClientMapManager.getInstance().mapSceneExecutor().execute(ClientMapGraphAdapter::warmup);
        ClientAddonRegistry.initBuiltIns();
        ClientEmblemManager.initialize();
        ExternalMapIntegrationManager.initialize();
    }

    @Override
    public void onJoin(Player player) {
        ClientMapManager.getInstance().tiles().setMaxRows(ViaRomanaConfig.map_atlas_max_rows);
        WalkingController.feedback(PathNetwork.TYPE.id(), HudMessageManager::queueMessage);
        resetClientState();
    }

    @Override
    public void onDisconnect() {
        SignInteract.setLocalPicker(false);
        SyncedPngTextures.clearAll();
        resetClientState();
    }

    private static void resetClientState() {
        ClientPacketHandlers.clearDestinations();
        ClientEmblemManager.clear();
        WORLD_BUFFERS.close();
        ClientGraphContext.getInstance().clear();
        HudMessageManager.clear();
        FadeManager.clear();
        NodeRenderer.clear();
        PathSceneManager.getInstance().clear();
        LinkIndicationHandler.clear();
        ExternalMapIntegrationManager.clear();
    }

    @Override
    public void onEndClientTick() {
        ClientGraphContext.getInstance().flushTerrainWarmup();
        ClientEmblemManager.trimCache();
        ChartingHandler.onClientTick();
        HudMessageManager.onClientTick();
        FadeManager.onClientTick();
        LinkIndicationHandler.onClientTick();
        NodeRenderer.onClientTick();
        ClientCursorHandler.onClientTick();
        ExternalMapIntegrationManager.onClientTick();
    }

    @Override
    public void onClientStopping() {
        onDisconnect();
        ClientCursorHandler.destroy();
    }

    @Override
    public void renderHud(GuiGraphics graphics, float tickDelta) {
        VignetteRenderer.renderVignette(graphics);
        FadeRenderer.render(graphics);
        LinkIndicationHandler.render(graphics, tickDelta);
    }

    @Override
    public void renderWorld(PoseStack poseStack, ClientLevel level, Player player, float tickDelta, Frustum frustum) {
        if (player == null || level == null) {
            return;
        }
        NodeRenderer.renderNodeBeams(poseStack, level, player, tickDelta, frustum);
        InvalidBlockRenderer.renderInfrastructureBlocks(poseStack, level, player, frustum);
        WORLD_BUFFERS.endFrame();
    }
}
