package net.rasanovum.cartography.client.gui;

import java.util.Arrays;
import java.util.List;
import net.rasanovum.cartography.map.terrain.TerrainTile;
import net.rasanovum.cartography.map.terrain.TerrainTile.Key;

/** The four roots cover the signed X/Z quadrants. */
final class TerrainPageTable {
    static final int WIDTH = 256;
    private int[] nodes = new int[256];
    private int size = 4;

    record Table(int[] nodes, int rootLevel) {}

    static Table build(List<TerrainTileRegistry.Slice> slices) {
        int rootLevel = rootLevelFor(slices);
        var table = new TerrainPageTable();
        for (var slice : slices) {
            table.insert(slice.footprint(), slice.representation().level() | (slice.metadata().observed() ? 128 : 0),
                    slice.slot(), rootLevel);
        }
        return new Table(Arrays.copyOf(table.nodes, ((table.size + WIDTH - 1) / WIDTH) * WIDTH), rootLevel);
    }

    private static int rootLevelFor(List<TerrainTileRegistry.Slice> slices) {
        int root = 0;
        for (var slice : slices) {
            Key key = slice.footprint();
            root = Math.max(root, key.level());
            while (root < TerrainTile.MAX_LEVEL) {
                long limit = 1L << (root - key.level());
                if (key.x() >= -limit && key.x() < limit && key.z() >= -limit && key.z() < limit) break;
                root++;
            }
        }
        return root;
    }

    private void insert(Key footprint, int level, int slot, int rootLevel) {
        int index = (footprint.x() < 0 ? 0 : 1) | (footprint.z() < 0 ? 0 : 2);
        for (int depth = rootLevel; depth > footprint.level(); depth--) {
            int child = nodes[index] & 65535;
            if (child == 0) {
                child = size;
                size += 4;
                if (size > 65535) throw new IllegalStateException("Terrain page table overflow");
                if (size > nodes.length) nodes = Arrays.copyOf(nodes, nodes.length * 2);
                nodes[index] = child | 1 << 24;
            }
            int bit = depth - footprint.level() - 1;
            index = child + ((footprint.x() >> bit) & 1) + 2 * ((footprint.z() >> bit) & 1);
        }
        // RG holds slot + 1, B packs the level and observed flag, and A marks a leaf (2).
        nodes[index] = slot + 1 | level << 16 | 2 << 24;
    }

}
