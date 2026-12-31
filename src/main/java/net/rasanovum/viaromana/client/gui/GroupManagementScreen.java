package net.rasanovum.viaromana.client.gui;

import static net.rasanovum.rosetta.client.gui.GuiCompat.setVisible;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.*;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.rosetta.network.RosettaNetwork;
import net.rasanovum.rosetta.util.ClientCompat;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.api.group.GroupEmblem;
import net.rasanovum.viaromana.api.group.GroupApi.Action;
import net.rasanovum.viaromana.api.group.Group;
import net.rasanovum.viaromana.api.group.Group.Governance;
import net.rasanovum.viaromana.client.data.ClientGraphContext;
import net.rasanovum.viaromana.client.group.ClientEmblemManager;
import net.rasanovum.viaromana.client.gui.elements.ActionButton;
import net.rasanovum.viaromana.client.gui.elements.CycleButton;
import net.rasanovum.viaromana.client.gui.elements.GroupTreeWidget;
import net.rasanovum.viaromana.client.gui.elements.IconButtonList;
import net.rasanovum.viaromana.client.gui.elements.TextBox;
import net.rasanovum.viaromana.group.GroupPermissions;
import net.rasanovum.viaromana.group.GroupRegistry;
import net.rasanovum.viaromana.group.GroupStore;
import net.rasanovum.viaromana.network.packets.GroupMutationC2S;
import net.rasanovum.viaromana.path.DestinationIcon;
import net.rasanovum.viaromana.util.SyncedPngChannel;
import org.jetbrains.annotations.Nullable;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public class GroupManagementScreen extends ParchmentScreen {
    private static final ResourceLocation ICON_CHECK =
            RegistryCompat.getLocation("via_romana:textures/screens/element_confirm.png");
    private static final ResourceLocation ICON_RETURN =
            RegistryCompat.getLocation("via_romana:textures/screens/element_return.png");
    private static final ResourceLocation ICON_CANCEL =
            RegistryCompat.getLocation("via_romana:textures/screens/element_cancel.png");

    @Nullable
    private final LinkSignScreen parent;
    @Nullable
    private final BlockPos signNodePos;
    @Nullable
    private UUID assignedId;

    private @Nullable EditorDraft draft;
    private long lastRevision = -1L;

    private TextBox filterField;
    private GroupTreeWidget treeWidget;

    private TextBox nameField;
    private final List<CycleButton<Governance>> governanceButtons = new ArrayList<>();
    private CycleButton<Boolean> capitalToggleButton;
    private IconButtonList<GroupEmblem> emblemGrid;

    private static final class EditorDraft {
        final @Nullable UUID id;
        final @Nullable UUID parentId;
        String name;
        GroupEmblem emblem;
        Governance governance;
        final @Nullable BlockPos originalCapital;
        @Nullable BlockPos capital;

        EditorDraft(@Nullable Group group, @Nullable UUID parentId) {
            this.id = group == null ? null : group.id();
            this.parentId = parentId;
            name = group == null ? "" : group.name();
            emblem = group == null ? GroupEmblem.defaultEmblem() : group.emblem();
            governance = group == null ? Governance.OPEN : group.governance();
            originalCapital = group == null ? null : group.capital();
            capital = originalCapital;
        }
    }

    private ActionButton confirmButton;
    private ActionButton deleteButton;
    private ActionButton cancelButton;

    public GroupManagementScreen(
            @Nullable LinkSignScreen parent,
            @Nullable BlockPos signNodePos,
            @Nullable UUID currentAssignedId) {
        super(Component.translatable("gui.viaromana.group_screen.title"));
        this.parent = parent;
        this.signNodePos = signNodePos == null ? null : signNodePos.immutable();
        this.assignedId = currentAssignedId;
    }

    @Override
    protected void init() {
        super.init();
        initEditorTabs(parent, LinkSignScreen.GROUP_PAGE);
        initListWidgets();
        initEditWidgets();
        this.lastRevision = GroupStore.clientRevision();
        this.setInitialFocus(draft == null ? this.filterField : this.nameField);
        refreshUI();
    }

    private void initListWidgets() {
        String previousFilter = filterField == null ? "" : filterField.getValue();

        this.filterField = addRenderableWidget(new TextBox(
                this.font, usableX + 10, usableY + 24, USABLE_WIDTH - 20, 18,
                Component.translatable("gui.viaromana.group_filter_placeholder")));
        this.filterField.setMaxLength(Group.MAX_NAME_LENGTH * 2);
        this.filterField.setValue(previousFilter);
        //? if >=1.20 {
        this.filterField.setTooltip(Tooltip.create(Component.translatable("gui.viaromana.group_filter_tooltip")));
        //?}

        this.treeWidget = addRenderableWidget(new GroupTreeWidget(
                usableX + 10, usableY + 46, USABLE_WIDTH - 20, 100,
                parent != null,
                this::allowed,
                this::openEditor,
                (id, newParent) -> hasPlayer() && GroupPermissions.canMove(minecraft.level, minecraft.player, id, newParent),
                this::applyAssignment,
                (groupId, newParentId) -> RosettaNetwork.sendToServer(GroupMutationC2S.reparent(groupId, newParentId))));
        updateTreeRegistry(GroupStore.client());
        this.treeWidget.setAssignedId(assignedId);
        this.treeWidget.updateFilter(previousFilter);
        this.filterField.setResponder(text -> {
            if (treeWidget != null && draft == null) treeWidget.updateFilter(text);
        });
    }

    private void initEditWidgets() {
        this.nameField = addFormNameField(Component.translatable("gui.viaromana.group_name_placeholder"),
                draft == null ? "" : draft.name, Group.MAX_NAME_LENGTH, value -> {
                    if (draft == null) return;
                    draft.name = value;
                    refreshUI();
                });

        int govY = addFormChoices(governanceButtons, List.of(Governance.values()), 84,
                gov -> "governance_" + gov.key(), "", selected -> draft.governance = selected);

        this.capitalToggleButton = addFormChoice(govY, 84,
                Boolean.TRUE, Component.translatable("gui.viaromana.group_capital_pin"),
                ignored -> {
                    if (draft != null && signNodePos != null) {
                        draft.capital = isCurrentNodeCapital() ? null : signNodePos;
                        this.capitalToggleButton.setSelected(isCurrentNodeCapital());
                    }
                },
                Component.translatable("gui.viaromana.group_capital_tooltip"));

        this.emblemGrid = addRenderableWidget(new IconButtonList<>(
                formIconX(), usableY + FORM_ICON_Y,
                buildEmblemCatalog(), selectedEmblem(),
                emblem -> draft.emblem = emblem,
                ClientEmblemManager::drawEmblem));

        initManagementActions();
    }

    private void initManagementActions() {
        Component confirmLabel = Component.translatable("gui.viaromana.group_confirm");
        Component deleteLabel = Component.translatable("gui.viaromana.group_delete");
        Component cancelLabel = Component.translatable("gui.viaromana.group_cancel");

        int confirmW = Math.max(MANAGEMENT_ACTION_WIDTH, ActionButton.preferredWidth(font, confirmLabel, MANAGEMENT_ICON_ADVANCE));
        int deleteW = Math.max(MANAGEMENT_ACTION_WIDTH, ActionButton.preferredWidth(font, deleteLabel, MANAGEMENT_ICON_ADVANCE));
        int cancelW = Math.max(MANAGEMENT_ACTION_WIDTH, ActionButton.preferredWidth(font, cancelLabel, MANAGEMENT_ICON_ADVANCE));

        int totalW = confirmW + deleteW + cancelW;
        int inset = Math.max(0, Math.min(10, (USABLE_WIDTH - totalW - 4) / 2));
        int budget = USABLE_WIDTH - inset * 2 - 4;
        if (totalW > budget) {
            confirmW = clampActionWidth(confirmW * budget / totalW, budget - 2 * MANAGEMENT_ACTION_WIDTH);
            deleteW = clampActionWidth(deleteW * budget / totalW, budget - confirmW - MANAGEMENT_ACTION_WIDTH);
            cancelW = budget - confirmW - deleteW;
        }

        int confirmX = usableX + inset;
        int cancelX = rightX(cancelW, inset);
        int deleteX = confirmX + confirmW + (cancelX - confirmX - confirmW - deleteW) / 2;

        this.confirmButton = addManagementAction(confirmX, confirmW, confirmLabel, this::submitEdit, ICON_CHECK);
        this.deleteButton = addManagementAction(deleteX, deleteW, deleteLabel, this::deleteEditingGroup, ICON_CANCEL);
        this.deleteButton.setTooltip(Tooltip.create(Component.translatable("gui.viaromana.group_dissolve_tooltip")));
        this.cancelButton = addManagementAction(cancelX, cancelW, cancelLabel, this::leaveEditMode, ICON_RETURN);
    }

    private static int clampActionWidth(int scaled, int max) {
        return Math.min(max, Math.max(MANAGEMENT_ACTION_WIDTH, scaled));
    }

    private List<GroupEmblem> buildEmblemCatalog() {
        List<ResourceLocation> iconKeys = new ArrayList<>();
        SyncedPngChannel.GROUP_EMBLEMS.clientTextures().forEach(custom -> iconKeys.add(custom.key()));
        DestinationIcon.values().forEach(icon -> iconKeys.add(icon.key()));
        return GroupEmblem.catalog(minecraft == null ? null : minecraft.player, iconKeys, selectedEmblem());
    }

    private GroupEmblem selectedEmblem() {
        return draft == null ? GroupEmblem.defaultEmblem() : draft.emblem;
    }

    private boolean hasPlayer() {
        return minecraft != null && minecraft.player != null && minecraft.level != null;
    }

    private boolean isCurrentNodeCapital() {
        return signNodePos != null && signNodePos.equals(draft.capital);
    }

    private void updateTreeRegistry(GroupRegistry registry) {
        BlockPos origin = signNodePos != null ? signNodePos : (hasPlayer() ? minecraft.player.blockPosition() : null);
        treeWidget.setRegistry(registry, ClientGraphContext.getInstance().groupDistances(origin, registry));
    }

    private void syncFromStoreIfChanged() {
        long currentRev = GroupStore.clientRevision();
        if (currentRev == lastRevision) return;
        lastRevision = currentRev;
        GroupRegistry registry = GroupStore.client();
        updateTreeRegistry(registry);
        if (assignedId != null && !registry.contains(assignedId)) applyAssignment(null);
        if (draft != null && draft.id != null && !registry.contains(draft.id)) draft = null;
        refreshUI();
    }

    private boolean allowed(Action action, @Nullable Group group) {
        if (!hasPlayer()) return false;
        boolean creating = action == Action.CREATE_CHILD || action == Action.CREATE_ROOT;
        return GroupPermissions.check(minecraft.level, minecraft.player, GroupStore.get(minecraft.level),
                action, creating ? null : group, creating ? group : null).allowed();
    }

    private void applyAssignment(@Nullable UUID groupId) {
        this.assignedId = groupId;
        this.treeWidget.setAssignedId(groupId);
        if (parent != null) parent.applyGroupSelection(groupId);
    }

    private static void show(boolean shown, AbstractWidget... widgets) {
        for (AbstractWidget widget : widgets) {
            setVisible(widget, shown);
            widget.active = shown;
        }
    }

    private void refreshUI() {
        boolean editing = draft != null;
        show(!editing, filterField, treeWidget);
        show(editing, nameField, emblemGrid, confirmButton, cancelButton);
        for (CycleButton<Governance> button : governanceButtons) show(editing, button);
        boolean existing = editing && draft.id != null;
        show(existing && signNodePos != null, capitalToggleButton);
        show(existing, deleteButton);
        if (!editing) return;
        confirmButton.active = !draft.name.trim().isEmpty();
        selectChoice(governanceButtons, draft.governance);
        capitalToggleButton.setSelected(isCurrentNodeCapital());
        if (existing) deleteButton.active = GroupStore.client().get(draft.id)
                .map(group -> allowed(Action.DISSOLVE, group)).orElse(false);
    }

    private void openEditor(Action action, @Nullable Group group) {
        if (!allowed(action, group)) return;
        draft = action == Action.EDIT
                ? new EditorDraft(group, group.parentId())
                : new EditorDraft(null, group == null ? null : group.id());
        nameField.setValue(draft.name);
        emblemGrid.setItems(buildEmblemCatalog(), draft.emblem);
        setFocused(nameField);
        refreshUI();
    }

    private void leaveEditMode() {
        draft = null;
        setFocused(filterField);
        refreshUI();
    }

    private void submitEdit() {
        if (draft == null) return;
        String trimmed = draft.name.trim();
        if (trimmed.isEmpty()) return;
        if (draft.id != null) {
            boolean updateCapital = signNodePos != null && !Objects.equals(draft.originalCapital, draft.capital);
            RosettaNetwork.sendToServer(GroupMutationC2S.update(
                    draft.id, trimmed, draft.emblem, draft.governance, updateCapital, updateCapital ? draft.capital : null));
        } else {
            UUID newId = UUID.randomUUID();
            RosettaNetwork.sendToServer(GroupMutationC2S.create(
                    newId, draft.parentId, trimmed, draft.emblem, draft.governance));
            if (draft.parentId != null) treeWidget.revealGroup(draft.parentId);
        }
        leaveEditMode();
    }

    private void deleteEditingGroup() {
        if (draft != null && draft.id != null) RosettaNetwork.sendToServer(GroupMutationC2S.dissolve(draft.id));
        leaveEditMode();
    }

    @Override
    protected boolean confirmForm() {
        if (draft == null || !nameField.isFocused() || draft.name.trim().isEmpty()) return false;
        submitEdit();
        return true;
    }

    //? if >=26.1 {
    /*@Override
    public boolean mouseReleased(net.minecraft.client.input.MouseButtonEvent event) {
        return (treeWidget != null && treeWidget.finishDrag(event.x(), event.y(), ClientCompat.mouseButtonIndex(event.button())))
                || super.mouseReleased(event);
    }
    *///?} else {
    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        return (treeWidget != null && treeWidget.finishDrag(mouseX, mouseY, button))
                || super.mouseReleased(mouseX, mouseY, button);
    }
    //?}

    @Override
    public void tick() {
        super.tick();
        if (filterField != null) filterField.tick();
        if (nameField != null) nameField.tick();
        if (draft != null && emblemGrid != null) emblemGrid.refreshItems(buildEmblemCatalog(), draft.emblem);
    }

    @Override
    public void onClose() {
        if (draft != null) {
            leaveEditMode();
            return;
        }
        if (parent != null) parent.save();
        super.onClose();
    }


    @Override
    protected void drawScreen(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        syncFromStoreIfChanged();

        Component heading = draft == null ? title : Component.translatable(
                draft.id != null ? "gui.viaromana.group_edit.title" : "gui.viaromana.group_create.title");
        renderEditorFrame(guiGraphics, mouseX, mouseY, partialTick, heading, draft != null);

        super.drawScreen(guiGraphics, mouseX, mouseY, partialTick);

        if (draft == null) treeWidget.renderTooltip(guiGraphics, mouseX, mouseY);
    }
}
