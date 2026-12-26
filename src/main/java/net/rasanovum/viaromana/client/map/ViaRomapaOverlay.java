package net.rasanovum.viaromana.client.map;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.rasanovum.cartography.client.gui.MapOverlayContext;
import net.rasanovum.cartography.client.map.MapVectorLayer;
import net.rasanovum.cartography.client.map.MapVectorPath;
import net.rasanovum.cartography.client.map.MapVectorStyle;
import net.rasanovum.viaromana.client.data.ClientGraphContext;
import net.rasanovum.viaromana.client.gui.MapDestinationOverlay;
import net.rasanovum.viaromana.client.map.MapScope.MapElement;
import net.rasanovum.viaromana.group.GroupStore;
import net.rasanovum.viaromana.map.PathRasterizer;
import net.rasanovum.viaromana.path.Node.NodeData;
import net.rasanovum.viaromana.path.PathNetwork;
import net.rasanovum.viaromapa.client.ViaRomapaClient;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public final class ViaRomapaOverlay {
    private static final MapVectorStyle.Width PATH_WIDTH = MapVectorStyle.Width.worldScaled(2.0, 1.5, 4.0);
    private static final MapVectorStyle SOLID = new MapVectorStyle(
            new MapVectorStyle.Stroke(0xE6FFFFFF, PATH_WIDTH, MapVectorStyle.Pattern.solid()), 0);
    private static final MapVectorStyle DASHED = new MapVectorStyle(
            new MapVectorStyle.Stroke(0xE6FFFFFF, PATH_WIDTH, MapVectorStyle.Pattern.dashed(8.0, 0.55)), 0);

    private record Vectors(
            ResourceKey<Level> dimension, long revision, Map<BlockPos, MapNodeInfo> nodes, List<MapVectorLayer> layers) {}

    private record Destinations(
            ResourceKey<Level> dimension, long revision, long groupRevision, List<MapElement> elements) {}

    private static Vectors vectors;
    private static List<NodeData> lastPreview;
    private static List<MapVectorLayer> previewLayers = List.of();
    private static Destinations destinations;

    private ViaRomapaOverlay() {}

    public static void initialize() {
        ViaRomapaClient.addOverlay(ViaRomapaClient.MapKind.WORLD_MAP, context -> render(context, 12));
        ViaRomapaClient.addOverlay(ViaRomapaClient.MapKind.MINIMAP, context -> render(context, 10));
    }

    private static void render(MapOverlayContext context, int markerSize) {
        if (!PathNetwork.TYPE.ready() || context.viewport().opacity() <= 0.05f) return;
        var level = Minecraft.getInstance().level;
        if (level == null || !level.dimension().equals(PathNetwork.TYPE.clientDimension())) return;

        ResourceKey<Level> dimension = level.dimension();
        long revision = PathNetwork.TYPE.revision();
        ClientGraphContext graphContext = ClientGraphContext.getInstance();
        List<NodeData> preview = graphContext.getCharting().getPreviewNodes();
        if (vectors == null || !vectors.dimension().equals(dimension) || vectors.revision() != revision) {
            var nodes = ClientMapGraphAdapter.networkNodes(PathNetwork.TYPE.client());
            vectors = new Vectors(dimension, revision, nodes, buildLayers(nodes));
            lastPreview = null;
        }
        if (lastPreview != preview) {
            previewLayers = buildLayers(ClientMapGraphAdapter.withPreview(Map.of(), preview), vectors.nodes());
            lastPreview = preview;
        }

        long groupRevision = GroupStore.clientRevision();
        if (destinations == null || !destinations.dimension().equals(dimension)
                || destinations.revision() != revision || destinations.groupRevision() != groupRevision) {
            List<MapElement> elements = PathNetwork.TYPE.client().getRootScopes().stream()
                    .flatMap(scope -> graphContext.getMapScope(scope.id()).stream())
                    .flatMap(scope -> scope.elements().stream())
                    .toList();
            destinations = new Destinations(dimension, revision, groupRevision, elements);
        }

        context.drawWorldVectors(vectors.layers());
        if (!previewLayers.isEmpty()) context.drawWorldVectors(previewLayers);
        MapDestinationOverlay.renderStaticDestinations(context.graphics(), context.renderer(), context.viewport(),
                destinations.elements(), null, pos -> true, null, markerSize);
    }

    public static List<MapVectorLayer> buildLayers(Map<BlockPos, MapNodeInfo> nodes) {
        return buildLayers(nodes, Map.of());
    }

    private static List<MapVectorLayer> buildLayers(Map<BlockPos, MapNodeInfo> nodes, Map<BlockPos, MapNodeInfo> committed) {
        List<PathRasterizer.Segment> solid = new ArrayList<>();
        List<PathRasterizer.Segment> dashed = new ArrayList<>();
        for (PathRasterizer.Segment segment : PathRasterizer.buildStableSegments(nodes)) {
            if (!nodes.containsKey(segment.p1()) || !nodes.containsKey(segment.p2())) continue;
            MapNodeInfo existing = committed.get(segment.p1());
            if (existing != null && existing.connections().contains(segment.p2())) continue;
            if (ClientMapGraphAdapter.isDashed(nodes, segment)) dashed.add(segment);
            else solid.add(segment);
        }
        List<MapVectorLayer> layers = new ArrayList<>();
        appendChains(layers, solid, SOLID);
        appendChains(layers, dashed, DASHED);
        return List.copyOf(layers);
    }

    private static void appendChains(List<MapVectorLayer> layers, List<PathRasterizer.Segment> segments, MapVectorStyle style) {
        if (segments.isEmpty()) return;
        Map<BlockPos, List<Integer>> incident = new LinkedHashMap<>();
        for (int i = 0; i < segments.size(); i++) {
            PathRasterizer.Segment segment = segments.get(i);
            incident.computeIfAbsent(segment.p1(), ignored -> new ArrayList<>()).add(i);
            incident.computeIfAbsent(segment.p2(), ignored -> new ArrayList<>()).add(i);
        }
        boolean[] used = new boolean[segments.size()];
        for (Map.Entry<BlockPos, List<Integer>> entry : incident.entrySet()) {
            if (entry.getValue().size() == 2) continue;
            for (int edge : entry.getValue()) {
                if (!used[edge]) {
                    layers.add(new MapVectorLayer(traceChain(segments, incident, used, entry.getKey(), edge, false), style));
                }
            }
        }
        for (int i = 0; i < segments.size(); i++) {
            if (!used[i]) {
                layers.add(new MapVectorLayer(traceChain(segments, incident, used, segments.get(i).p1(), i, true), style));
            }
        }
    }

    private static MapVectorPath traceChain(List<PathRasterizer.Segment> segments, Map<BlockPos, List<Integer>> incident,
                                            boolean[] used, BlockPos start, int firstEdge, boolean loop) {
        List<MapVectorPath.Point> points = new ArrayList<>();
        points.add(worldPoint(start));
        int edge = firstEdge;
        BlockPos current = start;
        while (edge >= 0 && !used[edge]) {
            used[edge] = true;
            PathRasterizer.Segment segment = segments.get(edge);
            BlockPos next = segment.p1().equals(current) ? segment.p2() : segment.p1();
            if (loop && next.equals(start)) {
                return points.size() >= 3 ? MapVectorPath.polygon(points) : MapVectorPath.polyline(points);
            }
            points.add(worldPoint(next));
            current = next;
            List<Integer> edges = incident.get(current);
            if (edges.size() != 2) break;
            edge = edges.get(0) == edge ? edges.get(1) : edges.get(0);
        }
        return MapVectorPath.polyline(points);
    }

    private static MapVectorPath.Point worldPoint(BlockPos pos) {
        return new MapVectorPath.Point(pos.getX(), pos.getZ());
    }

    public static void clear() {
        vectors = null;
        lastPreview = null;
        previewLayers = List.of();
        destinations = null;
    }
}
