package net.rasanovum.cartography.client.gui;

import java.awt.Point;
import java.util.List;
import net.rasanovum.cartography.client.map.MapVectorLayer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public record MapOverlayContext(
        GuiGraphics graphics,
        MapSurface surface,
        MapViewport viewport,
        float progress,
        int mouseX,
        int mouseY,
        float deltaSeconds) {
    public void drawWorldVectors(List<MapVectorLayer> layers) {
        MapVectorRenderer.drawWorld(graphics, viewport, layers, surface.renderer().vectorTargets());
    }

    public void drawScreenVectors(List<MapVectorLayer> layers) {
        MapVectorRenderer.drawScreen(graphics, viewport, layers, surface.renderer().vectorTargets());
    }

    public MapRenderer renderer() {
        return surface.renderer();
    }

    public MapRenderer.LightTint tint(BlockPos worldPos) {
        return surface.renderer().overlayTint(worldPos);
    }

    public Point worldToScreen(double worldX, double worldZ) {
        return viewport.worldToScreen(worldX, worldZ);
    }

    public Point worldToScreen(BlockPos worldPos) {
        return viewport.worldToScreen(worldPos);
    }
}
