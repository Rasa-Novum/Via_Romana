package net.rasanovum.viaromana.path;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.rasanovum.cartography.map.*;
import net.rasanovum.nexus.PackedPosition;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.map.*;
import net.rasanovum.viaromana.migration.LegacyPathData;

public final class PathMaps {
    private record PersistentAreas(long revision, int radius, Set<Long> regions, boolean admitted) {}

    private static final Map<PathGraph, PersistentAreas> persistentAreas = new WeakHashMap<>();
    private static long authorizationRevision;
    public static final MapSource SOURCE = MapSource.regions(PathMaps::canViewRegion, level -> {
        persistentAreas(level);
        return authorizationRevision;
    });

    private static boolean canViewRegion(ServerLevel level, ServerPlayer player, int x, int z) {
        PersistentAreas areas = persistentAreas(level);
        return areas.admitted() && areas.regions().contains(MapRegionVersion.key(x, z));
    }

    private static PersistentAreas persistentAreas(ServerLevel level) {
        PathGraph graph = PathNetwork.TYPE.server(level);
        long revision = graph.topologyRevision();
        int radius = Math.max(2, ViaRomanaConfig.fog_of_war_distance);
        PersistentAreas cached = persistentAreas.get(graph);
        if (cached != null && cached.revision() == revision && cached.radius() == radius) return cached;
        Set<Long> regions;
        boolean admitted;
        try {
            regions = MapCoverage.union(graph.getRootScopes().stream()
                    .map(scope -> coverage(scope.bounds(), radius))
                    .toList());
            admitted = true;
        } catch (IllegalArgumentException oversized) {
            ViaRomana.LOGGER.error("Map coverage rejected: {}", oversized.getMessage());
            regions = Set.of();
            admitted = false;
        }
        cached = new PersistentAreas(revision, radius, regions, admitted);
        persistentAreas.put(graph, cached);
        authorizationRevision++;
        return cached;
    }

    public static void clearPersistentAreas() {
        persistentAreas.clear();
        authorizationRevision++;
    }

    private PathMaps() {}

    public static CompletableFuture<Void> preRenderAllScopes(ServerLevel level) {
        PathGraph graph = PathNetwork.TYPE.server(level);
        if (!graph.available()) return CompletableFuture.completedFuture(null);
        if (LegacyPathData.consumeImported(level)) return refreshAllScopes(level);
        return prepare(level, graph.getRootScopes(), null, List.of());
    }

    public static CompletableFuture<Void> refreshAllScopes(ServerLevel level) {
        return ServerMaps.wipeData(level)
                .thenComposeAsync(
                        unused -> {
                            level.players().forEach(TerrainStreamService::resetPlayerCache);
                            return preRenderAllScopes(level);
                        },
                        level.getServer());
    }

    public static CompletableFuture<Void> refreshBiomes(MinecraftServer server) {
        return BiomeProfiler.reprofileAllBiomes(server);
    }

    public static CompletableFuture<Void> renderScopes(ServerLevel level, Set<UUID> scopeIds) {
        PathGraph graph = PathNetwork.TYPE.server(level);
        List<ScopeNetwork> scopes = new ArrayList<>();
        for (UUID scope : scopeIds) graph.getScope(scope).ifPresent(scopes::add);
        return prepare(level, scopes, null, List.of());
    }

    public static void preparePreview(ServerLevel level, BoundingBox bounds, List<Node.NodeData> added) {
        prepare(level, List.of(), bounds, added);
    }

    private static CompletableFuture<Void> prepare(ServerLevel level, Collection<ScopeNetwork> scopes, BoundingBox previewBounds, List<Node.NodeData> added) {
        try {
            PersistentAreas areas = persistentAreas(level);
            if (!areas.admitted()) throw new IllegalArgumentException("Persistent map coverage exceeds budget");
            int radius = areas.radius();
            List<MapCoverage> requested = new ArrayList<>();
            LongOpenHashSet chunks = new LongOpenHashSet();
            for (ScopeNetwork scope : scopes) {
                requested.add(coverage(scope.bounds(), radius));
                for (long node : scope.nodes()) chunks.add(PackedPosition.chunk(node));
            }
            if (previewBounds != null) {
                requested.add(coverage(previewBounds, radius));
                long extra = MapCoverage.union(requested).stream().filter(region -> !areas.regions().contains(region)).count();
                if (areas.regions().size() + extra > MapCoverage.MAX_REGIONS) {
                    throw new IllegalArgumentException("Preview exceeds the region inventory budget");
                }
                for (var node : added) chunks.add(PackedPosition.chunk(node.pos().asLong()));
            }
            MapDetail detail = new MapDetail();
            chunks.forEach((long chunk) -> detail.addSquare((int) chunk, (int) (chunk >> 32), radius));
            return ServerMaps.prepare(level, requested, detail, false);
        } catch (IllegalArgumentException error) {
            ViaRomana.LOGGER.error("Map coverage rejected: {}", error.getMessage());
            return CompletableFuture.failedFuture(error);
        }
    }

    private static MapCoverage coverage(BoundingBox box, int radius) {
        // Only the extreme chunks affect the enclosing rectangle.
        return new MapDetail()
                .addChunk((box.minX() >> 4) - radius, (box.minZ() >> 4) - radius)
                .addChunk((box.maxX() >> 4) + radius, (box.maxZ() >> 4) + radius)
                .enclosing(PathMapBounds.paddedBounds(box).coverage());
    }
}
