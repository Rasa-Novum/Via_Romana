package net.rasanovum.viaromana.client.gui.elements;

import net.rasanovum.rosetta.client.gui.GuiCompat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.rasanovum.rosetta.client.gui.CompatButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.viaromana.client.gui.GuiConstants;
import org.jetbrains.annotations.Nullable;

public class ActionButton extends CompatButton {
    public static final int ICON_WIDTH = 17;
    private static final int ICON_HEIGHT = 10;
    private static final int HORIZONTAL_PADDING = 4;
    private static final int ICON_GAP = 2;

    @Nullable
    private final ResourceLocation imageLocation;
    private final int iconAdvance;

    public ActionButton(int x, int y, int width, int height, Component message, @Nullable Component tooltip, Runnable onPress, @Nullable ResourceLocation imageLocation) {
        this(x, y, width, height, message, tooltip, onPress, imageLocation, ICON_WIDTH);
    }

    public ActionButton(int x, int y, int width, int height, Component message, @Nullable Component tooltip, Runnable onPress, @Nullable ResourceLocation imageLocation, int iconAdvance) {
        super(x, y, width, height, message != null ? message : Component.empty(), button -> onPress.run());
        this.imageLocation = imageLocation;
        this.iconAdvance = iconAdvance;
        if (tooltip != null) {
            this.setTooltip(Tooltip.create(tooltip));
        }
    }

    public static int preferredWidth(Font font, @Nullable Component message, int iconAdvance) {
        int textWidth = message == null || message.getString().isEmpty() ? 0 : font.width(message);
        if (textWidth == 0) return iconAdvance > 0 ? ICON_WIDTH + HORIZONTAL_PADDING * 2 : 0;
        return HORIZONTAL_PADDING * 2 + (iconAdvance > 0 ? iconAdvance + ICON_GAP : 0) + textWidth;
    }

    @Override
    protected void drawWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        if (!this.visible) {
            return;
        }

        if (this.active && this.isHovered()) {
            GuiCompat.fill(guiGraphics, this.getX(), this.getY(), this.getX() + this.width, this.getY() + this.height,
                    GuiConstants.HOVER_BACKGROUND_COLOR);
        }

        Font font = Minecraft.getInstance().font;
        boolean hasMessage = !this.getMessage().getString().isEmpty();

        int imageY = this.getY() + (this.height - ICON_HEIGHT) / 2;

        if (imageLocation != null) {
            int imageX = hasMessage
                    ? this.getX() + HORIZONTAL_PADDING
                    : this.getX() + (this.width - ICON_WIDTH) / 2;
            int iconColor = this.active ? 0xFFFFFFFF : 0x80FFFFFF;
            drawIcon(guiGraphics, imageLocation, imageX, imageY, iconColor);
        }

        if (hasMessage) {
            GuiCompat.nextStratum(guiGraphics);
            int textStartX = this.getX() + HORIZONTAL_PADDING + (imageLocation != null ? iconAdvance + ICON_GAP : 0);
            int maxTextWidth = Math.max(0, this.getX() + this.width - HORIZONTAL_PADDING - textStartX);
            Component label = font.width(this.getMessage()) <= maxTextWidth
                    ? this.getMessage()
                    : Component.literal(GuiConstants.elide(font, this.getMessage().getString(), maxTextWidth));
            int textX = Math.max(textStartX, this.getX() + this.width - font.width(label) - HORIZONTAL_PADDING);
            int textY = this.getY() + ((this.height - font.lineHeight) / 2) + 1;
            int textColor = this.active ? GuiConstants.TEXT_COLOR_PRIMARY : GuiConstants.TEXT_COLOR_SECONDARY;
            GuiCompat.drawWidgetString(guiGraphics, this, font, label, textX, textY, textColor, false);
        }
    }

    static void drawIcon(GuiGraphics graphics, ResourceLocation texture, int x, int y, int color) {
        GuiCompat.blit(graphics, texture, x, y, 0, 0, ICON_WIDTH, ICON_HEIGHT, ICON_WIDTH, ICON_HEIGHT, color);
    }
}
