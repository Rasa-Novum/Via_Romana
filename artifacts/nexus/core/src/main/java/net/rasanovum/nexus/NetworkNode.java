package net.rasanovum.nexus;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;

public abstract class NetworkNode {
    private final long position;
    final LongSet connections = new LongOpenHashSet(2);
    private final LongSet connectionView = LongSets.unmodifiable(connections);

    protected NetworkNode(long position) {
        this.position = position;
    }

    public final long getPos() { return position; }

    public final LongSet getConnectedNodes() { return connectionView; }

    /** Return a detached node without edges. The graph copies adjacency separately. */
    public abstract NetworkNode detached();
}
