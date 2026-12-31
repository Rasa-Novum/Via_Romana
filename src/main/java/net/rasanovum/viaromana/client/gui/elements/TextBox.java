package net.rasanovum.viaromana.client.gui.elements;

import java.util.Objects;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.rasanovum.rosetta.client.gui.CompatEditBox;
import net.minecraft.network.chat.Component;
import net.rasanovum.rosetta.client.gui.GuiCompat;
import net.rasanovum.viaromana.client.gui.GuiConstants;
import net.rasanovum.viaromana.mixins.client.EditBoxAccessor;

public class TextBox extends CompatEditBox {
    private final Font font;
    private int frame = 0;

    public TextBox(Font font, int x, int y, int width, int height, Component message) {
        super(font, x, y, width, height, message);
        this.font = Objects.requireNonNull(font);
        this.setBordered(false);
        this.setTextColor(GuiConstants.TEXT_COLOR_PRIMARY);
        this.setTextColorUneditable(GuiConstants.TEXT_COLOR_SECONDARY);
    }

    public void tick() {
        this.frame++;
    }

    @Override
    protected void drawWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        if (!this.isVisible()) {
            return;
        }

        String value = this.getValue();
        int textX = this.getX() + 4;
        int textY = this.getY() + (this.height - 8) / 2;
        int textColor = this.isFocused() ? GuiConstants.TEXT_COLOR_PRIMARY : GuiConstants.TEXT_COLOR_SECONDARY;
        int cursorPos = this.getCursorPosition();
        EditBoxAccessor layout = (EditBoxAccessor) this;
        int anchor = layout.viaromana$highlightPos();
        int offset = layout.viaromana$displayPos();
        String visibleText = font.plainSubstrByWidth(value.substring(offset), getInnerWidth());
        int cursor = Math.max(0, Math.min(cursorPos - offset, visibleText.length()));
        int cursorX = textX + font.width(visibleText.substring(0, cursor));

        if (isFocused() && anchor != cursorPos) {
            int end = Math.max(0, Math.min(anchor - offset, visibleText.length()));
            int anchorX = textX + font.width(visibleText.substring(0, end));
            GuiCompat.fill(guiGraphics, Math.min(cursorX, anchorX), textY - 1,
                    Math.max(cursorX, anchorX), textY + 9, 0x800055FF);
        }

        GuiCompat.drawString(guiGraphics, font, visibleText, textX, textY, textColor, false);

        if (isFocused() && frame / 6 % 2 == 0 && anchor == cursorPos) {
            if (cursorPos < value.length()) {
                GuiCompat.nextStratum(guiGraphics);
                GuiCompat.fill(guiGraphics, cursorX, textY - 1, cursorX + 1, textY + 9, GuiConstants.TEXT_COLOR_PRIMARY);
            } else {
                GuiCompat.drawString(guiGraphics, font, "_", cursorX, textY, textColor, false);
            }
        }

        GuiCompat.fill(guiGraphics, this.getX(), this.getY() + this.height - 1, this.getX() + this.width, this.getY() + this.height,
                GuiConstants.BORDER_COLOR_PRIMARY);
    }
}
