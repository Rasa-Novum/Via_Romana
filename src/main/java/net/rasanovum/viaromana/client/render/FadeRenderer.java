package net.rasanovum.viaromana.client.render;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.rosetta.client.gui.GuiCompat;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.client.FadeManager;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public class FadeRenderer {
    private static final ResourceLocation BLACK_TEXTURE = RegistryCompat.getLocation("via_romana:textures/screens/black.png");

    public static void render(GuiGraphics guiGraphics) {
        float alpha = FadeManager.getCurrentFadeAlpha();

        if (alpha <= 0) return;

        GuiCompat.fullscreenOverlay(guiGraphics, BLACK_TEXTURE, GuiCompat.argb(0, 0, 0, alpha));
    }
}
