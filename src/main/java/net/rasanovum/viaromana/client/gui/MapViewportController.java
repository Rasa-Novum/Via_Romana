package net.rasanovum.viaromana.client.gui;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.rasanovum.cartography.client.gui.MapCoordinateSystem.MapRenderInfo;
import net.rasanovum.cartography.client.gui.MapOverlay;
import net.rasanovum.cartography.client.gui.MapSurface;
import net.rasanovum.cartography.client.gui.MapViewport;
import net.rasanovum.cartography.client.map.MapScene;
import net.rasanovum.cartography.client.map.MapStyle;
import net.rasanovum.cartography.client.map.MapViewportConfig;
import net.rasanovum.rosetta.util.ClientCompat;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.client.data.ClientGraphContext;
import net.rasanovum.viaromana.client.map.ClientMapGraphAdapter.Network;
import net.rasanovum.viaromana.client.map.MapScope;
import net.rasanovum.viaromana.client.map.MapScope.MapElement;
import net.rasanovum.viaromana.path.PathNetwork;
import net.rasanovum.viaromana.group.GroupStore;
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
    private final BlockPos source;
    private final Set<UUID> unfoldedGroups = new HashSet<>();
    private MapScene scene;
    private MapScope scope;
    private final UUID scopeId;
    private long topologyRevision = -1;
    private long groupRevision = -1;
    private CompletableFuture<Network> preparedNetwork;
    private CompletableFuture<MapScene> sceneRequest;
    private long retrySceneAt;
    private Player markerPlayer;
    private ResourceLocation markerSkin;

    public MapViewportController(MapViewportConfig config, int markerSize, BlockPos source, UUID scopeId) {
        this.config = config;
        this.markerSize = markerSize;
        this.source = source;
        this.scopeId = scopeId;
    }

    public void setBounds(int x, int y, int width, int height) {
        if (surface == null) {
            surface = MapSurface.acquireScreen(STYLE, config, overlay);
        }
        surface.setBounds(x, y, width, height);
    }

    public MapSurface surface() { return surface; }

    public MapScope scope() { return scope; }

    private void initializeScope(MapScope initial) {
        scope = initial;
        topologyRevision = PathNetwork.TYPE.revision();
        groupRevision = GroupStore.clientRevision();
        refreshScene();
    }

    private void refreshScene() {
        ClientGraphContext graph = ClientGraphContext.getInstance();
        CompletableFuture<Network> network = graph.prepareMapNetwork(scopeId);
        if (network == preparedNetwork && sceneRequest != null && !sceneRequest.isCompletedExceptionally()) return;
        preparedNetwork = network;
        retrySceneAt = 0;
        requestScene(graph);
    }

    public boolean refreshScope() {
        return refreshScope(pos -> true);
    }

    public boolean refreshScope(Predicate<BlockPos> includesDestination) {
        if (topologyRevision != PathNetwork.TYPE.revision() || groupRevision != GroupStore.clientRevision()) {
            MapScope current = ClientGraphContext.getInstance().getMapScope(scopeId, includesDestination, source).orElse(null);
            if (current == null) return false;
            initializeScope(current);
        }
        if (sceneRequest != null && sceneRequest.isCompletedExceptionally()) {
            if (retrySceneAt == 0) retrySceneAt = System.nanoTime() + 1_000_000_000L;
            if (System.nanoTime() >= retrySceneAt) refreshScene();
        }
        return scope != null;
    }

    private void requestScene(ClientGraphContext graph) {
        if (sceneRequest != null) sceneRequest.cancel(false);
        var request = graph.requestMapScene(scopeId, source);
        sceneRequest = request;
        if (request.isDone() && !request.isCompletedExceptionally()) {
            scene = request.getNow(null);
            return;
        }
        request.whenCompleteAsync((ready, error) -> {
            if (sceneRequest != request) return;
            if (error == null) {
                if (ready != null) scene = ready;
            } else if (!(error instanceof CancellationException) && !(error.getCause() instanceof CancellationException)) {
                ViaRomana.LOGGER.error("Failed to load map for scope {}", scopeId, error);
            }
        }, Minecraft.getInstance());
    }

    public interface DestinationOverlay extends MapOverlay {
        boolean onPrimaryClick(MapViewport frame, double mouseX, double mouseY, int modifiers);

        @Override
        default boolean onClick(MapViewport frame, double mouseX, double mouseY, int button, int modifiers) {
            return button == 0 && onPrimaryClick(frame, mouseX, mouseY, modifiers);
        }
    }

    public void setOverlay(MapOverlay overlay) {
        this.overlay = overlay;
    }

    public MapViewport render(GuiGraphics graphics, float progress, int mouseX, int mouseY,
                              float deltaSeconds, Runnable beforeDraw) {
        return surface.render(graphics, scene, config, progress, 1.0f, mouseX, mouseY, deltaSeconds, beforeDraw);
    }

    public Set<UUID> unfoldedGroups() { return unfoldedGroups; }

    public MapElement.DirectDestination findDestinationAt(
            double mouseX, double mouseY, Predicate<BlockPos> selectable) {
        return (MapElement.DirectDestination) findElementAt(mouseX, mouseY, selectable, pos -> false);
    }

    public MapElement.Group findGroupAt(
            double mouseX, double mouseY, Predicate<BlockPos> selectable) {
        return (MapElement.Group) findElementAt(mouseX, mouseY, pos -> false, selectable);
    }

    public MapElement findElementAt(double mouseX, double mouseY,
            Predicate<BlockPos> selectable) {
        return findElementAt(mouseX, mouseY, selectable, selectable);
    }

    public MapElement findElementAt(double mouseX, double mouseY,
            Predicate<BlockPos> directSelectable, Predicate<BlockPos> groupSelectable) {
        return findElementAt(mouseX, mouseY, directSelectable, groupSelectable, group -> true);
    }

    public MapElement findElementAt(double mouseX, double mouseY, Predicate<BlockPos> directSelectable,
            Predicate<BlockPos> groupSelectable, Predicate<MapElement.Group> groupVisible) {
        MapViewport view = surface.viewport();
        if (view == null || scope == null || !surface.acceptsInput(mouseX, mouseY) || !view.isMarkerVisibleAt(mouseX, mouseY)) return null;
        boolean animated = surface.config().animateReveal();
        MapElement.Group[] groupHit = new MapElement.Group[1];
        MapElement directHit = MapDestinationOverlay.visitVisible(scope.elements(), view, unfoldedGroups, group -> {}, element -> {
            if (element instanceof MapElement.DirectDestination) {
                return MapDestinationOverlay.selectable(element, source, directSelectable)
                        && MapDestinationOverlay.geometry(element, view, markerSize, animated).hits(mouseX, mouseY);
            }
            if (groupHit[0] == null && element instanceof MapElement.Group group
                    && groupVisible.test(group)
                    && MapDestinationOverlay.selectable(group, source, groupSelectable)
                    && MapDestinationOverlay.geometry(group, view, markerSize, animated).hits(mouseX, mouseY)) {
                groupHit[0] = group;
            }
            return false;
        });
        return directHit != null ? directHit : groupHit[0];
    }

    public void zoomToGroup(MapElement.Group group) {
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
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.BOOK_PAGE_TURN, 1.0f));
    }

    public void renderPlayerMarker(GuiGraphics graphics) {
        Player player = activeMarkerPlayer();
        if (player == null) return;
        MapDestinationOverlay.renderPlayerMarker(graphics, surface.renderer(), surface.viewport(), player.getX(), player.getZ(),
                markerSkin, player.getYRot(), PLAYER_HEAD_SIZE, PLAYER_FOV_SIZE);
    }

    public void appendPlayerMarker(java.util.Map<ResourceLocation, java.util.List<MapDestinationOverlay.MarkerDrawCall>> batches) {
        Player player = activeMarkerPlayer();
        if (player == null) return;
        MapDestinationOverlay.appendPlayerMarker(batches, surface.renderer(), surface.viewport(), player.getX(), player.getZ(),
                markerSkin, player.getYRot(), PLAYER_HEAD_SIZE, PLAYER_FOV_SIZE);
    }

    private Player activeMarkerPlayer() {
        Minecraft minecraft = Minecraft.getInstance();
        Player player = minecraft.player;
        if (player == null || surface.alpha() <= 0.05f) return null;
        if (player != markerPlayer) {
            markerPlayer = player;
            markerSkin = ClientCompat.getPlayerSkin(minecraft, player);
        }
        return player;
    }

    @Override
    public void close() {
        if (sceneRequest != null) sceneRequest.cancel(false);
        sceneRequest = null;
        retrySceneAt = 0;
        preparedNetwork = null;
        scene = null;
        scope = null;
        topologyRevision = groupRevision = -1;
        markerPlayer = null;
        markerSkin = null;
        unfoldedGroups.clear();
        if (surface != null) surface.releaseScreen();
        surface = null;
    }
}
