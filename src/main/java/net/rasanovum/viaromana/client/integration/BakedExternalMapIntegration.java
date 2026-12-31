package net.rasanovum.viaromana.client.integration;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.rosetta.client.render.TextureCompat;
import net.rasanovum.rosetta.util.ClientCompat;
import net.rasanovum.viaromana.ViaRomana;
import net.minecraft.world.level.Level;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public abstract class BakedExternalMapIntegration {
    private final ExternalMapOverlayBaker baker = new ExternalMapOverlayBaker(updates -> {
        // Evict across all scopes first to stay within budget when the nearest set changes.
        for (var update : updates) removePathTiles(update.network().id(), update.changedTiles());
        apply(updates);
    });
    private ResourceKey<Level> dimension;

    protected final ResourceKey<Level> dimension() {
        return dimension;
    }

    final void focus(ExternalMapPathTiles.PathTile tile) {
        baker.focus(tile);
    }

    public final void refresh(ExternalMapOverlayData data) {
        if (data.dimension() == null) {
            clear();
            return;
        }
        if (data.fullClear() || !data.dimension().equals(dimension)) {
            clear();
            dimension = data.dimension();
        } else {
            data.deletedScopeIds().forEach(this::removeScope);
        }
        baker.refresh(data);
        data.destinations().forEach(this::updateDestinations);
    }

    public final void clear() {
        baker.clear();
        dimension = null;
        clearDisplayed();
    }

    /** Registration transfers texture ownership to the manager. */
    protected static ResourceLocation registerTile(String prefix, UUID scope, ExternalMapPathTiles.BakedPathTile tile) {
        var manager = Minecraft.getInstance().getTextureManager();
        String name = prefix + "_path_" + scope;
        var texture = ClientCompat.dynamicTexture("via_romana_" + name, tile.image());
        tile.claim();
        ResourceLocation id = null;
        try {
            id = ClientCompat.registerTexture(manager, ViaRomana.MODID,
                    name + "_" + tile.tile().x() + "_" + tile.tile().z(), texture);
            TextureCompat.configure(texture, false, false);
            return id;
        } catch (RuntimeException | Error failure) {
            if (id == null) texture.close();
            else ClientCompat.releaseTexture(manager, id);
            throw failure;
        }
    }

    protected static void releaseTile(ResourceLocation id) {
        if (id != null) ClientCompat.releaseTexture(Minecraft.getInstance().getTextureManager(), id);
    }

    public abstract String id();

    protected abstract void updateDestinations(UUID scopeId, List<ExternalMapOverlayData.DestinationOverlay> destinations);

    protected abstract void apply(List<ExternalMapOverlayBaker.Update> updates);

    protected abstract void removePathTiles(UUID scopeId, Set<ExternalMapPathTiles.PathTile> tiles);

    protected abstract void removeScope(UUID scopeId);

    protected abstract void clearDisplayed();
}
