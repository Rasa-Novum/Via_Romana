package net.rasanovum.nexus;

import java.util.*;

public final class GraphReplica<N extends NetworkNode> {
    public enum Mode {
        SNAPSHOT,
        DELTA,
        METADATA
    }

    public record Part<N extends NetworkNode>(
            Mode mode, UUID transaction, int index, int count, List<GraphSnapshot<N>> components, List<UUID> deleted) {
        public Part {
            if (count < 1 || index < 0 || index >= count) throw new IllegalArgumentException("Invalid graph part");
            components = List.copyOf(components);
            deleted = List.copyOf(deleted);
        }
    }

    private final NetworkGraph<N> graph;
    private UUID transaction;
    private Mode mode;
    private int expected;
    private int count;
    private final Map<UUID, List<GraphSnapshot.Entry<N>>> pending = new LinkedHashMap<>();
    private final Set<UUID> deleted = new HashSet<>();
    private boolean ready;

    public GraphReplica(NetworkGraph<N> graph) {
        this.graph = graph;
    }

    public boolean ready() { return ready; }

    public Optional<GraphChange> accept(Part<N> part) {
        boolean pendingPart = false;
        try {
            if (!ready && part.mode() != Mode.SNAPSHOT) {
                throw new IllegalArgumentException("Graph updates require an initial snapshot");
            }
            if (part.index() == 0) {
                resetPending();
                transaction = part.transaction();
                mode = part.mode();
                count = part.count();
            }
            if (!Objects.equals(transaction, part.transaction()) || expected != part.index()
                    || count != part.count() || mode != part.mode()) {
                throw new IllegalArgumentException("Out-of-order graph update");
            }
            for (GraphSnapshot<N> component : part.components()) {
                pending.computeIfAbsent(component.id(), ignored -> new ArrayList<>())
                        .addAll(component.nodes());
            }
            deleted.addAll(part.deleted());
            if (++expected < count) {
                pendingPart = true;
                return Optional.empty();
            }
            List<GraphSnapshot<N>> snapshots = new ArrayList<>();
            pending.forEach((id, entries) -> snapshots.add(new GraphSnapshot<>(id, entries)));
            if (mode == Mode.METADATA && !deleted.isEmpty()) {
                throw new IllegalArgumentException("Metadata cannot delete components");
            }
            GraphChange change = mode == Mode.METADATA
                    ? graph.applyMetadata(snapshots)
                    : graph.apply(mode == Mode.SNAPSHOT, deleted, snapshots);
            ready = true;
            return Optional.of(change);
        } finally {
            if (!pendingPart) resetPending();
        }
    }

    public void clear() {
        resetPending();
        ready = false;
        graph.clear();
    }

    private void resetPending() {
        transaction = null;
        mode = null;
        expected = 0;
        count = 0;
        pending.clear();
        deleted.clear();
    }

    public static <N extends NetworkNode> List<Part<N>> split(
            Mode mode, List<GraphSnapshot<N>> snapshots, List<UUID> deleted, int maximumNodes) {
        if (maximumNodes < 1) throw new IllegalArgumentException("Invalid node budget");
        List<List<GraphSnapshot<N>>> chunks = new ArrayList<>();
        List<GraphSnapshot<N>> current = new ArrayList<>();
        int remaining = maximumNodes;
        for (GraphSnapshot<N> snapshot : snapshots) {
            if (snapshot.nodes().isEmpty()) current.add(snapshot);
            for (int start = 0; start < snapshot.nodes().size();) {
                if (remaining == 0) {
                    chunks.add(current);
                    current = new ArrayList<>();
                    remaining = maximumNodes;
                }
                int end = start + Math.min(remaining, snapshot.nodes().size() - start);
                current.add(new GraphSnapshot<>(snapshot.id(), snapshot.nodes().subList(start, end)));
                remaining -= end - start;
                start = end;
            }
        }
        if (!current.isEmpty() || chunks.isEmpty()) chunks.add(current);
        UUID transaction = UUID.randomUUID();
        int count = chunks.size();
        List<Part<N>> parts = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            parts.add(new Part<>(mode, transaction, index, count, chunks.get(index), index == 0 ? deleted : List.of()));
        }
        return parts;
    }
}
