package net.rasanovum.cartography;

import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.rasanovum.cartography.client.gui.BiomeGpuBake;
import net.rasanovum.cartography.client.gui.MapRenderer;
import net.rasanovum.cartography.map.biome.ServerBiomeGpu;
import net.rasanovum.cartography.map.storage.ClientMapManager;
import net.rasanovum.rosetta.entrypoint.RosettaClientEntrypoint;
//? if <26.1 {
import net.rasanovum.rosetta.event.ClientShaderHooks;
//?}

public final class MapClient implements RosettaClientEntrypoint {
    private BiomeGpuBake biomeGpu;

    @Override public void initialize() {
        //? if >=1.19.2 && <26.3 {
        ServerBiomeGpu.install((server, model, input) -> {
            var result = new CompletableFuture<short[]>();
            Minecraft minecraft = Minecraft.getInstance();
            minecraft.execute(() -> {
                if (result.isCancelled() || minecraft.getSingleplayerServer() != server) {
                    result.complete(null);
                    return;
                }
                if (biomeGpu == null) biomeGpu = new BiomeGpuBake();
                try {
                    biomeGpu.generate(model, input).whenComplete((pixels, error) -> {
                        if (error == null) result.complete(pixels);
                        else result.completeExceptionally(error);
                    });
                } catch (RuntimeException error) {
                    result.completeExceptionally(error);
                }
            });
            return result;
        });
        //?}
        //? if <26.1 {
        ClientShaderHooks.register(registrar -> MapRenderer.registerShader(registrar::register));
        //?}
    }

    @Override public void onEndClientTick() {
        ClientMapManager.getInstance().tick();
        MapRenderer.tickWarmup();
    }
    @Override public void onJoin(Player player) { onDisconnect(); }
    @Override public void onDisconnect() {
        ClientMapManager.getInstance().clear(false);
        if (biomeGpu != null) {
            biomeGpu.close();
            biomeGpu = null;
        }
    }
    @Override public void onClientStopping() {
        ClientMapManager.getInstance().clear(true);
        if (biomeGpu != null) {
            biomeGpu.close();
            biomeGpu = null;
        }
        MapRenderer.clearCache();
    }
}
