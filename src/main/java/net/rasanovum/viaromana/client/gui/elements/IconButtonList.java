package net.rasanovum.viaromana.client.gui.elements;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.rosetta.client.gui.CompatWidget;
import net.rasanovum.rosetta.client.gui.GuiCompat;
import net.rasanovum.rosetta.client.gui.MouseInput;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.client.gui.GuiConstants;
import org.jetbrains.annotations.Nullable;

public class IconButtonList<T> extends CompatWidget {
    @FunctionalInterface
    public interface CellRenderer<T> {
        void render(GuiGraphics guiGraphics, T item, int x, int y, int size);
    }

    private static final int COLUMNS = 4;
    private static final int ROWS = 2;
    private static final int ICONS_PER_PAGE = COLUMNS * ROWS;
    private static final int ICON_SIZE = 16;
    private static final int CIRCLE_SIZE = 32;
    private static final int PAGE_BUTTON_WIDTH = 20;
    private static final int PAGE_BUTTON_HEIGHT = 16;
    private static final int PAGE_BUTTON_TEXTURE_WIDTH = 17;
    private static final int PAGE_BUTTON_TEXTURE_HEIGHT = 10;
    private static final int PAGE_BUTTON_GAP = 8;
    private static final ResourceLocation CIRCLE_TEXTURE =
            RegistryCompat.getLocation("via_romana:textures/screens/element_circle.png");
    private static final ResourceLocation BACK_TEXTURE =
            RegistryCompat.getLocation("via_romana:textures/screens/element_back.png");
    private static final ResourceLocation NEXT_TEXTURE =
            RegistryCompat.getLocation("via_romana:textures/screens/element_next.png");

    private final List<T> items = new ArrayList<>();
    private final Consumer<T> onSelect;
    private final CellRenderer<T> renderer;
    private T selectedItem;
    private int page;

    public IconButtonList(
            int x, int y, List<T> items, @Nullable T selectedItem, Consumer<T> onSelect, CellRenderer<T> renderer) {
        super(x, y, COLUMNS * CIRCLE_SIZE, ROWS * CIRCLE_SIZE + PAGE_BUTTON_HEIGHT, Component.empty());
        this.onSelect = onSelect;
        this.renderer = renderer;
        setItems(items, selectedItem);
    }

    public void setItems(List<T> nextItems, @Nullable T selected) {
        replaceItems(nextItems);
        page = 0;
        setSelectedIcon(selected);
    }

    public void refreshItems(List<T> nextItems, @Nullable T selected) {
        if (!items.equals(nextItems)) {
            replaceItems(nextItems);
            page = Math.min(page, pageCount() - 1);
        }
        if (!Objects.equals(selectedItem, selected)) setSelectedIcon(selected);
    }

    private void replaceItems(@Nullable List<T> nextItems) {
        items.clear();
        if (nextItems != null) items.addAll(nextItems);
    }

    public void setSelectedIcon(@Nullable T selected) {
        selectedItem = selected;
        int index = items.indexOf(selectedItem);
        page = index >= 0 ? index / ICONS_PER_PAGE : Math.max(0, Math.min(page, pageCount() - 1));
    }

    private int pageCount() {
        return Math.max(1, (int) Math.ceil((double) this.items.size() / ICONS_PER_PAGE));
    }

    private int pageStart() {
        return this.page * ICONS_PER_PAGE;
    }

    private int pageEnd() {
        return Math.min(pageStart() + ICONS_PER_PAGE, this.items.size());
    }

    private int cellX(int pageIndex) {
        return this.getX() + (pageIndex % COLUMNS) * CIRCLE_SIZE;
    }

    private int cellY(int pageIndex) {
        return this.getY() + (pageIndex / COLUMNS) * CIRCLE_SIZE;
    }

    private int cellIndexAt(double mouseX, double mouseY) {
        int col = (int) Math.floor((mouseX - this.getX()) / CIRCLE_SIZE);
        int row = (int) Math.floor((mouseY - this.getY()) / CIRCLE_SIZE);
        if (col < 0 || col >= COLUMNS || row < 0 || row >= ROWS) return -1;
        int index = pageStart() + row * COLUMNS + col;
        return index < pageEnd() ? index : -1;
    }

    @Override
    protected void drawWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        if (!this.visible) return;

        int firstIndex = pageStart();
        int lastIndex = pageEnd();
        int hoveredIndex = cellIndexAt(mouseX, mouseY);
        for (int i = firstIndex; i < lastIndex; i++) {
            int cellX = cellX(i - firstIndex);
            int cellY = cellY(i - firstIndex);
            T item = this.items.get(i);

            int iconX = cellX + (CIRCLE_SIZE - ICON_SIZE) / 2;
            int iconY = cellY + (CIRCLE_SIZE - ICON_SIZE) / 2;
            this.renderer.render(guiGraphics, item, iconX, iconY, ICON_SIZE);

            if (Objects.equals(item, this.selectedItem)) {
                GuiCompat.blit(guiGraphics, CIRCLE_TEXTURE, cellX, cellY, 0, 0, CIRCLE_SIZE, CIRCLE_SIZE, CIRCLE_SIZE, CIRCLE_SIZE);
            } else if (i == hoveredIndex) {
                GuiCompat.blit(guiGraphics, CIRCLE_TEXTURE, cellX, cellY, 0, 0, CIRCLE_SIZE, CIRCLE_SIZE, CIRCLE_SIZE, CIRCLE_SIZE, 0x4DFFFFFF);
            }
        }

        for (int step = -1; step <= 1; step += 2) {
            if (canPage(step)) renderPageButton(guiGraphics, mouseX, mouseY, step);
        }
    }

    private void renderPageButton(GuiGraphics guiGraphics, int mouseX, int mouseY, int step) {
        int x = pageButtonX(step);
        int y = pageButtonY();
        if (overPageButton(mouseX, mouseY, step)) {
            GuiCompat.fill(guiGraphics, x, y, x + PAGE_BUTTON_WIDTH, y + PAGE_BUTTON_HEIGHT, GuiConstants.HOVER_BACKGROUND_COLOR);
        }
        int textureX = x + (PAGE_BUTTON_WIDTH - PAGE_BUTTON_TEXTURE_WIDTH) / 2;
        int textureY = y + (PAGE_BUTTON_HEIGHT - PAGE_BUTTON_TEXTURE_HEIGHT) / 2;
        ActionButton.drawIcon(guiGraphics, step < 0 ? BACK_TEXTURE : NEXT_TEXTURE, textureX, textureY, 0xFFFFFFFF);
    }

    @Override
    protected boolean onMouseClick(MouseInput input, BooleanSupplier next) {
        if (!this.visible || !this.active || input.button() != 0) return false;
        double mouseX = input.x();
        double mouseY = input.y();

        for (int step = -1; step <= 1; step += 2) {
            if (canPage(step) && overPageButton(mouseX, mouseY, step)) {
                page += step;
                return true;
            }
        }

        int clickedIndex = cellIndexAt(mouseX, mouseY);
        if (clickedIndex >= 0) {
            this.selectedItem = this.items.get(clickedIndex);
            this.onSelect.accept(this.selectedItem);
            return true;
        }
        return false;
    }

    private boolean canPage(int step) { return page + step >= 0 && page + step < pageCount(); }

    private boolean overPageButton(double mouseX, double mouseY, int step) {
        int x = pageButtonX(step);
        int y = pageButtonY();
        return mouseX >= x && mouseX < x + PAGE_BUTTON_WIDTH && mouseY >= y && mouseY < y + PAGE_BUTTON_HEIGHT;
    }

    private int pageButtonX(int step) {
        return getX() + (width - PAGE_BUTTON_WIDTH * 2 - PAGE_BUTTON_GAP) / 2
                + (step < 0 ? 0 : PAGE_BUTTON_WIDTH + PAGE_BUTTON_GAP);
    }

    private int pageButtonY() { return getY() + ROWS * CIRCLE_SIZE; }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput narrationElementOutput) {
        this.defaultButtonNarrationText(narrationElementOutput);
    }
}
