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
    }

    private final NetworkDefinition<N> definition;
    private final Long2ObjectOpenHashMap<N> nodes = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<List<N>> chunks = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<UUID> memberships = new Long2ObjectOpenHashMap<>();
    private final Map<UUID, Component> components = new HashMap<>();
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

    public void onChange(Consumer<GraphChange> listener) {
        listeners.add(Objects.requireNonNull(listener));
    }

    public void removeListener(Consumer<GraphChange> listener) {
        listeners.remove(listener);
    }

    public Component component(long position) {
        if (!nodes.containsKey(position)) return null;
        UUID existing = memberships.get(position);
        if (existing != null) return components.get(existing);
        LongSet members = traverse(position, new LongOpenHashSet(), pos -> nodes.get(pos).connections.iterator(), nodes::containsKey);
        return registerComponent(canonicalComponentId(definition.id(), members), members);
    }

    private static LongSet traverse(long start, LongSet visited, LongFunction<LongIterator> neighbors,
                                    LongPredicate include) {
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
        LongIterator iterator = packedIterator(positions);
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

    private Component registerComponent(UUID id, LongCollection members) {
        Component component = new Component(id, new LongImmutableList(members));
        components.put(id, component);
        members.forEach((long position) -> memberships.put(position, id));
        return component;
    }

    private static LongList members(Component component) { return (LongList) component.nodes(); }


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
    public boolean anyMatchInChunkRange(int minChunkX, int maxChunkX, int minChunkZ, int maxChunkZ,
                                       Predicate<N> predicate) {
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
    public <S> GraphChange connectPath(List<S> samples, Function<S, N> nodeFactory,
                                       Function<N, Map<RecordType<?>, Object>> initialize) {
        return connectPath(samples, nodeFactory, initialize, List.of());
    }

    /** Publish the topology and all record replacements as one change. */
    public <S> GraphChange connectPath(List<S> path, Function<S, N> factory,
                                       Function<N, Map<RecordType<?>, Object>> initialize, List<RecordUpdate<?>> updates) {
        if (unavailable || path.isEmpty()) return GraphChange.noop();
        Set<UUID> oldIds = new HashSet<>();
        LongArrayList added = new LongArrayList();
        List<long[]> edges = new ArrayList<>();
        Map<RecordType<?>, PreparedRecords<?>> changes = new LinkedHashMap<>();
        boolean replacing = false;
        N previous = null;
        boolean previousExisted = false;
        double addedDistance = 0.0;
        try {
            for (S value : path) {
                N sample = factory.apply(value);
                UUID id = memberships.get(sample.getPos());
                if (id != null) oldIds.add(id);
                N current = nodes.get(sample.getPos());
                boolean existed = current != null;
                if (!existed) {
                    current = add(sample);
                    added.add(current.getPos());
                    restoreRecords(current.getPos(), initialize.apply(current));
                }
                if (previous != null && previous != current && previous.connections.add(current.getPos())) {
                    current.connections.add(previous.getPos());
                    addedDistance += euclideanDistance(previous, current);
                    if (previousExisted && existed) edges.add(new long[] {previous.getPos(), current.getPos()});
                }
                previous = current;
                previousExisted = existed;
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
            for (long[] edge : edges) {
                nodes.get(edge[0]).connections.remove(edge[1]);
                nodes.get(edge[1]).connections.remove(edge[0]);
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

    private GraphChange mergeComponents(LongArrayList added, Set<UUID> oldIds,
                                        List<RecordUpdate<?>> updates, double addedDistance) {
        // The path already connects every touched component, so skip the adjacency walk.
        LongArrayList merged = new LongArrayList(added);
        for (UUID id : oldIds) {
            merged.addAll(members(components.remove(id)));
        }
        UUID mergedId = canonicalComponentId(definition.id(), merged);
        registerComponent(mergedId, merged);
        Set<UUID> updated = new HashSet<>();
        updated.add(mergedId);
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
        changes.forEach((position, value) ->
                validateRecord(nodes.get(position.longValue()), type, value, changes::containsKey, staged));
        return changes;
    }

    public GraphChange remove(long position) {
        Component component = component(position);
        if (component == null) return GraphChange.noop();
        boolean leaf = nodes.get(position).connections.size() <= 1;
        removeRaw(LongSets.singleton(position));
        if (leaf) {
            components.remove(component.id());
            LongList remaining = new LongArrayList(members(component));
            remaining.rem(position);
            if (remaining.isEmpty()) return publish(GraphChange.topology(Set.of(component.id()), Set.of()));
            UUID id = canonicalComponentId(definition.id(), remaining);
            boolean unchanged = id.equals(component.id());
            if (unchanged) components.put(id, new Component(id, new LongImmutableList(remaining)));
            else registerComponent(id, remaining);
            return publish(GraphChange.topology(unchanged ? Set.of() : Set.of(component.id()), Set.of(id)));
        }
        LongSet seeds = new LongOpenHashSet(members(component));
        seeds.remove(position);
        return rebuild(component.id(), seeds);
    }

    public GraphChange removeBranch(long start, LongPredicate removable) {
        N node = nodes.get(start);
        if (node == null || !removable.test(start)) return GraphChange.noop();
        Component component = component(start);
        LongSet branch = traverse(start, new LongOpenHashSet(),
                pos -> pos == start && node.connections.size() >= 3
                        ? LongIterators.EMPTY_ITERATOR : nodes.get(pos).connections.iterator(),
                neighbor -> {
                    N next = nodes.get(neighbor);
                    return next != null && next.connections.size() < 3 && removable.test(neighbor);
                });
        LongSet seeds = new LongOpenHashSet(members(component));
        removeRaw(branch);
        seeds.removeAll(branch);
        return rebuild(component.id(), seeds);
    }

    private void removeRaw(LongCollection positions) {
        LongSet affectedChunks = new LongOpenHashSet();
        removeRaw(positions, affectedChunks);
        compactChunks(affectedChunks);
    }

    private void removeRaw(LongCollection positions, LongSet affectedChunks) {
        for (LongIterator iterator = positions.iterator(); iterator.hasNext();) {
            long position = iterator.nextLong();
            N removed = nodes.remove(position);
            if (removed == null) continue;
            for (LongIterator it = removed.connections.iterator(); it.hasNext();) {
                N node = nodes.get(it.nextLong());
                if (node != null) node.connections.remove(position);
            }
            affectedChunks.add(PackedPosition.chunk(position));
            memberships.remove(position);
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

    private GraphChange rebuild(UUID oldId, LongSet seeds) {
        Component removed = components.remove(oldId);
        if (removed != null) members(removed).forEach((long position) -> memberships.remove(position));
        Set<UUID> updated = collectComponentIds(seeds, new HashSet<>());
        return publish(GraphChange.topology(updated.contains(oldId) ? Set.of() : Set.of(oldId), updated));
    }

    private Set<UUID> collectComponentIds(Collection<Long> positions, Set<UUID> ids) {
        LongIterator iterator = packedIterator(positions);
        while (iterator.hasNext()) {
            Component component = component(iterator.nextLong());
            if (component != null) ids.add(component.id());
        }
        return ids;
    }

    private static LongIterator packedIterator(Collection<Long> positions) {
        return positions instanceof LongCollection packed ? packed.iterator() : LongIterators.asLongIterator(positions.iterator());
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
        memberships.clear();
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
        private final long start;
        private final Long2DoubleOpenHashMap costs;
        private final Long2LongOpenHashMap previous;

        private ShortestPaths(long start, Long2DoubleOpenHashMap costs, Long2LongOpenHashMap previous) {
            this.start = start;
            this.costs = costs;
            this.previous = previous;
        }

        public double costTo(long target) {
            return costs.containsKey(target) ? costs.get(target) : Double.POSITIVE_INFINITY;
        }

        public List<N> pathTo(long target) {
            if (!costs.containsKey(target)) return List.of();
            List<N> route = new ArrayList<>();
            for (long current = target; current != start; current = previous.get(current)) {
                route.add(nodes.get(current));
            }
            route.add(nodes.get(start));
            Collections.reverse(route);
            return route;
        }
    }

    private ShortestPaths search(long start, N target, Predicate<N> canTraverse, EdgeCost<N> edgeCost,
                                 EdgeCost<N> heuristic) {
        boolean singleTarget = target != null;
        long end = singleTarget ? target.getPos() : 0;
        Long2DoubleOpenHashMap costs = new Long2DoubleOpenHashMap();
        costs.defaultReturnValue(singleTarget ? Double.MAX_VALUE : Double.POSITIVE_INFINITY);
        Long2LongOpenHashMap previous = new Long2LongOpenHashMap();
        N startNode = nodes.get(start);
        if (startNode == null) return new ShortestPaths(start, costs, previous);
        PriorityQueue<Frame> open = new PriorityQueue<>();
        costs.put(start, 0.0);
        double initialHeuristic = singleTarget ? heuristic.cost(startNode, target) : 0.0;
        open.add(new Frame(start, 0.0, Double.isFinite(initialHeuristic) && initialHeuristic > 0.0 ? initialHeuristic : 0.0));
        while (!open.isEmpty()) {
            Frame frame = open.poll();
            long current = frame.position();
            if (frame.cost() != costs.get(current)) continue;
            if (singleTarget && current == end) break;
            N currentNode = nodes.get(current);
            for (LongIterator it = currentNode.connections.iterator(); it.hasNext();) {
                long neighbor = it.nextLong();
                N next = nodes.get(neighbor);
                if (next == null
                        || (singleTarget && neighbor != end && !definition.traversable(next))) continue;
                double step = edgeCost.cost(currentNode, next);
                if (!Double.isFinite(step) || step < 0.0) continue;
                double cost = frame.cost() + step;
                if (cost < costs.get(neighbor)) {
                    costs.put(neighbor, cost);
                    previous.put(neighbor, current);
                    if (!singleTarget && !canTraverse.test(next)) continue;
                    double estimate = singleTarget ? heuristic.cost(next, target) : 0.0;
                    double priority = cost + (Double.isFinite(estimate) && estimate > 0.0 ? estimate : 0.0);
                    open.add(new Frame(neighbor, cost, priority));
                }
            }
        }
        return new ShortestPaths(start, costs, previous);
    }

    private record Frame(long position, double cost, double score) implements Comparable<Frame> {
        @Override
        public int compareTo(Frame other) { return Double.compare(score, other.score); }
    }

    public GraphSnapshot<N> snapshot(UUID componentId, boolean network) {
        Component component = components.get(componentId);
        if (component == null) throw new IllegalArgumentException("Unknown component " + componentId);
        List<GraphSnapshot.Entry<N>> entries = new ArrayList<>(component.nodes().size());
        members(component).forEach((long position) -> entries.add(snapshotEntry(position, network, true)));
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
        return new GraphSnapshot.Entry<>(detach(node), topology ? node.connections.toLongArray() : new long[0],
                records.snapshot(position, network));
    }

    /** Replace only synced records so local records and connections survive. */
    public GraphChange applyMetadata(List<GraphSnapshot<N>> snapshots) {
        Long2ObjectOpenHashMap<GraphSnapshot.Entry<N>> replacements = new Long2ObjectOpenHashMap<>();
        for (GraphSnapshot<N> snapshot : snapshots) {
            for (GraphSnapshot.Entry<N> entry : snapshot.nodes()) {
                long position = entry.node().getPos();
                if (!snapshot.id().equals(memberships.get(position)) || entry.adjacency().length != 0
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
        Set<UUID> removed = new HashSet<>();
        if (unavailable) return GraphChange.noop();
        Set<UUID> replaced = new HashSet<>(replaceAll ? components.keySet() : deleted);
        snapshots.forEach(snapshot -> replaced.add(snapshot.id()));
        validateSnapshots(replaced, snapshots);
        LongSet affectedChunks = new LongOpenHashSet();
        for (UUID id : replaced) {
            Component old = components.remove(id);
            if (old == null) continue;
            removed.add(id);
            removeRaw(members(old), affectedChunks);
        }
        compactChunks(affectedChunks);
        // All nodes must exist before restoring cross-entry connections.
        for (GraphSnapshot<N> snapshot : snapshots) {
            for (GraphSnapshot.Entry<N> entry : snapshot.nodes()) add(detach(entry.node()));
        }
        Set<UUID> updated = new HashSet<>();
        for (GraphSnapshot<N> snapshot : snapshots) {
            LongList members = new LongArrayList(snapshot.nodes().size());
            for (GraphSnapshot.Entry<N> entry : snapshot.nodes()) {
                N node = nodes.get(entry.node().getPos());
                members.add(node.getPos());
                for (long neighbor : entry.adjacency()) {
                    if (neighbor != node.getPos() && nodes.containsKey(neighbor)) node.connections.add(neighbor);
                }
                restoreRecords(node.getPos(), entry.records());
            }
            if (!members.isEmpty()) {
                registerComponent(snapshot.id(), members);
                updated.add(snapshot.id());
            }
        }
        return topologyChanged(removed, updated, 0.0);
    }

    private void validateSnapshots(Set<UUID> replaced, List<GraphSnapshot<N>> snapshots) {
        Set<UUID> ids = new HashSet<>();
        LongSet positions = new LongOpenHashSet();
        RecordStore staged = new RecordStore();
        LongPredicate replacing = pos -> replaced.contains(memberships.get(pos));
        for (GraphSnapshot<N> snapshot : snapshots) {
            if (!ids.add(snapshot.id())) throw new IllegalArgumentException("Duplicate component");
            Long2ObjectOpenHashMap<GraphSnapshot.Entry<N>> adjacency =
                    new Long2ObjectOpenHashMap<>(snapshot.nodes().size());
            for (GraphSnapshot.Entry<N> entry : snapshot.nodes()) {
                long position = entry.node().getPos();
                if (!positions.add(position)) throw new IllegalArgumentException("Duplicate node in update");
                if (nodes.containsKey(position) && !replaced.contains(memberships.get(position))) {
                    throw new IllegalArgumentException("Update overlaps an unchanged component");
                }
                adjacency.put(position, entry);
                if (!entry.records().isEmpty()) {
                    for (var record : entry.records().entrySet()) {
                        validateRecord(entry.node(), record.getKey(), record.getValue(), replacing, staged);
                    }
                }
            }
            for (var entry : Long2ObjectMaps.fastIterable(adjacency)) {
                for (long neighbor : entry.getValue().adjacency()) {
                    if (neighbor == entry.getLongKey() || !containsConnection(adjacency.get(neighbor), entry.getLongKey())) {
                        throw new IllegalArgumentException("Invalid component adjacency");
                    }
                }
            }
            if (adjacency.size() > 1) {
                long start = snapshot.nodes().get(0).node().getPos();
                LongSet visited = traverse(start, new LongOpenHashSet(adjacency.size()),
                        pos -> LongIterators.wrap(adjacency.get(pos).adjacency()), pos -> true);
                if (visited.size() != adjacency.size()) throw new IllegalArgumentException("Disconnected component");
            }
        }
    }

    private static boolean containsConnection(GraphSnapshot.Entry<?> entry, long position) {
        if (entry == null) return false;
        for (long neighbor : entry.adjacency()) {
            if (neighbor == position) return true;
        }
        return false;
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
