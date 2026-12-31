package net.rasanovum.nexus;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import java.util.Set;
import java.util.UUID;

public record GraphChange(Set<UUID> removedScopeIds, Set<UUID> updatedScopeIds, Kind kind,
        Set<Long> recordPositions, double addedDistance) {
    private static final GraphChange NOOP = new GraphChange(Set.of(), Set.of(), Kind.NOOP);

    public enum Kind {
        NOOP, METADATA, TOPOLOGY
    }

    public GraphChange {
        removedScopeIds = Set.copyOf(removedScopeIds);
        updatedScopeIds = Set.copyOf(updatedScopeIds);
        recordPositions = recordPositions.size() < 2
                ? Set.copyOf(recordPositions)
                : LongSets.unmodifiable(new LongOpenHashSet(recordPositions));
    }

    public GraphChange(Set<UUID> removedScopeIds, Set<UUID> updatedScopeIds, Kind kind, Set<Long> recordPositions) {
        this(removedScopeIds, updatedScopeIds, kind, recordPositions, 0.0);
    }

    public GraphChange(Set<UUID> removedScopeIds, Set<UUID> updatedScopeIds, Kind kind) {
        this(removedScopeIds, updatedScopeIds, kind, Set.of());
    }

    public static GraphChange noop() { return NOOP; }

    public static GraphChange metadata(Set<UUID> updated, Set<Long> positions) {
        return updated.isEmpty() ? noop() : new GraphChange(Set.of(), updated, Kind.METADATA, positions);
    }

    public static GraphChange topology(Set<UUID> removed, Set<UUID> updated) {
        return topology(removed, updated, 0.0);
    }

    static GraphChange topology(Set<UUID> removed, Set<UUID> updated, double addedDistance) {
        return removed.isEmpty() && updated.isEmpty()
                ? noop()
                : new GraphChange(removed, updated, Kind.TOPOLOGY, Set.of(), addedDistance);
    }

    public boolean changed() { return kind != Kind.NOOP; }

    public boolean topologyChanged() { return kind == Kind.TOPOLOGY; }
}
