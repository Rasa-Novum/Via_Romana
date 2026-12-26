package net.rasanovum.viaromana.client.integration.xaero;

//? if <26.1
import com.mojang.blaze3d.systems.RenderSystem;
//? if <26.1
import com.mojang.blaze3d.vertex.BufferBuilder;
//? if <26.1
import com.mojang.blaze3d.vertex.BufferUploader;
//? if <26.1
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
//? if <26.1
import com.mojang.blaze3d.vertex.Tesselator;
//? if <26.1
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
//? if <26.1
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.viaromana.client.gui.MapDestinationOverlay;
import net.rasanovum.rosetta.client.gui.GuiCompat;
//? if <26.1 {
import net.rasanovum.rosetta.client.render.TexturedQuadEmitter;
import net.rasanovum.rosetta.util.ClientCompat;
import org.lwjgl.glfw.GLFW;
//?}
import net.rasanovum.viaromana.client.integration.ExternalMapOverlayData;
import net.rasanovum.viaromana.client.integration.ExternalMapPathTiles;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public final class XaeroMapOverlayRenderer {
    private static final float DESTINATION_ICON_SIZE_PIXELS = 16.0F;
    private static final float DESTINATION_LABEL_SCALE = 0.5F;
    private static final float DESTINATION_LABEL_OFFSET_PIXELS = -16.0F;

    private XaeroMapOverlayRenderer() {
    }

    public static void renderWorldMap(Screen screen, GuiGraphics guiGraphics, double mapScale, double cameraX, double cameraZ) {
        XaeroMapIntegration integration = XaeroMapIntegration.INSTANCE;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !integration.isInDimension(minecraft.level.dimension())) return;

        var window = minecraft.getWindow();
        if (screen.width <= 0 || screen.height <= 0 || window.getWidth() <= 0 || window.getHeight() <= 0
                || window.getScreenWidth() <= 0 || window.getScreenHeight() <= 0
                || window.getGuiScaledWidth() <= 0 || window.getGuiScaledHeight() <= 0) {
            return;
        }
        //? if >=26.1 {
        /*if (window.isIconified()) return;
        *///?} else {
        if (GLFW.glfwGetWindowAttrib(ClientCompat.windowHandle(window), GLFW.GLFW_ICONIFIED) == GLFW.GLFW_TRUE) return;
        //?}
        double guiScale = (double) window.getScreenWidth() / window.getGuiScaledWidth();
        double scale = mapScale / guiScale;
        if (!Double.isFinite(scale) || scale <= 0.0D || !Double.isFinite(cameraX) || !Double.isFinite(cameraZ)) return;

        renderOverlay(screen, guiGraphics, integration, scale, cameraX, cameraZ);
    }

    private static void renderOverlay(Screen screen, GuiGraphics guiGraphics, XaeroMapIntegration integration, double scale, double cameraX, double cameraZ) {
        WorldBounds visibleBounds = visibleWorldBounds(screen, scale, cameraX, cameraZ);

        //? if <26.1 {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
        //?}

        GuiCompat.pushPose(guiGraphics);
        //? if <26.1
        guiGraphics.pose().last().pose().identity();
        GuiCompat.translate(guiGraphics, screen.width / 2.0F, screen.height / 2.0F);
        GuiCompat.scale(guiGraphics, (float) scale, (float) scale);

        for (XaeroMapIntegration.PathTileOverlay tile : integration.pathTiles()) {
            if (!visibleBounds.intersects(tile.bounds())) continue;
            drawTile(guiGraphics, tile, (float) (tile.bounds().minX() - cameraX),
                    (float) (tile.bounds().minZ() - cameraZ));
        }

        renderDestinations(guiGraphics, integration, scale, cameraX, cameraZ, visibleBounds);
        GuiCompat.popPose(guiGraphics);
    }

    private static void drawTile(GuiGraphics guiGraphics, XaeroMapIntegration.PathTileOverlay tile, float x, float z) {
        var bounds = tile.bounds();
        //? if >=26.1 {
        /*GuiCompat.pushPose(guiGraphics);
        GuiCompat.translate(guiGraphics, x, z);
        GuiCompat.blit(guiGraphics, tile.texture(), 0, 0, bounds.width(), bounds.height(), 0, 0, 1, 1, 1, 1);
        GuiCompat.popPose(guiGraphics);
        *///?} else {
        RenderSystem.setShaderTexture(0, tile.texture());
        Tesselator tesselator = Tesselator.getInstance();
        //? if >1.20.1 {
        BufferBuilder buffer = tesselator.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        //?} else {
        /*BufferBuilder buffer = tesselator.getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        *///?}
        TexturedQuadEmitter.emit(buffer, guiGraphics.pose().last().pose(), x, z, x + bounds.width(), z + bounds.height(), 0.0F,
                0.0F, 0.0F, 1.0F, 1.0F, 1.0F, 1.0F, 1.0F, 1.0F);
        //? if >1.20.1 {
        BufferUploader.drawWithShader(buffer.buildOrThrow());
        //?} else {
        /*tesselator.end();
        *///?}
        //?}
    }

    private static void renderDestinations(GuiGraphics guiGraphics, XaeroMapIntegration integration, double scale, double cameraX, double cameraZ, WorldBounds visibleBounds) {
        for (var destinations : integration.displayedScopes()) {
            for (ExternalMapOverlayData.DestinationOverlay destination : destinations) {
                double x = destination.position().getX() + 0.5D;
                double z = destination.position().getZ() + 0.5D;
                if (!visibleBounds.contains(x, z)) continue;

                renderDestinationIcon(guiGraphics, MapDestinationOverlay.iconFor(destination.icon()), x - cameraX, z - cameraZ, scale);
                renderDestinationLabel(guiGraphics, destination.label(), x - cameraX, z - cameraZ, scale);
            }
        }
    }

    private static void renderDestinationIcon(GuiGraphics guiGraphics, ResourceLocation texture, double x, double z, double scale) {
        float iconSizeBlocks = (float) (DESTINATION_ICON_SIZE_PIXELS / scale);
        float halfSizeBlocks = iconSizeBlocks / 2.0F;

        GuiCompat.pushPose(guiGraphics);
        try {
            GuiCompat.translate(guiGraphics, (float) (x - halfSizeBlocks), (float) (z - halfSizeBlocks));
            GuiCompat.scale(guiGraphics, iconSizeBlocks, iconSizeBlocks);
            GuiCompat.blit(guiGraphics, texture, 0, 0, 0, 0, 1, 1, 1, 1);
        } finally {
            GuiCompat.popPose(guiGraphics);
        }
    }

    private static void renderDestinationLabel(GuiGraphics guiGraphics, String label, double x, double z, double scale) {
        if (label == null || label.isBlank()) return;

        Minecraft minecraft = Minecraft.getInstance();
        float labelScaleBlocks = (float) (DESTINATION_LABEL_SCALE / scale);
        float labelWidth = minecraft.font.width(label);
        float labelYOffset = (float) ((DESTINATION_ICON_SIZE_PIXELS / 2.0F + DESTINATION_LABEL_OFFSET_PIXELS) / scale);

        GuiCompat.pushPose(guiGraphics);
        try {
            GuiCompat.translate(guiGraphics, (float) x, (float) (z - labelYOffset));
            GuiCompat.scale(guiGraphics, labelScaleBlocks, labelScaleBlocks);
            GuiCompat.drawString(guiGraphics, minecraft.font, label, Math.round(-labelWidth / 2.0F), 0, 0xFFFFFFFF, true);
        } finally {
            GuiCompat.popPose(guiGraphics);
        }
    }

    private static WorldBounds visibleWorldBounds(Screen screen, double scale, double cameraX, double cameraZ) {
        double halfWidth = screen.width / 2.0D / scale;
        double halfHeight = screen.height / 2.0D / scale;
        return new WorldBounds(
                cameraX - halfWidth,
                cameraZ - halfHeight,
                cameraX + halfWidth,
                cameraZ + halfHeight
        );
    }

    private record WorldBounds(double minX, double minZ, double maxX, double maxZ) {
        private boolean intersects(ExternalMapPathTiles.PathBounds bounds) {
            return bounds.maxX() + 1.0 >= minX && bounds.minX() <= maxX
                    && bounds.maxZ() + 1.0 >= minZ && bounds.minZ() <= maxZ;
        }

        private boolean contains(double x, double z) { return x >= minX && x <= maxX && z >= minZ && z <= maxZ; }
    }
}
