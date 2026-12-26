package net.rasanovum.viaromana.client.map;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.rasanovum.cartography.client.map.MapScene;
import net.rasanovum.cartography.map.MapArea;
import net.rasanovum.viaromana.api.client.MapStyleApi;
import net.rasanovum.viaromana.map.PathRasterizer;
import net.rasanovum.viaromana.path.Node;
import net.rasanovum.viaromana.path.DestinationMetadata;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.path.ScopeNetwork;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public final class ClientMapGraphAdapter {
    private ClientMapGraphAdapter() {}

    public static void forEachMapDestination(ScopeNetwork scope, PathGraph graph,
            BiConsumer<Long, DestinationMetadata> action) {
        for (long position : scope.nodes()) {
            graph.getDestination(position)
                    .filter(meta -> meta.settings().linkType().teleportTarget())
                    .ifPresent(meta -> action.accept(position, meta));
        }
    }

    public record Network(
            Map<BlockPos, MapNodeInfo> nodes,
            List<PathRasterizer.Segment> segments,
            List<BlockPos> clearings,
            Map<BlockPos, Double> dashDistances) {
        public Network {
            nodes = Map.copyOf(nodes);
            segments = List.copyOf(segments);
            clearings = List.copyOf(clearings);
            dashDistances = Map.copyOf(dashDistances);
        }

        public static Network prepare(Map<BlockPos, MapNodeInfo> nodes) {
            List<BlockPos> clearings = nodes.keySet().stream()
                    .map(pos -> new BlockPos(chunkCenter(pos.getX()), 0, chunkCenter(pos.getZ())))
                    .distinct()
                    .toList();
            return new Network(
                    nodes, PathRasterizer.buildStableSegments(nodes), clearings, PathRasterizer.dashDistances(nodes));
        }

        public MapScene scene(MapArea area, BlockPos source) {
            Map<BlockPos, Integer> waves = new HashMap<>();
            PathRasterizer.calculateWaveIndices(nodes, source, waves);
            List<MapScene.Line> lines = segments.stream()
                    .filter(edge -> waves.containsKey(edge.p1()) && waves.containsKey(edge.p2()))
                    .map(edge -> {
                        BlockPos a = edge.p1();
                        BlockPos b = edge.p2();
                        boolean dashed = dashDistances.containsKey(a)
                                && dashDistances.containsKey(b)
                                && isDashed(nodes, edge);
                        if (dashed && dashDistances.get(a) > dashDistances.get(b)) {
                            BlockPos swap = a;
                            a = b;
                            b = swap;
                        }
                        return new MapScene.Line(a, b, waves.get(a), waves.get(b), dashed,
                                dashed ? dashDistances.get(a) : 0);
                    })
                    .toList();
            return new MapScene(area, lines, clearings, waves);
        }
    }

    public static Map<BlockPos, MapNodeInfo> networkNodes(ScopeNetwork scope, PathGraph graph) {
        return captureNodes(scope.nodes().stream().map(graph::node).flatMap(Optional::stream), graph);
    }

    public static Map<BlockPos, MapNodeInfo> networkNodes(PathGraph graph) {
        return captureNodes(graph.nodes().stream(), graph);
    }

    private static Map<BlockPos, MapNodeInfo> captureNodes(Stream<Node> source, PathGraph graph) {
        Map<BlockPos, MapNodeInfo> nodes = new HashMap<>();
        source.forEach(node -> nodes.put(node.getBlockPos(), nodeInfo(node, graph)));
        return Map.copyOf(nodes);
    }

    static boolean isDashed(Map<BlockPos, MapNodeInfo> nodes, PathRasterizer.Segment segment) {
        MapNodeInfo node = nodes.get(segment.p1());
        return node != null && node.dashedConnections().contains(segment.p2());
    }

    private static int chunkCenter(int coordinate) { return (coordinate >> 4) * 16 + 8; }

    /** Preview edges must leave confirmed styles and topology untouched. */
    public static Map<BlockPos, MapNodeInfo> withPreview(
            Map<BlockPos, MapNodeInfo> established, List<Node.NodeData> preview) {
        if (preview.isEmpty()) return established;
        Map<BlockPos, Set<BlockPos>> adjacency = new HashMap<>();
        BlockPos previous = null;
        for (Node.NodeData node : preview) {
            BlockPos pos = node.pos();
            Set<BlockPos> connections = adjacency.computeIfAbsent(pos, ignored -> new HashSet<>());
            if (previous != null) {
                connections.add(previous);
                adjacency.get(previous).add(pos);
            }
            previous = pos;
        }
        Map<BlockPos, MapNodeInfo> nodes = new HashMap<>(established);
        adjacency.forEach((pos, connections) -> {
            MapNodeInfo existing = established.get(pos);
            if (existing != null) connections.addAll(existing.connections());
            nodes.put(pos, new MapNodeInfo(List.copyOf(connections),
                    existing == null ? Set.of() : existing.dashedConnections()));
        });
        return Map.copyOf(nodes);
    }

    private static MapNodeInfo nodeInfo(Node node, PathGraph graph) {
        List<BlockPos> connections = new ArrayList<>();
        Set<BlockPos> dashed = new HashSet<>();
        for (long neighbor : node.getConnectedNodes()) {
            BlockPos pos = BlockPos.of(neighbor);
            connections.add(pos);
            if (MapStyleApi.dashed(graph, node.getPos(), neighbor)) dashed.add(pos);
        }
        return new MapNodeInfo(connections, dashed);
    }
}
