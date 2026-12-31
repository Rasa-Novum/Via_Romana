package net.rasanovum.nexus;

import it.unimi.dsi.fastutil.longs.AbstractLongSet;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import java.util.Arrays;
import java.util.Comparator;
import java.util.NoSuchElementException;

public abstract class NetworkNode {
    private static final NetworkNode[] EMPTY = {};
    private static final Comparator<NetworkNode> BY_POSITION = Comparator.comparingLong(NetworkNode::getPos);

    private final long position;
    NetworkGraph.Component component;
    int index;
    // Sorted by packed position for direct scans and binary lookup at busy junctions.
    NetworkNode[] neighbors = EMPTY;

    protected NetworkNode(long position) { this.position = position; }

    public final long getPos() { return position; }

    public final LongSet getConnectedNodes() {
        return LongSets.unmodifiable(new AbstractLongSet() {
            @Override
            public int size() { return neighbors.length; }
            @Override
            public boolean contains(long key) { return indexOf(key) >= 0; }
            @Override
            public LongIterator iterator() { return connections(); }
        });
    }

    final long[] connectionArray() {
        long[] result = new long[neighbors.length];
        for (int i = 0; i < neighbors.length; i++) result[i] = neighbors[i].position;
        return result;
    }

    final LongIterator connections() {
        return new LongIterator() {
            int cursor;
            public boolean hasNext() { return cursor < neighbors.length; }
            public long nextLong() {
                if (!hasNext()) throw new NoSuchElementException();
                return neighbors[cursor++].position;
            }
        };
    }

    private int indexOf(long target) {
        int lo = 0;
        int hi = neighbors.length - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            long value = neighbors[mid].position;
            if (value < target) lo = mid + 1;
            else if (value > target) hi = mid - 1;
            else return mid;
        }
        return -(lo + 1);
    }

    final void setNeighbors(NetworkNode[] resolved) {
        Arrays.sort(resolved, BY_POSITION);
        int unique = 0;
        for (NetworkNode other : resolved) {
            if (unique == 0 || resolved[unique - 1] != other) resolved[unique++] = other;
        }
        neighbors = unique == resolved.length ? resolved : Arrays.copyOf(resolved, unique);
    }

    final boolean link(NetworkNode other) {
        int i = indexOf(other.position);
        if (i >= 0) return false;
        int insert = -i - 1;
        neighbors = Arrays.copyOf(neighbors, neighbors.length + 1);
        System.arraycopy(neighbors, insert, neighbors, insert + 1, neighbors.length - insert - 1);
        neighbors[insert] = other;
        return true;
    }

    final void unlink(NetworkNode other) {
        int i = indexOf(other.position);
        if (i < 0) return;
        System.arraycopy(neighbors, i + 1, neighbors, i, neighbors.length - i - 1);
        neighbors = neighbors.length == 1 ? EMPTY : Arrays.copyOf(neighbors, neighbors.length - 1);
    }

    final boolean connected(NetworkNode other) { return indexOf(other.position) >= 0; }

    final void disconnect() {
        neighbors = EMPTY;
        component = null;
    }

    /** Return a detached node without edges. The graph copies adjacency separately. */
    public abstract NetworkNode detached();
}
