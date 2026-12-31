package net.rasanovum.viaromana.client.gui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.rasanovum.rosetta.client.gui.CompatScreen;

public abstract class ViaRomanaScreen extends CompatScreen {
    protected ViaRomanaScreen(Component title) {
        super(title);
    }

    @Override
    protected void drawBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {}
}
