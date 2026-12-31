package net.rasanovum.viaromana.client.map;

import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongIterators;
import it.unimi.dsi.fastutil.longs.LongList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.rasanovum.cartography.client.map.MapScene;
import net.rasanovum.cartography.map.MapArea;
import net.rasanovum.cartography.util.PerformanceEvent;
import net.rasanovum.nexus.NetworkGraph.Adjacency;
import net.rasanovum.nexus.PackedPosition;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.api.client.MapStyleApi;
import net.rasanovum.viaromana.map.PathRasterizer;
import net.rasanovum.viaromana.path.Node;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.path.ScopeNetwork;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public final class ClientMapGraphAdapter {
    private ClientMapGraphAdapter() {}

    private record Edge(BlockPos a, BlockPos b, int from, int to, boolean dashed, double dashDistance) implements MapScene.Segment {}

    public static final class Network {
        private final Object2IntOpenHashMap<BlockPos> indices;
        private final Adjacency adjacency;
        private final List<Edge> segments;
        private final List<BlockPos> clearings;

        private Network(LongList raw, Adjacency adjacency, Map<BlockPos, Set<BlockPos>> dashes) {
            this.adjacency = adjacency;
            indices = new Object2IntOpenHashMap<>(raw.size());
            segments = new ArrayList<>(raw.size());
            BlockPos[] positions = new BlockPos[raw.size()];
            for (int i = 0; i < positions.length; i++) {
                positions[i] = BlockPos.of(raw.getLong(i));
                indices.put(positions[i], i);
            }
            var distances = PathRasterizer.dashDistances(dashes);
            for (int i = 0; i < positions.length; i++) {
                BlockPos a = positions[i];
                for (int k = adjacency.offsets()[i]; k < adjacency.offsets()[i + 1]; k++) {
                    int j = adjacency.neighbors()[k];
                    BlockPos b = positions[j];
                    if (a.compareTo(b) >= 0) continue;
                    if (dashes.isEmpty() || !dashes.getOrDefault(a, Set.of()).contains(b)) {
                        segments.add(new Edge(a, b, i, j, false, 0));
                    } else {
                        double start = distances.get(a);
                        double end = distances.get(b);
                        segments.add(start > end ? new Edge(b, a, j, i, true, end) : new Edge(a, b, i, j, true, start));
                    }
                }
            }
            clearings = clearings(positions);
        }

        private static List<BlockPos> clearings(BlockPos[] positions) {
            try (PerformanceEvent event = PerformanceEvent.start("map.clearings")) {
                LongOpenHashSet chunks = new LongOpenHashSet();
                for (BlockPos pos : positions) chunks.add(PackedPosition.chunk(pos.getX() >> 4, pos.getZ() >> 4));
                BlockPos[] centers = new BlockPos[chunks.size()];
                int index = 0;
                for (LongIterator it = chunks.iterator(); it.hasNext();) {
                    long chunk = it.nextLong();
                    centers[index++] = new BlockPos(((int) chunk) * 16 + 8, 0, ((int) (chunk >> 32)) * 16 + 8);
                }
                return List.of(centers);
            }
        }

        public MapScene scene(MapArea area, BlockPos source, boolean debug) {
            return new MapScene(area, new Reveal(source, debug), clearings, List.of());
        }

        private final class Reveal implements MapScene.Paths {
            private final int[] waves = new int[adjacency.size()];
            private final Edge[] order = new Edge[segments.size()];
            private final int[] ends = new int[adjacency.size()];
            private final int lastWave;

            Reveal(BlockPos source, boolean debug) {
                long start = debug ? System.nanoTime() : 0;
                Arrays.fill(waves, -1);
                int origin = source == null ? -1 : indices.getOrDefault(source, -1);
                if (origin < 0) {
                    lastWave = -1;
                    return;
                }
                try (PerformanceEvent event = PerformanceEvent.start("map.reveal waves")) {
                    lastWave = traverse(origin);
                }
                long wavesDone = debug ? System.nanoTime() : 0;
                try (PerformanceEvent event = PerformanceEvent.start("map.reveal order")) {
                    orderSegments();
                }
                if (!debug) return;
                long done = System.nanoTime();
                ViaRomana.LOGGER.info("Map reveal from {} ({} nodes, {} lines, ms): waves={}, order={}, total={}",
                        source, indices.size(), size(), (wavesDone - start) / 1e6, (done - wavesDone) / 1e6, (done - start) / 1e6);
            }

            // Reuse the BFS queue for cumulative segment counts once all distances are known.
            private int traverse(int origin) {
                int[] queue = ends;
                queue[0] = origin;
                waves[origin] = 0;
                int tail = 1;
                for (int head = 0; head < tail; head++) {
                    int current = queue[head];
                    for (int k = adjacency.offsets()[current]; k < adjacency.offsets()[current + 1]; k++) {
                        int next = adjacency.neighbors()[k];
                        if (waves[next] >= 0) continue;
                        waves[next] = waves[current] + 1;
                        queue[tail++] = next;
                    }
                }
                return waves[queue[tail - 1]];
            }

            private int firstWave(Edge edge) {
                return Math.min(waves[edge.from()], waves[edge.to()]);
            }

            private void orderSegments() {
                Arrays.fill(ends, 0, lastWave + 1, 0);
                // Count into the next bucket so prefix sums give starts. Insertion advances them to ends.
                for (Edge edge : segments) {
                    int wave = firstWave(edge);
                    if (wave >= 0 && wave < lastWave) ends[wave + 1]++;
                }
                for (int i = 1; i <= lastWave; i++) ends[i] += ends[i - 1];
                for (Edge edge : segments) {
                    int wave = firstWave(edge);
                    if (wave >= 0) order[ends[wave]++] = edge;
                }
            }

            public int maxWave() { return Math.max(1, lastWave); }
            public int size() { return lastWave < 0 ? 0 : ends[lastWave]; }

            public boolean revealed(BlockPos pos, int threshold) {
                int index = indices.getOrDefault(pos, -1);
                return index >= 0 && waves[index] >= 0 && waves[index] <= threshold;
            }

            public void visit(float wave, MapScene.LineConsumer consumer) {
                if (!(wave > 0) || lastWave < 0) return;
                int count = ends[Math.min(lastWave, (int) Math.ceil(wave) - 1)];
                for (int i = 0; i < count; i++) {
                    Edge edge = order[i];
                    consumer.accept(edge, waves[edge.from()], waves[edge.to()]);
                }
            }
        }
    }

    public static Map<BlockPos, Set<BlockPos>> captureDashes(ScopeNetwork scope, PathGraph graph) {
        if (!MapStyleApi.hasProviders()) return Map.of();
        Map<BlockPos, Set<BlockPos>> dashes = new HashMap<>();
        for (LongIterator it = LongIterators.asLongIterator(scope.nodes().iterator()); it.hasNext();) {
            long from = it.nextLong();
            var node = graph.node(from).orElseThrow();
            for (LongIterator links = node.getConnectedNodes().iterator(); links.hasNext();) {
                long to = links.nextLong();
                if (from >= to || !MapStyleApi.dashed(graph, from, to)) continue;
                BlockPos a = node.getBlockPos();
                BlockPos b = BlockPos.of(to);
                dashes.computeIfAbsent(a, ignored -> new HashSet<>()).add(b);
                dashes.computeIfAbsent(b, ignored -> new HashSet<>()).add(a);
            }
        }
        dashes.replaceAll((pos, neighbors) -> Set.copyOf(neighbors));
        return Map.copyOf(dashes);
    }

    public static Supplier<Network> capture(ScopeNetwork scope, PathGraph graph, Map<BlockPos, Set<BlockPos>> dashes) {
        var component = graph.component(scope.id()).orElseThrow();
        var positions = component.positions();
        var adjacency = graph.adjacency(component);
        return () -> new Network(positions, adjacency, dashes);
    }

    public static void warmup() {
        try (PerformanceEvent event = PerformanceEvent.start("map.scene warmup")) {
            long[] road = new long[4096];
            int[] offsets = new int[road.length + 1];
            int[] neighbors = new int[road.length * 2];
            for (int i = 0; i < road.length; i++) {
                road[i] = new BlockPos(i % 64, 0, i / 64).asLong();
                offsets[i + 1] = (i + 1) * 2;
                neighbors[2 * i] = Math.floorMod(i - 1, road.length);
                neighbors[2 * i + 1] = (i + 1) % road.length;
            }
            var links = new Adjacency(offsets, neighbors);
            var positions = LongList.of(road);
            var area = new MapArea(Level.OVERWORLD, 0, 0, 63, 63);
            for (int i = 0; i < 8; i++) new Network(positions, links, Map.of()).scene(area, BlockPos.of(road[i]), false);
        }
    }

    public static Map<BlockPos, MapNodeInfo> networkNodes(ScopeNetwork scope, PathGraph graph) {
        Map<BlockPos, MapNodeInfo> nodes = new HashMap<>(scope.nodes().size() * 4 / 3 + 1);
        for (LongIterator it = LongIterators.asLongIterator(scope.nodes().iterator()); it.hasNext();) {
            graph.node(it.nextLong()).ifPresent(node -> nodes.put(node.getBlockPos(), nodeInfo(node, graph)));
        }
        return Map.copyOf(nodes);
    }

    public static Map<BlockPos, MapNodeInfo> networkNodes(PathGraph graph) {
        Map<BlockPos, MapNodeInfo> nodes = new HashMap<>(graph.size() * 4 / 3 + 1);
        for (Node node : graph.nodes()) nodes.put(node.getBlockPos(), nodeInfo(node, graph));
        return Map.copyOf(nodes);
    }

    private static MapNodeInfo nodeInfo(Node node, PathGraph graph) {
        var neighbors = node.getConnectedNodes();
        BlockPos[] connections = new BlockPos[neighbors.size()];
        int index = 0;
        for (LongIterator it = neighbors.iterator(); it.hasNext();) connections[index++] = BlockPos.of(it.nextLong());
        if (!MapStyleApi.hasProviders()) return new MapNodeInfo(List.of(connections), Set.of());
        Set<BlockPos> dashed = new HashSet<>();
        for (BlockPos pos : connections) {
            if (MapStyleApi.dashed(graph, node.getPos(), pos.asLong())) dashed.add(pos);
        }
        return new MapNodeInfo(List.of(connections), dashed);
    }
}
