package net.rasanovum.nexus;

import it.unimi.dsi.fastutil.longs.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongPredicate;
import java.util.function.LongFunction;
import java.util.function.Predicate;

/** Access each live graph and its indexes only on their owning game thread. */
public class NetworkGraph<N extends NetworkNode> {
    public record Component(UUID id, List<Long> nodes) {
        public Component {
            nodes = nodes instanceof LongImmutableList ? nodes : new LongImmutableList(nodes);
        }

        public LongList positions() { return (LongList) nodes; }
    }

    private final NetworkDefinition<N> definition;
    private Long2ObjectOpenHashMap<N> nodes = new Long2ObjectOpenHashMap<>();
    private Long2ObjectOpenHashMap<List<N>> chunks = new Long2ObjectOpenHashMap<>();
    private Map<UUID, Component> components = new HashMap<>();
    private boolean unavailable;
    private final RecordStore records = new RecordStore();
    private final List<Consumer<GraphChange>> listeners = new ArrayList<>();

    public NetworkGraph(NetworkDefinition<N> definition) {
        this.definition = Objects.requireNonNull(definition);
    }

    public NetworkDefinition<N> definition() { return definition; }

    /** Failed loads leave a read-only placeholder to protect the original save. */
    public final void markUnavailable() {
        if (!nodes.isEmpty()) throw new IllegalStateException("Only empty graphs can be disabled");
        unavailable = true;
    }

    public final boolean available() { return !unavailable; }

    public RecordStore records() { return records; }

    public Collection<N> nodes() { return Collections.unmodifiableCollection(nodes.values()); }

    public Optional<N> node(long position) { return Optional.ofNullable(nodes.get(position)); }

    public int size() { return nodes.size(); }

    public Collection<Component> components() { return Collections.unmodifiableCollection(components.values()); }

    public Optional<Component> component(UUID id) { return Optional.ofNullable(components.get(id)); }

    /** Snapshot in component order so visitors can remove stale records while iterating. */
    public List<N> nodesWithRecord(UUID componentId, RecordType<?> type) {
        Component component = components.get(componentId);
        LongSet recorded = records.positions(type);
        if (component == null || recorded.isEmpty()) return List.of();
        List<N> result = new ArrayList<>();
        if (recorded.size() < component.nodes().size()) {
            recorded.forEach((long pos) -> {
                N node = nodes.get(pos);
                if (node.component == component) result.add(node);
            });
            result.sort(Comparator.comparingInt(node -> node.index));
        } else {
            component.positions().forEach((long pos) -> {
                if (recorded.contains(pos)) result.add(nodes.get(pos));
            });
        }
        return result;
    }

    /** Neighbors of node i occupy [offsets[i], offsets[i + 1]) in component index order. */
    public record Adjacency(int[] offsets, int[] neighbors) {
        public int size() { return offsets.length - 1; }
    }

    public Adjacency adjacency(Component component) {
        if (components.get(component.id()) != component) throw new IllegalArgumentException("Stale component");
        LongList positions = component.positions();
        NetworkNode[][] rows = new NetworkNode[positions.size()][];
        int[] offsets = new int[rows.length + 1];
        for (int i = 0; i < rows.length; i++) {
            rows[i] = nodes.get(positions.getLong(i)).neighbors;
            offsets[i + 1] = offsets[i] + rows[i].length;
        }
        int[] neighbors = new int[offsets[rows.length]];
        int index = 0;
        for (var row : rows) {
            for (var neighbor : row) neighbors[index++] = neighbor.index;
        }
        return new Adjacency(offsets, neighbors);
    }

    public void onChange(Consumer<GraphChange> listener) {
        listeners.add(Objects.requireNonNull(listener));
    }

    public void removeListener(Consumer<GraphChange> listener) {
        listeners.remove(listener);
    }

    public Component component(long position) {
        N node = nodes.get(position);
        return node == null ? null : node.component;
    }

    private static LongSet traverse(long start, LongSet visited, LongFunction<LongIterator> neighbors, LongPredicate include) {
        LongArrayFIFOQueue queue = new LongArrayFIFOQueue();
        visited.add(start);
        queue.enqueue(start);
        while (!queue.isEmpty()) {
            for (LongIterator it = neighbors.apply(queue.dequeueLong()); it.hasNext();) {
                long neighbor = it.nextLong();
                if (!visited.contains(neighbor) && include.test(neighbor)) {
                    visited.add(neighbor);
                    queue.enqueue(neighbor);
                }
            }
        }
        return visited;
    }

    public static UUID canonicalComponentId(String definitionId, Collection<Long> positions) {
        long canonical = Long.MAX_VALUE;
        LongIterator iterator = LongIterators.asLongIterator(positions.iterator());
        while (iterator.hasNext()) canonical = Math.min(canonical, iterator.nextLong());
        return UUID.nameUUIDFromBytes((definitionId + ":scope:" + canonical).getBytes(StandardCharsets.UTF_8));
    }

    /** The caller must validate symmetric edges before reconstructing components. */
    public List<GraphSnapshot<N>> reconstructComponents(Collection<GraphSnapshot.Entry<N>> entries) {
        Map<Long, GraphSnapshot.Entry<N>> byPosition = new LinkedHashMap<>();
        for (var entry : entries) {
            if (byPosition.putIfAbsent(entry.node().getPos(), entry) != null) {
                throw new IllegalArgumentException("Duplicate node in update");
            }
        }
        Set<Long> remaining = new HashSet<>(byPosition.keySet());
        List<GraphSnapshot<N>> snapshots = new ArrayList<>();
        while (!remaining.isEmpty()) {
            long start = remaining.iterator().next();
            remaining.remove(start);
            LongSet members = traverse(start, new LongLinkedOpenHashSet(),
                    pos -> LongIterators.wrap(byPosition.get(pos).adjacency()), remaining::remove);
            List<GraphSnapshot.Entry<N>> component = new ArrayList<>(members.size());
            members.forEach((long position) -> component.add(byPosition.get(position)));
            snapshots.add(new GraphSnapshot<>(canonicalComponentId(definition.id(), members), component));
        }
        return snapshots;
    }

    private void registerComponent(UUID id, LongCollection members) {
        Component component = new Component(id, new LongImmutableList(members));
        components.put(id, component);
        int index = 0;
        for (LongIterator it = members.iterator(); it.hasNext();) {
            N node = nodes.get(it.nextLong());
            node.component = component;
            node.index = index++;
        }
    }

    public Optional<N> nearest(long origin, double radius) { return nearest(origin, radius, node -> true); }

    public Optional<N> nearest(long origin, double radius, Predicate<N> filter) {
        if (!NearestCandidate.validRadius(radius)) return Optional.empty();
        NearestCandidate<N> query = new NearestCandidate<>(origin, radius, NetworkNode::getPos, filter, NetworkGraph::sameOrLaterChunk);
        visitNearbyChunks(PackedPosition.x(origin), PackedPosition.z(origin), radius, query);
        return query.result();
    }

    public List<N> nearby(long origin, double radius) {
        List<N> result = new ArrayList<>();
        if (!NearestCandidate.validRadius(radius)) return result;
        double limit = radius * radius;
        int x = PackedPosition.x(origin);
        int y = PackedPosition.y(origin);
        int z = PackedPosition.z(origin);
        visitNearbyChunks(x, z, radius, candidate -> {
            if (PackedPosition.distanceSquared(x, y, z, candidate.getPos()) <= limit) result.add(candidate);
            return false;
        });
        return result;
    }

    // Bucket order varies, so resolve ties independently of traversal order.
    private static boolean sameOrLaterChunk(long candidate, long previous) {
        int x = PackedPosition.x(candidate) >> 4;
        int previousX = PackedPosition.x(previous) >> 4;
        return x > previousX || (x == previousX && (PackedPosition.z(candidate) >> 4) >= (PackedPosition.z(previous) >> 4));
    }

    private void visitNearbyChunks(int x, int z, double radius, Predicate<N> visitor) {
        anyMatchInChunkRange((int) Math.floor((x - radius) / 16.0), (int) Math.floor((x + radius) / 16.0),
                (int) Math.floor((z - radius) / 16.0), (int) Math.floor((z + radius) / 16.0), visitor);
    }

    /** The chunk bounds are inclusive and the first match ends the scan. */
    public boolean anyMatchInChunkRange(int minChunkX, int maxChunkX, int minChunkZ, int maxChunkZ, Predicate<N> predicate) {
        if (minChunkX > maxChunkX || minChunkZ > maxChunkZ) return false;
        long width = (long) maxChunkX - minChunkX + 1;
        long depth = (long) maxChunkZ - minChunkZ + 1;
        if (width > chunks.size() / depth) {
            for (var entry : Long2ObjectMaps.fastIterable(chunks)) {
                long key = entry.getLongKey();
                int x = (int) key;
                int z = (int) (key >> 32);
                if (x >= minChunkX && x <= maxChunkX && z >= minChunkZ && z <= maxChunkZ
                        && anyMatch(entry.getValue(), predicate)) {
                    return true;
                }
            }
        } else {
            for (long x = minChunkX; x <= maxChunkX; x++) {
                for (long z = minChunkZ; z <= maxChunkZ; z++) {
                    List<N> bucket = chunks.get(PackedPosition.chunk((int) x, (int) z));
                    if (bucket != null && anyMatch(bucket, predicate)) return true;
                }
            }
        }
        return false;
    }

    private boolean anyMatch(List<N> candidates, Predicate<N> predicate) {
        for (N candidate : candidates) {
            if (predicate.test(candidate)) return true;
        }
        return false;
    }

    private N add(N node) {
        N existing = nodes.putIfAbsent(node.getPos(), node);
        if (existing != null) return existing;
        chunks.computeIfAbsent(PackedPosition.chunk(node.getPos()), ignored -> new ArrayList<>()).add(node);
        return node;
    }

    /** Existing nodes keep their values and records. */
    public GraphChange connectPath(List<N> path, Function<N, Map<RecordType<?>, Object>> initialize) {
        return connectPath(path, this::detach, initialize, List.of());
    }

    @SuppressWarnings("unchecked")
    private N detach(N node) { return (N) node.detached(); }

    /** The factory must return fresh nodes for the graph to initialize. */
    public <S> GraphChange connectPath(List<S> samples, Function<S, N> nodeFactory, Function<N, Map<RecordType<?>, Object>> initialize) {
        return connectPath(samples, nodeFactory, initialize, List.of());
    }

    /** Publish the topology and all record replacements as one change. */
    public <S> GraphChange connectPath(List<S> path, Function<S, N> factory, Function<N, Map<RecordType<?>, Object>> initialize, List<RecordUpdate<?>> updates) {
        if (unavailable || path.isEmpty()) return GraphChange.noop();
        Set<UUID> oldIds = new HashSet<>();
        LongArrayList added = new LongArrayList();
        List<NetworkNode[]> edges = new ArrayList<>();
        Map<RecordType<?>, PreparedRecords<?>> changes = new LinkedHashMap<>();
        boolean replacing = false;
        N previous = null;
        double addedDistance = 0.0;
        try {
            for (S value : path) {
                N sample = factory.apply(value);
                N current = nodes.get(sample.getPos());
                if (current == null) {
                    current = add(sample);
                    added.add(current.getPos());
                    restoreRecords(current.getPos(), initialize.apply(current));
                } else if (current.component != null) {
                    oldIds.add(current.component.id());
                }
                if (previous != null && previous != current && previous.link(current)) {
                    current.link(previous);
                    addedDistance += euclideanDistance(previous, current);
                    if (previous.component != null && current.component != null) edges.add(new NetworkNode[]{ previous, current });
                }
                previous = current;
            }
            for (var update : updates) {
                if (changes.containsKey(update.type())) {
                    throw new IllegalArgumentException("Conflicting record updates: " + update.type().id());
                }
                changes.put(update.type(), prepareRecords(update));
            }
            replacing = true;
            changes.values().forEach(change -> change.apply(records, false));
        } catch (RuntimeException exception) {
            if (replacing) changes.values().forEach(change -> change.apply(records, true));
            for (NetworkNode[] edge : edges) {
                edge[0].unlink(edge[1]);
                edge[1].unlink(edge[0]);
            }
            removeRaw(added);
            throw exception;
        }
        if (added.isEmpty() && edges.isEmpty()) {
            LongSet changed = new LongOpenHashSet();
            changes.values().forEach(change -> changed.addAll(change.values().keySet()));
            return recordsChanged(changed);
        }
        return mergeComponents(added, oldIds, updates, addedDistance);
    }

    private GraphChange mergeComponents(LongArrayList merged, Set<UUID> oldIds, List<RecordUpdate<?>> updates, double addedDistance) {
        // The path already connects every touched component, so skip the adjacency walk.
        for (UUID id : oldIds) {
            merged.addAll(components.remove(id).positions());
        }
        Set<UUID> updated = new HashSet<>();
        updated.add(registerComponent(merged));
        for (RecordUpdate<?> update : updates) collectComponentIds(update.values().keySet(), updated);
        return topologyChanged(oldIds, updated, addedDistance);
    }

    private record PreparedRecords<T>(RecordType<T> type, Map<Long, T> values, Map<Long, T> originals) {
        void apply(RecordStore store, boolean rollback) {
            store.replace(type, rollback ? originals : values);
        }
    }

    private <T> PreparedRecords<T> prepareRecords(RecordUpdate<T> update) {
        Map<Long, T> values = prepareUpdate(update.type(), update.values(), true);
        Map<Long, T> originals = new LinkedHashMap<>();
        values.keySet().forEach(pos -> originals.put(pos, records.get(pos, update.type()).orElse(null)));
        return new PreparedRecords<>(update.type(), values, originals);
    }

    private <T> Map<Long, T> prepareUpdate(RecordType<T> type, Map<Long, T> replacements, boolean strict) {
        Map<Long, T> changes = new LinkedHashMap<>();
        for (var entry : replacements.entrySet()) {
            long position = entry.getKey();
            N node = nodes.get(position);
            if (node == null && !strict) continue;
            requireSupport(node, type);
            if (!Objects.equals(records.get(position, type).orElse(null), entry.getValue())) {
                changes.put(position, entry.getValue());
            }
        }
        RecordStore staged = new RecordStore();
        changes.forEach((position, value) -> validateRecord(nodes.get(position.longValue()), type, value, changes::containsKey, staged));
        return changes;
    }

    public GraphChange remove(long position) {
        N node = nodes.get(position);
        return node == null ? GraphChange.noop() : removeNodes(node.component, LongSets.singleton(position), node.neighbors.length <= 1);
    }

    public GraphChange removeBranch(long start, LongPredicate removable) {
        N node = nodes.get(start);
        if (node == null || !removable.test(start)) return GraphChange.noop();
        if (node.neighbors.length >= 3) return remove(start);
        LongSet branch = traverse(start, new LongOpenHashSet(), pos -> nodes.get(pos).connections(),
                pos -> nodes.get(pos).neighbors.length < 3 && removable.test(pos));
        return removeNodes(node.component, branch, false);
    }

    private GraphChange removeNodes(Component old, LongSet removed, boolean leaf) {
        removeRaw(removed);
        components.remove(old.id());
        Set<UUID> updated = new HashSet<>();
        if (leaf) {
            LongList remaining = new LongArrayList(old.positions());
            remaining.rem(removed.iterator().nextLong());
            if (!remaining.isEmpty()) updated.add(registerComponent(remaining));
        } else {
            // Each survivor still carries its old slot until we register its entire connected piece.
            NetworkNode[] queue = new NetworkNode[old.nodes().size()];
            boolean[] visited = new boolean[queue.length];
            for (LongIterator it = old.positions().iterator(); it.hasNext();) {
                N root = nodes.get(it.nextLong());
                if (root == null || root.component != old) continue;
                int count = walk(root, queue, visited, false);
                LongList piece = new LongArrayList(count);
                for (int i = 0; i < count; i++) piece.add(queue[i].getPos());
                updated.add(registerComponent(piece));
            }
        }
        return publish(GraphChange.topology(updated.contains(old.id()) ? Set.of() : Set.of(old.id()), updated));
    }

    private UUID registerComponent(LongList positions) {
        UUID id = canonicalComponentId(definition.id(), positions);
        registerComponent(id, positions);
        return id;
    }

    private void removeRaw(LongCollection positions) {
        LongSet affectedChunks = new LongOpenHashSet();
        removeRaw(positions, affectedChunks, true);
        compactChunks(affectedChunks);
    }

    private void removeRaw(LongCollection positions, LongSet affectedChunks, boolean unlink) {
        for (LongIterator iterator = positions.iterator(); iterator.hasNext();) {
            long position = iterator.nextLong();
            N removed = nodes.remove(position);
            if (removed == null) continue;
            if (unlink) {
                for (var neighbor : removed.neighbors) neighbor.unlink(removed);
            }
            removed.disconnect();
            affectedChunks.add(PackedPosition.chunk(position));
            records.removeNode(position);
        }
    }

    private void compactChunks(LongSet affectedChunks) {
        affectedChunks.forEach((long chunk) -> {
            List<N> bucket = chunks.get(chunk);
            bucket.removeIf(node -> !nodes.containsKey(node.getPos()));
            if (bucket.isEmpty()) chunks.remove(chunk);
        });
    }

    private <T> boolean putRecord(long position, RecordType<T> type, T value) {
        N node = nodes.get(position);
        if (node == null) return false;
        requireSupport(node, type);
        return records.set(position, type, value);
    }

    public <T> GraphChange setRecord(long position, RecordType<T> type, T value) {
        return putRecord(position, type, value) ? recordsChanged(Set.of(position)) : GraphChange.noop();
    }

    public <T> GraphChange setRecords(RecordType<T> type, Map<Long, T> replacements) {
        Map<Long, T> changes = prepareUpdate(type, replacements, false);
        records.replace(type, changes);
        return recordsChanged(changes.keySet());
    }

    private GraphChange recordsChanged(Set<Long> positions) {
        return publish(GraphChange.metadata(collectComponentIds(positions, new HashSet<>()), positions));
    }

    private Set<UUID> collectComponentIds(Collection<Long> positions, Set<UUID> ids) {
        LongIterator iterator = LongIterators.asLongIterator(positions.iterator());
        while (iterator.hasNext()) {
            Component component = component(iterator.nextLong());
            if (component != null) ids.add(component.id());
        }
        return ids;
    }

    private GraphChange topologyChanged(Set<UUID> removed, Set<UUID> updated, double addedDistance) {
        removed.removeAll(updated);
        return publish(GraphChange.topology(removed, updated, addedDistance));
    }

    private GraphChange publish(GraphChange change) {
        if (change.changed()) listeners.forEach(listener -> listener.accept(change));
        return change;
    }

    public void clear() {
        Set<UUID> removed = Set.copyOf(components.keySet());
        nodes.clear();
        chunks.clear();
        components.clear();
        records.clear();
        publish(GraphChange.topology(removed, Set.of()));
    }

    @FunctionalInterface
    public interface EdgeCost<N extends NetworkNode> {
        /** Costs must be nonnegative. Positive infinity or NaN blocks the edge. */
        double cost(N from, N to);
    }

    private static double euclideanDistance(NetworkNode a, NetworkNode b) {
        return Math.sqrt(PackedPosition.distanceSquared(a.getPos(), b.getPos()));
    }

    public List<N> findPath(long start, long end) {
        return findPath(start, end, NetworkGraph::euclideanDistance, NetworkGraph::euclideanDistance);
    }

    public List<N> findPath(long start, long end, EdgeCost<N> edgeCost) {
        return findPath(start, end, edgeCost, (from, target) -> 0.0);
    }

    /** The heuristic must never overestimate the remaining cost. */
    public List<N> findPath(long start, long end, EdgeCost<N> edgeCost, EdgeCost<N> heuristic) {
        Objects.requireNonNull(edgeCost, "edgeCost");
        Objects.requireNonNull(heuristic, "heuristic");
        Component component = component(start);
        if (component == null || component != component(end)) return List.of();
        if (start == end) return List.of(nodes.get(start));
        return search(start, nodes.get(end), null, edgeCost, heuristic).pathTo(end);
    }

    /** A non-traversable node can still be a route endpoint. */
    public ShortestPaths shortestPaths(long start) {
        return shortestPaths(start, definition::traversable, NetworkGraph::euclideanDistance);
    }

    public ShortestPaths shortestPaths(long start, Predicate<N> canTraverse, EdgeCost<N> edgeCost) {
        Objects.requireNonNull(canTraverse);
        Objects.requireNonNull(edgeCost);
        return search(start, null, canTraverse, edgeCost, (from, target) -> 0.0);
    }

    /** Route results are valid while the owning graph remains unchanged. */
    public final class ShortestPaths {
        private final N start;
        private final double[] costs;
        private final NetworkNode[] previous;

        private ShortestPaths(N start) {
            this.start = start;
            int size = start == null ? 0 : start.component.nodes().size();
            costs = new double[size];
            previous = new NetworkNode[size];
            if (start != null) previous[start.index] = start;
        }

        private N reachable(long target) {
            N node = nodes.get(target);
            return start != null && node != null && node.component == start.component && previous[node.index] != null ? node : null;
        }

        public double costTo(long target) {
            N node = reachable(target);
            return node == null ? Double.POSITIVE_INFINITY : costs[node.index];
        }

        public List<N> pathTo(long target) {
            N node = reachable(target);
            if (node == null) return List.of();
            List<N> route = new ArrayList<>();
            while (node != start) {
                route.add(node);
                node = member(previous[node.index]);
            }
            route.add(start);
            Collections.reverse(route);
            return route;
        }
    }

    // Only nodes owned by this graph can be linked together.
    @SuppressWarnings("unchecked")
    private N member(NetworkNode node) { return (N) node; }

    private ShortestPaths search(long start, N target, Predicate<N> canTraverse, EdgeCost<N> edgeCost, EdgeCost<N> heuristic) {
        N origin = nodes.get(start);
        ShortestPaths paths = new ShortestPaths(origin);
        if (origin == null) return paths;
        PriorityQueue<Frame<N>> open = new PriorityQueue<>();
        open.add(new Frame<>(origin, 0.0, 0.0));
        while (!open.isEmpty()) {
            Frame<N> frame = open.poll();
            N current = frame.node();
            if (frame.cost() != paths.costs[current.index]) continue;
            if (current == target) break;
            for (var neighbor : current.neighbors) {
                N from = current;
                N next = member(neighbor);
                double cost = frame.cost();
                while (true) {
                    if (target != null && next != target && !definition.traversable(next)) break;
                    double step = edgeCost.cost(from, next);
                    if (!Double.isFinite(step) || step < 0.0) break;
                    cost += step;
                    int index = next.index;
                    if (!Double.isFinite(cost) || (paths.previous[index] != null && cost >= paths.costs[index])) break;
                    paths.costs[index] = cost;
                    paths.previous[index] = from;
                    if (target == null) {
                        if (!canTraverse.test(next) || next.neighbors.length == 1) break;
                        // A cheaper approach from the other end can still improve a road's interior.
                        if (next.neighbors.length == 2) {
                            N exit = member(next.neighbors[next.neighbors[0] == from ? 1 : 0]);
                            from = next;
                            next = exit;
                            continue;
                        }
                    }
                    double estimate = target == null ? 0.0 : heuristic.cost(next, target);
                    double priority = Double.isFinite(estimate) && estimate > 0.0 ? cost + estimate : cost;
                    open.add(new Frame<>(next, cost, priority));
                    break;
                }
            }
        }
        return paths;
    }

    private record Frame<N>(N node, double cost, double score) implements Comparable<Frame<N>> {
        @Override
        public int compareTo(Frame<N> other) { return Double.compare(score, other.score); }
    }

    public GraphSnapshot<N> snapshot(UUID componentId, boolean network) {
        Component component = components.get(componentId);
        if (component == null) throw new IllegalArgumentException("Unknown component " + componentId);
        List<GraphSnapshot.Entry<N>> entries = new ArrayList<>(component.nodes().size());
        component.positions().forEach((long position) -> entries.add(snapshotEntry(position, network, true)));
        return new GraphSnapshot<>(componentId, entries);
    }

    /** Record deltas preserve node identity and omit adjacency. */
    public List<GraphSnapshot<N>> recordSnapshots(Collection<Long> positions) {
        Map<UUID, List<GraphSnapshot.Entry<N>>> groups = new LinkedHashMap<>();
        for (long position : positions) {
            Component component = component(position);
            if (component != null) {
                groups.computeIfAbsent(component.id(), ignored -> new ArrayList<>())
                        .add(snapshotEntry(position, true, false));
            }
        }
        return groups.entrySet().stream().map(entry -> new GraphSnapshot<>(entry.getKey(), entry.getValue())).toList();
    }

    private GraphSnapshot.Entry<N> snapshotEntry(long position, boolean network, boolean topology) {
        N node = nodes.get(position);
        return new GraphSnapshot.Entry<>(detach(node),
                topology ? node.connectionArray() : new long[0],
                records.snapshot(position, network));
    }

    /** Replace only synced records so local records and connections survive. */
    public GraphChange applyMetadata(List<GraphSnapshot<N>> snapshots) {
        Long2ObjectOpenHashMap<GraphSnapshot.Entry<N>> replacements = new Long2ObjectOpenHashMap<>();
        for (GraphSnapshot<N> snapshot : snapshots) {
            for (GraphSnapshot.Entry<N> entry : snapshot.nodes()) {
                long position = entry.node().getPos();
                N node = nodes.get(position);
                if (node == null || !snapshot.id().equals(node.component.id()) || entry.adjacency().length != 0
                        || replacements.putIfAbsent(position, entry) != null) {
                    throw new IllegalArgumentException("Invalid metadata node");
                }
            }
        }
        RecordStore staged = new RecordStore();
        LongSet changed = new LongOpenHashSet();
        for (var replacement : replacements.long2ObjectEntrySet()) {
            long position = replacement.getLongKey();
            Map<RecordType<?>, Object> values = replacement.getValue().records();
            values.forEach((type, value) -> {
                if (!type.synced()) throw new IllegalArgumentException("Private record in metadata update");
                validateRecord(nodes.get(position), type, value, replacements::containsKey, staged);
            });
            if (!records.snapshot(position, true).equals(values)) changed.add(position);
        }
        changed.forEach((long position) -> records.removeSynced(position));
        changed.forEach((long position) -> restoreRecords(position, replacements.get(position).records()));
        return recordsChanged(changed);
    }

    /** Apply the entire batch before exposing the new component boundaries. */
    public GraphChange apply(boolean replaceAll, Collection<UUID> deleted, List<GraphSnapshot<N>> snapshots) {
        if (unavailable) return GraphChange.noop();
        return install(replaceAll, deleted, snapshots, prepare(definition, snapshots));
    }

    /** Construct and validate only detached data. Never read a live graph on a worker. */
    static <N extends NetworkNode> NetworkGraph<N> prepare(NetworkDefinition<N> definition, List<GraphSnapshot<N>> snapshots) {
        NetworkGraph<N> next = new NetworkGraph<>(definition);
        Set<UUID> ids = new HashSet<>();
        for (var snapshot : snapshots) {
            if (!ids.add(snapshot.id())) throw new IllegalArgumentException("Duplicate component");
            if (snapshot.nodes().isEmpty()) continue;
            LongList members = new LongArrayList(snapshot.nodes().size());
            for (var entry : snapshot.nodes()) {
                N node = next.detach(entry.node());
                if (next.add(node) != node) throw new IllegalArgumentException("Duplicate node in update");
                members.add(node.getPos());
                next.restoreRecords(node.getPos(), entry.records());
            }
            for (var entry : snapshot.nodes()) {
                long[] links = entry.adjacency();
                if (links.length == 0) continue;
                N node = next.nodes.get(entry.node().getPos());
                NetworkNode[] neighbors = new NetworkNode[links.length];
                for (int i = 0; i < links.length; i++) {
                    N other = next.nodes.get(links[i]);
                    if (other == null || other == node || other.component != null) {
                        throw new IllegalArgumentException("Invalid component adjacency");
                    }
                    neighbors[i] = other;
                }
                node.setNeighbors(neighbors);
            }
            next.registerComponent(snapshot.id(), members);
            int size = members.size();
            if (size > 1 && walk(next.nodes.get(members.getLong(0)), new NetworkNode[size], new boolean[size], true) != size) {
                throw new IllegalArgumentException("Disconnected component");
            }
        }
        return next;
    }

    private static int walk(NetworkNode root, NetworkNode[] queue, boolean[] visited, boolean validate) {
        queue[0] = root;
        visited[root.index] = true;
        int count = 1;
        for (int i = 0; i < count; i++) {
            NetworkNode node = queue[i];
            for (var other : node.neighbors) {
                if (validate && !other.connected(node)) throw new IllegalArgumentException("Asymmetric component adjacency");
                if (visited[other.index]) continue;
                visited[other.index] = true;
                queue[count++] = other;
            }
        }
        return count;
    }

    /** Consume a prepared batch once, on the graph's owning thread. */
    GraphChange install(boolean replaceAll, Collection<UUID> deleted, List<GraphSnapshot<N>> snapshots, NetworkGraph<N> next) {
        if (unavailable) return GraphChange.noop();
        Set<UUID> removed = new HashSet<>(replaceAll ? components.keySet() : deleted);
        if (!replaceAll) {
            snapshots.forEach(snapshot -> removed.add(snapshot.id()));
            removed.retainAll(components.keySet());
        }
        Set<UUID> updated = next.components.keySet();
        int retained = nodes.size();
        for (UUID id : removed) retained -= components.get(id).nodes().size();
        if (retained <= nodes.size() - retained + (long) next.size()) {
            // Carry the smaller side into the detached graph before publishing any changes.
            if (retained > 0) {
                updated = Set.copyOf(updated);
                for (Component component : components.values()) {
                    if (!removed.contains(component.id())) next.retain(component, this);
                }
            }
            nodes = next.nodes;
            chunks = next.chunks;
            components = next.components;
            records.replaceAll(next.records);
        } else {
            // Partial deltas still have to respect positions and unique keys in untouched components.
            LongPredicate replacing = pos -> {
                N node = nodes.get(pos);
                return node != null && removed.contains(node.component.id());
            };
            for (LongIterator it = next.nodes.keySet().iterator(); it.hasNext();) {
                long position = it.nextLong();
                if (nodes.containsKey(position) && !replacing.test(position)) {
                    throw new IllegalArgumentException("Update overlaps an unchanged component");
                }
            }
            records.validateMerge(next.records, replacing);
            LongSet affectedChunks = new LongOpenHashSet();
            for (UUID id : removed) removeRaw(components.remove(id).positions(), affectedChunks, false);
            compactChunks(affectedChunks);
            next.nodes.values().forEach(this::add);
            components.putAll(next.components);
            records.merge(next.records);
        }
        return topologyChanged(removed, updated, 0.0);
    }

    private void retain(Component component, NetworkGraph<N> source) {
        components.put(component.id(), component);
        for (LongIterator it = component.positions().iterator(); it.hasNext();) {
            long position = it.nextLong();
            N node = source.nodes.get(position);
            if (add(node) != node) throw new IllegalArgumentException("Update overlaps an unchanged component");
            source.records.copyNode(position, records);
        }
    }

    @SuppressWarnings("unchecked")
    private <T> void validateRecord(N node, RecordType<T> type, Object raw, LongPredicate replaced, RecordStore staged) {
        requireSupport(node, type);
        T value = (T) raw;
        if (!type.indexes().isEmpty()) {
            staged.set(node.getPos(), type, value);
            records.validate(node.getPos(), type, value, replaced);
        }
    }

    private void requireSupport(N node, RecordType<?> type) {
        if (node == null || !definition.supports(node, type)) {
            throw new IllegalArgumentException("Unsupported record " + type.id());
        }
    }

    private void restoreRecords(long position, Map<RecordType<?>, Object> values) {
        if (values.isEmpty()) return;
        for (var entry : values.entrySet()) restoreRecord(position, entry.getKey(), entry.getValue());
    }

    @SuppressWarnings("unchecked")
    private <T> void restoreRecord(long position, RecordType<T> type, Object value) {
        putRecord(position, type, (T) value);
    }
}
