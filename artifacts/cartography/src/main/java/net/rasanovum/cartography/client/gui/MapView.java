package net.rasanovum.cartography.client.gui;

import java.util.*;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.rasanovum.cartography.map.*;
import net.rasanovum.cartography.map.storage.ClientMapManager;
import net.rasanovum.cartography.map.terrain.TerrainTile;

/** Closing a view releases its selection but leaves shared terrain resident. */
public final class MapView implements AutoCloseable {
    private final ClientMapManager manager = ClientMapManager.getInstance();
    private MapArea metadata;
    private boolean visible;
    private boolean closed;
    private boolean worldSpace;
    private boolean presentationReady;
    private long presentationEpoch = -1;
    private int selectedLevel = -1;
    private double minX;
    private double minZ;
    private double maxX;
    private double maxZ;
    private long[] destination;
    private int destinationLevel;
    private int focusX;
    private int focusZ;
    private TerrainTileRegistry.Selection selection = new TerrainTileRegistry.Selection(List.of(), 0);
    private long lightingRevision;

    public void show(MapArea area) { show(area, false); }
    public void showWorld(ResourceKey<Level> dimension) { show(MapArea.world(dimension), true); }

    private void show(MapArea area, boolean world) {
        if (closed) return;
        if (!Objects.equals(metadata, area) || world != worldSpace || presentationEpoch != manager.epoch()) {
            presentationEpoch = manager.epoch();
            metadata = area;
            worldSpace = world;
            resetSelection();
            minX = area.worldMinX();
            minZ = area.worldMinZ();
            maxX = area.worldMaxX() + 1.0;
            maxZ = area.worldMaxZ() + 1.0;
            focusX = (int) ((minX + maxX) * .5);
            focusZ = (int) ((minZ + maxZ) * .5);
        }
        visible = true;
    }

    public void viewport(double x, double z, double w, double h, double tx, double tz, double tw, double th,
                         double physicalScale, double destinationScale) {
        viewport(x, z, w, h, tx, tz, tw, th, physicalScale, destinationScale, TerrainScale.DEFAULT_TRANSITION);
    }

    public void viewport(double x, double z, double w, double h, double tx, double tz, double tw, double th,
                         double physicalScale, double destinationScale, double lodThreshold) {
        destinationLevel = TerrainScale.detailLevelForScale(destinationScale, -1, lodThreshold);
        destination = metadata == null ? null : new long[]{
                Math.max(metadata.worldMinX(), (long) Math.floor(tx)),
                Math.max(metadata.worldMinZ(), (long) Math.floor(tz)),
                Math.min(metadata.worldMaxX() + 1L, (long) Math.ceil(tx + tw)),
                Math.min(metadata.worldMaxZ() + 1L, (long) Math.ceil(tz + th))};
        interest(x, z, w, h, tx, tz, tw, th, TerrainScale.detailLevelForScale(physicalScale, selectedLevel, lodThreshold));
        update();
    }

    private void interest(double x, double z, double w, double h, double tx, double tz, double tw, double th, int level) {
        if (metadata == null || w <= 0 || h <= 0 || !Double.isFinite(x) || !Double.isFinite(z)) return;
        selectedLevel = Math.max(0, Math.min(TerrainTile.MAX_LEVEL, level));
        minX = Math.max(metadata.worldMinX(), Math.min(x, tx));
        minZ = Math.max(metadata.worldMinZ(), Math.min(z, tz));
        maxX = Math.min(metadata.worldMaxX() + 1.0, Math.max(x + w, tx + tw));
        maxZ = Math.min(metadata.worldMaxZ() + 1.0, Math.max(z + h, tz + th));
        focusX = (int) (x + w * .5);
        focusZ = (int) (z + h * .5);
    }

    public void update() {
        manager.viewChanged(this);
    }

    TerrainTileRegistry.Selection select(MapSubplane plane, MapViewport viewport, MapArea area, int level) {
        var uv = plane.uv(viewport);
        double guard = 2.0 * plane.gridStep() / plane.pixelsPerStep();
        return select(plane.worldX(uv.x() * plane.width() - guard),
                plane.worldZ(uv.y() * plane.height() - guard),
                plane.worldX((uv.x() + uv.width()) * plane.width() + guard),
                plane.worldZ((uv.y() + uv.height()) * plane.height() + guard), area, level);
    }

    private TerrainTileRegistry.Selection select(double x0, double z0, double x1, double z1,
                                                  MapArea area, int level) {
        if (area == null) return new TerrainTileRegistry.Selection(List.of(), 0);
        long left = Math.max(area.worldMinX(), (long) Math.floor(x0));
        long top = Math.max(area.worldMinZ(), (long) Math.floor(z0));
        long right = Math.min(area.worldMaxX() + 1L, (long) Math.ceil(x1));
        long bottom = Math.min(area.worldMaxZ() + 1L, (long) Math.ceil(z1));
        TerrainTileRegistry.Selection next = manager.tiles().select(left, top, right, bottom, level, manager.exploredBounds(),
                destination, destinationLevel, !worldSpace && !presentationReady);
        if (next != selection) {
            selection = next;
            lightingRevision++;
        }
        if (selection.targetReady()) presentationReady = true;
        return selection;
    }

    public boolean ready() { return manager.isValidated() && (worldSpace || presentationReady); }
    public MapArea area() { return visible ? metadata : null; }
    public boolean isVisible() { return visible && metadata != null; }
    public boolean isWorldSpace() { return worldSpace; }
    public int focusX() { return focusX; }
    public int focusZ() { return focusZ; }
    int requestedLod() { return Math.max(0, selectedLevel); }
    public int detailLod() { return selection.target(); }
    public int interestMinX() { return (int) Math.floor(minX); }
    public int interestMinZ() { return (int) Math.floor(minZ); }
    public int interestMaxX() { return (int) Math.ceil(maxX) - 1; }
    public int interestMaxZ() { return (int) Math.ceil(maxZ) - 1; }

    long lightingRevision() { return lightingRevision ^ (manager.tiles().revision() * 31L); }

    public int blockLight(int x, int z) {
        if (!manager.isAuthorized(x >> 9, z >> 9)) return 0;
        var tiles = manager.tiles();
        for (var slice : selection.slices()) {
            if (slice.footprint().intersects(x, z, x + 1L, z + 1L) && tiles.current(slice)) {
                return Math.round(slice.metadata().light(x, z));
            }
        }
        return 0;
    }

    public void suspend() {
        visible = false;
        resetSelection();
    }

    private void resetSelection() {
        selectedLevel = -1;
        destination = null;
        presentationReady = false;
        selection = new TerrainTileRegistry.Selection(List.of(), 0);
        lightingRevision++;
    }

    public void reset() {
        suspend();
        metadata = null;
        worldSpace = false;
    }

    @Override
    public void close() {
        reset();
        closed = true;
        manager.removeView(this);
    }
}
