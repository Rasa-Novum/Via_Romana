package net.rasanovum.viaromana.client.integration.journeymap;

//? if >=1.21 {
import journeymap.api.v2.client.IClientAPI;
import journeymap.api.v2.client.display.Context;
import journeymap.api.v2.client.display.Displayable;
import journeymap.api.v2.client.display.ImageOverlay;
import journeymap.api.v2.client.display.MarkerOverlay;
import journeymap.api.v2.client.display.Overlay;
import journeymap.api.v2.client.model.MapImage;
import journeymap.api.v2.client.model.TextProperties;
//?} else {
/*import journeymap.client.api.IClientAPI;
import journeymap.client.api.display.Context;
import journeymap.client.api.display.Displayable;
import journeymap.client.api.display.ImageOverlay;
import journeymap.client.api.display.MarkerOverlay;
import journeymap.client.api.display.Overlay;
import journeymap.client.api.model.MapImage;
import journeymap.client.api.model.TextProperties;
*///?}
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.client.gui.MapDestinationOverlay;
import net.rasanovum.viaromana.client.integration.BakedExternalMapIntegration;
import net.rasanovum.viaromana.client.integration.ExternalMapOverlayBaker;
import net.rasanovum.viaromana.client.integration.ExternalMapOverlayData;
import net.rasanovum.viaromana.client.integration.ExternalMapPathTiles;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
final class JourneyMapIntegration extends BakedExternalMapIntegration {
    private static final String GROUP = "Via Romana";
    private static final int PATH_DISPLAY_ORDER = 9_000;
    private static final int MARKER_DISPLAY_ORDER = 9_100;
    private static final int DESTINATION_MARKER_SIZE = 32;
    private static final int DESTINATION_LABEL_OFFSET_Y = -24;
    private final IClientAPI api;
    private final Map<UUID, Map<ExternalMapPathTiles.PathTile, PathDisplay>> pathDisplaysByScope = new HashMap<>();
    private final Map<UUID, List<Displayable>> destinationDisplaysByScope = new HashMap<>();

    private record PathDisplay(Displayable overlay, ResourceLocation texture) {}

    JourneyMapIntegration(IClientAPI api) {
        this.api = api;
    }

    @Override
    public String id() { return "journeymap"; }

    @Override
    protected void clearDisplayed() {
        api.removeAll(ViaRomana.MODID);
        pathDisplaysByScope.values().forEach(tiles -> tiles.values().forEach(display -> releaseTile(display.texture())));
        pathDisplaysByScope.clear();
        destinationDisplaysByScope.clear();
    }

    @Override
    protected void updateDestinations(UUID scopeId, List<ExternalMapOverlayData.DestinationOverlay> destinations) {
        removeDestinations(scopeId);
        List<Displayable> displays = new ArrayList<>();
        destinations.forEach(destination -> showDestination(destination, displays));
        destinationDisplaysByScope.put(scopeId, displays);
    }

    @Override
    protected void apply(List<ExternalMapOverlayBaker.Update> updates) {
        for (ExternalMapOverlayBaker.Update network : updates) {
            UUID scopeId = network.network().id();
            Map<ExternalMapPathTiles.PathTile, PathDisplay> pathDisplayables = pathDisplaysByScope.computeIfAbsent(scopeId, ignored -> new HashMap<>());
            network.pathTiles().forEach(tile -> showPathTile(network, tile, pathDisplayables));
        }
    }

    private void showPathTile(ExternalMapOverlayBaker.Update network, ExternalMapPathTiles.BakedPathTile tile, Map<ExternalMapPathTiles.PathTile, PathDisplay> pathDisplayables) {
        ResourceLocation textureId = null;
        try {
            ExternalMapPathTiles.PathBounds bounds = tile.bounds();
            //? if >=26.1 {
            /*textureId = registerTile("jm", network.network().id(), tile);
            MapImage mapImage = new MapImage(textureId, bounds.width(), bounds.height());
            *///?} else {
            MapImage mapImage = new MapImage(tile.image());
            //?}
            mapImage.setDisplayWidth(bounds.width()).setDisplayHeight(bounds.height());
            //? if >=1.21
            mapImage.setBlur(false);
            ImageOverlay overlay = new ImageOverlay(
                    ViaRomana.MODID,
                    //? if <1.21
                    /*pathTileId(network.network().id(), tile.tile()),*/
                    new BlockPos(bounds.minX(), bounds.y(), bounds.minZ()),
                    new BlockPos(bounds.maxX(), bounds.y(), bounds.maxZ()),
                    mapImage
            );
            overlay.setDimension(dimension())
                    .setOverlayGroupName(GROUP)
                    .setDisplayOrder(PATH_DISPLAY_ORDER);
            setActiveUIs(overlay);
            api.show(overlay);
            //? if <26.1
            tile.claim();
            PathDisplay previous = pathDisplayables.put(tile.tile(), new PathDisplay(overlay, textureId));
            if (previous != null) removePath(previous);
        } catch (Exception e) {
            network.failedTiles().add(tile.tile());
            releaseTile(textureId);
            ViaRomana.LOGGER.debug("Failed to show JourneyMap path tile overlay", e);
        }
    }

    private void showDestination(ExternalMapOverlayData.DestinationOverlay destination, List<Displayable> destinationDisplayables) {
        ResourceLocation texture = MapDestinationOverlay.iconFor(destination.icon());
        MapImage image = new MapImage(texture, 16, 16)
                .setDisplayWidth(DESTINATION_MARKER_SIZE)
                .setDisplayHeight(DESTINATION_MARKER_SIZE)
                .centerAnchors();
        //? if >=1.21
        image.setBlur(false);

        try {
            //? if >=1.21
            MarkerOverlay overlay = new MarkerOverlay(ViaRomana.MODID, destination.position(), image);
            //? if <1.21
            /*MarkerOverlay overlay = new MarkerOverlay(ViaRomana.MODID, destinationId(destination), destination.position(), image);*/
            overlay.setDimension(dimension())
                    .setOverlayGroupName(GROUP)
                    .setTitle(destination.label())
                    .setLabel(destination.label())
                    .setTextProperties(new TextProperties().setOffsetY(DESTINATION_LABEL_OFFSET_Y))
                    .setDisplayOrder(MARKER_DISPLAY_ORDER);
            setActiveUIs(overlay);
            api.show(overlay);
            destinationDisplayables.add(overlay);
        } catch (Exception e) {
            ViaRomana.LOGGER.debug("Failed to show JourneyMap destination overlay", e);
        }
    }

    @Override
    protected void removePathTiles(UUID scopeId, Set<ExternalMapPathTiles.PathTile> tiles) {
        if (tiles == null || tiles.isEmpty()) return;

        Map<ExternalMapPathTiles.PathTile, PathDisplay> pathDisplayables = pathDisplaysByScope.get(scopeId);
        if (pathDisplayables == null) return;

        for (ExternalMapPathTiles.PathTile tile : tiles) {
            PathDisplay display = pathDisplayables.remove(tile);
            if (display != null) removePath(display);
        }
    }

    private void removeDestinations(UUID scopeId) {
        var markers = destinationDisplaysByScope.remove(scopeId);
        if (markers != null) markers.forEach(displayable -> api.remove(displayable));
    }

    @Override
    protected void removeScope(UUID scopeId) {
        var paths = pathDisplaysByScope.remove(scopeId);
        if (paths != null) paths.values().forEach(this::removePath);
        removeDestinations(scopeId);
    }

    private void removePath(PathDisplay display) {
        try {
            api.remove(display.overlay());
        } finally {
            releaseTile(display.texture());
        }
    }

    private void setActiveUIs(Overlay overlay) {
        //? if >=1.21
        overlay.setActiveUIs(Context.UI.Fullscreen, Context.UI.Minimap);
        //? if <1.21
        /*overlay.setActiveUIs(EnumSet.of(Context.UI.Fullscreen, Context.UI.Minimap));*/
    }

    //? if <1.21 {
    /*private String pathTileId(UUID scopeId, ExternalMapPathTiles.PathTile tile) {
        return "path_" + scopeId + "_" + tile.x() + "_" + tile.z();
    }

    private String destinationId(ExternalMapOverlayData.DestinationOverlay destination) {
        BlockPos pos = destination.position();
        return "destination_" + pos.getX() + "_" + pos.getY() + "_" + pos.getZ();
    }
    *///?}
}
