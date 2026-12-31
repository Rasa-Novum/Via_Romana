package net.rasanovum.viaromana.client.gui;

import net.rasanovum.rosetta.util.ClientCompat;

import net.rasanovum.viaromana.api.client.LinkEditorApi;
import net.rasanovum.viaromana.api.group.Group;
import net.rasanovum.viaromana.api.group.GroupApi;
import net.rasanovum.viaromana.group.GroupPermissions;
import net.rasanovum.viaromana.group.GroupStore;
import net.rasanovum.viaromana.path.LinkRequest;
import net.rasanovum.viaromana.path.PathNetwork;

import net.rasanovum.rosetta.client.gui.GuiCompat;
import net.rasanovum.rosetta.util.RegistryCompat;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.rasanovum.viaromana.client.gui.elements.*;
import net.rasanovum.viaromana.path.DestinationSettings;
import net.rasanovum.viaromana.path.DestinationIcon;
import net.rasanovum.viaromana.path.DestinationLinkType;
import net.rasanovum.viaromana.util.SignEditHelper;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.jetbrains.annotations.Nullable;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public class LinkSignScreen extends ParchmentScreen implements LinkEditorApi.Context {
    static final String DESTINATION_PAGE = "destination";
    static final String GROUP_PAGE = "group";
    static final String DIRECT_WARP_PAGE = "direct";

    private static final Component GROUP_MANAGE_TOOLTIP = Component.translatable("gui.viaromana.group_manage_tooltip");
    private static final Component DIRECT_TARGET_TOOLTIP = Component.translatable("gui.viaromana.direct_target_tooltip");

    private final BlockPos nodePos;
    private final BlockPos signPos;
    private final String playerName;
    private final UUID networkId;

    private TextBox destinationNameField;

    private final List<CycleButton<DestinationLinkType>> typeButtons = new ArrayList<>();
    private IconButtonList<DestinationIcon> iconButtonList;

    private GroupManagementScreen groupScreen;

    private @Nullable UUID selectedGroupId;
    private @Nullable String fallbackGroupName;
    private String destinationName;
    private DestinationLinkType linkType;
    private DestinationIcon icon;
    private boolean defaultIconUntouched;
    private BlockPos directTeleportTarget;
    private @Nullable LinkRequest lastSubmitted;
    private boolean unlinked;

    public LinkSignScreen(Player player, LinkRequest linkData, boolean isSignLinked) {
        super(Component.translatable("gui.viaromana.configure_sign_link.title"));
        this.playerName = player.getName().getString();
        this.signPos = linkData.signPos();
        this.nodePos = linkData.nodePos();
        this.linkType = linkData.settings().linkType();
        this.icon = linkData.settings().icon();
        this.defaultIconUntouched = !isSignLinked && DestinationIcon.SIGNPOST.equals(icon);
        this.destinationName = linkData.settings().name();
        this.directTeleportTarget = linkData.settings().directTarget();
        this.lastSubmitted = isSignLinked ? linkData : null;
        var component = PathNetwork.TYPE.client().component(this.nodePos.asLong());
        this.networkId = component != null ? component.id() : null;
        DestinationSettings.GroupRef initialGroup = linkData.settings().group();
        this.selectedGroupId = initialGroup == null ? null : initialGroup.id();
        this.fallbackGroupName = initialGroup == null ? null : initialGroup.name();
        if (!isSignLinked && this.selectedGroupId == null) {
            GroupStore.client().findContaining(this.signPos.getX(), this.signPos.getZ()).ifPresent(group -> {
                if (GroupPermissions.check(player.level(), player, GroupStore.client(),
                        GroupApi.Action.ATTACH_DESTINATION, group, null).allowed()) {
                    this.selectedGroupId = group.id();
                    this.fallbackGroupName = group.name();
                }
            });
        }
    }

    @Override
    protected void init() {
        super.init();
        LinkEditorApi.pages().forEach(page -> page.initialize(this));

        destinationNameField = addFormNameField(Component.translatable("gui.viaromana.destination_name"),
                destinationName, 50, value -> destinationName = value);

        addFormChoices(typeButtons, DestinationLinkType.values().stream().filter(DestinationLinkType::selectable).toList(),
                USABLE_WIDTH / 2 - 40, DestinationLinkType::translationKey, "_button", selected -> {
                    linkType = selected;
                    save();
                });
        selectChoice(typeButtons, linkType);

        this.iconButtonList = new IconButtonList<>(
                formIconX(), usableY + FORM_ICON_Y,
                new ArrayList<>(DestinationIcon.values()), this.icon, selected -> {
                    icon = selected;
                    defaultIconUntouched = false;
                    save();
                },
                (guiGraphics, destinationIcon, ix, iy, size) -> GuiCompat.blit(guiGraphics, destinationIcon.texture(), ix, iy, 0, 0, size,
                        size, size, size));
        this.addRenderableWidget(this.iconButtonList);

        addRenderableWidget(new SignatureButton(usableX + 10, usableY + 146, USABLE_WIDTH - 100, playerName, this::onClose));

        Component unlinkLabel = Component.translatable("gui.viaromana.unlink_button");
        int unlinkButtonWidth = Math.min(82, Math.max(60, ActionButton.preferredWidth(font, unlinkLabel, ActionButton.ICON_WIDTH)));
        this.addRenderableWidget(new ActionButton(
                rightX(unlinkButtonWidth, 8), iconButtonList.getY() + iconButtonList.getHeight() + 2,
                unlinkButtonWidth, ACTION_HEIGHT,
                unlinkLabel,
                Component.translatable("gui.viaromana.unlink_tooltip"),
                () -> {
                    unlinked = true;
                    if (lastSubmitted != null) SignEditHelper.submitUnlink(signPos);
                    onClose();
                },
                RegistryCompat.getLocation("via_romana:textures/screens/element_unlink.png")));

        initEditorTabs(this, DESTINATION_PAGE);
        this.setInitialFocus(this.destinationNameField);
    }

    Component pageTooltip(LinkEditorApi.Page page) {
        if (!("via_romana:" + GROUP_PAGE).equals(page.id().toString()) || selectedGroupId == null) return page.tooltip();
        List<Group> lineage = GroupStore.client().lineage(selectedGroupId);
        String lineageText = lineage.isEmpty() ? fallbackGroupName : Group.formatLineage(lineage);
        return lineageText == null || lineageText.isEmpty()
                ? page.tooltip()
                : Component.translatable("gui.viaromana.group_manage_assigned_tooltip", lineageText);
    }

    static {
        registerPage(DESTINATION_PAGE, "tab_destination", Component.translatable("gui.viaromana.configure_sign_link.title"),
                -1, screen -> true, LinkSignScreen::openDestinationPage);
        registerPage(GROUP_PAGE, "tab_group", GROUP_MANAGE_TOOLTIP, 0, screen -> true, LinkSignScreen::openGroupManager);
        registerPage(DIRECT_WARP_PAGE, "tab_directwarp", DIRECT_TARGET_TOOLTIP, 1,
                LinkSignScreen::canPickDirectTarget, LinkSignScreen::openDirectTargetPicker);
    }

    private static void registerPage(String id, String texture, Component tooltip, int order, Predicate<LinkSignScreen> visible, Consumer<LinkSignScreen> action) {
        LinkEditorApi.register(new LinkEditorApi.Page() {
            public ResourceLocation id() { return RegistryCompat.getLocation("via_romana:" + id); }
            public ResourceLocation texture() { return RegistryCompat.getLocation("via_romana:textures/screens/" + texture + ".png"); }
            public Component tooltip() { return tooltip; }
            public int order() { return order; }
            public boolean visible(LinkEditorApi.Context context) { return visible.test((LinkSignScreen) context.parent()); }
            public void open(LinkEditorApi.Context context) { action.accept((LinkSignScreen) context.parent()); }
        });
    }

    public Screen parent() { return this; }
    public BlockPos sign() { return signPos; }
    public BlockPos node() { return nodePos; }
    public DestinationSettings settings() {
        return new DestinationSettings(
                linkType, destinationNameField == null ? destinationName : destinationNameField.getValue(),
                icon, resolvedGroup(), directTeleportTarget);
    }

    private DestinationSettings.GroupRef resolvedGroup() {
        if (selectedGroupId == null) return null;
        Group group = GroupStore.client().get(selectedGroupId).orElse(null);
        String name = group != null ? group.name() : fallbackGroupName;
        return new DestinationSettings.GroupRef(selectedGroupId, name);
    }

    public void useDefaultIcon(DestinationIcon defaultIcon) {
        if (defaultIconUntouched) {
            this.icon = defaultIcon;
            if (iconButtonList != null) iconButtonList.setSelectedIcon(icon);
        }
    }

    @Override
    public void tick() {
        super.tick();
        this.destinationNameField.tick();
    }

    @Override
    protected void drawScreen(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        renderEditorFrame(guiGraphics, mouseX, mouseY, partialTick, title, true);
        GuiCompat.drawString(guiGraphics, this.font, Component.translatable("gui.viaromana.signature_label"), usableX + 10, usableY + 138,
                GuiConstants.TEXT_COLOR_PRIMARY, false);

        super.drawScreen(guiGraphics, mouseX, mouseY, partialTick);
    }

    void applyGroupSelection(UUID groupId) {
        this.selectedGroupId = groupId;
        this.fallbackGroupName = groupId == null
                ? null
                : GroupStore.client().get(groupId).map(Group::name).orElse(null);
        save();
    }

    void openDestinationPage() {
        if (this.minecraft != null) ClientCompat.setScreen(this.minecraft, this);
    }

    private void openGroupManager() {
        if (this.minecraft == null) return;
        if (groupScreen == null) groupScreen = new GroupManagementScreen(this, this.nodePos, this.selectedGroupId);
        ClientCompat.setScreen(this.minecraft, groupScreen);
    }

    private boolean canPickDirectTarget() {
        return networkId != null && PathNetwork.TYPE.client().getScope(networkId).isPresent();
    }

    private void openDirectTargetPicker() {
        if (this.minecraft == null || !canPickDirectTarget()) return;
        ClientCompat.setScreen(this.minecraft,
                new DirectTeleportManagementScreen(this, this.networkId, this.nodePos, this.directTeleportTarget));
    }

    void applyDirectTeleportTarget(BlockPos target) {
        this.directTeleportTarget = target;
        save();
    }

    void save() {
        if (unlinked) return;
        String rawName = destinationNameField == null ? destinationName : destinationNameField.getValue();
        String finalName = rawName.trim();
        if (finalName.isEmpty()) {
            finalName = Component.translatable("gui.viaromana.default_destination_name").getString();
        }

        LinkRequest linkData = new LinkRequest(signPos, nodePos,
                new DestinationSettings(linkType, finalName, icon, resolvedGroup(), directTeleportTarget));
        if (linkData.equals(lastSubmitted)) return;
        SignEditHelper.submitLink(linkData);
        lastSubmitted = linkData;
    }

    @Override
    public void onClose() {
        save();
        super.onClose();
    }

    @Override
    protected boolean confirmForm() {
        if (!destinationNameField.isFocused()) return false;
        onClose();
        return true;
    }

}
