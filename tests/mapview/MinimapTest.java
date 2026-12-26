package net.rasanovum.viaromapa.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.rasanovum.cartography.client.gui.MapCoordinateSystem;
import net.rasanovum.cartography.client.gui.MapOverlay;
import net.rasanovum.cartography.client.gui.MapOverlayContext;
import net.rasanovum.cartography.client.gui.MapViewport;
import net.rasanovum.cartography.client.gui.VectorGridTest;
import net.rasanovum.cartography.client.map.MapScene;
import net.rasanovum.cartography.client.map.MapStyle;
import net.rasanovum.cartography.client.map.MapViewportConfig;
import net.rasanovum.cartography.map.MapArea;
import net.rasanovum.cartography.map.MapCoverage;
import net.rasanovum.cartography.map.MapDetail;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.client.map.ClientMapGraphAdapter;
import net.rasanovum.viaromana.client.map.PathMapStyle;
import net.rasanovum.viaromana.client.map.ViaRomapaOverlay;
import net.rasanovum.viaromana.map.PathMapBounds;
import net.rasanovum.viaromana.path.Node.NodeData;
import net.rasanovum.viaromana.path.NodeType;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromapa.ViaRomapaConfig;
import net.rasanovum.viaromapa.ViaRomapaConfig.MinimapCorner;
import net.rasanovum.viaromapa.client.ViaRomapaClient.MapKind;

public final class MinimapTest {
    public static void main(String[] args) {
        pathMaps();
        cloudStyle();
        genericViewportAndClearings();
        fixedCamera();
        configDefaults();
        explorationStyle();
        hudBounds();
        overlays();
        overlayPathChains();
        VectorGridTest.verify();
        System.out.println("Minimap tests passed: path bounds, preview loops and branches, path and exploration cloud styles, generic viewport and clearings, world camera, Via Romapa config, HUD bounds, overlay registration, path chains and world-anchored vector grid");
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
        var preview = ClientMapGraphAdapter.withPreview(Map.of(), List.of(a, b, c, a, d));
        require(Set.copyOf(preview.get(a.pos()).connections()).equals(Set.of(b.pos(), c.pos(), d.pos())),
                "Revisiting a preview node lost path branches");
        require(ClientMapGraphAdapter.Network.prepare(preview).segments().size() == 4,
                "Preview path lines were missing or duplicated");

        PathGraph graph = new PathGraph();
        UUID owner = UUID.randomUUID();
        graph.createConnectedPath(List.of(a, b), owner);
        graph.createConnectedPath(List.of(c, d), owner);
        var established = ClientMapGraphAdapter.networkNodes(graph);
        var area = MapArea.world(Level.OVERWORLD);
        var network = ClientMapGraphAdapter.Network.prepare(established);
        require(network.segments().size() == 2, "Disconnected established networks must retain both edges");
        require(network.scene(area, a.pos()).lines().size() == 1, "Existing source-based path map reveal changed");
        var extension = sample(32, 0);
        var merged = ClientMapGraphAdapter.withPreview(established, List.of(b, extension));
        require(ClientMapGraphAdapter.Network.prepare(merged).segments().size() == 3,
                "Preview replaced established connections at a shared node");
        require(graph.node(extension.pos().asLong()).isEmpty() && !established.containsKey(extension.pos()),
                "Preview mutated the confirmed graph or its snapshot");
        require(ClientMapGraphAdapter.withPreview(established, List.of()) == established,
                "Canceling preview must retain established paths");
        require(ClientMapGraphAdapter.Network.prepare(ClientMapGraphAdapter.withPreview(Map.of(), List.of(a, b)))
                        .segments().size() == 1,
                "A new path must render without an established network");
    }

    private static void cloudStyle() {
        require(MapStyle.DEFAULT.cloudDensity() == 0.0f, "Generic map clouds default to disabled");
        for (float density : new float[] {-1.0f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY}) {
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
            for (float density : new float[] {1.5f, 0.5f, 0.0f}) {
                ViaRomanaConfig.cloud_density = density;
                MapStyle updated = PathMapStyle.get();
                require(updated != style && updated.cloudDensity() == density, "Changed cloud density must rebuild the style");
                require(PathMapStyle.get() == updated, "Unchanged cloud density must reuse the style");
                style = updated;
            }
            for (float invalidDensity : new float[] {-1.0f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY}) {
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
        for (float scale : new float[] {0.5f, 1, 1.25f, 4}) {
            for (int x : new int[] {-65, -1, 0, 63, 64, 10000}) {
                for (double frac : new double[] {0.0, 0.13, 0.5, 0.87, 0.99}) {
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

    private static void configDefaults() {
        require(ViaRomapaConfig.cloud_density == 0.85f, "Exploration cloud density must default to 0.85");
        require(ViaRomapaConfig.weather_rendering, "Exploration weather must default to enabled");
        require(ViaRomapaConfig.show_coordinates_tooltip, "Coordinate tooltip must default to enabled");
        require(ViaRomapaConfig.minimap_enabled, "Exploration minimap must default to enabled");
        require(ViaRomapaConfig.minimap_zoom_level == 1.25f, "Minimap zoom must default to 1.25");
        require(ViaRomapaConfig.minimap_size == 128, "Minimap size must default to 128");
        require(ViaRomapaConfig.minimap_corner == MinimapCorner.TOP_RIGHT, "Minimap must default to the top-right corner");
    }

    private static void explorationStyle() {
        float originalDensity = ViaRomapaConfig.cloud_density;
        boolean originalWeather = ViaRomapaConfig.weather_rendering;
        try {
            MapStyle style = ViaRomapaClient.mapStyle();
            require(style.cloudDensity() == originalDensity && style.weather() == originalWeather,
                    "Exploration style must use configured cloud density and weather");
            require(ViaRomapaClient.mapStyle() == style, "Unchanged exploration settings must reuse the style");

            ViaRomapaConfig.weather_rendering = !originalWeather;
            MapStyle changedWeather = ViaRomapaClient.mapStyle();
            require(changedWeather != style && changedWeather.weather() != originalWeather
                            && changedWeather.cloudDensity() == originalDensity,
                    "Changing only weather must rebuild the style");
            require(ViaRomapaClient.mapStyle() == changedWeather, "Unchanged weather must reuse the style");
            style = changedWeather;

            for (float density : new float[] {1.5f, 0.5f, 0.0f}) {
                ViaRomapaConfig.cloud_density = density;
                MapStyle changedDensity = ViaRomapaClient.mapStyle();
                require(changedDensity != style && changedDensity.cloudDensity() == Math.max(0.0f, density)
                                && changedDensity.weather() != originalWeather,
                        "Changing only cloud density must rebuild the style with sanitized density");
                require(ViaRomapaClient.mapStyle() == changedDensity, "Unchanged density must reuse the style");
                style = changedDensity;
            }
            for (float density : new float[] {-1.0f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY}) {
                ViaRomapaConfig.cloud_density = density;
                require(ViaRomapaClient.mapStyle() == style,
                        "Equivalent sanitized cloud densities must reuse the disabled-cloud style");

                ViaRomapaConfig.cloud_density = 0.5f;
                MapStyle enabled = ViaRomapaClient.mapStyle();
                ViaRomapaConfig.cloud_density = density;
                style = ViaRomapaClient.mapStyle();
                require(style != enabled && style.cloudDensity() == 0.0f && style.weather() != originalWeather,
                        "Invalid cloud density must disable previously enabled clouds");
                require(ViaRomapaClient.mapStyle() == style, "Unchanged invalid density must reuse the disabled-cloud style");
            }
            ViaRomapaConfig.cloud_density = originalDensity;
            ViaRomapaConfig.weather_rendering = originalWeather;
            MapStyle restored = ViaRomapaClient.mapStyle();
            require(restored != style && restored.cloudDensity() == originalDensity && restored.weather() == originalWeather,
                    "Restoring settings must rebuild the exploration style");
        } finally {
            ViaRomapaConfig.cloud_density = originalDensity;
            ViaRomapaConfig.weather_rendering = originalWeather;
        }
    }

    private static void hudBounds() {
        require(MinimapHud.bounds(400, 300, 128, MinimapCorner.TOP_RIGHT).equals(new MinimapHud.Bounds(262, 10, 128)),
                "Top-right minimap must be inset from the right and top edges");
        require(MinimapHud.bounds(400, 300, 128, MinimapCorner.TOP_LEFT).equals(new MinimapHud.Bounds(10, 10, 128)),
                "Top-left minimap must be inset from the left and top edges");
        require(MinimapHud.bounds(400, 300, 128, MinimapCorner.BOTTOM_RIGHT).equals(new MinimapHud.Bounds(262, 162, 128)),
                "Bottom-right minimap must be inset from the right and bottom edges");
        require(MinimapHud.bounds(400, 300, 128, MinimapCorner.BOTTOM_LEFT).equals(new MinimapHud.Bounds(10, 162, 128)),
                "Bottom-left minimap must be inset from the left and bottom edges");
        require(MinimapHud.bounds(400, 300, 32, MinimapCorner.BOTTOM_RIGHT).equals(new MinimapHud.Bounds(326, 226, 64)),
                "Minimap size below 64 must clamp before alignment");
        require(MinimapHud.bounds(400, 300, 512, MinimapCorner.BOTTOM_RIGHT).equals(new MinimapHud.Bounds(134, 34, 256)),
                "Minimap size above 256 must clamp before alignment");
        require(MinimapHud.bounds(400, 300, 128, null).equals(MinimapHud.bounds(400, 300, 128, MinimapCorner.TOP_RIGHT)),
                "Missing minimap corner must default to top-right");
    }

    private static MapOverlay trackingOverlay(List<String> calls, String name) {
        return new MapOverlay() {
            @Override
            public void render(MapOverlayContext context) {
                calls.add(name);
            }

            @Override
            public void renderUnclipped(MapOverlayContext context) {
                calls.add(name + "-unclipped");
            }

            @Override
            public boolean onClick(MapViewport viewport, double mouseX, double mouseY, int button, int modifiers) {
                calls.add(name + "-click");
                return true;
            }
        };
    }

    private static void overlays() {
        List<String> calls = new ArrayList<>();
        MapOverlay worldOnly = trackingOverlay(calls, "world");
        MapOverlay minimapOnly = trackingOverlay(calls, "minimap");
        MapOverlay shared = trackingOverlay(calls, "shared");
        // Use the same live dispatcher instances that the map surfaces retain.
        MapOverlay world = ViaRomapaClient.overlays(MapKind.WORLD_MAP);
        MapOverlay minimap = ViaRomapaClient.overlays(MapKind.MINIMAP);
        try {
            ViaRomapaClient.addOverlay(MapKind.WORLD_MAP, worldOnly);
            ViaRomapaClient.addOverlay(MapKind.WORLD_MAP, worldOnly);
            ViaRomapaClient.addOverlay(MapKind.MINIMAP, minimapOnly);
            ViaRomapaClient.addOverlay(MapKind.MINIMAP, shared);
            ViaRomapaClient.addOverlay(shared);
            ViaRomapaClient.addOverlay(shared);

            world.render(null);
            require(calls.equals(List.of("world", "shared")), "World map must dispatch each registered overlay once");
            calls.clear();
            minimap.render(null);
            require(calls.equals(List.of("minimap", "shared")), "Minimap must dispatch only its own and shared overlays");
            calls.clear();
            world.renderUnclipped(null);
            require(calls.equals(List.of("world-unclipped", "shared-unclipped")), "Unclipped world overlays must dispatch in registration order");
            calls.clear();
            minimap.renderUnclipped(null);
            require(calls.equals(List.of("minimap-unclipped", "shared-unclipped")), "Unclipped minimap overlays must dispatch in registration order");
            calls.clear();
            require(world.onClick(null, 0, 0, 0, 0) && calls.equals(List.of("shared-click")),
                    "Overlay click dispatch must start with the last registered overlay and stop when consumed");

            ViaRomapaClient.removeOverlay(shared);
            ViaRomapaClient.removeOverlay(shared);
            calls.clear();
            world.render(null);
            minimap.render(null);
            require(calls.equals(List.of("world", "minimap")), "Removing a shared overlay must remove it from both live dispatchers");
            ViaRomapaClient.removeOverlay(worldOnly);
            ViaRomapaClient.removeOverlay(minimapOnly);
            calls.clear();
            world.render(null);
            minimap.render(null);
            require(calls.isEmpty(), "Removing map-specific overlays must leave both dispatchers empty");
            require(!world.onClick(null, 0, 0, 0, 0) && !minimap.onClick(null, 0, 0, 0, 0),
                    "Removed overlays must no longer intercept clicks");
        } finally {
            ViaRomapaClient.removeOverlay(worldOnly);
            ViaRomapaClient.removeOverlay(minimapOnly);
            ViaRomapaClient.removeOverlay(shared);
        }
    }

    private static void overlayPathChains() {
        var a = sample(0, 0);
        var b = sample(8, 0);
        var c = sample(16, 8);
        var d = sample(24, 8);
        var chain = ClientMapGraphAdapter.withPreview(Map.of(), List.of(a, b, c, d));
        var chainLayers = ViaRomapaOverlay.buildLayers(chain);
        require(chainLayers.size() == 1, "Linear chain of nodes should merge into a single polyline");
        require(chainLayers.get(0).path().flatten(1.0, 0.5).samples().size() == 4,
                "Merged chain must keep all four path vertices");

        var loop = ClientMapGraphAdapter.withPreview(Map.of(), List.of(a, b, c, a));
        var loopLayers = ViaRomapaOverlay.buildLayers(loop);
        require(loopLayers.size() == 1 && loopLayers.get(0).path().flatten(1.0, 0.5).closed(),
                "Closed degree-2 loop should build a single closed contour");

        var branched = ClientMapGraphAdapter.withPreview(Map.of(), List.of(a, b, c, a, d));
        var branchLayers = ViaRomapaOverlay.buildLayers(branched);
        require(branchLayers.size() == 2, "Branched loop should produce loop chain plus branch without dropping edges");
    }

    private static NodeData sample(int x, int z) {
        return new NodeData(new BlockPos(x, 64, z), 1, NodeType.CHARTING_PREVIEW);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
