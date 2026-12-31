package net.rasanovum.viaromana.client.integration.xaero;

import net.rasanovum.viaromana.ViaRomana;

import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import java.util.Collection;
import java.util.Set;
import net.rasanovum.viaromana.client.integration.BakedExternalMapIntegration;
import net.rasanovum.viaromana.client.integration.ExternalMapOverlayBaker;
import net.rasanovum.viaromana.client.integration.ExternalMapOverlayData;
import net.rasanovum.viaromana.client.integration.ExternalMapPathTiles;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public final class XaeroMapIntegration extends BakedExternalMapIntegration {
    public static final XaeroMapIntegration INSTANCE = new XaeroMapIntegration();

    private final List<PathTileOverlay> pathTiles = new ArrayList<>();
    private final Map<UUID, List<ExternalMapOverlayData.DestinationOverlay>> displayedScopes = new HashMap<>();

    private XaeroMapIntegration() {}

    @Override
    public String id() { return "xaero"; }

    @Override
    protected void clearDisplayed() {
        displayedScopes.clear();
        pathTiles.forEach(tile -> releaseTile(tile.texture()));
        pathTiles.clear();
    }

    @Override
    protected void updateDestinations(UUID scopeId, List<ExternalMapOverlayData.DestinationOverlay> destinations) {
        displayedScopes.put(scopeId, destinations);
    }

    @Override
    protected void apply(List<ExternalMapOverlayBaker.Update> updates) {
        for (ExternalMapOverlayBaker.Update bakedNetwork : updates) {
            UUID scopeId = bakedNetwork.network().id();
            for (ExternalMapPathTiles.BakedPathTile tile : bakedNetwork.pathTiles()) {
                ResourceLocation textureId = null;
                try {
                    textureId = registerTile("xaero", scopeId, tile);
                    pathTiles.add(new PathTileOverlay(scopeId, tile.tile(), tile.bounds(), textureId));
                } catch (RuntimeException exception) {
                    bakedNetwork.failedTiles().add(tile.tile());
                    releaseTile(textureId);
                    ViaRomana.LOGGER.warn("Failed to register Xaero path tile", exception);
                }
            }
        }
    }

    @Override
    protected void removeScope(UUID scopeId) {
        displayedScopes.remove(scopeId);
        removePathTiles(scopeId, null);
    }

    @Override
    protected void removePathTiles(UUID scopeId, Set<ExternalMapPathTiles.PathTile> tiles) {
        pathTiles.removeIf(overlay -> {
            if (!overlay.scopeId().equals(scopeId) || (tiles != null && !tiles.contains(overlay.tile()))) return false;
            releaseTile(overlay.texture());
            return true;
        });
    }

    boolean isInDimension(ResourceKey<Level> dimension) {
        return dimension.equals(dimension());
    }

    Collection<List<ExternalMapOverlayData.DestinationOverlay>> displayedScopes() {
        return displayedScopes.values();
    }

    List<PathTileOverlay> pathTiles() {
        return pathTiles;
    }

    record PathTileOverlay(UUID scopeId, ExternalMapPathTiles.PathTile tile,
            ExternalMapPathTiles.PathBounds bounds, ResourceLocation texture) {}
}
