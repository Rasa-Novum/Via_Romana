package net.rasanovum.viaromana.client.data;

import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.rasanovum.cartography.client.gui.MapRenderer;
import net.rasanovum.cartography.client.gui.MapSurface;
import net.rasanovum.cartography.client.map.MapScene;
import net.rasanovum.cartography.client.map.MapViewportConfig;
import net.rasanovum.cartography.map.MapArea;
import net.rasanovum.cartography.map.storage.ClientMapManager;
import net.rasanovum.cartography.util.PerformanceEvent;
import net.rasanovum.nexus.GraphChange;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.api.client.MapStyleApi;
import net.rasanovum.viaromana.api.group.Group;
import net.rasanovum.viaromana.client.HudMessageManager;
import net.rasanovum.viaromana.client.map.ClientMapGraphAdapter;
import net.rasanovum.viaromana.client.map.ClientMapGraphAdapter.Network;
import net.rasanovum.viaromana.client.map.MapScope;
import net.rasanovum.viaromana.client.map.PathMapStyle;
import net.rasanovum.viaromana.group.GroupRegistry;
import net.rasanovum.viaromana.group.GroupStore;
import net.rasanovum.viaromana.map.PathMapBounds;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.path.PathNetwork;
import net.rasanovum.viaromana.path.ScopeNetwork;

public class ClientGraphContext {
    private static final ClientGraphContext INSTANCE = new ClientGraphContext();

    public static ClientGraphContext getInstance() { return INSTANCE; }

    public View view(UUID scopeId, BlockPos source) {
        return new View(scopeId, source);
    }

    public final class View implements AutoCloseable {
        private final UUID scopeId;
        private final BlockPos source;
        private MapScope scope;
        private MapScene scene;
        private long topologyRevision = -1;
        private long groupRevision = -1;
        private CachedScope prepared;
        CompletableFuture<MapScene> sceneRequest;
        long retrySceneAt;

        private View(UUID scopeId, BlockPos source) {
            this.scopeId = scopeId;
            this.source = source;
        }

        public BlockPos source() { return source; }
        public MapScope scope() { return scope; }
        public MapScene scene() { return scene; }

        /** The observer may run on the scene worker. */
        public void whenScenePrepared(Runnable observer) {
            if (sceneRequest != null) sceneRequest.thenRun(observer);
        }

        public boolean refreshScope(Predicate<BlockPos> includesDestination) {
            boolean changed = topologyRevision != PathNetwork.TYPE.revision() || groupRevision != GroupStore.clientRevision();
            if (changed) {
                scope = getMapScope(scopeId, includesDestination, source).orElse(null);
                if (scope == null) return false;
                topologyRevision = PathNetwork.TYPE.revision();
                groupRevision = GroupStore.clientRevision();
            }
            if (retrySceneAt != 0) {
                if (scopes.get(scopeId) == prepared && System.nanoTime() - retrySceneAt < 0) return true;
                retrySceneAt = 0;
                prepared = null;
            }
            if (changed || prepared == null) refreshScene();
            if (sceneRequest != null && sceneRequest.isDone()) consumeScene();
            return scope != null;
        }

        private void refreshScene() {
            CachedScope next = preparedScope(scopeId);
            if (next == prepared) return;
            prepared = next;
            if (sceneRequest != null) sceneRequest.cancel(false);
            sceneRequest = requestMapScene(scopeId, source);
        }

        private void consumeScene() {
            try {
                scene = sceneRequest.getNow(null);
            } catch (CancellationException | CompletionException error) {
                retrySceneAt = System.nanoTime() + 1_000_000_000L;
                if (error instanceof CancellationException || error.getCause() instanceof CancellationException) return;
                ViaRomana.LOGGER.error("Failed to load map for scope {}", scopeId, error);
            } finally {
                sceneRequest = null;
            }
        }

        @Override
        public void close() {
            if (sceneRequest != null) sceneRequest.cancel(false);
            sceneRequest = null;
            retrySceneAt = 0;
            prepared = null;
            scene = null;
            scope = null;
            topologyRevision = groupRevision = -1;
        }
    }

    private static final class CachedScope {
        final int nodeCount;
        final Map<BlockPos, Set<BlockPos>> dashes;
        final CompletableFuture<Network> network;
        boolean styleDirty;
        BlockPos source;
        CompletableFuture<MapScene> scene;

        CachedScope(ScopeNetwork scope, PathGraph graph, Map<BlockPos, Set<BlockPos>> dashes) {
            nodeCount = scope.nodes().size();
            this.dashes = dashes;
            var prepare = ClientMapGraphAdapter.capture(scope, graph, dashes);
            network = CompletableFuture.supplyAsync(() -> {
                try (PerformanceEvent event = PerformanceEvent.start("map.network preparation")) {
                    return prepare.get();
                }
            }, ClientMapManager.getInstance().mapSceneExecutor());
        }

        void cancel() {
            network.cancel(false);
            if (scene != null) scene.cancel(false);
        }
    }

    private final PathGraph graph = PathNetwork.TYPE.client();
    private Deque<UUID> warmup = new ArrayDeque<>();
    private boolean terrainWarmupPending;
    private final Map<UUID, CachedScope> scopes = new HashMap<>();
    private final Map<UUID, MapArea> areas = new HashMap<>();
    public static final MapViewportConfig WARMUP_CONFIG = MapViewportConfig.fitted(PathMapStyle.PARCHMENT_BACKGROUND);
    private static final int SYNC_SCENE_MAX_NODES = 8192;

    private CachedScope preparedScope(UUID scopeId) {
        CachedScope cached = scopes.get(scopeId);
        boolean reusable = cached != null && !cached.network.isCompletedExceptionally();
        if (reusable && !cached.styleDirty) return cached;
        try (PerformanceEvent event = PerformanceEvent.start("map.network capture")) {
            ScopeNetwork scope = graph.getScope(scopeId).orElseThrow();
            var dashes = ClientMapGraphAdapter.captureDashes(scope, graph);
            if (reusable && dashes.equals(cached.dashes)) {
                cached.styleDirty = false;
                return cached;
            }
            if (cached != null) cached.cancel();
            CachedScope next = new CachedScope(scope, graph, dashes);
            scopes.put(scopeId, next);
            return next;
        }
    }

    /** Capture on the client thread before handing immutable data to the worker. */
    public CompletableFuture<Network> prepareMapNetwork(UUID scopeId) {
        return preparedScope(scopeId).network;
    }

    public void prefetchMapScene(UUID scope, BlockPos source) {
        sharedMapScene(scope, source);
    }

    /** Give each screen a cancellable copy so closing it leaves shared work intact. */
    public CompletableFuture<MapScene> requestMapScene(UUID scope, BlockPos source) {
        return sharedMapScene(scope, source).copy();
    }

    private CompletableFuture<MapScene> sharedMapScene(UUID scope, BlockPos source) {
        MapArea bounds = getMapAreaMetadata(scope);
        if (bounds == null) return CompletableFuture.completedFuture(null);
        CachedScope cached = preparedScope(scope);
        if (cached.scene == null || !Objects.equals(cached.source, source) || cached.scene.isCompletedExceptionally()) {
            cached.source = source;
            boolean immediate = cached.network.isDone() && cached.nodeCount <= SYNC_SCENE_MAX_NODES;
            boolean debug = ViaRomanaConfig.logging_enum == ViaRomanaConfig.LoggingEnum.DEBUG;
            cached.scene = cached.network.thenApplyAsync(network -> {
                try (PerformanceEvent event = PerformanceEvent.start("map.scene preparation")) {
                    return network.scene(bounds, source, debug);
                }
            }, immediate ? Runnable::run : ClientMapManager.getInstance().mapSceneExecutor());
        }
        return cached.scene;
    }

    public MapArea getMapAreaMetadata(UUID scopeId) {
        ResourceKey<Level> currentDimension = PathNetwork.TYPE.clientDimension();
        return currentDimension == null
                ? null
                : areas.computeIfAbsent(scopeId,
                        id -> graph.getScope(id).map(scope -> PathMapBounds.areaForScope(currentDimension, scope)).orElse(null));
    }

    private final ChartingSession charting = new ChartingSession();
    private ResourceKey<Level> dimension;
    private long geometryRevision;
    private TopologyChanges lastChanges = TopologyChanges.RESET;

    public record TopologyChanges(Set<UUID> changedScopeIds, Set<UUID> deletedScopeIds, boolean fullClear, boolean geometryChanged) {
        private static final TopologyChanges RESET = new TopologyChanges(Set.of(), Set.of(), true, true);
    }

    private ClientGraphContext() {
        PathNetwork.TYPE.onClientChange(this::onGraphChange);
    }

    public ChartingSession getCharting() { return charting; }

    public boolean readyFor(ResourceKey<Level> currentDimension) {
        return currentDimension != null && currentDimension.equals(dimension)
                && PathNetwork.TYPE.ready() && currentDimension.equals(PathNetwork.TYPE.clientDimension());
    }

    public long geometryRevision() { return geometryRevision; }

    public TopologyChanges getTopologyChanges(long sinceRevision) {
        if (sinceRevision == PathNetwork.TYPE.revision() - 1) return lastChanges;
        if (sinceRevision < geometryRevision) return TopologyChanges.RESET;
        Set<UUID> current = new HashSet<>();
        graph.components().forEach(component -> current.add(component.id()));
        return new TopologyChanges(Set.copyOf(current), Set.of(), false, false);
    }

    private void onGraphChange(ResourceKey<Level> nextDimension, GraphChange change, boolean replaced) {
        boolean changedDimension = !Objects.equals(dimension, nextDimension);
        if (changedDimension) {
            if (dimension != null) MapSurface.clearScreenCache();
            if (charting.isActive() || charting.isPending()) {
                charting.clear();
                HudMessageManager.queueMessage("message.via_romana.cancel_path_dimension");
            }
        }
        dimension = nextDimension;
        boolean fullClear = replaced || changedDimension;
        publishTopologyChanges(change, fullClear);
        if (fullClear) prewarm(replaced);
        else if (change.topologyChanged()) terrainWarmupPending = true;
    }

    public void flushTerrainWarmup() {
        if (!terrainWarmupPending) return;
        terrainWarmupPending = false;
        prewarm(false);
    }

    private void prewarm(boolean prepareNetworks) {
        var player = Minecraft.getInstance().player;
        BlockPos origin = player == null ? BlockPos.ZERO : player.blockPosition();
        List<MapArea> ordered = dimension == null
                ? List.of()
                : graph.getRootScopes().stream()
                        .sorted(Comparator.comparingDouble(scope -> distanceSquared(origin, scope.bounds())))
                        .map(scope -> getMapAreaMetadata(scope.id()))
                        .filter(Objects::nonNull)
                        .toList();
        MapRenderer.setWarmup(ordered, WARMUP_CONFIG, PathMapStyle::get);
        if (prepareNetworks) {
            for (MapArea area : ordered) warmup.add(area.id());
            warmNextScope(warmup);
        }
    }

    public static double distanceSquared(BlockPos pos, BoundingBox bounds) {
        double dx = Math.max(0, Math.max(bounds.minX() - pos.getX(), pos.getX() - bounds.maxX()));
        double dz = Math.max(0, Math.max(bounds.minZ() - pos.getZ(), pos.getZ() - bounds.maxZ()));
        return dx * dx + dz * dz;
    }

    public Map<UUID, Double> groupDistances(BlockPos origin, GroupRegistry registry) {
        if (origin == null) return Map.of();
        Map<UUID, Double> distances = new HashMap<>();
        for (Group group : registry.all()) {
            if (group.capital() != null)
                recordGroupDistance(distances, registry, group.id(), horizontalDistanceSqr(origin, group.capital()));
            if (group.territory() != null)
                recordGroupDistance(distances, registry, group.id(), distanceSquared(origin, group.territory().bounds()));
        }
        for (long packedSign : graph.records().keys(PathNetwork.DESTINATION, PathNetwork.SIGN)) {
            BlockPos signPos = BlockPos.of(packedSign);
            graph.getNodeBySignPos(signPos).flatMap(node -> graph.getDestination(node.getPos())).ifPresent(meta -> {
                var ref = meta.settings().group();
                if (ref != null) recordGroupDistance(distances, registry, ref.id(), horizontalDistanceSqr(origin, signPos));
            });
        }
        charting.getLinks().forEach(link -> {
            var ref = link.settings().group();
            if (ref != null) recordGroupDistance(distances, registry, ref.id(), horizontalDistanceSqr(origin, link.signPos()));
        });
        return distances;
    }

    private static void recordGroupDistance(Map<UUID, Double> distances, GroupRegistry registry, UUID groupId, double distSqr) {
        distances.merge(groupId, distSqr, Math::min);
        for (Group ancestor : registry.ancestors(groupId)) {
            distances.merge(ancestor.id(), distSqr, Math::min);
        }
    }

    private static double horizontalDistanceSqr(BlockPos a, BlockPos b) {
        double dx = a.getX() - b.getX();
        double dz = a.getZ() - b.getZ();
        return dx * dx + dz * dz;
    }

    // Queue only one speculative job so a picker can run next.
    private void warmNextScope(Deque<UUID> queue) {
        while (queue == warmup && !queue.isEmpty()) {
            UUID id = queue.removeFirst();
            if (scopes.containsKey(id) || graph.getScope(id).isEmpty()) continue;
            prepareMapNetwork(id).whenCompleteAsync((network, error) -> warmNextScope(queue), Minecraft.getInstance());
            break;
        }
    }

    private void publishTopologyChanges(GraphChange change, boolean fullClear) {
        boolean roads = fullClear || change.topologyChanged() || MapStyleApi.hasProviders();
        if (roads) geometryRevision = PathNetwork.TYPE.revision();
        if (fullClear) {
            clearPreparedScopes();
            lastChanges = TopologyChanges.RESET;
            return;
        }
        lastChanges = new TopologyChanges(change.updatedScopeIds(), change.removedScopeIds(), false, roads);
        if (change.topologyChanged()) {
            change.updatedScopeIds().forEach(this::invalidateScope);
            change.removedScopeIds().forEach(this::invalidateScope);
        } else if (roads) {
            for (UUID scopeId : change.updatedScopeIds()) {
                CachedScope cached = scopes.get(scopeId);
                if (cached != null) cached.styleDirty = true;
            }
        }
    }

    private void invalidateScope(UUID id) {
        areas.remove(id);
        CachedScope removed = scopes.remove(id);
        if (removed != null) removed.cancel();
    }

    private void clearPreparedScopes() {
        terrainWarmupPending = false;
        warmup = new ArrayDeque<>();
        var stale = List.copyOf(scopes.values());
        scopes.clear();
        stale.forEach(CachedScope::cancel);
        areas.clear();
    }

    public Optional<MapScope> getMapScope(UUID scopeId) {
        return getMapScope(scopeId, pos -> true, null);
    }

    public Optional<MapScope> getMapScope(UUID scopeId, Predicate<BlockPos> includesDestination, BlockPos sourceNode) {
        try (PerformanceEvent event = PerformanceEvent.start("map.scope projection")) {
            var player = Minecraft.getInstance().player;
            return graph.getScope(scopeId).map(scope -> MapScope.project(
                    graph, scope, GroupStore.client(), player == null ? null : player.getUUID(), includesDestination, sourceNode));
        }
    }

    public void clear() {
        charting.clear();
        clearPreparedScopes();
        MapRenderer.setWarmup(List.of(), WARMUP_CONFIG, PathMapStyle::get);
        MapSurface.clearScreenCache();
        dimension = null;
        lastChanges = TopologyChanges.RESET;
    }
}
