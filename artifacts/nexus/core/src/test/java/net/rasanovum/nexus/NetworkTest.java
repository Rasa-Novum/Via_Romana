package net.rasanovum.nexus;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;

public final class NetworkTest {
    private static final class Sample extends NetworkNode {
        Sample(long position) {
            super(position);
        }

        @Override
        public Sample detached() {
            return new Sample(getPos());
        }
    }

    private static void denseComponents(NetworkDefinition<Sample> definition) {
        var graph = new NetworkGraph<>(definition);
        graph.connectPath(List.of(new Sample(3), new Sample(4), new Sample(5)), node -> Map.of());
        graph.connectPath(List.of(new Sample(20), new Sample(21)), node -> Map.of());
        var paths = graph.shortestPaths(3);
        require(paths.pathTo(20).isEmpty() && Double.isInfinite(paths.costTo(21)), "indices leaked across components");
        require(graph.shortestPaths(99).pathTo(3).isEmpty(), "missing origin was assigned a slot");
        var old = graph.component(3);
        var snapshot = graph.adjacency(old);
        require(Arrays.equals(snapshot.offsets(), new int[]{ 0, 1, 3, 4 })
                && Arrays.equals(snapshot.neighbors(), new int[]{ 1, 0, 2, 1 }), "unexpected neighbor slots");
        snapshot.neighbors()[1] = 1;
        require(graph.adjacency(old).neighbors()[1] == 0, "mutable adjacency escaped");
        var neighbors = graph.node(4).orElseThrow().getConnectedNodes();
        graph.connectPath(List.of(new Sample(4), new Sample(20)), node -> Map.of());
        require(neighbors.size() == 3 && neighbors.contains(20L) && !neighbors.contains(21L)
                && graph.shortestPaths(5).pathTo(21).size() == 4, "merge lost the new junction");
        try {
            graph.adjacency(old);
            throw new AssertionError("obsolete component used live indices");
        } catch (IllegalArgumentException expected) {
            // Edits change the correspondence between indices and positions.
        }
        graph.remove(20);
        require(neighbors.size() == 2 && !neighbors.contains(20L)
                && graph.shortestPaths(5).pathTo(21).isEmpty(), "split retained an obsolete neighbor");
        graph.remove(3);
        require(graph.shortestPaths(4).costTo(5) == 1.0, "leaf removal did not reindex remaining nodes");
        graph.remove(5);
        require(neighbors.isEmpty() && !neighbors.contains(5L)
                && graph.shortestPaths(4).costTo(4) == 0.0, "isolated node lost its route");
        var duplicateEdges = new GraphSnapshot<>(UUID.randomUUID(), List.of(
                new GraphSnapshot.Entry<>(new Sample(10), new long[]{ 12, 11, 12, 11 }, Map.of()),
                new GraphSnapshot.Entry<>(new Sample(11), new long[]{ 10, 10 }, Map.of()),
                new GraphSnapshot.Entry<>(new Sample(12), new long[]{ 10 }, Map.of())));
        graph.apply(true, List.of(), List.of(duplicateEdges));
        require(graph.node(10).orElseThrow().getConnectedNodes().size() == 2
                && graph.node(11).orElseThrow().getConnectedNodes().size() == 1, "snapshot kept duplicate edges");
    }

    private static void recordedNodes(NetworkDefinition<Sample> definition) {
        var graph = new NetworkGraph<>(definition);
        graph.connectPath(List.of(new Sample(7), new Sample(4), new Sample(2), new Sample(3)), node -> Map.of());
        graph.connectPath(List.of(new Sample(8), new Sample(9)), node -> Map.of());
        graph.setRecord(8, LABEL, new Label("outside", "west"));
        graph.setRecord(2, LABEL, new Label("second", "west"));
        graph.setRecord(7, LABEL, new Label("first", "west"));
        var scope = graph.component(7).id();
        var entries = graph.nodesWithRecord(scope, LABEL);
        require(entries.stream().map(Sample::getPos).toList().equals(List.of(7L, 2L)), "sparse records lost component order");
        graph.setRecord(9, LABEL, new Label("outside2", "west"));
        require(entries.equals(graph.nodesWithRecord(scope, LABEL)), "dense records changed selection");
        for (Sample entry : entries) graph.setRecord(entry.getPos(), LABEL, null);
        require(graph.nodesWithRecord(scope, LABEL).isEmpty(), "removing records while visiting left stale entries");
    }

    private static void alternateRoutes(NetworkDefinition<Sample> definition) {
        NetworkGraph<Sample> graph = new NetworkGraph<>(definition);
        Sample start = new Sample(0);
        Sample a = new Sample(1);
        Sample b = new Sample(2);
        Sample end = new Sample(3);
        graph.connectPath(List.of(start, a, end), node -> Map.of());
        GraphChange change = graph.connectPath(List.of(start, b, a, b, a, end), node -> Map.of());
        require(change.addedDistance() == 3.0, "only new undirected edges count toward distance");
        // A is expanded before B, but B then provides a cheaper path to A.
        var path = graph.findPath(0, 3, (from, to) -> from.getPos() == 0 && to.getPos() == 1
                ? 3
                : to.getPos() == 3 ? 4 : 1,
                (from, to) -> from.getPos() == 2 ? 4 : 0);
        require(path.size() == 4 && path.get(1).getPos() == 2, "admissible inconsistent heuristic reopens A");
        var disconnected = new GraphSnapshot<>(graph.component(0).id(), List.of(
                new GraphSnapshot.Entry<>(start, new long[0], Map.of()),
                new GraphSnapshot.Entry<>(end, new long[0], Map.of())));
        expectFailure(() -> graph.apply(true, List.of(), List.of(disconnected)));
        require(graph.size() == 4, "disconnected snapshot rejected before replacement");
        var oneWay = new GraphSnapshot<>(graph.component(0).id(), List.of(
                new GraphSnapshot.Entry<>(start, new long[]{ 3 }, Map.of()),
                new GraphSnapshot.Entry<>(end, new long[0], Map.of())));
        expectFailure(() -> graph.apply(true, List.of(), List.of(oneWay)));
        require(graph.shortestPaths(0).pathTo(3).size() == 3, "one-sided snapshot changed live routes");
    }

    private static void roadJunctions(NetworkDefinition<Sample> definition) {
        var graph = new NetworkGraph<>(definition);
        // A ring with two three-way forks, a dead end, and a second route between the forks.
        for (long[] path : List.of(new long[]{ 0, 1, 2, 3, 4, 5, 0 }, new long[]{ 1, 6, 7, 4 }, new long[]{ 3, 8, 9 })) {
            graph.connectPath(Arrays.stream(path).mapToObj(Sample::new).toList(), node -> Map.of());
        }
        NetworkGraph.EdgeCost<Sample> weight = (from, to) -> {
            if (from.getPos() == 1 && to.getPos() == 2) return 50;
            if (to.getPos() == 7) return 0;
            return from.getPos() == 8 ? Double.POSITIVE_INFINITY : 1;
        };
        for (long start = 0; start < 10; start++) {
            var routes = graph.shortestPaths(start, node -> true, weight);
            for (long end = 0; end < 10; end++) {
                var expected = graph.findPath(start, end, weight);
                var actual = routes.pathTo(end);
                require(actual.isEmpty() == expected.isEmpty(), "junction traversal changed reachability");
                if (expected.isEmpty()) continue;
                require(actual.get(0).getPos() == start && actual.get(actual.size() - 1).getPos() == end,
                        "junction traversal lost an endpoint");
                double cost = routeCost(expected, weight);
                require(routes.costTo(end) == cost && routeCost(actual, weight) == cost,
                        "junction traversal changed intermediate route cost");
            }
        }
        var blocked = graph.shortestPaths(3, node -> node.getPos() != 8, (a, b) -> 1);
        require(blocked.costTo(8) == 1 && blocked.pathTo(9).isEmpty(), "walked past a blocked road node");
    }

    private static double routeCost(List<Sample> route, NetworkGraph.EdgeCost<Sample> weight) {
        double cost = 0;
        for (int i = 1; i < route.size(); i++) {
            Sample from = route.get(i - 1);
            Sample to = route.get(i);
            require(from.getConnectedNodes().contains(to.getPos()), "route skipped an intermediate node");
            cost += weight.cost(from, to);
        }
        return cost;
    }

    private record Label(String sign, String group) {}

    private static final RecordType.Index<Label, String> SIGN = new RecordType.Index<>("sign", true, Label::sign);
    private static final RecordType.Index<Label, String> GROUP = new RecordType.Index<>("group", false, Label::group);
    private static final RecordType<Label> LABEL = new RecordType<>(
            "test:label",
            new RecordType.Codec<>() {
                public byte[] encode(Label value) {
                    return (value.sign() + ":" + value.group()).getBytes(StandardCharsets.UTF_8);
                }

                public Label decode(byte[] bytes) {
                    String[] fields = new String(bytes, StandardCharsets.UTF_8).split(":");
                    return new Label(fields[0], fields[1]);
                }
            },
            true,
            true,
            true,
            SIGN,
            GROUP);

    public static void main(String[] args) throws ReflectiveOperationException {
        NetworkDefinition<Sample> definition = new NetworkDefinition<>("test:paths", node -> true);
        packedComponents(definition);
        denseComponents(definition);
        alternateRoutes(definition);
        roadJunctions(definition);
        NetworkGraph<Sample> detached = new NetworkGraph<>(definition);
        List<GraphChange> observed = new ArrayList<>();
        Consumer<GraphChange> listener = change -> { throw new AssertionError("removed listener fired"); };
        detached.onChange(listener);
        detached.onChange(observed::add);
        detached.removeListener(listener);
        detached.connectPath(List.of(new Sample(1)), node -> Map.of());
        require(observed.size() == 1, "detaching a listener removed an unrelated observer");
        definition.register(LABEL, node -> true);
        recordedNodes(definition);
        spatialBoundaries(definition);
        stagedLoops(definition);
        componentMutations(definition);
        replicaRecovery(definition);
        lazyRecords();
        RecordType<Label> local = definition.register(new RecordType<>("test:local", LABEL.codec(), true, false, false), node -> true);
        RecordType<Label> transientValue = definition.register(
                new RecordType<>("test:transient", LABEL.codec(), false, true, false), node -> true);
        partialDeltas(definition, local, false);
        partialDeltas(definition, local, true);
        NetworkGraph<Sample> server = new NetworkGraph<>(definition);
        long a = PackedPosition.of(-1, -1, -1);
        long b = PackedPosition.of(0, -1, -1);
        long c = PackedPosition.of(1, -1, -1);
        NetworkGraph<Sample> branch = new NetworkGraph<>(definition);
        branch.connectPath(List.of(new Sample(a), new Sample(b), new Sample(c)), node -> Map.of());
        Label linked = new Label("linked", "north");
        branch.setRecord(b, LABEL, linked);
        require(!branch.removeBranch(b, pos -> branch.records().get(pos, LABEL).isEmpty()).changed(),
                "protected starting node leaves branch intact");
        require(branch.findPath(a, c).size() == 3, "protected start preserves connections");
        require(branch.removeBranch(a, pos -> branch.records().get(pos, LABEL).isEmpty()).changed(),
                "unprotected branch removed");
        require(branch.node(a).isEmpty() && branch.findPath(b, c).size() == 2,
                "branch deletion stops before protected node and preserves path beyond it");
        require(branch.records().get(b, LABEL).orElseThrow().equals(linked)
                && branch.records().indexed(LABEL, SIGN, "linked").contains(b),
                "protected node retains metadata and sign index");
        require(a == -1L, "packed negative position");
        unchangedPaths(definition, a, b);
        server.connectPath(List.of(new Sample(a), new Sample(b), new Sample(c)), node -> Map.of());
        require(server.findPath(a, c).size() == 3, "route through minus-one position");
        require(server.nearest(a, 0.1, node -> true).orElseThrow().getPos() == a, "spatial lookup");
        server.setRecord(a, LABEL, new Label("home", "north"));
        server.setRecord(c, LABEL, new Label("end", "north"));
        require(server.records().indexed(LABEL, GROUP, "north").size() == 2, "group index");
        expectFailure(() -> server.setRecord(c, LABEL, new Label("home", "south")));
        require(server.records().indexed(LABEL, GROUP, "north").size() == 2, "failed update retained indexes");
        server.setRecords(LABEL, Map.of(a, new Label("end", "north"), c, new Label("home", "north")));
        require(server.records().indexed(LABEL, SIGN, "home").contains(c), "atomic unique-key swap");
        server.setRecords(LABEL, Map.of(a, new Label("home", "north"), c, new Label("end", "north")));
        expectFailure(
                () -> server.setRecords(LABEL, Map.of(a, new Label("same", "north"), c, new Label("same", "south"))));
        require(server.records().indexed(LABEL, GROUP, "north").size() == 2, "failed batch retained records");
        server.setRecord(a, local, new Label("secret", "local"));
        server.setRecord(a, transientValue, new Label("visible", "temporary"));
        var saved = server.snapshot(server.component(a).id(), false);
        var sent = server.snapshot(server.component(a).id(), true);
        require(
                saved.nodes().stream().anyMatch(entry -> entry.records().containsKey(local)),
                "persistent record saved");
        require(
                saved.nodes().stream().noneMatch(entry -> entry.records().containsKey(transientValue)),
                "transient record omitted from disk");
        require(
                sent.nodes().stream().noneMatch(entry -> entry.records().containsKey(local)),
                "private record omitted from sync");
        require(
                sent.nodes().stream().anyMatch(entry -> entry.records().containsKey(transientValue)),
                "synced transient record included");
        GraphSnapshot<Sample> snapshot = server.snapshot(server.component(a).id(), true);
        NetworkGraph<Sample> client = new NetworkGraph<>(definition);
        GraphReplica<Sample> replica = new GraphReplica<>(client);
        var parts = GraphReplica.split(GraphReplica.Mode.SNAPSHOT, List.of(snapshot), List.of(), 1);
        require(replica.accept(parts.get(0)).isEmpty() && client.size() == 0, "no partial snapshot exposed");
        replica.accept(parts.get(1));
        replica.accept(parts.get(2));
        require(replica.ready() && client.findPath(a, c).size() == 3, "multipart replica");
        require(client.records().indexed(LABEL, GROUP, "north").size() == 2, "replica indexes");
        metadataReplication(definition, local, a, b, c);
        client.remove(b);
        client.apply(true, List.of(), List.of(snapshot));
        require(client.findPath(a, c).size() == 3, "reusable detached snapshot");
        server.remove(b);
        List<GraphSnapshot<Sample>> split = server.components().stream()
                .map(component -> server.snapshot(component.id(), true))
                .toList();
        client.apply(true, List.of(), split);
        require(
                client.size() == 2
                        && client.components().size() == 2
                        && client.findPath(a, c).isEmpty(),
                "split components");
        var invalid = new GraphSnapshot<>(
                UUID.randomUUID(),
                List.of(new GraphSnapshot.Entry<>(
                        new Sample(123), new long[0], Map.of(LABEL, new Label("home", "other")))));
        expectFailure(() -> client.apply(false, List.of(), List.of(invalid)));
        require(client.size() == 2 && client.node(123).isEmpty(), "invalid update atomicity");
        EditSession<Sample> edit = new EditSession<>(Sample::getPos);
        edit.add(new Sample(a));
        edit.setRecord(a, LABEL, new Label("preview", "temporary"));
        UUID request = UUID.randomUUID();
        edit.submitted(request);
        require(edit.pending() && !edit.active() && edit.samples().size() == 1, "pending preview");
        edit.acknowledge(UUID.randomUUID(), true);
        require(edit.pending(), "unrelated acknowledgement ignored");
        edit.acknowledge(request, false);
        require(edit.active() && edit.samples().size() == 1, "rejection keeps the proposal editable");
        UUID retry = UUID.randomUUID();
        edit.submitted(retry);
        edit.acknowledge(request, true);
        require(edit.pending(), "late acknowledgement cannot clear a retry");
        edit.acknowledge(retry, true);
        require(!edit.pending() && edit.samples().isEmpty(), "acknowledgement clears proposal");
        require(client.records().indexed(LABEL, SIGN, "preview").isEmpty(), "temporary records isolated");
        NetworkGraph<Sample> rollback = new NetworkGraph<>(definition);
        rollback.connectPath(List.of(new Sample(a), new Sample(b)), node -> Map.of());
        UUID originalId = rollback.component(a).id();
        expectFailure(() -> rollback.connectPath(List.of(new Sample(b), new Sample(c)), node -> {
            throw new IllegalArgumentException("initializer rejected");
        }));
        require(
                rollback.size() == 2 && rollback.component(originalId).isPresent(),
                "initializer rollback preserved component");
        require(
                rollback.findPath(a, b).size() == 2 && rollback.node(c).isEmpty(),
                "initializer rollback preserved edges");
        expectFailure(() -> rollback.connectPath(
                List.of(new Sample(b), new Sample(c)),
                node -> (Sample) node.detached(),
                node -> Map.of(),
                List.of(new RecordUpdate<>(LABEL, Map.of(PackedPosition.of(99, 0, 99), new Label("missing", "x"))))));
        require(
                rollback.size() == 2
                        && rollback.node(c).isEmpty()
                        && rollback.findPath(a, b).size() == 2,
                "missing record update rolled back topology atomically");
        rollback.connectPath(List.of(new Sample(c)), node -> Map.of());
        GraphChange merged = rollback.connectPath(List.of(new Sample(b), new Sample(c)), node -> Map.of());
        require(
                rollback.components().size() == 1 && merged.removedScopeIds().size() == 1,
                "merge retires old component");
        NetworkGraph<Sample> unrelated = new NetworkGraph<>(definition);
        require(unrelated.records().indexed(LABEL, GROUP, "north").isEmpty(), "graph indexes isolated");
        customRoutingAndStates(definition);
        client.clear();
        require(client.records().indexed(LABEL, GROUP, "north").isEmpty(), "clear removes indexes");
        System.out.println(
                "NetworkTest passed: spatial lookup, routes, custom edge costs, component states, record indexes, atomic replica updates, split, snapshot reuse, edit reconciliation");
    }

    private static void customRoutingAndStates(NetworkDefinition<Sample> definition) {
        NetworkGraph<Sample> graph = new NetworkGraph<>(definition);
        long start = PackedPosition.of(0, 64, 0);
        long direct = PackedPosition.of(10, 64, 0);
        long detourA = PackedPosition.of(0, 64, 20);
        long detourB = PackedPosition.of(10, 64, 20);
        graph.connectPath(List.of(new Sample(start), new Sample(direct)), node -> Map.of());
        graph.connectPath(
                List.of(new Sample(start), new Sample(detourA), new Sample(detourB), new Sample(direct)),
                node -> Map.of());
        // Default Euclidean route picks the 2-node direct edge.
        require(graph.findPath(start, direct).size() == 2, "default route picks direct edge");
        // Directed / weighted edge cost: block start -> direct, allow detour.
        List<Sample> oneWay = graph.findPath(
                start, direct, (from, to) -> from.getPos() == start && to.getPos() == direct
                        ? Double.POSITIVE_INFINITY
                        : 1.0);
        require(oneWay.size() == 4 && oneWay.get(1).getPos() == detourA, "blocked edge forces detour");
        require(
                graph.findPath(
                        direct,
                        start,
                        (from, to) -> from.getPos() == start && to.getPos() == direct
                                ? Double.POSITIVE_INFINITY
                                : 1.0)
                        .size() == 2,
                "reverse direction remains open");
        // Weighted cost smaller than Euclidean distance (e.g. high-speed conduit).
        List<Sample> weighted = graph.findPath(
                start, direct, (from, to) -> (from.getPos() == start && to.getPos() == direct) ? 50.0 : 0.5);
        require(weighted.size() == 4, "weighted Dijkstra prefers lower-cost longer Euclidean route");

        var routes = graph.shortestPaths(start, node -> true,
                (from, to) -> (from.getPos() == start && to.getPos() == direct) ? 50.0 : 0.5);
        require(routes.pathTo(direct).equals(weighted) && routes.costTo(direct) == 1.5,
                "single-source routing shares weighted search and predecessor selection");
        var terminal = graph.shortestPaths(start, node -> node.getPos() != direct && node.getPos() != detourA,
                (from, to) -> 1.0);
        require(terminal.pathTo(direct).size() == 2 && terminal.pathTo(detourA).size() == 2,
                "non-traversable nodes can be reached as endpoints");
        require(terminal.pathTo(detourB).isEmpty() && Double.isInfinite(terminal.costTo(detourB)),
                "non-traversable endpoints cannot be expanded");
        require(terminal.pathTo(start).size() == 1 && terminal.costTo(start) == 0,
                "single-source route includes its origin");

        long isolated = PackedPosition.of(100, 64, 100);
        List<GraphSnapshot.Entry<Sample>> raw = new ArrayList<>(graph.snapshot(graph.component(start).id(), false).nodes());
        raw.add(new GraphSnapshot.Entry<>(new Sample(isolated), new long[0], Map.of()));
        var reconstructed = graph.reconstructComponents(raw);
        require(reconstructed.size() == 2 && reconstructed.stream()
                .anyMatch(snapshot -> snapshot.id().equals(graph.component(start).id()) && snapshot.nodes().size() == 4),
                "raw reconstruction reuses canonical component identity");
        NetworkGraph<Sample> imported = new NetworkGraph<>(definition);
        imported.apply(true, List.of(), reconstructed);
        require(imported.findPath(start, direct).size() == 2
                && imported.component(isolated).id().equals(NetworkGraph.canonicalComponentId(definition.id(), List.of(isolated))),
                "raw reconstruction preserves adjacency and isolated components");

        List<UUID> updated = new ArrayList<>();
        List<UUID> removed = new ArrayList<>();
        ComponentStates<Sample, int[]> states = new ComponentStates<>(
                graph,
                component -> new int[]{ component.nodes().size() },
                (component, state) -> {
                    state[0] = component.nodes().size();
                    updated.add(component.id());
                },
                (id, state) -> removed.add(id));
        UUID initialId = graph.component(start).id();
        int[] sim = states.getOrCreate(initialId).orElseThrow();
        require(sim[0] == 4 && states.size() == 1, "component state created lazily");
        long extra = PackedPosition.of(20, 64, 0);
        graph.connectPath(List.of(new Sample(direct), new Sample(extra)), node -> Map.of());
        require(
                updated.contains(initialId) && sim[0] == 5,
                "in-place topology growth notifies existing runtime state");
        graph.clear();
        require(states.size() == 0 && removed.contains(initialId), "clear evicts runtime component state");
    }

    private static void spatialBoundaries(NetworkDefinition<Sample> definition) {
        NetworkGraph<Sample> graph = new NetworkGraph<>(definition);
        List<Sample> samples = new ArrayList<>();
        for (int x : new int[]{ -33, -17, -16, -1, 0, 1, 15, 16, 17, 33 }) {
            for (int z : new int[]{ -33, -17, -16, -1, 0, 1, 15, 16, 17, 33 }) {
                for (int y = 63; y <= 65; y++) {
                    samples.add(new Sample(PackedPosition.of(x, y, z)));
                }
            }
        }
        graph.connectPath(samples, node -> Map.of());
        for (int x : new int[]{ -17, -16, -1, 0, 15, 16, 17 }) {
            for (int z : new int[]{ -17, -16, -1, 0, 15, 16, 17 }) {
                long origin = PackedPosition.of(x, 64, z);
                for (double radius : new double[]{ 0, 0.5, 1, 1.5, 15.9, 16, 16.1, 32 }) {
                    Set<Long> expected = new HashSet<>();
                    double nearest = Double.POSITIVE_INFINITY;
                    for (Sample sample : samples) {
                        double distance = PackedPosition.distanceSquared(origin, sample.getPos());
                        if (distance <= radius * radius) {
                            expected.add(sample.getPos());
                            if (PackedPosition.y(sample.getPos()) == 64) {
                                nearest = Math.min(nearest, distance);
                            }
                        }
                    }
                    Set<Long> actual = new HashSet<>();
                    graph.nearby(origin, radius).forEach(node -> actual.add(node.getPos()));
                    require(actual.equals(expected), "nearby differs from brute force at " + x + "/" + z + "/" + radius);
                    var closest = graph.nearest(origin, radius, node -> PackedPosition.y(node.getPos()) == 64);
                    require(closest.isPresent() == Double.isFinite(nearest), "nearest availability changed");
                    if (closest.isPresent()) {
                        require(PackedPosition.distanceSquared(origin, closest.get().getPos()) == nearest,
                                "nearest differs from brute force");
                    }
                }
            }
        }
        long origin = PackedPosition.of(0, 64, 0);
        EditSession<Sample> edit = new EditSession<>(Sample::getPos);
        edit.add(new Sample(origin));
        for (double invalid : new double[]{ -1, Double.NaN, Double.POSITIVE_INFINITY }) {
            require(graph.nearest(origin, invalid).isEmpty() && graph.nearby(origin, invalid).isEmpty()
                    && edit.nearest(origin, invalid).isEmpty(),
                    "invalid radius returned candidates");
        }
        require(graph.nearby(origin, Double.MAX_VALUE).size() == samples.size()
                && graph.nearest(origin, Double.MAX_VALUE).orElseThrow().getPos() == origin,
                "huge radius searched existing chunks without expanding the integer range");
        require(graph.anyMatchInChunkRange(-1, -1, -1, -1,
                node -> PackedPosition.y(node.getPos()) == 65),
                "XZ query missed a node at another height in the requested chunk");
        require(!graph.anyMatchInChunkRange(Integer.MIN_VALUE, -10, Integer.MIN_VALUE, Integer.MAX_VALUE,
                node -> true),
                "sparse XZ query considered a chunk outside the requested range");
        require(graph.anyMatchInChunkRange(Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE,
                node -> true),
                "full integer XZ range missed existing chunks");
        require(!graph.anyMatchInChunkRange(1, 0, -1, 1, node -> true), "inverted XZ range matched a node");

        int[] filters = { 0 };
        graph.nearest(PackedPosition.of(0, 64, 0), 0, node -> {
            filters[0]++;
            return true;
        });
        require(filters[0] == 1, "out-of-range candidates should not run the filter");
        require(graph.nearest(PackedPosition.of(0, 64, 0), 0, node -> false).isEmpty(), "zero-radius filter honored");
        for (int[] pair : new int[][]{ { 6, 10, 8, 2 }, { -17, -15, -16, 1 } }) {
            NetworkGraph<Sample> tied = new NetworkGraph<>(definition);
            tied.connectPath(List.of(new Sample(PackedPosition.of(pair[0], 64, 0)), new Sample(PackedPosition.of(pair[1], 64, 0))),
                    node -> Map.of());
            require(tied.nearest(PackedPosition.of(pair[2], 64, 0), pair[3]).orElseThrow().getPos() == PackedPosition.of(pair[1], 64, 0),
                    "equal-distance visitation order changed");
        }
    }

    private static void componentMutations(NetworkDefinition<Sample> definition) {
        NetworkGraph<Sample> graph = new NetworkGraph<>(definition);
        long a = PackedPosition.of(0, 64, 0);
        long b = PackedPosition.of(1, 64, 0);
        long c = PackedPosition.of(2, 64, 0);
        long d = PackedPosition.of(3, 64, 0);
        graph.connectPath(List.of(new Sample(a), new Sample(b), new Sample(c)), node -> Map.of());
        UUID original = graph.component(a).id();
        GraphChange unchangedId = graph.remove(c);
        require(unchangedId.removedScopeIds().isEmpty() && unchangedId.updatedScopeIds().equals(Set.of(original)),
                "noncanonical leaf retained the scope ID");
        require(graph.component(a) == graph.component(b) && graph.component(a).nodes().size() == 2,
                "leaf removal retained remaining component members");
        GraphChange newId = graph.remove(a);
        UUID survivor = graph.component(b).id();
        require(newId.removedScopeIds().equals(Set.of(original)) && newId.updatedScopeIds().equals(Set.of(survivor)),
                "canonical leaf removal retired the former scope ID");
        graph.connectPath(List.of(new Sample(d)), node -> Map.of());
        UUID separate = graph.component(d).id();
        GraphChange merge = graph.connectPath(List.of(new Sample(b), new Sample(c), new Sample(d)), node -> Map.of());
        require(merge.removedScopeIds().equals(Set.of(separate)) && merge.updatedScopeIds().equals(Set.of(survivor)),
                "path extension and merge retain the canonical scope ID");
        require(graph.component(d) == graph.component(b) && graph.findPath(b, d).size() == 3,
                "merged memberships and route agree");

        List<GraphChange> published = new ArrayList<>();
        graph.onChange(published::add);
        GraphChange deletion = graph.apply(false, List.of(separate), List.of(new GraphSnapshot<>(survivor, List.of())));
        require(graph.size() == 0 && deletion.removedScopeIds().equals(Set.of(survivor))
                && published.equals(List.of(deletion)),
                "empty replacement published only the present component's deletion");
        require(graph.apply(false, List.of(separate), List.of()) == GraphChange.noop(),
                "deleting an absent component was a no-op");
    }

    private static void replicaRecovery(NetworkDefinition<Sample> definition) {
        NetworkGraph<Sample> graph = new NetworkGraph<>(definition);
        GraphReplica<Sample> replica = new GraphReplica<>(graph);
        var delta = GraphReplica.<Sample>split(GraphReplica.Mode.DELTA, List.of(), List.of(), 1).get(0);
        expectFailure(() -> replica.accept(delta));

        UUID id = UUID.randomUUID();
        UUID tx = UUID.randomUUID();
        long position = PackedPosition.of(1, 64, 0);
        var node = new GraphSnapshot.Entry<>(new Sample(position), new long[0], Map.of());
        var invalid = new GraphSnapshot.Entry<>(new Sample(position + 1), new long[]{ position }, Map.of());
        var first = new GraphReplica.Part<>(GraphReplica.Mode.SNAPSHOT, tx, 0, 2,
                List.of(new GraphSnapshot<>(id, List.of(node))), List.of());
        var last = new GraphReplica.Part<>(GraphReplica.Mode.SNAPSHOT, tx, 1, 2,
                List.of(new GraphSnapshot<>(id, List.of(invalid))), List.of());
        require(replica.accept(first).isEmpty(), "snapshot exposed its first part");
        expectFailure(() -> replica.accept(last));
        require(!replica.ready() && graph.size() == 0, "malformed snapshot was applied");
        expectFailure(() -> replica.accept(last));
        replica.accept(first);
        var corrected = new GraphReplica.Part<>(GraphReplica.Mode.SNAPSHOT, tx, 1, 2,
                List.<GraphSnapshot<Sample>>of(), List.of());
        require(replica.accept(corrected).isPresent() && replica.ready() && graph.size() == 1,
                "fresh transaction recovered after finalization failure");
        var empty = GraphReplica.split(GraphReplica.Mode.DELTA,
                List.of(new GraphSnapshot<Sample>(id, List.of())), List.of(), 1).get(0);
        require(replica.accept(empty).orElseThrow().removedScopeIds().equals(Set.of(id)),
                "replication retained empty replacement");
    }

    private static void partialDeltas(NetworkDefinition<Sample> definition, RecordType<Label> local, boolean extraRoad) {
        var graph = new NetworkGraph<>(definition);
        graph.connectPath(List.of(new Sample(1), new Sample(2)), node -> Map.of());
        graph.connectPath(List.of(new Sample(3), new Sample(4)), node -> Map.of());
        graph.setRecord(1, LABEL, new Label("west", "town"));
        graph.setRecord(3, LABEL, new Label("east", "town"));
        var privateLabel = new Label("local", "town");
        graph.setRecord(2, local, privateLabel);
        if (extraRoad) graph.connectPath(List.of(new Sample(7), new Sample(8), new Sample(9)), node -> Map.of());
        var retained = graph.component(1);
        var unchanged = graph.node(1).orElseThrow();
        UUID id = graph.component(3).id();
        var overlap = new GraphSnapshot<>(id, List.of(new GraphSnapshot.Entry<>(new Sample(1), new long[0], Map.of())));
        expectFailure(() -> graph.apply(false, List.of(), List.of(overlap)));
        var conflict = new GraphSnapshot<>(id, List.of(
                new GraphSnapshot.Entry<>(new Sample(5), new long[0], Map.of(LABEL, new Label("west", "town")))));
        expectFailure(() -> graph.apply(false, List.of(), List.of(conflict)));
        require(graph.size() == (extraRoad ? 7 : 4) && graph.node(3).isPresent(), "invalid partial delta removed existing nodes");
        var replacement = new GraphSnapshot<>(id, List.of(
                new GraphSnapshot.Entry<>(new Sample(5), new long[0], Map.of(LABEL, new Label("east", "town")))));
        var change = graph.apply(false, List.of(), List.of(replacement));
        require(change.updatedScopeIds().equals(Set.of(id)) && change.removedScopeIds().isEmpty(), "reported untouched components");
        require(graph.component(1) == retained && graph.findPath(1, 2).size() == 2 && graph.nearby(1, 0).equals(List.of(unchanged)),
                "lost retained component, edge or chunk");
        require(graph.records().get(2, local).orElseThrow().equals(privateLabel)
                && graph.records().indexed(LABEL, SIGN, "west").contains(1L)
                && graph.records().indexed(LABEL, GROUP, "town").size() == 2, "lost retained records");
        require(graph.node(1).orElseThrow() == unchanged && graph.size() == (extraRoad ? 6 : 3) && graph.node(3).isEmpty(),
                "partial delta affected unrelated components");
        require(graph.records().indexed(LABEL, SIGN, "east").contains(5L) && graph.nearby(5, 0).size() == 1,
                "partial delta left stale indexes");
    }

    private static void lazyRecords() throws ReflectiveOperationException {
        RecordStore store = new RecordStore();
        require(store.get(0, LABEL).isEmpty() && store.keys(LABEL, SIGN).isEmpty()
                && store.indexed(LABEL, GROUP, "missing").isEmpty() && !store.remove(0, LABEL)
                && !store.set(0, LABEL, null),
                "reads and removals against absent columns returned empty");
        var columns = RecordStore.class.getDeclaredField("columns");
        columns.setAccessible(true);
        require(((Map<?, ?>) columns.get(store)).isEmpty(), "an absent-column access allocated a column");
        expectFailure(() -> store.keys(LABEL, new RecordType.Index<>("foreign", false, Label::group)));
        store.set(0, LABEL, new Label("here", "west"));
        require(store.keys(LABEL, SIGN).equals(Set.of("here"))
                && store.snapshot(0, true).equals(Map.of(LABEL, new Label("here", "west"))),
                "first stored value populated the column and indexes");
    }

    private static void stagedLoops(NetworkDefinition<Sample> definition) {
        NetworkGraph<Sample> graph = new NetworkGraph<>(definition);
        long a = PackedPosition.of(0, 64, 0);
        long b = PackedPosition.of(1, 64, 0);
        long c = PackedPosition.of(1, 64, 1);
        long d = PackedPosition.of(0, 64, 1);
        graph.connectPath(List.of(new Sample(a), new Sample(b), new Sample(c), new Sample(a), new Sample(d)),
                node -> node.detached(), node -> Map.of(), List.of(new RecordUpdate<>(LABEL, Map.of(d, new Label("loop", "new")))));
        require(graph.size() == 4 && graph.components().size() == 1, "new-node revisits form one component");
        require(graph.node(a).orElseThrow().getConnectedNodes().size() == 3, "loop and branch edges survive capture");
        require(graph.records().get(d, LABEL).orElseThrow().sign().equals("loop"), "new-node records survive capture");
        long e = PackedPosition.of(2, 64, 1);
        expectFailure(() -> graph.connectPath(List.of(new Sample(d), new Sample(e), new Sample(d)),
                node -> node.detached(), node -> Map.of(), List.of(new RecordUpdate<>(LABEL, Map.of(e, new Label("loop", "conflict"))))));
        require(graph.node(e).isEmpty() && graph.size() == 4 && graph.components().size() == 1,
                "failed revisited path restores prior component");
    }

    private static void packedComponents(NetworkDefinition<Sample> definition) {
        List<GraphSnapshot<Sample>> snapshots = new ArrayList<>();
        for (int i = 0; i < 600; i++) {
            long a = PackedPosition.of(i * 4, 64, 0);
            long b = PackedPosition.of(i * 4 + 1, 64, 0);
            snapshots.add(new GraphSnapshot<>(new UUID(0, i), List.of(
                    new GraphSnapshot.Entry<>(new Sample(a), new long[]{ b }, Map.of()),
                    new GraphSnapshot.Entry<>(new Sample(b), new long[]{ a }, Map.of()))));
        }
        var packed = GraphReplica.split(GraphReplica.Mode.SNAPSHOT, snapshots, List.of(), 1200);
        require(packed.size() == 1 && packed.get(0).components().size() == 600, "small components share a part");
        var parts = GraphReplica.split(GraphReplica.Mode.SNAPSHOT, snapshots, List.of(), 7);
        require(parts.size() == 172, "parts fill across component boundaries");
        NetworkGraph<Sample> copy = new NetworkGraph<>(definition);
        GraphReplica<Sample> replica = new GraphReplica<>(copy);
        for (int i = 0; i < parts.size(); i++) {
            var part = parts.get(i);
            require(part.components().stream().mapToInt(component -> component.nodes().size()).sum() <= 7,
                    "packed part exceeded node budget");
            replica.accept(part);
            require(copy.size() == (i == parts.size() - 1 ? 1200 : 0), "packed updates publish atomically");
        }
        require(copy.components().size() == 600, "split component slices rejoin without merging separate components");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void unchangedPaths(NetworkDefinition<Sample> definition, long a, long b) {
        NetworkGraph<Sample> graph = new NetworkGraph<>(definition);
        List<Sample> path = List.of(new Sample(a), new Sample(b));
        graph.connectPath(path, node -> Map.of());
        var component = graph.component(a);
        List<GraphChange> notifications = new ArrayList<>();
        graph.onChange(notifications::add);
        require(!graph.connectPath(path, node -> {
            throw new AssertionError("existing node initialized");
        }).changed(),
                "identical path is a no-op");
        require(notifications.isEmpty() && graph.component(a) == component, "no-op preserves component and publication");
        Label value = new Label("batched", "north");
        GraphChange metadata = graph.connectPath(path, Sample::detached, node -> Map.of(),
                List.of(new RecordUpdate<>(LABEL, Map.of(a, value))));
        require(metadata.kind() == GraphChange.Kind.METADATA && metadata.recordPositions().equals(Set.of(a)),
                "existing path with changed records publishes only metadata");
        require(graph.component(a) == component && notifications.size() == 1, "metadata batch retains component");
        require(!graph.connectPath(path, Sample::detached, node -> Map.of(),
                List.of(new RecordUpdate<>(LABEL, Map.of(a, value)))).changed(), "identical record batch is a no-op");
        require(notifications.size() == 1, "record no-op does not notify listeners");
    }

    private static void metadataReplication(NetworkDefinition<Sample> definition, RecordType<Label> local, long a, long b, long c) {
        var positions = new HashSet<>(List.of(a, b, c));
        var snapshot = GraphChange.metadata(Set.of(UUID.randomUUID()), positions);
        positions.clear();
        require(snapshot.recordPositions().equals(Set.of(a, b, c)), "metadata retained mutable positions");
        try {
            snapshot.recordPositions().remove(b);
            throw new AssertionError("metadata snapshot was mutable");
        } catch (UnsupportedOperationException expected) {
        }
        NetworkGraph<Sample> source = new NetworkGraph<>(definition);
        source.connectPath(List.of(new Sample(a), new Sample(b), new Sample(c)), node -> Map.of());
        source.setRecords(LABEL, Map.of(a, new Label("home", "north"), c, new Label("end", "north")));
        var id = source.component(a).id();
        NetworkGraph<Sample> copy = new NetworkGraph<>(definition);
        GraphReplica<Sample> replica = new GraphReplica<>(copy);
        var initial = GraphReplica.split(GraphReplica.Mode.SNAPSHOT, List.of(source.snapshot(id, true)), List.of(), 3);
        replica.accept(initial.get(0));
        var component = copy.component(a);
        var node = copy.node(a).orElseThrow();
        Label secret = new Label("local", "private");
        copy.setRecord(a, local, secret);
        GraphChange edit = source.setRecords(LABEL, Map.of(a, new Label("end", "north"), c, new Label("home", "north")));
        var rows = source.recordSnapshots(edit.recordPositions()).get(0);
        require(rows.nodes().size() == 2 && rows.nodes().stream().allMatch(entry -> entry.connections().length == 0),
                "metadata sends changed rows without topology");
        var parts = GraphReplica.split(GraphReplica.Mode.METADATA, List.of(rows), List.of(), 1);
        require(replica.accept(parts.get(0)).isEmpty() && copy.records().indexed(LABEL, SIGN, "home").contains(a),
                "multipart metadata is not visible before completion");
        var applied = replica.accept(parts.get(1)).orElseThrow();
        require(applied.kind() == GraphChange.Kind.METADATA && copy.records().indexed(LABEL, SIGN, "home").contains(c),
                "metadata supports atomic unique-index swap");
        require(copy.node(a).orElseThrow() == node && copy.component(a) == component && copy.findPath(a, c).size() == 3,
                "metadata preserves node and component identity and routes");
        require(copy.records().get(a, local).orElseThrow().equals(secret), "metadata preserves client-local records");
        require(!copy.applyMetadata(List.of(rows)).changed(), "identical replicated records are a no-op");
        var duplicateKey = new GraphSnapshot<>(id, List.of(new GraphSnapshot.Entry<>(new Sample(b), new long[0],
                Map.of(LABEL, new Label("end", "conflict")))));
        expectFailure(() -> copy.applyMetadata(List.of(duplicateKey)));
        expectFailure(() -> copy.applyMetadata(List.of(rows, rows)));
        expectFailure(() -> copy.applyMetadata(List.of(new GraphSnapshot<>(id, List.of(
                new GraphSnapshot.Entry<>(new Sample(a), new long[]{ b }, Map.of()))))));
        expectFailure(() -> copy.applyMetadata(List.of(new GraphSnapshot<>(UUID.randomUUID(), rows.nodes()))));
        expectFailure(() -> copy.applyMetadata(List.of(new GraphSnapshot<>(id, List.of(
                new GraphSnapshot.Entry<>(new Sample(a), new long[0], Map.of(local, secret)))))));
        require(copy.records().indexed(LABEL, SIGN, "end").contains(a) && copy.records().get(b, LABEL).isEmpty(),
                "invalid metadata leaves authoritative rows and indexes intact");
        source.setRecord(a, LABEL, null);
        copy.applyMetadata(source.recordSnapshots(Set.of(a)));
        require(copy.records().get(a, LABEL).isEmpty() && copy.records().indexed(LABEL, SIGN, "end").isEmpty(),
                "missing record column removes old value and index");
        require(copy.records().get(a, local).orElseThrow().equals(secret), "record deletion preserves local data");
        GraphReplica<Sample> unready = new GraphReplica<>(new NetworkGraph<>(definition));
        var empty = GraphReplica.<Sample>split(GraphReplica.Mode.METADATA, List.of(), List.of(), 1).get(0);
        expectFailure(() -> unready.accept(empty));
        require(!unready.ready(), "metadata cannot establish initial readiness");
    }

    private static void expectFailure(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("Expected rejection");
    }
}
