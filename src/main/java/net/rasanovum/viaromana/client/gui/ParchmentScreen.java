package net.rasanovum.viaromana.client.gui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.rosetta.client.gui.CompatScreen;
import net.rasanovum.rosetta.client.gui.GuiCompat;
import net.rasanovum.rosetta.client.gui.KeyInput;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.api.client.LinkEditorApi;
import net.rasanovum.viaromana.client.gui.elements.ActionButton;
import net.rasanovum.viaromana.client.gui.elements.AnimatedButton;
import net.rasanovum.viaromana.client.gui.elements.TextBox;
import net.rasanovum.viaromana.client.gui.elements.CycleButton;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

abstract class ParchmentScreen extends CompatScreen {
    protected static final int PANEL_SIZE = 256;
    protected static final int USABLE_WIDTH = 230;
    protected static final int ACTION_HEIGHT = 16;
    protected static final int FORM_INSET = 10;
    protected static final int FORM_TYPE_Y = 74;
    protected static final int FORM_TYPE_ROW_SPACING = 20;
    protected static final int FORM_ICON_Y = 70;
    protected static final int MANAGEMENT_ACTION_WIDTH = 66;
    protected static final int MANAGEMENT_ICON_ADVANCE = 11;
    private static final int MANAGEMENT_FOOTER_Y = 152;
    private static final ResourceLocation BACKGROUND = RegistryCompat.getLocation("via_romana:textures/screens/background_map.png");

    private static final int TAB_SIZE = 32;
    private static final int TAB_SPACING = 34;
    private final List<AnimatedButton> editorTabs = new ArrayList<>();
    private final int contentTop;
    protected int panelX;
    protected int panelY;
    protected int usableX;
    protected int usableY;

    protected ParchmentScreen(Component title) {
        this(title, 40);
    }

    protected ParchmentScreen(Component title, int contentTop) {
        super(title);
        this.contentTop = contentTop;
    }

    @Override
    protected void init() {
        super.init();
        editorTabs.clear();
        panelX = (width - PANEL_SIZE) / 2;
        panelY = (height - PANEL_SIZE) / 2;
        usableX = panelX + (PANEL_SIZE - USABLE_WIDTH) / 2;
        usableY = panelY + contentTop;
    }

    protected final int centeredX(int contentWidth) { return usableX + (USABLE_WIDTH - contentWidth) / 2; }

    protected final int rightX(int contentWidth, int padding) { return usableX + USABLE_WIDTH - contentWidth - padding; }

    protected final int formIconX() { return usableX + USABLE_WIDTH / 2 - 20; }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    protected boolean onKeyPress(KeyInput input, BooleanSupplier next) {
        return (input.isConfirmation() && confirmForm()) || next.getAsBoolean();
    }

    protected boolean confirmForm() { return false; }

    protected final TextBox addFormNameField(Component placeholder, String value, int maxLength, Consumer<String> responder) {
        TextBox field = new TextBox(font, usableX + FORM_INSET, usableY + 30, USABLE_WIDTH - 2 * FORM_INSET, 20, placeholder);
        field.setMaxLength(maxLength);
        field.setValue(value);
        field.setResponder(responder);
        return addRenderableWidget(field);
    }

    protected final <T> CycleButton<T> addFormChoice(int y, int width, T value, Component label,
            Consumer<T> onSelect, Component tooltip) {
        return addRenderableWidget(new CycleButton<>(font, usableX + FORM_INSET, y, width, ACTION_HEIGHT,
                value, label, onSelect, tooltip));
    }

    protected final <T> int addFormChoices(List<CycleButton<T>> buttons, Iterable<T> values, int width,
            Function<T, String> translationKey, String labelSuffix, Consumer<T> onSelect) {
        buttons.clear();
        int y = usableY + FORM_TYPE_Y;
        for (T value : values) {
            String key = "gui.viaromana." + translationKey.apply(value);
            buttons.add(addFormChoice(y, width, value, Component.translatable(key + labelSuffix), selected -> {
                onSelect.accept(selected);
                selectChoice(buttons, selected);
            }, Component.translatable(key + "_tooltip")));
            y += FORM_TYPE_ROW_SPACING;
        }
        return y;
    }

    protected static <T> void selectChoice(List<CycleButton<T>> buttons, T value) {
        for (CycleButton<T> button : buttons) button.setSelected(button.getValue() == value);
    }

    protected final void renderFormLabels(GuiGraphics graphics) {
        int labelX = usableX + FORM_INSET;
        GuiCompat.drawString(graphics, font, Component.translatable("gui.viaromana.name_label"),
                labelX, usableY + 20, GuiConstants.TEXT_COLOR_PRIMARY, false);
        GuiCompat.drawString(graphics, font, Component.translatable("gui.viaromana.type_label"),
                labelX, usableY + 60, GuiConstants.TEXT_COLOR_PRIMARY, false);
        GuiCompat.drawString(graphics, font, Component.translatable("gui.viaromana.icon_label"),
                formIconX(), usableY + 60, GuiConstants.TEXT_COLOR_PRIMARY, false);
    }

    protected final ActionButton addManagementAction(int x, int width, Component label, Runnable onPress, ResourceLocation icon) {
        return addRenderableWidget(new ActionButton(x, usableY + MANAGEMENT_FOOTER_Y,
                width, ACTION_HEIGHT, label, null, onPress, icon, MANAGEMENT_ICON_ADVANCE));
    }

    protected final void initEditorTabs(@Nullable LinkSignScreen editor, String selectedPage) {
        if (editor == null) return;

        int tabX = panelX + PANEL_SIZE - 6;
        int tabY = panelY + 48;
        ResourceLocation selectedId = RegistryCompat.getLocation("via_romana:" + selectedPage);
        for (LinkEditorApi.Page page : LinkEditorApi.pages()) {
            boolean selected = page.id().equals(selectedId);
            if (!selected && !page.visible(editor)) {
                continue;
            }

            int x = selected ? tabX - 8 : tabX;
            AnimatedButton tab = new AnimatedButton(x, tabY, TAB_SIZE, Component.empty(), editor.pageTooltip(page),
                    () -> {
                        editor.save();
                        page.open(editor);
                    }, page.texture(), null, null, false, 1f);
            editorTabs.add(tab);
            if (selected) {
                tab.setFrozen(true);
            } else {
                addWidget(tab);
            }
            tabY += TAB_SPACING;
        }
    }

    protected final void renderPanel(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        for (AnimatedButton tab : editorTabs) {
            GuiCompat.renderWidget(tab, guiGraphics, mouseX, mouseY, partialTick);
        }
        renderPanel(guiGraphics);
    }

    protected final void renderPanel(GuiGraphics guiGraphics) {
        renderPanelTexture(guiGraphics, BACKGROUND);
    }

    protected final void renderPanelTexture(GuiGraphics guiGraphics, ResourceLocation texture) {
        GuiCompat.blit(guiGraphics, texture, panelX, panelY, 0, 0, PANEL_SIZE, PANEL_SIZE, PANEL_SIZE, PANEL_SIZE);
    }

    protected final void renderEditorFrame(GuiGraphics graphics, int mouseX, int mouseY, float partialTick,
            Component heading, boolean form) {
        renderWorldBackdrop(graphics);
        renderPanel(graphics, mouseX, mouseY, partialTick);
        renderPanelTitle(graphics, heading);
        if (form) renderFormLabels(graphics);
    }

    protected final void renderPanelTitle(GuiGraphics guiGraphics, Component heading) {
        GuiCompat.drawString(guiGraphics, font, heading, centeredX(font.width(heading)),
                usableY + 10, GuiConstants.TEXT_COLOR_PRIMARY, false);
    }

    //? if >1.20.1 {
    @Override
    public void renderBackground(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {}
    //?}

    protected final void renderWorldBackdrop(GuiGraphics guiGraphics) {
        //? if >1.20.1 {
        this.renderTransparentBackground(guiGraphics);
        //?} else {
        /*super.renderBackground(guiGraphics);
        *///?}
    }
}
