package net.rasanovum.viaromana.client.gui;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.rasanovum.cartography.client.gui.MapCoordinateSystem.MapRenderInfo;
import net.rasanovum.cartography.client.gui.MapOverlay;
import net.rasanovum.cartography.client.gui.MapSurface;
import net.rasanovum.cartography.client.gui.MapViewport;
import net.rasanovum.cartography.client.map.MapStyle;
import net.rasanovum.cartography.client.map.MapViewportConfig;
import net.rasanovum.rosetta.util.ClientCompat;
import net.rasanovum.viaromana.client.data.ClientGraphContext;
import net.rasanovum.viaromana.client.map.MapScope;
import net.rasanovum.viaromana.client.map.MapScope.GroupMarker;
import net.rasanovum.viaromana.client.map.MapScope.MapElement;
import net.rasanovum.viaromana.client.map.PathMapStyle;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public final class MapViewportController implements AutoCloseable {
    private static final Supplier<MapStyle> STYLE = PathMapStyle::get;
    private static final int PLAYER_HEAD_SIZE = 8;
    private static final int PLAYER_FOV_SIZE = 14;

    private final MapViewportConfig config;
    private MapSurface surface;
    private MapOverlay overlay;
    private final int markerSize;
    private final ClientGraphContext.View view;
    private final Set<UUID> unfoldedGroups = new HashSet<>();
    private Player markerPlayer;
    private ResourceLocation markerSkin;

    public MapViewportController(MapViewportConfig config, int markerSize, BlockPos source, UUID scopeId) {
        this.config = config;
        this.markerSize = markerSize;
        view = ClientGraphContext.getInstance().view(scopeId, source);
    }

    public void setBounds(int x, int y, int width, int height) {
        if (surface == null) {
            surface = MapSurface.acquireScreen(STYLE, config, overlay);
        }
        surface.setBounds(x, y, width, height);
    }

    public MapSurface surface() { return surface; }

    public MapScope scope() { return view.scope(); }

    public boolean hasScene() { return view.scene() != null; }

    public void whenScenePrepared(Runnable observer) { view.whenScenePrepared(observer); }

    public boolean refreshScope() { return refreshScope(pos -> true); }

    public boolean refreshScope(Predicate<BlockPos> includesDestination) { return view.refreshScope(includesDestination); }

    public interface DestinationOverlay extends MapOverlay {
        boolean onPrimaryClick(MapViewport frame, double mouseX, double mouseY, int modifiers);

        @Override
        default boolean onClick(MapViewport frame, double mouseX, double mouseY, int button, int modifiers) {
            return button == 0 && onPrimaryClick(frame, mouseX, mouseY, modifiers);
        }
    }

    public void setOverlay(MapOverlay overlay) { this.overlay = overlay; }

    public MapViewport render(GuiGraphics graphics, float progress, int mouseX, int mouseY, float deltaSeconds, Runnable beforeDraw) {
        return surface.render(graphics, view.scene(), config, progress, 1.0f, mouseX, mouseY, deltaSeconds, beforeDraw);
    }

    public Set<UUID> unfoldedGroups() { return unfoldedGroups; }

    public MapElement findElementAt(double mouseX, double mouseY, Predicate<BlockPos> selectable) {
        return findElementAt(mouseX, mouseY, selectable, selectable, group -> true);
    }

    public MapElement findElementAt(double mouseX, double mouseY, Predicate<BlockPos> directSelectable, Predicate<BlockPos> groupSelectable, Predicate<GroupMarker> groupVisible) {
        MapViewport viewport = surface.viewport();
        if (viewport == null || scope() == null || !surface.acceptsInput(mouseX, mouseY) || !viewport.isMarkerVisibleAt(mouseX, mouseY))
            return null;
        boolean animated = surface.config().animateReveal();
        var hit = new MapDestinationOverlay.MarkerHit(mouseX, mouseY);
        MapDestinationOverlay.visitVisible(scope().elements(), viewport, unfoldedGroups, group -> {}, element -> {
            if (!hit.accepts(element) || element instanceof GroupMarker group && !groupVisible.test(group)) return false;
            var selectable = element instanceof GroupMarker ? groupSelectable : directSelectable;
            return MapDestinationOverlay.selectable(element, view.source(), selectable)
                    && hit.test(element, MapDestinationOverlay.geometry(element, viewport, markerSize, animated));
        });
        return hit.element;
    }

    public void zoomToGroup(GroupMarker group) {
        BoundingBox bounds = group.bounds();
        int padX = (int) ((bounds.maxX() - bounds.minX()) * 0.15f);
        int padZ = (int) ((bounds.maxZ() - bounds.minZ()) * 0.15f);
        surface.zoomToFit(new BlockPos(bounds.minX() - padX, 0, bounds.minZ() - padZ),
                new BlockPos(bounds.maxX() + padX, 0, bounds.maxZ() + padZ));

        MapViewport target = surface.targetViewport();
        MapRenderInfo afterFit = target == null ? null : target.info();
        if (afterFit != null
                && !MapDestinationOverlay.isGroupUnfolded(group, afterFit, target.clipWidth(), target.clipHeight(), null)) {
            float requiredScale = MapDestinationOverlay.minScaleToUnfold(group, afterFit, target.clipWidth(), target.clipHeight());
            float targetZoom = requiredScale / Math.max(1e-6f, afterFit.baseScale());
            double centerX = ((long) bounds.minX() + bounds.maxX()) / 2.0;
            double centerZ = ((long) bounds.minZ() + bounds.maxZ()) / 2.0;
            surface.zoomAt(afterFit.screenX(centerX), afterFit.screenY(centerZ), targetZoom);
        }
        surface.lockCameraEase();
        playOpenSound();
    }

    public void resetZoom(BoundingBox bounds) {
        surface.zoomToFit(new BlockPos(bounds.minX(), 0, bounds.minZ()),
                new BlockPos(bounds.maxX(), 0, bounds.maxZ()));
        surface.lockCameraEase();
        playOpenSound();
    }

    public static void playOpenSound() {
        Minecraft.getInstance().getSoundManager().play(ClientCompat.uiSound(SoundEvents.BOOK_PAGE_TURN, 1.0f));
    }

    public void renderPlayerMarker(GuiGraphics graphics) {
        if (surface.viewport() == null || !MapViewport.isMarkerVisible(surface.alpha())) return;
        Map<ResourceLocation, List<MapDestinationOverlay.MarkerDrawCall>> batches = new LinkedHashMap<>(2);
        appendPlayerMarker(batches);
        MapDestinationOverlay.flush(graphics, surface.viewport(), batches);
    }

    public void appendPlayerMarker(Map<ResourceLocation, List<MapDestinationOverlay.MarkerDrawCall>> batches) {
        Minecraft minecraft = Minecraft.getInstance();
        Player player = minecraft.player;
        if (player == null || !MapViewport.isMarkerVisible(surface.alpha())) return;
        if (player != markerPlayer) {
            markerPlayer = player;
            markerSkin = ClientCompat.getPlayerSkin(minecraft, player);
        }
        MapDestinationOverlay.appendPlayerMarker(batches, surface.renderer(), surface.viewport(), player.getX(), player.getZ(),
                markerSkin, player.getYRot(), PLAYER_HEAD_SIZE, PLAYER_FOV_SIZE);
    }

    @Override
    public void close() {
        view.close();
        markerPlayer = null;
        markerSkin = null;
        unfoldedGroups.clear();
        if (surface != null) surface.releaseScreen();
        surface = null;
    }
}
