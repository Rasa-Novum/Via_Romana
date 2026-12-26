package net.rasanovum.viaromana.client.data;

import java.util.*;
import java.util.concurrent.CompletableFuture;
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
import net.rasanovum.rosetta.loaders.Platform;
import net.rasanovum.viaromana.api.group.Group;
import net.rasanovum.viaromana.client.HudMessageManager;
import net.rasanovum.viaromana.client.map.ClientMapGraphAdapter;
import net.rasanovum.viaromana.client.map.ClientMapGraphAdapter.Network;
import net.rasanovum.viaromana.client.map.MapNodeInfo;
import net.rasanovum.viaromana.client.map.MapScope;
import net.rasanovum.viaromana.client.map.MapScope.MapElement;
import net.rasanovum.viaromana.client.map.PathMapStyle;
import net.rasanovum.viaromana.client.map.ViaRomapaOverlay;
import net.rasanovum.viaromana.group.GroupRegistry;
import net.rasanovum.viaromana.group.GroupStore;
import net.rasanovum.viaromana.map.PathMapBounds;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.path.DestinationIcon;
import net.rasanovum.viaromana.path.PathNetwork;
import net.rasanovum.viaromana.path.ScopeNetwork;

public class ClientGraphContext {
    private static final ClientGraphContext INSTANCE = new ClientGraphContext();

    public static ClientGraphContext getInstance() {
        return INSTANCE;
    }

    private static final class CachedScope {
        final Map<BlockPos, MapNodeInfo> nodes;
        final CompletableFuture<Network> network;
        BlockPos source;
        CompletableFuture<MapScene> scene;

        CachedScope(Map<BlockPos, MapNodeInfo> nodes) {
            this.nodes = nodes;
            network = CompletableFuture.supplyAsync(() -> {
                try (PerformanceEvent event = PerformanceEvent.start("map.network preparation")) {
                    return Network.prepare(nodes);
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
    private final Map<UUID, CachedScope> scopes = new HashMap<>();
    private final Map<UUID, MapArea> areas = new HashMap<>();
    public static final MapViewportConfig WARMUP_CONFIG = MapViewportConfig.fitted(PathMapStyle.PARCHMENT_BACKGROUND);
    private static final int SYNC_SCENE_MAX_NODES = 8192;

    private CachedScope preparedScope(UUID scopeId) {
        CachedScope cached = scopes.get(scopeId);
        if (cached != null && !cached.network.isCompletedExceptionally()) return cached;
        CachedScope next = new CachedScope(ClientMapGraphAdapter.networkNodes(graph.getScope(scopeId).orElseThrow(), graph));
        scopes.put(scopeId, next);
        next.network.whenComplete((network, error) -> {
            if (error != null) Minecraft.getInstance().execute(() -> scopes.remove(scopeId, next));
        });
        return next;
    }

    /** Capture on the client thread before handing immutable data to the worker. */
    public CompletableFuture<Network> prepareMapNetwork(UUID scopeId) {
        return preparedScope(scopeId).network;
    }

    /** Give each screen a cancellable copy so closing it leaves shared work intact. */
    public CompletableFuture<MapScene> requestMapScene(UUID scope, BlockPos source) {
        MapArea bounds = getMapAreaMetadata(scope);
        if (bounds == null) return CompletableFuture.completedFuture(null);
        CachedScope cached = preparedScope(scope);
        if (cached.scene == null || !Objects.equals(cached.source, source) || cached.scene.isCompletedExceptionally()) {
            cached.source = source;
            boolean immediate = cached.network.isDone() && cached.nodes.size() <= SYNC_SCENE_MAX_NODES;
            var scene = cached.network.thenApplyAsync(network -> {
                try (PerformanceEvent event = PerformanceEvent.start("map.scene preparation")) {
                    return network.scene(bounds, source);
                }
            }, immediate ? Runnable::run : ClientMapManager.getInstance().mapSceneExecutor());
            cached.scene = scene;
            scene.whenComplete((ready, error) -> {
                if (error == null) return;
                Minecraft.getInstance().execute(() -> {
                    if (cached.scene == scene) cached.scene = null;
                });
            });
            return scene.copy();
        }
        return cached.scene.copy();
    }

    public MapArea getMapAreaMetadata(UUID scopeId) {
        ResourceKey<Level> currentDimension = PathNetwork.TYPE.clientDimension();
        return currentDimension == null ? null : areas.computeIfAbsent(scopeId,
                id -> graph.getScope(id).map(scope -> PathMapBounds.areaForScope(currentDimension, scope)).orElse(null));
    }

    private final ChartingSession charting = new ChartingSession();
    private ResourceKey<Level> dimension;
    private TopologyChanges lastChanges = new TopologyChanges(Set.of(), Set.of(), false);

    public record TopologyChanges(Set<UUID> changedScopeIds, Set<UUID> deletedScopeIds, boolean fullClear) {}

    private ClientGraphContext() {
        PathNetwork.TYPE.onClientChange(this::onGraphChange);
    }

    public ChartingSession getCharting() {
        return charting;
    }

    public boolean readyFor(ResourceKey<Level> currentDimension) {
        return currentDimension != null && currentDimension.equals(dimension)
                && PathNetwork.TYPE.ready() && currentDimension.equals(PathNetwork.TYPE.clientDimension());
    }

    public TopologyChanges getTopologyChanges(long sinceRevision) {
        if (sinceRevision != PathNetwork.TYPE.revision() - 1) {
            Set<UUID> current = new HashSet<>();
            graph.components().forEach(component -> current.add(component.id()));
            return new TopologyChanges(Set.copyOf(current), Set.of(), true);
        }
        return lastChanges;
    }

    private void onGraphChange(ResourceKey<Level> nextDimension, GraphChange change, boolean replaced) {
        boolean changedDimension = !Objects.equals(dimension, nextDimension);
        if (changedDimension) {
            if (dimension != null) MapSurface.clearScreenCache();
            clearViaRomapaOverlay();
            if (charting.isActive() || charting.isPending()) {
                charting.clear();
                HudMessageManager.queueMessage("message.via_romana.cancel_path_dimension");
            }
        }
        dimension = nextDimension;
        publishTopologyChanges(change, replaced || changedDimension);
        if (replaced && dimension != null) {
            var player = Minecraft.getInstance().player;
            BlockPos origin = player == null ? BlockPos.ZERO : player.blockPosition();
            graph.getRootScopes().stream()
                    .sorted(Comparator.comparingDouble(scope -> distanceSquared(origin, scope.bounds())))
                    .map(ScopeNetwork::id).forEach(warmup::add);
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
            if (group.capital() != null) recordGroupDistance(distances, registry, group.id(), horizontalDistanceSqr(origin, group.capital()));
            if (group.territory() != null) recordGroupDistance(distances, registry, group.id(), distanceSquared(origin, group.territory().bounds()));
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
            CachedScope cached = preparedScope(id);
            cached.network.whenCompleteAsync((network, error) -> warmNextScope(queue), Minecraft.getInstance());
            break;
        }
    }

    private void publishTopologyChanges(GraphChange change, boolean fullClear) {
        if (fullClear) {
            clearPreparedScopes();
        } else if (change.topologyChanged()) {
            change.updatedScopeIds().forEach(this::invalidateScope);
            change.removedScopeIds().forEach(this::invalidateScope);
        } else {
            for (UUID scopeId : change.updatedScopeIds()) {
                CachedScope cached = scopes.get(scopeId);
                if (cached == null) continue;
                var nodes = ClientMapGraphAdapter.networkNodes(graph.getScope(scopeId).orElseThrow(), graph);
                if (!cached.nodes.equals(nodes) || cached.network.isCompletedExceptionally()) {
                    scopes.remove(scopeId);
                    cached.cancel();
                }
            }
        }
        lastChanges = new TopologyChanges(change.updatedScopeIds(), change.removedScopeIds(), fullClear);
        if (fullClear || change.topologyChanged()) {
            List<MapArea> warmupAreas = dimension == null ? List.of() : graph.getRootScopes().stream()
                    .map(scope -> getMapAreaMetadata(scope.id())).filter(Objects::nonNull).toList();
            MapRenderer.setWarmup(warmupAreas, WARMUP_CONFIG, PathMapStyle::get);
        }
    }

    private void invalidateScope(UUID id) {
        areas.remove(id);
        CachedScope removed = scopes.remove(id);
        if (removed != null) removed.cancel();
    }

    private void clearPreparedScopes() {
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
        return graph.getScope(scopeId).map(scope -> buildMapScope(scope, includesDestination, sourceNode));
    }

    private MapScope buildMapScope(ScopeNetwork scope, Predicate<BlockPos> includesDestination, BlockPos sourceNode) {
        Map<UUID, List<MapElement.DirectDestination>> membersByGroup = new HashMap<>();
        Map<UUID, List<BlockPos>> extraOutlineByGroup = new HashMap<>();
        Map<UUID, String> fallbackNames = new HashMap<>();
        List<MapElement> elements = new ArrayList<>();
        var player = Minecraft.getInstance().player;
        UUID playerId = player == null ? null : player.getUUID();

        for (long pos : scope.nodes()) {
            var meta = graph.getDestination(pos).orElse(null);
            if (meta == null) continue;
            BlockPos position = BlockPos.of(pos);
            var settings = meta.settings();
            var group = settings.group();
            if (settings.linkType().teleportTarget() && includesDestination.test(position)) {
                MapElement.DirectDestination dest = new MapElement.DirectDestination(
                        position, Objects.requireNonNullElse(settings.name(), "Unknown"),
                        Objects.requireNonNullElse(settings.icon(), DestinationIcon.SIGNPOST),
                        settings.linkType(), meta.privateOwner());
                if (group == null) {
                    elements.add(dest);
                } else {
                    if (group.name() != null) fallbackNames.put(group.id(), group.name());
                    membersByGroup.computeIfAbsent(group.id(), k -> new ArrayList<>()).add(dest);
                }
            } else if (group != null && (playerId == null || meta.isAccessibleBy(playerId))
                    && (position.equals(sourceNode) || !settings.linkType().teleportTarget())) {
                extraOutlineByGroup.computeIfAbsent(group.id(), k -> new ArrayList<>()).add(position);
            }
        }

        GroupRegistry registry = GroupStore.client();
        Map<UUID, Group> activeGroups = new LinkedHashMap<>();
        for (UUID groupId : membersByGroup.keySet()) {
            List<Group> lineage = registry.lineage(groupId);
            if (lineage.isEmpty()) {
                activeGroups.putIfAbsent(groupId, Group.fallback(groupId, fallbackNames.get(groupId)));
            } else {
                lineage.forEach(group -> activeGroups.putIfAbsent(group.id(), group));
            }
        }

        Map<UUID, List<BlockPos>> foldedExtras = new HashMap<>();
        extraOutlineByGroup.forEach((groupId, positions) -> {
            UUID target = activeGroups.containsKey(groupId) ? groupId : nearestActiveAncestor(groupId, activeGroups, registry);
            if (target != null) foldedExtras.computeIfAbsent(target, k -> new ArrayList<>()).addAll(positions);
        });

        List<MapElement.Group> projectedRoots = new ArrayList<>();
        for (Group group : activeGroups.values()) {
            if (!activeGroups.containsKey(group.parentId())) {
                projectedRoots.add(projectGroup(
                        group, List.of(), activeGroups, registry, membersByGroup, foldedExtras, new ArrayList<>()));
            }
        }
        projectedRoots.sort(Comparator.comparing(MapElement.Group::name, String.CASE_INSENSITIVE_ORDER));
        elements.addAll(projectedRoots);

        return new MapScope(scope.id(), scope.bounds(), List.copyOf(elements));
    }

    private static UUID nearestActiveAncestor(UUID groupId, Map<UUID, Group> activeGroups, GroupRegistry registry) {
        List<Group> lineage = registry.lineage(groupId);
        for (int i = lineage.size() - 1; i >= 0; i--) {
            UUID ancestorId = lineage.get(i).id();
            if (activeGroups.containsKey(ancestorId)) return ancestorId;
        }
        return null;
    }

    private static MapElement.Group projectGroup(
            Group meta, List<String> parentLineage, Map<UUID, Group> activeGroups,
            GroupRegistry registry, Map<UUID, List<MapElement.DirectDestination>> membersByGroup,
            Map<UUID, List<BlockPos>> extraOutlineByGroup, List<Long> parentPositions) {
        UUID groupId = meta.id();
        List<String> lineage = new ArrayList<>(parentLineage);
        lineage.add(meta.name());

        List<Long> subtreePositions = new ArrayList<>();
        List<MapElement.Group> projectedChildren = new ArrayList<>();
        int totalDestinations = 0;
        for (Group child : registry.children(groupId)) {
            if (activeGroups.containsKey(child.id())) {
                MapElement.Group projected = projectGroup(
                        activeGroups.get(child.id()), lineage, activeGroups, registry,
                        membersByGroup, extraOutlineByGroup, subtreePositions);
                projectedChildren.add(projected);
                totalDestinations += projected.totalDestinations();
            }
        }

        List<MapElement.DirectDestination> directMembers = membersByGroup.getOrDefault(groupId, List.of());
        totalDestinations += directMembers.size();
        List<BlockPos> extras = extraOutlineByGroup.getOrDefault(groupId, List.of());
        List<BlockPos> directOutline = new ArrayList<>(directMembers.size() + extras.size());
        directMembers.forEach(member -> directOutline.add(member.position()));
        directOutline.addAll(extras);
        directOutline.forEach(pos -> subtreePositions.add(pos.asLong()));
        parentPositions.addAll(subtreePositions);

        BlockPos anchor = meta.capital() != null ? meta.capital() : ScopeNetwork.calculateCenter(subtreePositions);
        BoundingBox bounds = ScopeNetwork.fromPacked(subtreePositions);
        return new MapElement.Group(
                meta.id(), meta.parentId(), meta.name(), meta.emblem(), anchor, bounds,
                projectedChildren, directMembers, directOutline, totalDestinations,
                meta.territory(), meta.resolveColor(), lineage);
    }

    public void clear() {
        clearViaRomapaOverlay();
        charting.clear();
        clearPreparedScopes();
        MapRenderer.setWarmup(List.of(), WARMUP_CONFIG, PathMapStyle::get);
        MapSurface.clearScreenCache();
        dimension = null;
        lastChanges = new TopologyChanges(Set.of(), Set.of(), true);
    }

    private static void clearViaRomapaOverlay() {
        if (Platform.INSTANCE.isModLoaded("via_romapa")) {
            ViaRomapaOverlay.clear();
        }
    }
}
