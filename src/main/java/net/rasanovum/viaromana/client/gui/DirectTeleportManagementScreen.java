package net.rasanovum.viaromana.client.gui;

import net.rasanovum.cartography.client.gui.*;
import net.rasanovum.rosetta.client.gui.GuiCompat;
import net.rasanovum.rosetta.util.RegistryCompat;

import net.minecraft.client.gui.GuiGraphics;
import net.rasanovum.rosetta.client.gui.MouseInput;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.viaromana.client.map.MapScope;
import net.rasanovum.cartography.client.map.MapViewportConfig;

import java.awt.geom.Point2D;
import java.util.UUID;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public class DirectTeleportManagementScreen extends ParchmentScreen {
    private static final MapViewportConfig MAP_VIEWPORT = MapViewportConfig.embeddedCover(0, 0.15f);
    private static final int MARKER_SIZE = 14;
    private static final int SELECTION_SIZE = 32;
    private static final ResourceLocation SELECTION_TEXTURE = RegistryCompat.getLocation("via_romana:textures/screens/element_circle.png");

    private final LinkSignScreen parent;
    private final BlockPos sourceNodePos;
    private final MapViewportController viewport;
    private BlockPos selectedTarget;

    public DirectTeleportManagementScreen(LinkSignScreen parent, UUID networkId, BlockPos sourceNodePos, BlockPos initialTarget) {
        super(Component.translatable("gui.viaromana.direct_target_screen.title"));
        this.parent = parent;
        this.sourceNodePos = sourceNodePos;
        this.selectedTarget = initialTarget;
        this.viewport = new MapViewportController(MAP_VIEWPORT, MARKER_SIZE, sourceNodePos, networkId);
        this.viewport.setOverlay(new MapViewportController.DestinationOverlay() {
            @Override
            public void render(MapOverlayContext context) {
                MapDestinationOverlay.renderStaticDestinations(context.graphics(), context.renderer(), context.viewport(),
                        viewport.scope().elements(), sourceNodePos, revealedDestinations(), viewport.unfoldedGroups(),
                        MARKER_SIZE);
                viewport.renderPlayerMarker(context.graphics());
                renderSelectedMarker(context.graphics());
            }

            @Override
            public void renderUnclipped(MapOverlayContext context) {
                renderHoverTooltip(context.graphics(), context.mouseX(), context.mouseY());
            }

            @Override
            public boolean onPrimaryClick(MapViewport frame, double mouseX, double mouseY, int modifiers) {
                var hit = viewport.findElementAt(mouseX, mouseY, revealedDestinations());
                if (hit instanceof MapScope.DestinationMarker destination) {
                    BlockPos target = destination.position();
                    setSelectedTarget(target.equals(selectedTarget) ? null : target);
                    return true;
                }
                Point2D.Float selected = selectedMarkerPosition();
                if (selected != null && frame.isMarkerVisibleAt(mouseX, mouseY)
                        && selected.distance(mouseX, mouseY) <= SELECTION_SIZE / 2.0) {
                    setSelectedTarget(null);
                    return true;
                }
                if (hit instanceof MapScope.GroupMarker group) {
                    viewport.zoomToGroup(group);
                    return true;
                }
                return false;
            }
        });
    }

    @Override
    protected void init() {
        super.init();
        initEditorTabs(parent, LinkSignScreen.DIRECT_WARP_PAGE);
        viewport.setBounds(usableX, usableY + 30, USABLE_WIDTH, 138);
        viewport.refreshScope();
    }

    @Override
    protected void drawScreen(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        if (!viewport.refreshScope()) {
            parent.openDestinationPage();
            return;
        }
        renderEditorFrame(guiGraphics, mouseX, mouseY, partialTick, title, false);

        viewport.render(guiGraphics, 1.0f, mouseX, mouseY, 0.0f, this::applyInitialZoomIfNeeded);

        super.drawScreen(guiGraphics, mouseX, mouseY, partialTick);
    }

    private void renderSelectedMarker(GuiGraphics guiGraphics) {
        Point2D.Float point = selectedMarkerPosition();
        if (point == null) return;
        MapSurface surface = viewport.surface();
        MapRenderer.LightTint tint = surface.renderer().overlayTint(selectedTarget);
        int color = GuiCompat.argb(tint.red(), tint.green(), tint.blue(), surface.alpha());
        GuiCompat.pushPose(guiGraphics);
        try {
            GuiCompat.translate(guiGraphics, point.x - SELECTION_SIZE / 2.0f, point.y - SELECTION_SIZE / 2.0f);
            GuiCompat.blit(guiGraphics, SELECTION_TEXTURE, 0, 0, 0, 0,
                    SELECTION_SIZE, SELECTION_SIZE, SELECTION_SIZE, SELECTION_SIZE, color);
        } finally {
            GuiCompat.popPose(guiGraphics);
        }
    }

    private Point2D.Float selectedMarkerPosition() {
        MapSurface surface = viewport.surface();
        MapViewport view = surface == null ? null : surface.viewport();
        MapCoordinateSystem.MapRenderInfo info = view == null ? null : view.info();
        return selectedTarget == null || info == null || !MapViewport.isMarkerVisible(surface.alpha())
                ? null
                : new Point2D.Float(info.screenX(selectedTarget), info.screenY(selectedTarget));
    }

    private void renderHoverTooltip(GuiGraphics guiGraphics, int mouseX, int mouseY) {
        MapScope.MapElement hovered = viewport.findElementAt(mouseX, mouseY, revealedDestinations());
        if (hovered != null) {
            GuiCompat.renderTooltip(guiGraphics, font, Component.literal(hovered.name()), mouseX, mouseY);
        }
    }

    @Override
    protected boolean onMouseClick(MouseInput input, BooleanSupplier next) {
        MapSurface surface = viewport.surface();
        return (surface != null && surface.click(input.x(), input.y(), input.button(), input.modifiers())) || next.getAsBoolean();
    }

    @Override
    protected boolean onMouseDrag(MouseInput input, double dragX, double dragY, BooleanSupplier next) {
        MapSurface surface = viewport.surface();
        return (surface != null && input.button() == 0 && surface.pan(input.x(), input.y(), dragX, dragY)) || next.getAsBoolean();
    }

    @Override
    protected boolean onMouseScroll(double mouseX, double mouseY, double scrollX, double scrollY, BooleanSupplier next) {
        MapSurface surface = viewport.surface();
        return surface != null && surface.scroll(mouseX, mouseY, scrollY);
    }

    private void setSelectedTarget(BlockPos target) {
        selectedTarget = target;
        parent.applyDirectTeleportTarget(target);
    }

    private Predicate<BlockPos> revealedDestinations() {
        return viewport.surface().renderer().revealedAt(1.0f);
    }

    private void applyInitialZoomIfNeeded() {
        MapSurface surface = viewport.surface();
        if (surface.viewport() != null) return;
        BlockPos focus = selectedTarget != null ? selectedTarget : sourceNodePos;
        int radius = 96;
        surface.zoomToFitImmediately(new BlockPos(focus.getX() - radius, 0, focus.getZ() - radius),
                new BlockPos(focus.getX() + radius, 0, focus.getZ() + radius));
    }

    @Override
    public void onClose() {
        parent.save();
        super.onClose();
    }

    @Override
    public void removed() {
        viewport.close();
        super.removed();
    }

}
