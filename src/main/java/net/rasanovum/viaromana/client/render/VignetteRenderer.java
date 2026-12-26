package net.rasanovum.viaromana.client.render;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.rosetta.client.gui.GuiCompat;
import net.rasanovum.rosetta.util.ClientCompat;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.ViaRomanaConfig;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public class VignetteRenderer {
    private static final ResourceLocation VIGNETTE_TEXTURE =
            RegistryCompat.getLocation("via_romana:textures/screens/overlay_vignette.png");
    private static final ResourceLocation CHARTING_VIGNETTE_TEXTURE =
            RegistryCompat.getLocation("via_romana:textures/screens/overlay_vignette_charting.png");

    public static void renderVignette(GuiGraphics guiGraphics) {
        Minecraft mc = Minecraft.getInstance();
        if (ClientCompat.screen(mc) != null || mc.isPaused()) return;

        float intensity = PathSceneManager.getVignetteIntensity();
        if (intensity <= 0.0f) return;

        int color = PathSceneManager.getVignetteColor();
        ResourceLocation texture = color == NodeRenderer.CHARTING_COLOR ? CHARTING_VIGNETTE_TEXTURE : VIGNETTE_TEXTURE;

        GuiCompat.fullscreenOverlay(guiGraphics, texture,
                GuiCompat.argb(1.0f, 1.0f, 1.0f, intensity * ViaRomanaConfig.node_vignette_opacity));
    }
}
