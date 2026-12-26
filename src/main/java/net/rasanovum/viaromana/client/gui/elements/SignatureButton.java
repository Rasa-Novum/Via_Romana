package net.rasanovum.viaromana.client.gui.elements;

import net.rasanovum.rosetta.client.gui.GuiCompat;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.rasanovum.rosetta.client.gui.CompatButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.rasanovum.viaromana.client.gui.GuiConstants;


public class SignatureButton extends CompatButton {
    private final String playerName;
    private static final int LINE_HEIGHT = 1;

    public SignatureButton(int x, int y, int width, String playerName, Runnable onPress) {
        super(x, y, width, 20, Component.literal(""), button -> onPress.run());
        this.playerName = playerName;
        this.setTooltip(Tooltip.create(Component.translatable("gui.viaromana.confirm_link_tooltip")));
    }

    @Override
    protected void drawWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        if (!this.visible) {
            return;
        }

        int lineY = this.getY() + this.height - LINE_HEIGHT - 2;
        GuiCompat.fill(guiGraphics, this.getX(), lineY, this.getX() + this.width, lineY + LINE_HEIGHT, 0xFF000000);

        if (this.isHovered()) {
            GuiCompat.nextStratum(guiGraphics);
            Font font = net.minecraft.client.Minecraft.getInstance().font;
            int textX = this.getX() + 5;
            int textY = lineY - font.lineHeight - 2;

            GuiCompat.drawWidgetString(guiGraphics, this, font, playerName, textX, textY, GuiConstants.HOVER_TEXT_COLOR, false);
        }
    }
}
