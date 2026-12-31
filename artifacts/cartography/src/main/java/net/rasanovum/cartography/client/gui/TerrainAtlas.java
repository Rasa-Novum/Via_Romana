package net.rasanovum.cartography.client.gui;

import net.rasanovum.cartography.map.terrain.TerrainTile;
import net.rasanovum.rosetta.client.render.GpuCompat;
import java.util.BitSet;
//? if >=26.1 {
/*import com.mojang.blaze3d.systems.RenderSystem;
*///?}

final class TerrainAtlas {
    private static final int INITIAL_ROWS = 2;
    private static final int EDGE = TerrainTile.STORED_EDGE;
    private final int requested;
    private final BitSet used = new BitSet();
    private MapRgbaTexture[] planes = new MapRgbaTexture[4];
    private int columns;
    private int maxRows = Integer.MAX_VALUE;

    TerrainAtlas(int requested) { this.requested = requested; }

    void setMaxRows(int limit) {
        if (!used.isEmpty()) throw new IllegalStateException("Cannot change atlas limits while tiles are resident");
        maxRows = Math.max(INITIAL_ROWS, limit);
        if (rows() > maxRows) reset(true);
    }

    private int rows() { return planes[0] == null ? 0 : planes[0].height / EDGE; }

    private int columns() {
        if (columns == 0) {
            int side = (int) Math.ceil(Math.sqrt(requested + 1));
            columns = Math.max(1, Math.min(GpuCompat.maxTextureSize() / EDGE, side));
        }
        return columns;
    }

    // Reserve one slot so a tile can be replaced before its previous copy is released.
    int capacity() {
        int side = columns();
        return Math.min(requested, side * Math.min(side, maxRows) - 1);
    }

    int allocate() {
        int slot = used.nextClearBit(0);
        if (slot > capacity()) throw new IllegalStateException("Terrain atlas exhausted");
        used.set(slot);
        return slot;
    }

    void free(int slot) { if (slot >= 0) used.clear(slot); }
    MapRgbaTexture plane(int index) { return planes[index]; }

    int warmupLimit() { return Math.min(capacity() / 2, columns() * INITIAL_ROWS - 1); }

    void ensurePlanes() { ensureRows(1); }

    // Keep the stride stable so every existing page-table entry survives a resize.
    private void ensureRows(int needed) {
        int rows = rows();
        if (needed <= rows) return;
        int width = columns();
        int limit = capacity() / width + 1;
        int target = rows == 0 ? INITIAL_ROWS : rows * 2;
        int nextRows = Math.min(limit, Math.max(needed, target));
        MapRgbaTexture[] next = new MapRgbaTexture[planes.length];
        try {
            for (int i = 0; i < next.length; i++) {
                next[i] = new MapRgbaTexture("Terrain atlas " + i, width * EDGE, nextRows * EDGE, false);
                if (planes[i] != null) planes[i].copyTo(next[i]);
            }
            //? if >=26.1 {
            /*// Prime the encoder's first texture copy while both planes are still empty.
            if (rows == 0 && nextRows < limit) next[0].copyTo(next[1]);
            *///?}
        } catch (RuntimeException | Error error) {
            closePlanes(next);
            throw error;
        }
        closePlanes(planes);
        planes = next;
    }

    void upload(int slot, TerrainTile.Pixels pixels, boolean observed) {
        if (slot < 0 || !used.get(slot)) throw new IllegalStateException("Unallocated terrain slot");
        int width = columns();
        int row = slot / width;
        ensureRows(row + 1);
        int x = slot % width * EDGE;
        int y = row * EDGE;
        int[][] data = {pixels.resolved(), pixels.fields(), pixels.biome(), pixels.transition()};
        //? if >=26.1 {
        /*var encoder = RenderSystem.getDevice().createCommandEncoder();
        *///?}
        for (int i = 0; i < planes.length; i++) {
            if (data[i] == null || !observed && (i == 0 || i == 3)) continue;
            planes[i].upload(x, y, EDGE, EDGE, data[i]
                    //? if >=26.1 {
                    /*, encoder
                    *///?}
                    );
        }
        //? if >=26.1 {
        /*GpuCompat.submit(encoder);
        *///?}
    }

    private static void closePlanes(MapRgbaTexture[] textures) {
        for (int i = 0; i < textures.length; i++) {
            if (textures[i] != null) textures[i].close();
            textures[i] = null;
        }
    }

    void reset(boolean releaseTextures) {
        used.clear();
        if (!releaseTextures) return;
        closePlanes(planes);
        columns = 0;
    }
}
