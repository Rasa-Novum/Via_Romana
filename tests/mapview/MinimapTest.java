package net.rasanovum.viaromana.client.map;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.rasanovum.cartography.client.gui.MapCoordinateSystem;
import net.rasanovum.cartography.client.gui.MapViewport;
import net.rasanovum.cartography.client.gui.VectorGridTest;
import net.rasanovum.cartography.client.map.MapScene;
import net.rasanovum.cartography.client.map.MapStyle;
import net.rasanovum.cartography.client.map.MapViewportConfig;
import net.rasanovum.cartography.map.MapArea;
import net.rasanovum.cartography.map.MapCoverage;
import net.rasanovum.cartography.map.MapDetail;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.api.group.Group;
import net.rasanovum.viaromana.client.gui.MapDestinationOverlay;
import net.rasanovum.viaromana.map.PathMapBounds;
import net.rasanovum.viaromana.map.PathRasterizer;
import net.rasanovum.viaromana.path.Node.NodeData;
import net.rasanovum.viaromana.path.NodeType;
import net.rasanovum.viaromana.path.PathGraph;

public final class MinimapTest {
    public static void main(String[] args) {
        pathMaps();
        groupTransitions();
        cloudStyle();
        genericViewportAndClearings();
        fixedCamera();
        VectorGridTest.verify();
        System.out.println("Map tests passed");
    }

    private static void pathMaps() {
        long node = new BlockPos(0, 64, 0).asLong();
        var bounds = PathMapBounds.calculateMapBounds(List.of(node));
        require(bounds.minBlock().equals(new BlockPos(-16, 64, -16))
                && bounds.maxBlock().equals(new BlockPos(16, 64, 16)),
                "Single-node path map must preserve existing padded bounds");
        var a = sample(0, 0);
        var b = sample(16, 0);
        var c = sample(16, 16);
        var d = sample(0, 16);
        PathGraph graph = new PathGraph();
        UUID owner = UUID.randomUUID();
        graph.createConnectedPath(List.of(a, b), owner);
        graph.createConnectedPath(List.of(c, d), owner);
        var established = ClientMapGraphAdapter.networkNodes(graph);
        var area = MapArea.world(Level.OVERWORLD);
        var scope = graph.getOrDiscoverNetwork(graph.node(a.pos().asLong()).orElseThrow());
        var network = ClientMapGraphAdapter.capture(scope, graph, Map.of()).get();
        require(PathRasterizer.buildStableSegments(established).size() == 2, "Disconnected established networks must retain both edges");
        require(network.scene(area, a.pos(), false).paths().size() == 1, "Existing source-based path map reveal changed");
    }

    private static void groupTransitions() {
        var group = Group.fallback(UUID.randomUUID(), "West");
        var a = new BlockPos(0, 64, 0);
        var b = new BlockPos(100, 64, 0);
        var bounds = BoundingBox.fromCorners(a, b);
        var markers = List.<MapScope.MapElement>of(new MapScope.GroupMarker(group, a, bounds, List.of(),
                List.of(new MapScope.DestinationMarker(a, "A", null, group.id()),
                        new MapScope.DestinationMarker(b, "B", null, group.id())),
                List.of(a, b), 2, "West"));
        var folded = new MapViewport(MapCoordinateSystem.resolveWorld(0, 0, 400, 400, 50, 0, 0.5), 0, 0, 400, 400, 0, 1);
        var open = new MapViewport(MapCoordinateSystem.resolveWorld(0, 0, 400, 400, 50, 0, 2), 0, 0, 400, 400, 0, 1);
        var fades = new HashMap<BlockPos, Float>();
        var groups = new HashMap<UUID, Float>();
        var unfolded = new HashSet<UUID>();
        MapDestinationOverlay.prepareTeleportMarkers(open, markers, pos -> true, null, fades, groups, unfolded, false, 0, 0, 0.2f, 12);
        require(unfolded.contains(group.id()) && fades.size() == 2, "Opening a group should reveal its members");
        for (int i = 0; i < 2; i++) {
            var hidden = MapDestinationOverlay.prepareTeleportMarkers(folded, markers, pos -> false, null, fades, groups, unfolded,
                    false, 0, 0, 0.1f, 12);
            require(hidden.markers().isEmpty() && unfolded.isEmpty() && fades.isEmpty() && groups.get(group.id()) == 0f,
                    "Unrevealed group must remember collapse without showing stale members");
        }
        MapDestinationOverlay.prepareTeleportMarkers(folded, markers, pos -> true, null, fades, groups, unfolded, false, 0, 0, 0.1f, 12);
        require(groups.get(group.id()) == 0.5f, "Group lost its reveal fade");
        MapDestinationOverlay.prepareTeleportMarkers(open, markers, pos -> true, null, fades, groups, unfolded, false, 0, 0, 0.1f, 12);
        require(groups.isEmpty() && fades.get(a) == 0.5f, "Reopening must restart member fades");
    }

    private static void cloudStyle() {
        require(MapStyle.DEFAULT.cloudDensity() == 0.0f, "Generic map clouds default to disabled");
        for (float density : new float[]{ -1.0f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY }) {
            require(new MapStyle(1, density, 0xffffff, 1, 0, true, 0.0f).cloudDensity() == 0.0f,
                    "Negative or non-finite density must disable clouds");
        }
        require(new MapStyle(1, 1.5f, 0xffffff, 1, 0, true, 0.0f).cloudDensity() == 1.5f,
                "Positive finite density must be preserved");
        float originalDensity = ViaRomanaConfig.cloud_density;
        try {
            require(originalDensity == 0.85f, "Path cloud density must default to 0.85");
            MapStyle style = PathMapStyle.get();
            require(style.cloudDensity() == originalDensity, "Path map must use configured cloud density");
            require(PathMapStyle.get() == style, "Unchanged cloud settings must reuse the style");
            for (float density : new float[]{ 1.5f, 0.5f, 0.0f }) {
                ViaRomanaConfig.cloud_density = density;
                MapStyle updated = PathMapStyle.get();
                require(updated != style && updated.cloudDensity() == density, "Changed cloud density must rebuild the style");
                require(PathMapStyle.get() == updated, "Unchanged cloud density must reuse the style");
                style = updated;
            }
            for (float invalidDensity : new float[]{ -1.0f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY }) {
                ViaRomanaConfig.cloud_density = invalidDensity;
                require(PathMapStyle.get() == style, "Negative or non-finite cloud density must reuse the disabled style");
            }
        } finally {
            ViaRomanaConfig.cloud_density = originalDensity;
        }
    }

    private static void genericViewportAndClearings() {
        MapViewportConfig genericMinimap = MapViewportConfig.minimap(10.0, 20.0, 1.5f);
        require(genericMinimap.edgeFadeRatio() == 0.25f, "Generic minimap fade size defaults to 0.25");
        require(genericMinimap.background() == MapViewportConfig.Background.none(), "Generic minimap defaults to no backdrop");
        require(genericMinimap.contentPadding() == 0, "Generic minimap without fixed tiles has 0 padding");
        require(MapStyle.DEFAULT.edgeGrain() == 0.0f, "Default MapStyle disables edge grain");
        require(PathMapStyle.get().edgeGrain() == 1.0f, "Via Romana PathMapStyle enables edge grain");

        MapViewportConfig preset = MapViewportConfig.minimap(
                10.0, 20.0, 1.5f, MapViewportConfig.Background.fixedTiles(PathMapStyle.PARCHMENT_TILES, 5, 12), 0.25f);
        require(preset.edgeFadeRatio() == 0.25f, "Fixed-tile minimap fade size must be fixed to 0.25");
        require(preset.contentPadding() == 12, "Fixed-tile minimap padding must be fixed to 12");
        require(preset.opacity() == 1.0f, "Default viewport opacity must be 1.0");
        require(preset.withOpacity(0.4f).opacity() == 0.4f, "withOpacity must update opacity without mutating preset");
        require(MapViewportConfig.fitted().margin() == 40, "Fitted preset preserves 40px margin");
        require(
                preset.background() instanceof MapViewportConfig.Background.FixedTiles fixed && fixed.count() == 5,
                "Fixed-tile minimap background tiles must be fixed to 5");

        var coords = new MapCoordinateSystem(0, 0, 100, 100, 1, 0, 0, 1, 0, 0).resolve(10, 20, 100, 100, 0, true);
        var vp = new MapViewport(coords, 10, 20, 100, 100, 10.0f, 0.5f);
        require(vp.contains(10, 20) && !vp.contains(110, 20), "MapViewport contains checks half-open clip rect");
        require(Math.abs(vp.edgeOpacity(15, 70) - 0.5f) < 0.001f, "MapViewport edgeOpacity ramps linearly inside fade band");
        require(Math.abs(vp.markerOpacity(60, 70) - 0.5f) < 0.001f, "MapViewport markerOpacity combines opacity and edge fade");

        MapDetail detail = new MapDetail().addSquare(0, 0, 2);
        MapCoverage enclosed = detail.enclosing(MapCoverage.of(0, 0, 15, 15));
        require(enclosed.minX() <= -32 && enclosed.maxX() >= 47, "MapDetail enclosing expands coverage around detail halo");
        require(MapDetail.empty().enclosing(enclosed) == enclosed, "Empty MapDetail returns base coverage unchanged");
        require(MapScene.clearingRadius(10) == 168.0f, "Clearing radius must match chunk clearing distance");
    }

    private static void fixedCamera() {
        for (float scale : new float[]{ 0.5f, 1, 1.25f, 4 }) {
            for (int x : new int[]{ -65, -1, 0, 63, 64, 10000 }) {
                for (double frac : new double[]{ 0.0, 0.13, 0.5, 0.87, 0.99 }) {
                    double fx = x + frac;
                    double fz = -x - frac;
                    var view = MapCoordinateSystem.resolveWorld(12, 12, 104, 104, fx, fz, scale);
                    require(Math.abs(view.screenX(fx) - 64) < 1e-4 && Math.abs(view.screenY(fz) - 64) < 1e-4,
                            "World camera focus drifted off center");
                    require(Math.abs(view.screenX(x) - (64 - frac * scale)) < 1e-4,
                            "World camera discarded fractional movement");
                    require(Math.abs(view.scale() - scale) < 0.00001, "World camera scale changed with focus");
                }
            }
        }
    }

    private static NodeData sample(int x, int z) {
        return new NodeData(new BlockPos(x, 64, z), 1, NodeType.CHARTING_PREVIEW);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
