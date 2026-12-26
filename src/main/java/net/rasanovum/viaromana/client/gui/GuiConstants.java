package net.rasanovum.viaromana.client.gui;

import net.minecraft.client.gui.Font;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public final class GuiConstants {
    private GuiConstants() {}

    public static final int TEXT_COLOR_PRIMARY = 0xFF3F2A1B;
    public static final int TEXT_COLOR_SECONDARY = 0xFF6B5B4F;
    public static final int TEXT_COLOR_DISABLED = 0xFFFFFFFF;
    public static final int BORDER_COLOR_PRIMARY = TEXT_COLOR_PRIMARY;
    public static final int HOVER_TEXT_COLOR = 0xFF5C4A3A;
    public static final int HOVER_BACKGROUND_COLOR = 0x40FFFFFF;

    public static String elide(Font font, String text, int maxWidth) {
        if (font.width(text) <= maxWidth) {
            return text;
        }
        int ellipsisWidth = font.width("...");
        if (maxWidth < ellipsisWidth) {
            return font.plainSubstrByWidth(text, Math.max(0, maxWidth));
        }
        return font.plainSubstrByWidth(text, maxWidth - ellipsisWidth) + "...";
    }
}
