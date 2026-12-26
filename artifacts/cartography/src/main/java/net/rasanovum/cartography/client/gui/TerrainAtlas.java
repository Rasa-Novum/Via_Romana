package net.rasanovum.cartography.client.gui;

import net.rasanovum.cartography.map.terrain.TerrainTile;
import net.rasanovum.rosetta.client.render.GpuCompat;
import java.util.BitSet;
//? if >=26.1 {
/*import com.mojang.blaze3d.systems.RenderSystem;
*///?}

final class TerrainAtlas {
    private static final int EDGE = TerrainTile.STORED_EDGE;
    private final int requested;
    private final BitSet used = new BitSet();
    private final MapRgbaTexture[] planes = new MapRgbaTexture[4];
    private int columns;
    private int capacity;

    TerrainAtlas(int requested) { this.requested = requested; }

    int capacity() {
        if (capacity == 0) {
            int max = GpuCompat.maxTextureSize();
            columns = Math.max(1, Math.min(max / EDGE, (int) Math.ceil(Math.sqrt(requested + 1))));
            capacity = Math.min(requested + 1, columns * (max / EDGE));
        }
        return capacity - 1;
    }

    int allocate() {
        int slot = used.nextClearBit(0);
        capacity();
        if (slot >= capacity) throw new IllegalStateException("Terrain atlas exhausted");
        used.set(slot);
        return slot;
    }

    void free(int slot) { if (slot >= 0) used.clear(slot); }
    MapRgbaTexture plane(int index) { return planes[index]; }

    void ensurePlanes() {
        capacity();
        int width = columns * EDGE;
        int height = ((capacity + columns - 1) / columns) * EDGE;
        for (int i = 0; i < planes.length; i++) {
            if (planes[i] == null) planes[i] = new MapRgbaTexture("Terrain atlas " + i, width, height, false);
        }
    }

    void upload(int slot, TerrainTile.Pixels pixels, boolean observed) {
        if (slot < 0 || !used.get(slot)) throw new IllegalStateException("Unallocated terrain slot");
        int x = slot % columns * EDGE;
        int y = slot / columns * EDGE;
        int[][] data = {pixels.resolved(), pixels.fields(), pixels.biome(), pixels.transition()};
        //? if >=26.1 {
        /*var encoder = RenderSystem.getDevice().createCommandEncoder();
        *///?}
        for (int i = 0; i < planes.length; i++) {
            if (data[i] == null || !observed && (i == 0 || i == 3)) continue;
            if (planes[i] == null) {
                planes[i] = new MapRgbaTexture("Terrain atlas " + i, columns * EDGE,
                        ((capacity + columns - 1) / columns) * EDGE, false);
            }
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

    void reset(boolean releaseTextures) {
        used.clear();
        if (!releaseTextures) return;
        for (int i = 0; i < planes.length; i++) {
            if (planes[i] != null) planes[i].close();
            planes[i] = null;
        }
        capacity = 0;
    }
}
