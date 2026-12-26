package net.rasanovum.viaromana.client.gui.elements;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.rasanovum.rosetta.client.gui.CompatWidget;
import net.rasanovum.rosetta.client.gui.GuiCompat;
import net.rasanovum.rosetta.client.gui.MouseInput;
import net.rasanovum.rosetta.util.ClientCompat;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.api.group.GroupApi.Action;
import net.rasanovum.viaromana.api.group.Group;
import net.rasanovum.viaromana.client.group.ClientEmblemManager;
import net.rasanovum.viaromana.client.gui.GuiConstants;
import net.rasanovum.viaromana.group.GroupRegistry;
import org.jetbrains.annotations.Nullable;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public class GroupTreeWidget extends CompatWidget {
    private static final ResourceLocation CHECK_ICON = texture("check");
    private static final ResourceLocation ADD_ICON = texture("add");
    private static final ResourceLocation EDIT_ICON = texture("edit");
    private static final ResourceLocation LOCK_ICON = texture("lock");
    private static final ResourceLocation TREE_PIPE = texture("tree_pipe");
    private static final ResourceLocation TREE_TEE = texture("tree_tee");
    private static final ResourceLocation TREE_ELBOW = texture("tree_elbow");
    private static final ResourceLocation TREE_DOWN = texture("tree_down");
    private static final ResourceLocation TREE_RIGHT = texture("tree_right");

    private static ResourceLocation texture(String name) {
        return RegistryCompat.getLocation("via_romana:textures/screens/element_" + name + ".png");
    }

    private static final int ITEM_HEIGHT = 16;
    private static final int INDENT_STEP = 12;
    private static final int ACTION_SIZE = 12;
    private static final int ACTION_STEP = 14;
    private static final int EDGE_DROP_MARGIN = 4;
    private static final double DRAG_THRESHOLD_SQR = 25.0;

    private enum DropZone { ABOVE, INTO, BELOW }

    private record DropTarget(int rowIndex, DropZone zone, @Nullable UUID newParentId) {}

    public record Row(
            @Nullable Group group,
            int depth,
            boolean hasChildren,
            boolean expanded,
            boolean editable,
            boolean canAttach,
            boolean canAddChild,
            boolean contextOnly,
            boolean[] continuingAncestors,
            boolean hasNextSibling) {
        public boolean isRootAll() { return group == null; }
        UUID id() { return isRootAll() ? null : group.id(); }
        Action createAction() { return isRootAll() ? Action.CREATE_ROOT : Action.CREATE_CHILD; }
    }

    private final List<Row> visibleRows = new ArrayList<>();
    private final Set<UUID> collapsedIds = new HashSet<>();
    private final boolean assignable;
    private final BiPredicate<Action, Group> allowed;
    private final BiConsumer<Action, Group> onAction;
    private final BiPredicate<UUID, UUID> canReparent;
    private final Consumer<UUID> onToggleAssign;
    private final BiConsumer<UUID, UUID> onReparent;

    private GroupRegistry registry = new GroupRegistry();
    private Map<UUID, Double> groupDistances = Map.of();
    private String currentFilter = "";
    private UUID assignedId;
    private double scrollAmount;
    private record Press(UUID id, boolean canDrag, double x, double y, boolean dragging) {}
    private @Nullable Press press;

    private boolean dragging() {
        return press != null && press.dragging();
    }

    public GroupTreeWidget(
            int x,
            int y,
            int width,
            int height,
            boolean assignable,
            BiPredicate<Action, Group> allowed,
            BiConsumer<Action, Group> onAction,
            BiPredicate<UUID, UUID> canReparent,
            Consumer<UUID> onToggleAssign,
            BiConsumer<UUID, UUID> onReparent) {
        super(x, y, width, height, Component.empty());
        this.assignable = assignable;
        this.allowed = allowed;
        this.onAction = onAction;
        this.canReparent = canReparent;
        this.onToggleAssign = onToggleAssign;
        this.onReparent = onReparent;
    }

    public void setRegistry(GroupRegistry snapshot, Map<UUID, Double> distances) {
        this.registry = snapshot == null ? new GroupRegistry() : snapshot;
        this.groupDistances = distances == null ? Map.of() : distances;
        rebuildRows();
    }

    public void setAssignedId(@Nullable UUID assignedId) {
        this.assignedId = assignedId;
        revealGroup(assignedId);
    }

    public void revealGroup(@Nullable UUID groupId) {
        if (groupId == null) return;
        collapsedIds.remove(null);
        registry.ancestors(groupId).forEach(ancestor -> collapsedIds.remove(ancestor.id()));
        rebuildRows();
    }

    public void updateFilter(String filter) {
        this.currentFilter = filter == null ? "" : filter.trim().replaceAll("\\s*/\\s*", "/");
        this.scrollAmount = 0;
        rebuildRows();
    }

    private void rebuildRows() {
        visibleRows.clear();
        String query = currentFilter.toLowerCase(Locale.ROOT);
        boolean filtering = !query.isEmpty();

        Set<UUID> matched = new HashSet<>();
        Set<UUID> requiredAncestors = new HashSet<>();
        if (filtering) {
            for (Group group : registry.all()) {
                if (matchesFilter(group, query)) {
                    matched.add(group.id());
                    registry.ancestors(group.id()).forEach(ancestor -> requiredAncestors.add(ancestor.id()));
                }
            }
        }

        appendRows(null, 0, new boolean[0], false, filtering, matched, requiredAncestors);
        clampScroll();
    }

    private void appendRows(@Nullable Group group, int depth, boolean[] continuingAncestors,
                            boolean hasNextSibling, boolean filtering, Set<UUID> matched, Set<UUID> requiredAncestors) {
        UUID id = group == null ? null : group.id();
        List<Group> children = registry.children(id).stream()
                .filter(child -> !filtering || matched.contains(child.id()) || requiredAncestors.contains(child.id()))
                .sorted(Comparator.comparingDouble((Group child) -> groupDistances.getOrDefault(child.id(), Double.POSITIVE_INFINITY))
                        .thenComparing(Group::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
        boolean expanded = filtering || !collapsedIds.contains(id);
        visibleRows.add(new Row(group, depth, !children.isEmpty(), expanded,
                group != null && allowed.test(Action.EDIT, group),
                group != null && allowed.test(Action.ATTACH_DESTINATION, group),
                depth < GroupRegistry.MAX_DEPTH && allowed.test(group == null ? Action.CREATE_ROOT : Action.CREATE_CHILD, group),
                group != null && filtering && !matched.contains(id), continuingAncestors, hasNextSibling));
        if (!expanded) return;
        boolean[] next = group == null ? continuingAncestors : Arrays.copyOf(continuingAncestors, continuingAncestors.length + 1);
        if (group != null) next[next.length - 1] = hasNextSibling;
        for (int i = 0; i < children.size(); i++) {
            appendRows(children.get(i), depth + 1, next, i + 1 < children.size(), filtering, matched, requiredAncestors);
        }
    }

    private boolean matchesFilter(Group group, String query) {
        String name = query.contains("/") ? String.join("/", registry.lineage(group.id()).stream()
                .map(Group::name).map(value -> value.toLowerCase(Locale.ROOT)).toList())
                : group.name().toLowerCase(Locale.ROOT);
        return name.contains(query);
    }

    private int maxScroll() {
        return Math.max(0, visibleRows.size() * ITEM_HEIGHT - height);
    }

    private int rowContentWidth() {
        return width - (maxScroll() > 0 ? 6 : 2);
    }

    private int addButtonX() {
        return getX() + rowContentWidth() - ACTION_SIZE - 2;
    }

    private int rowY(int index) {
        return getY() - (int) scrollAmount + index * ITEM_HEIGHT;
    }

    private int cellX(Row row) {
        return getX() + 2 + row.depth() * INDENT_STEP;
    }

    private enum Control { ADD, EDIT, CHEVRON, BODY, NONE }

    private record Hit(int index, Row row, Control control) {}

    private Hit hitAt(double x, double y) {
        int index = rowIndexAt(x, y);
        if (index < 0) return null;
        Row row = visibleRows.get(index);
        int addX = addButtonX();
        int editX = addX - ACTION_STEP;
        Control control = row.canAddChild() && within(x, addX, ACTION_SIZE) ? Control.ADD
                : !row.isRootAll() && within(x, editX, ACTION_SIZE) ? Control.EDIT
                : row.hasChildren() && within(x, cellX(row), INDENT_STEP) ? Control.CHEVRON
                : row.isRootAll() ? Control.NONE : Control.BODY;
        return new Hit(index, row, control);
    }

    private static boolean within(double x, int start, int size) {
        return x >= start && x < start + size;
    }

    @Override
    protected void drawWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        if (!visible) return;

        Font font = Minecraft.getInstance().font;
        DropTarget dropTarget = dragging() ? resolveDropTarget(mouseX, mouseY) : null;
        int contentW = rowContentWidth();
        int addX = addButtonX();
        int editX = addX - ACTION_STEP;
        int checkX = editX - ACTION_STEP;

        GuiCompat.enableScissor(guiGraphics, getX(), getY(), getX() + width, getY() + height);

        Hit hit = dragging() ? null : hitAt(mouseX, mouseY);
        int first = (int) scrollAmount / ITEM_HEIGHT;
        int end = Math.min(visibleRows.size(), ((int) scrollAmount + height + ITEM_HEIGHT - 1) / ITEM_HEIGHT);
        for (int i = first; i < end; i++) {
            int rowY = rowY(i);
            Row row = visibleRows.get(i);
            UUID id = row.id();
            boolean hovered = hit != null && hit.index() == i;
            Control control = hovered ? hit.control() : Control.NONE;
            boolean isAssigned = !row.isRootAll() && Objects.equals(assignedId, id);
            boolean isDragged = dragging() && !row.isRootAll() && Objects.equals(press.id(), id);

            DropZone zone = dropTarget != null && dropTarget.rowIndex() == i ? dropTarget.zone() : null;
            if (zone == DropZone.INTO) {
                GuiCompat.fill(guiGraphics, getX(), rowY, getX() + contentW, rowY + ITEM_HEIGHT, 0x303F2A1B);
                GuiCompat.renderOutline(guiGraphics, getX(), rowY, contentW, ITEM_HEIGHT, 0x903F2A1B);
            } else if (hovered) {
                GuiCompat.fill(guiGraphics, getX(), rowY, getX() + contentW, rowY + ITEM_HEIGHT, 0x123F2A1B);
            }

            drawTreeGuides(guiGraphics, row, getX() + 2, rowY);

            int cellX = cellX(row);
            if (row.hasChildren()) {
                ResourceLocation arrow = row.expanded() ? TREE_DOWN : TREE_RIGHT;
                drawGuide(guiGraphics, arrow, cellX, rowY);
            }

            int iconX = cellX + (row.hasChildren() ? (row.isRootAll() ? INDENT_STEP : 11) : 2);
            if (!row.isRootAll()) {
                ClientEmblemManager.drawEmblem(guiGraphics, row.group().emblem(), iconX, rowY + 3, 10);
            }

            int btnY = rowY + (ITEM_HEIGHT - ACTION_SIZE) / 2;
            if (row.canAddChild()) {
                if (control == Control.ADD) drawActionHover(guiGraphics, addX, btnY);
                GuiCompat.blit(guiGraphics, ADD_ICON, addX, btnY, 0, 0, ACTION_SIZE, ACTION_SIZE, ACTION_SIZE, ACTION_SIZE);
            }

            if (!row.isRootAll()) {
                if (row.editable()) {
                    if (control == Control.EDIT) drawActionHover(guiGraphics, editX, btnY);
                    GuiCompat.blit(guiGraphics, EDIT_ICON, editX + 1, btnY + 1, 0, 0, 10, 10, 17, 10);
                } else {
                    GuiCompat.blit(guiGraphics, LOCK_ICON, editX, btnY, 0, 0, ACTION_SIZE, ACTION_SIZE, ACTION_SIZE, ACTION_SIZE, 0xB0FFFFFF);
                }

                if (assignable) {
                    drawAssignCheckbox(guiGraphics, checkX, rowY, isAssigned, row.canAttach(), control == Control.BODY);
                }
            }

            int rightLimit = row.isRootAll() ? addX - 4 : (assignable ? checkX : editX) - 4;
            int textX = row.isRootAll() ? iconX : iconX + 13;
            int maxTextWidth = Math.max(12, rightLimit - textX);
            String label = row.isRootAll()
                    ? Component.translatable("gui.viaromana.group_breadcrumb_all").getString()
                    : row.group().name();
            int textColor = isDragged || row.contextOnly() ? 0xFF8B7B6B
                    : row.isRootAll() || isAssigned || hovered ? GuiConstants.TEXT_COLOR_PRIMARY : GuiConstants.TEXT_COLOR_SECONDARY;
            GuiCompat.drawString(guiGraphics, font, GuiConstants.elide(font, label, maxTextWidth), textX, rowY + 4, textColor, false);

            if (zone == DropZone.ABOVE || zone == DropZone.BELOW) {
                int lineY = zone == DropZone.ABOVE ? rowY : rowY + ITEM_HEIGHT - 1;
                int lineLeft = getX() + 2 + Math.max(0, row.depth() - 1) * INDENT_STEP;
                int lineRight = getX() + contentW - 2;
                GuiCompat.fill(guiGraphics, lineLeft, lineY - 1, lineRight, lineY + 1, GuiConstants.BORDER_COLOR_PRIMARY);
                GuiCompat.fill(guiGraphics, lineLeft, lineY - 2, lineLeft + 2, lineY + 2, GuiConstants.BORDER_COLOR_PRIMARY);
            }
        }

        GuiCompat.disableScissor(guiGraphics);

        if (maxScroll() > 0) {
            int totalContentHeight = height + maxScroll();
            int scrollbarX = getX() + width - 4;
            int scrollbarHeight = Math.max(10, (int) ((double) height / totalContentHeight * height));
            int scrollbarY = getY() + (int) (scrollAmount / maxScroll() * (height - scrollbarHeight));
            GuiCompat.fill(guiGraphics, scrollbarX, getY(), scrollbarX + 2, getY() + height, 0x20000000);
            GuiCompat.fill(guiGraphics, scrollbarX, scrollbarY, scrollbarX + 2, scrollbarY + scrollbarHeight,
                    GuiConstants.BORDER_COLOR_PRIMARY);
        }

        if (dragging()) {
            Group dragged = registry.get(press.id()).orElse(null);
            if (dragged != null) {
                GuiCompat.nextStratum(guiGraphics);
                int ghostW = Math.min(130, font.width(dragged.name()) + 22);
                int gx = mouseX + 8;
                int gy = mouseY - 7;
                GuiCompat.fill(guiGraphics, gx, gy, gx + ghostW, gy + 14, 0xE6EFE2C4);
                GuiCompat.renderOutline(guiGraphics, gx, gy, ghostW, 14, GuiConstants.BORDER_COLOR_PRIMARY);
                ClientEmblemManager.drawEmblem(guiGraphics, dragged.emblem(), gx + 3, gy + 2, 10);
                GuiCompat.drawString(guiGraphics, font, GuiConstants.elide(font, dragged.name(), ghostW - 18),
                        gx + 15, gy + 3, GuiConstants.TEXT_COLOR_PRIMARY, false);
            }
        }
    }

    private static void drawActionHover(GuiGraphics graphics, int x, int y) {
        GuiCompat.fill(graphics, x, y, x + ACTION_SIZE, y + ACTION_SIZE, GuiConstants.HOVER_BACKGROUND_COLOR);
    }

    private static void drawAssignCheckbox(
            GuiGraphics guiGraphics, int slotX, int rowY, boolean checked, boolean enabled, boolean hovered) {
        int boxSize = 8;
        int boxX = slotX + (ACTION_SIZE - boxSize) / 2;
        int boxY = rowY + (ITEM_HEIGHT - boxSize) / 2;
        int border = (checked || enabled) ? GuiConstants.BORDER_COLOR_PRIMARY : 0x703F2A1B;
        GuiCompat.fill(guiGraphics, boxX, boxY, boxX + boxSize, boxY + 1, border);
        GuiCompat.fill(guiGraphics, boxX, boxY + boxSize - 1, boxX + boxSize, boxY + boxSize, border);
        GuiCompat.fill(guiGraphics, boxX, boxY, boxX + 1, boxY + boxSize, border);
        GuiCompat.fill(guiGraphics, boxX + boxSize - 1, boxY, boxX + boxSize, boxY + boxSize, border);

        int checkSize = 14;
        int iconX = boxX - 2;
        int iconY = boxY - 4;
        if (checked) {
            GuiCompat.blit(guiGraphics, CHECK_ICON, iconX, iconY, 0, 0, checkSize, checkSize, checkSize, checkSize);
        } else if (hovered && enabled) {
            GuiCompat.blit(guiGraphics, CHECK_ICON, iconX, iconY, 0, 0, checkSize, checkSize, checkSize, checkSize, 0x4DFFFFFF);
        }
    }

    public void renderTooltip(GuiGraphics guiGraphics, int mouseX, int mouseY) {
        if (!visible || dragging()) return;
        Hit hit = hitAt(mouseX, mouseY);
        if (hit == null) return;
        Row row = hit.row();
        String key = switch (hit.control()) {
            case ADD -> row.isRootAll() ? "gui.viaromana.group_add_root_tooltip" : "gui.viaromana.group_add_child_tooltip";
            case EDIT -> row.editable() ? "gui.viaromana.group_edit" : "gui.viaromana.group_permission_denied";
            case BODY -> !assignable ? null : Objects.equals(assignedId, row.id()) ? "gui.viaromana.group_unassign_tooltip"
                    : row.canAttach() ? "gui.viaromana.group_assign_tooltip" : "message.via_romana.group_denied_sealed";
            default -> null;
        };
        if (key != null) {
            GuiCompat.renderTooltip(guiGraphics, Minecraft.getInstance().font, Component.translatable(key), mouseX, mouseY);
        }
    }

    private static void drawTreeGuides(GuiGraphics guiGraphics, Row row, int baseX, int rowY) {
        if (row.depth() <= 0) return;
        for (int col = 0; col < row.depth() - 1; col++) {
            if (col < row.continuingAncestors().length && row.continuingAncestors()[col]) {
                int colX = baseX + col * INDENT_STEP;
                drawGuide(guiGraphics, TREE_PIPE, colX, rowY);
            }
        }
        int branchX = baseX + (row.depth() - 1) * INDENT_STEP;
        ResourceLocation connector = row.hasNextSibling() ? TREE_TEE : TREE_ELBOW;
        drawGuide(guiGraphics, connector, branchX, rowY);
    }

    private static void drawGuide(GuiGraphics graphics, ResourceLocation guide, int x, int y) {
        GuiCompat.blit(graphics, guide, x, y, 0, 0, INDENT_STEP, ITEM_HEIGHT, INDENT_STEP, ITEM_HEIGHT);
    }

    @Nullable
    private DropTarget resolveDropTarget(double mouseX, double mouseY) {
        if (press == null) return null;
        int index = rowIndexAt(mouseX, mouseY);
        if (index < 0) return null;
        Row targetRow = visibleRows.get(index);
        double offsetInRow = mouseY - rowY(index);

        DropZone zone = targetRow.isRootAll() ? DropZone.INTO
                : offsetInRow < EDGE_DROP_MARGIN ? DropZone.ABOVE
                : offsetInRow >= ITEM_HEIGHT - EDGE_DROP_MARGIN ? DropZone.BELOW : DropZone.INTO;
        UUID newParentId = targetRow.isRootAll() ? null
                : zone == DropZone.INTO ? targetRow.group().id() : targetRow.group().parentId();

        Group dragged = registry.get(press.id()).orElse(null);
        if (dragged == null || Objects.equals(dragged.parentId(), newParentId)
                || !canReparent.test(press.id(), newParentId)) return null;
        return new DropTarget(index, zone, newParentId);
    }

    private int rowIndexAt(double mouseX, double mouseY) {
        if (mouseX < getX() || mouseX >= getX() + rowContentWidth() || mouseY < getY() || mouseY >= getY() + height) return -1;
        int index = (int) ((mouseY - getY() + (int) scrollAmount) / ITEM_HEIGHT);
        return index < visibleRows.size() ? index : -1;
    }

    @Override
    protected boolean onMouseClick(MouseInput input, BooleanSupplier next) {
        if (!visible || !active || !isHovered() || input.button() != 0) return false;
        Hit hit = hitAt(input.x(), input.y());
        if (hit == null) return false;
        Row row = hit.row();
        switch (hit.control()) {
            case ADD -> onAction.accept(row.createAction(), row.group());
            case EDIT -> {
                if (row.editable()) onAction.accept(Action.EDIT, row.group());
            }
            case CHEVRON -> {
                UUID id = row.id();
                if (!collapsedIds.remove(id)) collapsedIds.add(id);
                rebuildRows();
            }
            case BODY -> {
                if (!assignable && !row.editable()) return false;
                press = new Press(row.group().id(), row.editable(), input.x(), input.y(), false);
            }
            default -> { return false; }
        }
        return true;
    }

    //? if >=26.1 {
    /*@Override
    public boolean mouseDragged(net.minecraft.client.input.MouseButtonEvent event, double dragX, double dragY) {
        return handleMouseDragged(event.x(), event.y(), ClientCompat.mouseButtonIndex(event.button()));
    }

    @Override
    public boolean mouseReleased(net.minecraft.client.input.MouseButtonEvent event) {
        return handleMouseReleased(event.x(), event.y(), ClientCompat.mouseButtonIndex(event.button()));
    }
    *///?} else {
    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        return handleMouseDragged(mouseX, mouseY, button) || super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        return handleMouseReleased(mouseX, mouseY, button) || super.mouseReleased(mouseX, mouseY, button);
    }
    //?}

    private boolean handleMouseDragged(double mouseX, double mouseY, int button) {
        if (!visible || !active || press == null || !press.canDrag() || button != 0) return false;
        if (!dragging()) {
            double dx = mouseX - press.x();
            double dy = mouseY - press.y();
            if (dx * dx + dy * dy >= DRAG_THRESHOLD_SQR) {
                press = new Press(press.id(), true, press.x(), press.y(), true);
            }
        }
        return dragging();
    }

    public boolean finishDrag(double mouseX, double mouseY, int button) {
        return handleMouseReleased(mouseX, mouseY, button);
    }

    private boolean handleMouseReleased(double mouseX, double mouseY, int button) {
        if (press == null || button != 0) return false;
        UUID groupId = press.id();
        boolean wasDragging = dragging();
        DropTarget target = wasDragging ? resolveDropTarget(mouseX, mouseY) : null;
        press = null;
        if (!wasDragging) {
            if (!assignable || !visible || !active) return false;
            Hit hit = hitAt(mouseX, mouseY);
            if (hit == null || hit.control() != Control.BODY || !groupId.equals(hit.row().group().id())) return false;
            if (Objects.equals(assignedId, groupId)) {
                onToggleAssign.accept(null);
            } else if (hit.row().canAttach()) {
                onToggleAssign.accept(groupId);
            }
            return true;
        }
        if (target != null) {
            collapsedIds.remove(target.newParentId());
            onReparent.accept(groupId, target.newParentId());
        }
        return true;
    }

    @Override
    protected boolean onMouseScroll(double x, double y, double scrollX, double scrollY, BooleanSupplier next) {
        if (!visible || !active || !isHovered() || maxScroll() == 0) return false;
        scrollAmount -= scrollY * ITEM_HEIGHT;
        clampScroll();
        return true;
    }

    private void clampScroll() {
        scrollAmount = Mth.clamp(scrollAmount, 0, maxScroll());
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput narrationElementOutput) {
        this.defaultButtonNarrationText(narrationElementOutput);
    }
}
