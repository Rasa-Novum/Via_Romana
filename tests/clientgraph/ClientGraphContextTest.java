package net.rasanovum.viaromana.client.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.cartography.client.gui.MapRenderer;
import net.rasanovum.cartography.client.map.MapScene;
import net.rasanovum.cartography.map.MapArea;
import net.rasanovum.cartography.map.storage.ClientMapManager;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.api.client.MapStyleApi;
import net.rasanovum.viaromana.api.group.GroupEmblem;
import net.rasanovum.viaromana.api.group.Group;
import net.rasanovum.viaromana.api.group.Group.Governance;
import net.rasanovum.viaromana.client.map.ClientMapGraphAdapter;
import net.rasanovum.viaromana.client.map.ClientMapGraphAdapter.Network;
import net.rasanovum.viaromana.client.map.MapNodeInfo;
import net.rasanovum.viaromana.client.map.MapScope;
import net.rasanovum.viaromana.client.integration.ExternalMapOverlayData;
import net.rasanovum.viaromana.group.GroupStore;
import net.rasanovum.viaromana.map.PathRasterizer;
import net.rasanovum.viaromana.map.PathRasterizer.Segment;
import net.rasanovum.viaromana.network.packets.GroupSyncS2C;
import net.rasanovum.viaromana.path.DestinationIcon;
import net.rasanovum.viaromana.path.DestinationLinkType;
import net.rasanovum.viaromana.path.DestinationMetadata;
import net.rasanovum.viaromana.path.DestinationSettings;
import net.rasanovum.viaromana.path.Node;
import net.rasanovum.viaromana.path.NodeType;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.path.PathNetwork;

public final class ClientGraphContextTest {
    private static final BlockPos A = new BlockPos(0, 64, 0);
    private static final BlockPos B = new BlockPos(16, 64, 0);
    private static final BlockPos C = new BlockPos(32, 64, 0);
    private static final BlockPos D = new BlockPos(48, 64, 0);

    private static void permissionMatrix() {
        var graph = new PathGraph();
        var player = new net.minecraft.world.entity.player.Player();
        var serverPlayer = new net.minecraft.server.level.ServerPlayer();
        graph.createConnectedPath(List.of(sample(A), sample(B)), player.getUUID());
        graph.setRecord(B.asLong(), PathNetwork.OWNER, serverPlayer.getUUID());
        graph.createConnectedPath(List.of(sample(B), sample(C)), null);
        var permissions = net.rasanovum.viaromana.ViaRomanaPermissions.PATH_EDIT;
        var any = net.rasanovum.viaromana.ViaRomanaPermissions.PATH_EDIT_ANY;
        require(graph.canEditNode(player, B.asLong()), "before sync default allows all edits");
        permissions.override(serverPlayer, false);
        any.override(serverPlayer, true);
        require(!graph.canEditNode(serverPlayer, B.asLong()), "any cannot bypass base edit denial");
        require(!graph.canEditNode(serverPlayer, C.asLong()), "unowned cannot bypass base edit denial");
        permissions.override(serverPlayer, true);
        any.override(serverPlayer, false);
        require(!graph.canEditNode(serverPlayer, A.asLong()), "foreign node requires edit_any");
        require(graph.canEditNode(serverPlayer, B.asLong()), "own node requires only edit");
        require(graph.canEditNode(serverPlayer, C.asLong()), "unowned node requires only edit");
        any.override(serverPlayer, true);
        require(graph.canEditNode(serverPlayer, A.asLong()), "edit_any allows foreign node");
        net.rasanovum.rosetta.permission.Permissions.applyClientSync(Map.of(
                permissions.id(), true, any.id(), false));
        require(!graph.canEditNode(player, B.asLong()), "client synced ownership restriction");
        require(graph.canEditNode(player, A.asLong()), "client can edit own node");
        require(graph.canEditNode(player, C.asLong()), "client can edit unowned node");
        net.rasanovum.rosetta.permission.Permissions.applyClientSync(Map.of(
                permissions.id(), false, any.id(), true));
        require(!graph.canEditNode(player, A.asLong()), "client base denial takes precedence");
        net.rasanovum.rosetta.permission.Permissions.applyClientSync(null);
        require(graph.canEditNode(player, B.asLong()), "disconnect clears cached client permissions");
    }

    private static void destinationCandidates() {
        PathGraph graph = new PathGraph();
        graph.createConnectedPath(List.of(sample(A), sample(B)), null);
        graph.createConnectedPath(List.of(sample(C), sample(D)), null);
        var west = graph.getScope(graph.component(A.asLong()).id()).orElseThrow();
        var east = graph.getScope(graph.component(C.asLong()).id()).orElseThrow();
        var sign = new DestinationSettings(DestinationLinkType.DESTINATION, "Inn", DestinationIcon.SIGNPOST, null, null);
        graph.setDestination(A.asLong(), new DestinationMetadata(A.asLong(), null, sign));
        var first = graph.destinationNodes(west);
        require(first.size() == 1 && first == graph.destinationNodes(west), "projection repeated candidate discovery");
        try {
            first.clear();
            throw new AssertionError("a caller could mutate the shared destination list");
        } catch (UnsupportedOperationException expected) {
        }
        require(graph.destinationNodes(east).isEmpty(), "destination candidates crossed networks");
        graph.setDestination(C.asLong(), new DestinationMetadata(C.asLong(), null, sign));
        require(graph.destinationNodes(east).size() == 1, "linking a sign retained an empty result");
        graph.setRecord(C.asLong(), PathNetwork.DESTINATION, null);
        require(graph.destinationNodes(east).isEmpty(), "unlinking a sign left a candidate");
        var previous = graph.destinationNodes(west);
        graph.apply(true, List.of(), List.of(graph.snapshot(west.id(), true)));
        var current = graph.destinationNodes(west);
        require(current.get(0) != previous.get(0) && current.get(0) == graph.node(A.asLong()).orElseThrow(),
                "same-ID replacement retained a node from the previous graph");
        graph.clear();
        require(graph.destinationNodes(west).isEmpty() && first.size() == 1, "clear changed an in-flight snapshot or kept old nodes");
    }

    public static void main(String[] args) {
        permissionMatrix();
        destinationCandidates();
        unstyledGeometry();
        ClientGraphContext context = ClientGraphContext.getInstance();
        ClientMapManager manager = ClientMapManager.getInstance();
        PathGraph graph = PathNetwork.TYPE.client();
        require(!context.readyFor(PathNetwork.TYPE.clientDimension()), "chart allowed before first snapshot");
        graph.createConnectedPath(List.of(sample(A), sample(B)), null);
        require(context.readyFor(PathNetwork.TYPE.clientDimension()), "chart blocked after snapshot");
        require(!context.readyFor(new ResourceKey<>("nether")), "wrong dimension accepted");
        UUID scope = graph.getOrDiscoverNetwork(graph.node(A.asLong()).orElseThrow()).id();
        MapArea firstArea = context.getMapAreaMetadata(scope);
        var initialPlan = MapRenderer.ordered;
        require(initialPlan.equals(List.of(firstArea)), "terrain warmup missed the initial map area");
        require(manager.pending() == 0, "topology publication or area lookup queued scene preparation");

        CompletableFuture<Network> firstPreparation = context.prepareMapNetwork(scope);
        require(manager.pending() == 1 && !firstPreparation.isDone(), "initial preparation was not queued");
        graph.setRecord(A.asLong(), PathNetwork.OWNER, UUID.randomUUID());
        CompletableFuture<Network> ownerWhilePending = context.prepareMapNetwork(scope);
        require(ownerWhilePending == firstPreparation && !ownerWhilePending.isDone(),
                "metadata edit replaced pending preparation for identical topology and style");
        manager.completeNext();
        Network first = ownerWhilePending.join();
        require(first.scene(firstArea, A, false).revealedAt(1).test(B), "initial network lost nodes");
        require(firstPreparation.join() == first && manager.pending() == 0,
                "non-rendered metadata edit queued a redundant preparation");

        graph.setRecord(A.asLong(), PathNetwork.OWNER, UUID.randomUUID());
        Network retained = context.prepareMapNetwork(scope).join();
        require(retained == first, "record-only owner edit rebuilt identical network");
        require(context.getMapAreaMetadata(scope) == firstArea, "record-only edit evicted map area");
        require(MapRenderer.ordered == initialPlan, "record-only edit restarted terrain warmup");
        require(manager.pending() == 0, "owner edit queued unnecessary preparation");

        require(lines(first.scene(firstArea, A, false)).equals(List.of(new MapScene.Line(A, B, 0, 1))),
                "packed edges differ from direct capture");
        var snapshot = ClientMapGraphAdapter.capture(graph.getScope(scope).orElseThrow(), graph, Map.of());
        long roadRevision = context.geometryRevision();
        graph.setDestination(B.asLong(), new DestinationMetadata(B.asLong(), null,
                new DestinationSettings(DestinationLinkType.DESTINATION, "New name", DestinationIcon.SIGNPOST, null, null)));
        require(context.geometryRevision() == roadRevision, "renaming invalidated overlay geometry");
        var markers = ExternalMapOverlayData.capture(context.getTopologyChanges(roadRevision));
        require(!markers.fullClear() && markers.networks().isEmpty() && markers.destinations().get(scope).size() == 1,
                "batched metadata changes rebuilt roads or lost markers");
        require(context.getTopologyChanges(roadRevision - 1).fullClear(), "skipped topology edit retained stale roads");
        require(context.prepareMapNetwork(scope) == firstPreparation, "renaming rebuilt the unstyled network");
        graph.setRecord(B.asLong(), PathNetwork.DESTINATION, null);
        int[] styleChecks = { 0 };
        MapStyleApi.register(new MapStyleApi.Provider() {
            @Override
            public ResourceLocation id() {
                return new ResourceLocation("test:record_style");
            }

            @Override
            public Boolean dashed(PathGraph graph, long first, long second) {
                styleChecks[0]++;
                return graph.records().get(A.asLong(), PathNetwork.STYLE).orElse(false);
            }
        });

        graph.setRecord(A.asLong(), PathNetwork.STYLE, true);
        require(context.geometryRevision() == PathNetwork.TYPE.revision(), "style provider missed a record change");
        require(manager.pending() == 0 && styleChecks[0] == 0, "style change eagerly captured or queued preparation");
        CompletableFuture<Network> styledPreparation = context.prepareMapNetwork(scope);
        require(manager.pending() == 1 && !styledPreparation.isDone(), "style edit failed to queue preparation");
        require(context.getMapAreaMetadata(scope) == firstArea, "style edit evicted map area");
        manager.completeNext();
        Network styled = styledPreparation.join();
        require(styled != first, "style edit retained stale prepared network");
        int captureChecks = styleChecks[0];
        require(captureChecks == 1, "expected one style check per undirected edge");
        graph.setRecord(A.asLong(), PathNetwork.OWNER, UUID.randomUUID());
        graph.setRecord(A.asLong(), PathNetwork.OWNER, UUID.randomUUID());
        require(context.prepareMapNetwork(scope) == styledPreparation && styleChecks[0] == 2 * captureChecks,
                "metadata burst should recheck styles once and retain unchanged preparation");
        require(lines(styled.scene(firstArea, A, false)).get(0).dashed(), "new style was not captured");

        graph.createConnectedPath(List.of(sample(B), sample(C)), null);
        require(lines(snapshot.get().scene(firstArea, A, false)).equals(lines(first.scene(firstArea, A, false))),
                "packed snapshot read later graph mutations");
        MapArea extendedArea = context.getMapAreaMetadata(scope);
        require(extendedArea != firstArea, "topology edit retained map area object");
        require(extendedArea.worldMaxX() > firstArea.worldMaxX(), "topology bounds were not recomputed");
        CompletableFuture<Network> extendedPreparation = context.prepareMapNetwork(scope);
        require(manager.pending() == 1 && !extendedPreparation.isDone(), "topology edit retained prepared network");

        graph.setRecord(A.asLong(), PathNetwork.STYLE, false);
        CompletableFuture<Network> afterPendingEdit = context.prepareMapNetwork(scope);
        require(extendedPreparation.isCancelled() && !afterPendingEdit.isDone(),
                "metadata edit did not supersede pending preparation");
        require(context.getMapAreaMetadata(scope) == extendedArea, "pending metadata edit evicted map area");
        manager.completeNext();
        require(manager.pending() == 1 && !afterPendingEdit.isDone(),
                "completion of old preparation did not queue the revised style");
        manager.completeNext();
        Network revised = afterPendingEdit.join();
        require(revised.scene(extendedArea, A, false).revealedAt(1).test(C), "pending edit lost topology");
        require(lines(revised.scene(extendedArea, A, false)).stream().noneMatch(MapScene.Line::dashed),
                "pending edit retained stale style");

        graph.createConnectedPath(List.of(sample(C), sample(D)), null);
        CompletableFuture<Network> abandoned = context.prepareMapNetwork(scope);
        CompletableFuture<MapScene> scene = context.requestMapScene(scope, A);
        require(manager.pending() == 1 && !abandoned.isDone(), "clear scenario lacks pending preparation");
        long previousRevision = PathNetwork.TYPE.revision() - 1;
        require(!context.getTopologyChanges(previousRevision).changedScopeIds().isEmpty(), "Missing pre-clear delta");
        context.clear();
        var cleared = context.getTopologyChanges(previousRevision);
        require(cleared.fullClear() && cleared.changedScopeIds().isEmpty() && cleared.deletedScopeIds().isEmpty(),
                "Disconnect retained a topology delta from the prior session");
        manager.completeNext();
        require(abandoned.isCancelled() && scene.isCompletedExceptionally() && manager.pending() == 0,
                "clear allowed a stale scene request to prepare another network");
        // Restore the client dimension through graph publication after the simulated disconnect.
        graph.setRecord(A.asLong(), PathNetwork.OWNER, UUID.randomUUID());
        verifySceneRefresh(context, graph, manager, scope);

        PathNetwork.TYPE.fire(net.rasanovum.nexus.GraphChange.noop(), true);
        require(manager.pending() == 1, "snapshot sync did not pre-prepare root scope network");
        manager.completeNext();
        CompletableFuture<MapScene> prewarmed = context.requestMapScene(scope, A);
        require(prewarmed.isDone() && manager.pending() == 0 && prewarmed.join().revealedAt(0).test(A),
                "first open after snapshot sync did not resolve synchronously");

        verifyRecursiveMapScopeProjection(context, graph);
        verifyGroupFromEverySign(context, graph);
        verifyUnregisteredGroup(context, graph);
        verifyGroupOrder(context, graph);
        verifyStablePaths();
        verifyWarmup(context, graph, manager);

        System.out.println(
                "ClientGraphContextTest passed: metadata retention, style reprepare, topology, pending, clear, recursive MapScope");
    }

    private static void verifySceneRefresh(ClientGraphContext context, PathGraph graph, ClientMapManager manager, UUID scope) {
        context.prefetchMapScene(scope, A);
        require(manager.pending() == 1, "prefetch did not dispatch network work");
        CompletableFuture<MapScene> current = context.requestMapScene(scope, A);
        var opening = context.view(scope, A);
        opening.refreshScope(pos -> true);
        require(manager.pending() == 1 && opening.scene() == null, "opening duplicated or waited for prefetched work");
        manager.completeNext();
        require(!current.isDone() && manager.pending() == 1, "scene was not queued on the worker");
        manager.completeNext();
        MapScene currentScene = current.join();
        require(currentScene != null && currentScene.revealedAt(1).test(D),
                "new scene did not use the current network");

        require(opening.scene() == null && opening.refreshScope(pos -> true) && opening.scene() == currentScene,
                "completed prefetch was not consumed on the next refresh");
        int submissions = Minecraft.getInstance().submissions;
        var viewport = context.view(scope, A);
        viewport.refreshScope(pos -> true);
        require(viewport.scene() == currentScene && manager.pending() == 0 && Minecraft.getInstance().submissions == submissions,
                "cached departure queued work or waited for a worker");
        graph.setRecord(A.asLong(), PathNetwork.OWNER, UUID.randomUUID());
        require(context.requestMapScene(scope, A).getNow(null) == currentScene,
                "owner-only edit discarded a valid scene");
        require(ViaRomana.LOGGER.scenes == 0, "scene timing leaked without debug logging");
        ViaRomanaConfig.logging_enum = ViaRomanaConfig.LoggingEnum.DEBUG;
        CompletableFuture<MapScene> other = context.requestMapScene(scope, B);
        require(other.isDone() && manager.pending() == 0 && other.join().revealedAt(0).test(B),
                "ready network did not resolve a different departure synchronously");
        viewport.close();
        viewport = context.view(scope, B);
        viewport.refreshScope(pos -> true);
        MapScene replacement = viewport.scene();
        require(ViaRomana.LOGGER.scenes == 1, "debug timing must log only once for a reused scene");
        require(replacement == other.join() && Minecraft.getInstance().submissions == submissions,
                "sync departure did not resolve without an async bounce");
        graph.setRecord(A.asLong(), PathNetwork.STYLE, true);
        CompletableFuture<MapScene> restyled = context.requestMapScene(scope, B);
        require(!restyled.isDone() && manager.pending() == 1, "style edit retained stale scene");
        restyled.cancel(false);
        viewport.refreshScope(pos -> true);
        require(viewport.scene() == replacement && manager.pending() == 1, "refresh dropped the visible scene or duplicated work");
        while (manager.pending() > 0) manager.completeNext();
        require(ViaRomana.LOGGER.scenes == 2, "background rebuild missing debug timing");
        ViaRomanaConfig.logging_enum = ViaRomanaConfig.LoggingEnum.NONE;
        require(viewport.scene() == replacement && Minecraft.getInstance().submissions == submissions,
                "worker published the scene or queued a client callback");
        viewport.refreshScope(pos -> true);
        require(viewport.scene() != replacement && viewport.scene().revealedAt(0).test(B) && viewport.sceneRequest == null,
                "refresh did not consume the replacement scene");

        MapScene visible = viewport.scene();
        graph.setRecord(A.asLong(), PathNetwork.STYLE, false);
        viewport.refreshScope(pos -> true);
        viewport.sceneRequest.completeExceptionally(new IllegalStateException("simulated failure"));
        viewport.refreshScope(pos -> true);
        viewport.refreshScope(pos -> true);
        require(ViaRomana.LOGGER.failures == 1 && viewport.retrySceneAt != 0 && viewport.scene() == visible,
                "failed request did not retain the scene and back off");
        long deadline = viewport.retrySceneAt;
        GroupStore.applyClientSync(PathNetwork.TYPE.clientDimension(), GroupSyncS2C.Mode.SNAPSHOT, null, List.of());
        viewport.refreshScope(pos -> true);
        require(viewport.sceneRequest == null && viewport.retrySceneAt == deadline, "group refresh bypassed scene backoff");
        graph.setRecord(A.asLong(), PathNetwork.OWNER, UUID.randomUUID());
        viewport.refreshScope(pos -> true);
        require(viewport.sceneRequest == null && viewport.retrySceneAt == deadline, "metadata refresh bypassed scene backoff");
        while (manager.pending() > 0) manager.completeNext();
        viewport.retrySceneAt = System.nanoTime() - 1;
        viewport.refreshScope(pos -> true);
        require(viewport.scene() != visible && viewport.retrySceneAt == 0, "retry did not consume the shared result");

        graph.setRecord(A.asLong(), PathNetwork.STYLE, true);
        viewport.refreshScope(pos -> true);
        var failed = context.prepareMapNetwork(scope);
        failed.completeExceptionally(new IllegalStateException("failed network"));
        viewport.refreshScope(pos -> true);
        graph.setRecord(A.asLong(), PathNetwork.OWNER, UUID.randomUUID());
        viewport.refreshScope(pos -> true);
        require(viewport.sceneRequest == null && manager.pending() == 1 && ViaRomana.LOGGER.failures == 2,
                "metadata change restarted a failed network during backoff");
        graph.createConnectedPath(List.of(sample(D), sample(new BlockPos(64, 64, 0))), null);
        viewport.refreshScope(pos -> true);
        require(viewport.retrySceneAt == 0 && viewport.sceneRequest != null, "old backoff blocked replacement topology");
        var canceled = viewport.sceneRequest;
        viewport.close();
        while (manager.pending() > 0) manager.completeNext();
        require(canceled.isCancelled() && viewport.scene() == null && ViaRomana.LOGGER.failures == 2,
                "closing a pending view leaked its scene or logged cancellation");
    }

    private static void verifyGroupFromEverySign(ClientGraphContext context, PathGraph graph) {
        UUID id = UUID.randomUUID();
        var west = Group.fallback(id, "West");
        GroupStore.applyClientSync(new ResourceKey<>("overworld"), GroupSyncS2C.Mode.SNAPSHOT, null, List.of(west));
        var ref = new DestinationSettings.GroupRef(id, west.name());
        var settings = new DestinationSettings(DestinationLinkType.DESTINATION, "Travel Destination",
                DestinationIcon.SIGNPOST, ref, null);
        UUID scope = graph.getOrDiscoverNetwork(graph.node(B.asLong()).orElseThrow()).id();
        graph.setDestination(D.asLong(), new DestinationMetadata(D.asLong(), null,
                new DestinationSettings(DestinationLinkType.ACCESS, "West gate", DestinationIcon.SIGNPOST, ref, null)));
        graph.setDestination(B.asLong(), new DestinationMetadata(B.asLong(), null, settings));
        graph.setDestination(C.asLong(), new DestinationMetadata(C.asLong(), null, settings));
        for (int count : List.of(2, 3)) {
            if (count == 3) graph.setDestination(D.asLong(), new DestinationMetadata(D.asLong(), null, settings));
            var outside = context.getMapScope(scope, pos -> true, A).orElseThrow();
            var group = (MapScope.GroupMarker) outside.elements().get(0);
            require(group.totalDestinations() == count && group.outlinePositions().size() == 3,
                    "access-only signs should extend the outline without counting as destinations");
            for (var source : List.of(B, C, D)) {
                var inside = context.getMapScope(scope, pos -> !pos.equals(source), source).orElseThrow();
                require(inside.equals(outside), "West changed when departing from " + source);
            }
        }

        var privateSign = new DestinationSettings(DestinationLinkType.PRIVATE, "Private", DestinationIcon.SIGNPOST, ref, null);
        graph.setDestination(C.asLong(), new DestinationMetadata(C.asLong(), UUID.randomUUID(), privateSign));
        Minecraft.getInstance().player = new Minecraft.Player();
        var restricted = context.getMapScope(scope, pos -> !pos.equals(C), C).orElseThrow();
        var visible = (MapScope.GroupMarker) restricted.elements().get(0);
        require(visible.totalDestinations() == 2 && !visible.outlinePositions().contains(C),
                "an inaccessible departure should not change the destination count or outline");
    }

    private static void verifyUnregisteredGroup(ClientGraphContext context, PathGraph graph) {
        UUID scope = graph.component(A.asLong()).id();
        UUID id = UUID.randomUUID();
        var saved = new DestinationSettings.GroupRef(id, "West");
        var gate = new DestinationSettings(DestinationLinkType.ACCESS, "Gate", DestinationIcon.SIGNPOST, saved, null);
        graph.setDestination(A.asLong(), new DestinationMetadata(A.asLong(), null, gate));
        var sign = new DestinationSettings(DestinationLinkType.DESTINATION, "Inn", DestinationIcon.SIGNPOST, saved, null);
        graph.setDestination(B.asLong(), new DestinationMetadata(B.asLong(), null, sign));
        var elements = context.getMapScope(scope, B::equals, A).orElseThrow().elements();
        var marker = (MapScope.GroupMarker) elements.get(0);
        require(elements.size() == 1 && marker.id().equals(id) && marker.name().equals("West")
                && marker.members().get(0).parentId().equals(id), "missing registry entry lost the saved group or tooltip parent");
        require(marker.totalDestinations() == 1 && marker.position().equals(new BlockPos(8, 64, 0)),
                "an entrance should affect the center but not the count");
        require(context.getMapScope(scope, pos -> false, A).orElseThrow().elements().isEmpty(),
                "an entrance created a group without a visible destination");
    }

    private static void verifyGroupOrder(ClientGraphContext context, PathGraph graph) {
        var first = Group.fallback(UUID.randomUUID(), "West");
        var second = Group.fallback(UUID.randomUUID(), "West");
        var child = Group.fallback(UUID.randomUUID(), "Harbor").with(d -> d.parent(first.id()));
        GroupStore.applyClientSync(new ResourceKey<>("overworld"), GroupSyncS2C.Mode.SNAPSHOT, null, List.of(second, first, child));
        var scope = graph.getOrDiscoverNetwork(graph.node(A.asLong()).orElseThrow());
        var sites = scope.nodes().stream().limit(2).map(BlockPos::of).toList();
        for (int i = 0; i < 2; i++) {
            var group = i == 0 ? child : second;
            var ref = new DestinationSettings.GroupRef(group.id(), group.name());
            var settings = new DestinationSettings(DestinationLinkType.DESTINATION, "Inn", DestinationIcon.SIGNPOST, ref, null);
            long pos = sites.get(i).asLong();
            graph.setDestination(pos, new DestinationMetadata(pos, null, settings));
        }
        var elements = context.getMapScope(scope.id(), sites::contains, null).orElseThrow().elements();
        require(elements.size() == 2 && ((MapScope.GroupMarker) elements.get(0)).id().equals(first.id()),
                "equally named roots lost the discovery order of their destinations");
    }

    private static void verifyWarmup(ClientGraphContext context, PathGraph graph, ClientMapManager manager) {
        var previous = MapRenderer.ordered;
        graph.clear();
        graph.createConnectedPath(List.of(sample(C), sample(D)), null);
        graph.createConnectedPath(List.of(sample(A), sample(B)), null);
        require(MapRenderer.ordered == previous, "terrain warmup ran mid-batch");
        context.flushTerrainWarmup();
        var batched = MapRenderer.ordered;
        context.flushTerrainWarmup();
        require(MapRenderer.ordered == batched && batched.size() == 2, "terrain warmup did not run once for the batch");
        UUID near = graph.component(A.asLong()).id();
        UUID far = graph.component(C.asLong()).id();
        PathNetwork.TYPE.fire(net.rasanovum.nexus.GraphChange.noop(), true);
        require(MapRenderer.ordered.stream().map(MapArea::id).toList().equals(List.of(near, far)), "terrain priority");
        require(manager.pending() == 1, "queued multiple speculative jobs");
        manager.completeNext();
        require(context.prepareMapNetwork(near).isDone() && manager.pending() == 1, "network priority");
        manager.completeNext();
        require(context.prepareMapNetwork(far).isDone() && manager.pending() == 0, "network warmup did not finish");
        graph.clear();
        context.clear();
        var cleared = MapRenderer.ordered;
        context.flushTerrainWarmup();
        require(cleared.isEmpty() && MapRenderer.ordered == cleared, "disconnect kept pending terrain work");
    }

    private static void verifyRecursiveMapScopeProjection(ClientGraphContext context, PathGraph graph) {
        UUID continentId = UUID.randomUUID();
        UUID countryId = UUID.randomUUID();
        UUID cityId = UUID.randomUUID();
        UUID emptyBranchId = UUID.randomUUID();

        Group continent = new Group(
                continentId, null, "Europa", GroupEmblem.defaultEmblem(), null, Governance.CLOSED, null, null, null, 0x778899);
        Group country = new Group(
                countryId, continentId, "Roman Empire", GroupEmblem.defaultEmblem(), null, Governance.PROTECTED, A, null, null, null);
        Group city = new Group(
                cityId, countryId, "Ostia", GroupEmblem.defaultEmblem(), null, Governance.OPEN, null, null, null, null);
        Group emptyBranch = new Group(
                emptyBranchId, continentId, "Empty Province", GroupEmblem.defaultEmblem(), null, Governance.OPEN, null, null, null, null);

        GroupStore.applyClientSync(
                new ResourceKey<>("overworld"),
                GroupSyncS2C.Mode.SNAPSHOT,
                null,
                List.of(continent, country, city, emptyBranch));

        graph.setDestination(A.asLong(), new DestinationMetadata(A.asLong(), null,
                new DestinationSettings(DestinationLinkType.ACCESS, "Station", DestinationIcon.SIGNPOST, null, null)));
        graph.setDestination(D.asLong(), new DestinationMetadata(D.asLong(), null,
                new DestinationSettings(DestinationLinkType.ACCESS, "Road entrance", DestinationIcon.SIGNPOST,
                        new DestinationSettings.GroupRef(emptyBranchId, "Empty Province"), null)));

        graph.setDestination(
                B.asLong(),
                new DestinationMetadata(
                        B.asLong(),
                        null,
                        new DestinationSettings(
                                DestinationLinkType.DESTINATION,
                                "Harbor",
                                DestinationIcon.SIGNPOST,
                                new DestinationSettings.GroupRef(cityId, "Ostia"),
                                null)));
        graph.setDestination(
                C.asLong(),
                new DestinationMetadata(
                        C.asLong(),
                        null,
                        new DestinationSettings(
                                DestinationLinkType.DESTINATION,
                                "Forum",
                                DestinationIcon.SIGNPOST,
                                new DestinationSettings.GroupRef(countryId, "Roman Empire"),
                                null)));

        UUID scopeId = graph.getOrDiscoverNetwork(graph.node(B.asLong()).orElseThrow()).id();
        MapScope mapScope = context.getMapScope(scopeId).orElseThrow();
        require(mapScope.elements().size() == 1, "expected single projected root continent");
        MapScope.GroupMarker projectedContinent = (MapScope.GroupMarker) mapScope.elements().get(0);
        require(projectedContinent.id().equals(continentId), "wrong projected root");
        require(projectedContinent.children().size() == 1, "empty sibling branch should be pruned from MapScope");
        require(projectedContinent.metadata().resolveColor() == 0x778899, "group color lost in projection");
        require(projectedContinent.totalDestinations() == 2, "total destination count mismatch");
        MapScope.GroupMarker projectedCountry = projectedContinent.children().get(0);
        require(projectedCountry.position().equals(A), "capital anchor override lost on MapScope projection");
        List<BlockPos> outline = new ArrayList<>();
        projectedContinent.visitOutline(outline::add);
        require(outline.size() == 3 && outline.containsAll(List.of(B, C, D))
                && projectedContinent.position().equals(C) && projectedContinent.bounds().maxX() == D.getX(),
                "a sibling entrance should contribute once to the visible ancestor's outline, bounds and center");
        require(projectedCountry.parentId().equals(continentId) && projectedCountry.members().get(0).parentId().equals(countryId),
                "group and destination tooltips lost their respective parents");
        require(projectedCountry.members().size() == 1 && projectedCountry.children().size() == 1,
                "country should hold direct member + city child");
        require(projectedCountry.children().get(0).lineage().equals("Europa › Roman Empire › Ostia"),
                "projected lineage mismatch");
        List<UUID> visitedGroups = new ArrayList<>();
        projectedContinent.visitGroups(group -> visitedGroups.add(group.id()));
        require(visitedGroups.equals(List.of(continentId, countryId, cityId)), "group traversal lost or reordered a branch");
        require(projectedContinent.anyMember(member -> member.position().equals(B)), "descendant member missing");
        require(!projectedContinent.anyMember(member -> member.position().equals(D)), "unexpected descendant member");
        require(graph.getNodeBySignPos(A).isPresent(), "access sign lost its departure node");
        var scene = context.requestMapScene(scopeId, A);
        ClientMapManager manager = ClientMapManager.getInstance();
        while (manager.pending() > 0) manager.completeNext();
        require(scene.join().revealedAt(0).test(A), "access sign did not seed the departure reveal");
        var picker = context.getMapScope(scopeId, B::equals, C).orElseThrow();
        MapScope.GroupMarker pickerRoot = (MapScope.GroupMarker) picker.elements().get(0);
        require(pickerRoot.equals(projectedContinent),
                "opening inside a group changed its membership, outline or destination count");
        var filtered = context.getMapScope(scopeId, C::equals, A).orElseThrow();
        var filteredRoot = (MapScope.GroupMarker) filtered.elements().get(0);
        require(filteredRoot.totalDestinations() == 1 && !filteredRoot.anyMember(member -> member.position().equals(B)),
                "a filtered non-source destination was counted");
        require(pickerRoot.children().get(0).outlinePositions().contains(C),
                "picker group outline must retain the current source sign");
        var bounds = pickerRoot.bounds();
        require(C.getX() >= bounds.minX() && C.getX() <= bounds.maxX()
                && C.getZ() >= bounds.minZ() && C.getZ() <= bounds.maxZ(),
                "picker group bounds must enclose the current source sign");
        var external = ExternalMapOverlayData.capture(context.getTopologyChanges(Long.MIN_VALUE));
        require(external.destinations().get(scopeId).stream().map(ExternalMapOverlayData.DestinationOverlay::position)
                .collect(java.util.stream.Collectors.toSet()).equals(Set.of(B, C)),
                "external map exposed an access sign as a destination");
        GroupStore.applyClientSync(new ResourceKey<>("overworld"), GroupSyncS2C.Mode.UPSERT, null,
                List.of(continent.with(d -> d.color(0x112233))));
        MapScope updated = context.getMapScope(scopeId).orElseThrow();
        require(((MapScope.GroupMarker) updated.elements().get(0)).metadata().resolveColor() == 0x112233,
                "group color update lost in projection");
    }

    private static List<MapScene.Line> lines(MapScene scene) {
        List<MapScene.Line> lines = new ArrayList<>();
        scene.paths().visit(Float.POSITIVE_INFINITY,
                (edge, a, b) -> lines.add(new MapScene.Line(edge.a(), edge.b(), a, b, edge.dashed(), edge.dashDistance(), edge.color())));
        return lines;
    }

    private static void unstyledGeometry() {
        PathGraph graph = new PathGraph();
        graph.createConnectedPath(List.of(sample(A), sample(B), sample(C), sample(A), sample(D)), null);
        var scope = graph.getOrDiscoverNetwork(graph.node(A.asLong()).orElseThrow());
        var captured = ClientMapGraphAdapter.capture(scope, graph, Map.of());
        graph.remove(A.asLong());
        Network detached = captured.get();
        var segments = List.of(new Segment(A, B), new Segment(B, C), new Segment(A, C), new Segment(A, D));
        var distances = Map.of(
                A, Map.of(A, 0, B, 1, C, 1, D, 1),
                B, Map.of(A, 1, B, 0, C, 1, D, 2),
                C, Map.of(A, 1, B, 1, C, 0, D, 2),
                D, Map.of(A, 1, B, 2, C, 2, D, 0));
        distances.forEach((source, waves) -> {
            var scene = detached.scene(null, source, false);
            int maxWave = Collections.max(waves.values());
            require(scene.paths().size() == 4 && scene.paths().maxWave() == maxWave, "incorrect detached graph");
            require(Set.copyOf(scene.clearings()).equals(Set.of(new BlockPos(8, 0, 8), new BlockPos(24, 0, 8),
                    new BlockPos(40, 0, 8), new BlockPos(56, 0, 8))), "incorrect chunk clearings");
            for (float wave : new float[]{ 0, 0.25f, 1, 1.25f, 2, Float.POSITIVE_INFINITY, 0 }) {
                var visible = new ArrayList<Segment>();
                scene.paths().visit(wave, (edge, a, b) -> {
                    require(a == waves.get(edge.a()) && b == waves.get(edge.b()), "wrong endpoint waves");
                    visible.add(new Segment(edge.a(), edge.b()));
                });
                var wanted = segments.stream().filter(line -> Math.min(waves.get(line.p1()), waves.get(line.p2())) < wave).toList();
                require(visible.size() == wanted.size() && visible.containsAll(wanted), "incorrect segment prefix at " + wave);
            }
            for (float progress : new float[]{ 0f, 0.499f, 0.5f, 1f, 0f }) {
                var revealed = scene.revealedAt(progress);
                waves.forEach((pos, wave) -> require(revealed.test(pos) == (wave <= (int) (progress * maxWave)), "wrong reveal threshold"));
            }
        });
    }

    private static void verifyStablePaths() {
        var outside = new BlockPos(-16, 64, 0);
        var mixed = Map.of(
                A, new MapNodeInfo(List.of(C, B, B), Set.of(C)),
                B, new MapNodeInfo(List.of(A), Set.of()),
                C, new MapNodeInfo(List.of(B, A), Set.of(A)),
                D, new MapNodeInfo(List.of(D, outside), Set.of()));
        require(PathRasterizer.buildStableSegments(mixed).equals(List.of(new Segment(outside, D),
                new Segment(A, B), new Segment(A, C), new Segment(B, C), new Segment(D, D))),
                "segments must preserve one-sided edges and deduplicate in endpoint order");
        PathGraph graph = new PathGraph();
        graph.createConnectedPath(List.of(sample(C), sample(A), sample(B), sample(C), sample(D)), null);
        var scope = graph.getOrDiscoverNetwork(graph.node(A.asLong()).orElseThrow());
        var dashes = Map.of(A, Set.of(C), C, Set.of(A, D), D, Set.of(C));
        require(PathRasterizer.dashDistances(dashes).equals(Map.of(A, 0.0, C, 32.0, D, 48.0)), "mixed roads changed dash origin");
        var network = ClientMapGraphAdapter.capture(scope, graph, dashes).get();
        var scene = network.scene(null, A, false);
        require(lines(scene).containsAll(List.of(new MapScene.Line(A, C, 0, 1, true, 0),
                new MapScene.Line(C, D, 1, 2, true, 32), new MapScene.Line(A, B, 0, 1))), "wrong dash phase or solid style");
        var reverse = network.scene(null, C, false);
        require(lines(reverse).contains(new MapScene.Line(A, C, 1, 0, true, 0)), "source change reversed the dash phase");
        var geometry = new ArrayList<MapScene.Segment>();
        scene.paths().visit(Float.POSITIVE_INFINITY, (edge, a, b) -> geometry.add(edge));
        reverse.paths().visit(Float.POSITIVE_INFINITY,
                (edge, a, b) -> require(geometry.stream().anyMatch(previous -> previous == edge), "source change rebuilt edge geometry"));
        require(network.scene(null, outside, false).paths().size() == 0, "unknown source produced lines");
        require(network.scene(null, null, false).paths().size() == 0, "missing source produced lines");
        var hub = new HashMap<BlockPos, MapNodeInfo>();
        List<BlockPos> spokes = new ArrayList<>();
        for (int i = 1; i <= 64; i++) {
            var spoke = new BlockPos(i, 64, 0);
            spokes.add(spoke);
            hub.put(spoke, new MapNodeInfo(List.of(A), Set.of()));
        }
        hub.put(A, new MapNodeInfo(spokes, Set.of()));
        require(PathRasterizer.buildStableSegments(hub).equals(spokes.stream().map(pos -> new Segment(A, pos)).toList()),
                "high-degree junction emitted duplicate segments");
        require(ClientMapGraphAdapter.captureDashes(scope, graph).isEmpty(), "solid roads produced dash distances");
    }

    private static Node.NodeData sample(BlockPos position) {
        return new Node.NodeData(position, 1, NodeType.TELEPORT);
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
