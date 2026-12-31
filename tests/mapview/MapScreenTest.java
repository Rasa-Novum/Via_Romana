package net.rasanovum.cartography.client.gui;

import java.util.List;
import java.util.function.Supplier;
import net.rasanovum.cartography.client.map.MapScene;
import net.rasanovum.cartography.client.map.MapStyle;
import net.rasanovum.cartography.client.map.MapViewportConfig;

public final class MapScreenTest {
    public static void main(String[] args) {
        var fitted = MapViewportConfig.fitted();
        Supplier<MapStyle> style = () -> MapStyle.DEFAULT;
        int[] calls = new int[2];
        var first = MapSurface.acquireScreen(style, fitted, ctx -> calls[0]++);
        var renderer = first.renderer();
        first.setBounds(0, 0, 640, 480);
        first.setCutouts(new MapViewport.EdgeCutout(2, 2, 2, 2), null);
        int[] beforeDraw = new int[1];
        var firstFrame = first.render(null, new MapScene(), fitted, 1, 1, 0, 0, 0, () -> beforeDraw[0]++);
        assert firstFrame != null && beforeDraw[0] == 1 && first.alpha() > 0.0f && firstFrame.topCutout().isActive();
        first.releaseScreen();
        assert renderer.suspends == 1 && !renderer.isClosed();
        assert first.viewport() == null && !first.isReady() && first.alpha() == 0;
        var embedded = MapViewportConfig.embeddedCover(0, 0.15f);
        var second = MapSurface.acquireScreen(style, embedded, ctx -> calls[1]++);
        assert first == second && second.renderer() == renderer && second.config() == embedded;
        second.setBounds(10, 20, 200, 100);
        var frame = second.render(null, new MapScene(), embedded, 1, 1, 0, 0, 0, null);
        assert frame != null && second.alpha() > 0.0f;
        assert frame.clipX() == 10 && frame.clipWidth() == 200 && !frame.topCutout().isActive();
        assert calls[0] == 1 && calls[1] == 1;
        MapRenderer.clearCache();
        assert renderer.isClosed();
        assert second.render(null, new MapScene(), embedded, 1, 1, 0, 0, 0, null) != null && second.renderer() != renderer;
        var replacement = second.renderer();
        second.releaseScreen();
        MapRenderer.clearCache();
        assert replacement.isClosed();

        MapRenderer.inWorld = false;
        MapRenderer.shaderLoaded = false;
        MapRenderer.tickWarmup();
        assert MapRenderer.gpuWarmups == 0 && MapRenderer.atlasEnsures == 0;
        MapRenderer.shaderLoaded = true;
        MapRenderer.tickWarmup();
        assert MapRenderer.gpuWarmups == 1 && MapRenderer.atlasEnsures == 1;
        MapRenderer.tickWarmup();
        assert MapRenderer.gpuWarmups == 1 && MapRenderer.atlasEnsures == 1;
        MapRenderer.inWorld = true;
        MapRenderer.setWarmup(List.of(), fitted, null);
        MapRenderer.tickWarmup();
        assert MapRenderer.gpuWarmups == 1 && MapRenderer.atlasEnsures == 1;
        MapRenderer.setWarmup(List.of(new net.rasanovum.cartography.map.MapArea(
                new net.minecraft.resources.ResourceKey<>("overworld"), 0, 0, 16, 16)), fitted, null);
        MapRenderer.tickWarmup();
        var manager = MapRenderer.ClientMapManager.getInstance();
        assert manager.tiles.areas == 0 && MapRenderer.atlasEnsures == 1;
        manager.ready = true;
        MapRenderer.tickWarmup();
        assert manager.tiles.areas == 1 && MapRenderer.atlasEnsures == 2;
        int checks = manager.checks;
        for (int i = 0; i < 1000; i++) MapRenderer.tickWarmup();
        assert manager.checks == checks && manager.tiles.areas == 1 && MapRenderer.atlasEnsures == 2;
        MapSurface.clearScreenCache();
        MapRenderer.tickWarmup();
        assert MapRenderer.gpuWarmups == 1;
        MapRenderer.clearCache();
        MapRenderer.tickWarmup();
        assert MapRenderer.gpuWarmups == 2 && manager.tiles.areas == 2;
        System.out.println("Screen reuse, reload and boot warmup passed");
    }
}
