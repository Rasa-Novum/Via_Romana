package net.rasanovum.viaromana.client.gui.elements;

import net.rasanovum.rosetta.client.gui.GuiCompat;
import net.rasanovum.rosetta.util.RegistryCompat;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.rasanovum.rosetta.client.gui.CompatAbstractButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.viaromana.client.gui.GuiConstants;

import java.util.function.Consumer;

public class CycleButton<T> extends CompatAbstractButton {
    private static final ResourceLocation CHECK = RegistryCompat.getLocation("via_romana:textures/screens/element_check.png");
    private final T value;
    private final Component label;
    private final Consumer<T> onSelect;
    private final Font font;
    private boolean selected;

    public CycleButton(Font font, int x, int y, int width, int height,
                       T value, Component label, Consumer<T> onSelect, Component tooltip) {
        super(x, y, width, height, Component.empty());
        this.font = font;
        this.value = value;
        this.label = label;
        this.onSelect = onSelect;
        if (tooltip != null) setTooltip(Tooltip.create(tooltip));
    }

    @Override
    public void onPress() {
        onSelect.accept(value);
    }

    public T getValue() { return value; }
    public void setSelected(boolean selected) { this.selected = selected; }

    @Override
    protected void drawWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        if (!this.visible) {
            return;
        }

        int checkboxSize = 8;
        int checkboxX = this.getX() + 6;
        int checkboxY = this.getY() - 1 + (this.height - checkboxSize) / 2;
        
        GuiCompat.renderOutline(guiGraphics, checkboxX, checkboxY, checkboxSize, checkboxSize, GuiConstants.BORDER_COLOR_PRIMARY);
        int iconSize = 16;
        int iconX = checkboxX - 3;
        int iconY = checkboxY - 6;

        if (selected) {
            GuiCompat.blit(guiGraphics, CHECK, iconX, iconY, 0, 0, iconSize, iconSize, iconSize, iconSize);
        } else if (this.isHovered()) {
            GuiCompat.blit(guiGraphics, CHECK, iconX, iconY, 0, 0, iconSize, iconSize, iconSize, iconSize, 0x4DFFFFFF);
        }

        GuiCompat.nextStratum(guiGraphics);
        int textX = checkboxX + checkboxSize + 6;
        int textY = getY() + (height - font.lineHeight) / 2;
        GuiCompat.drawWidgetString(guiGraphics, this, font, label, textX, textY, GuiConstants.TEXT_COLOR_PRIMARY, false);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput narrationElementOutput) {
        this.defaultButtonNarrationText(narrationElementOutput);
    }
}
