package net.rasanovum.viaromana.client.data;

import java.util.List;
import java.util.ArrayList;
import java.util.Set;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.cartography.client.map.MapScene;
import net.rasanovum.cartography.map.MapArea;
import net.rasanovum.cartography.map.storage.ClientMapManager;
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

    public static void main(String[] args) {
        permissionMatrix();
        MapStyleApi.register(new MapStyleApi.Provider() {
            @Override
            public ResourceLocation id() {
                return new ResourceLocation("test:record_style");
            }

            @Override
            public Boolean dashed(PathGraph graph, long first, long second) {
                return graph.records().get(A.asLong(), PathNetwork.STYLE).orElse(false);
            }
        });

        ClientGraphContext context = ClientGraphContext.getInstance();
        ClientMapManager manager = ClientMapManager.getInstance();
        PathGraph graph = PathNetwork.TYPE.client();
        require(!context.readyFor(PathNetwork.TYPE.clientDimension()), "chart allowed before first snapshot");
        graph.createConnectedPath(List.of(sample(A), sample(B)), null);
        require(context.readyFor(PathNetwork.TYPE.clientDimension()), "chart blocked after snapshot");
        require(!context.readyFor(new ResourceKey<>("nether")), "wrong dimension accepted");
        UUID scope = graph.getOrDiscoverNetwork(graph.node(A.asLong()).orElseThrow()).id();
        MapArea firstArea = context.getMapAreaMetadata(scope);
        require(firstArea != null, "initial map area absent");
        require(manager.pending() == 0, "topology publication or area lookup queued scene preparation");

        CompletableFuture<Network> firstPreparation = context.prepareMapNetwork(scope);
        require(manager.pending() == 1 && !firstPreparation.isDone(), "initial preparation was not queued");
        graph.setRecord(A.asLong(), PathNetwork.OWNER, UUID.randomUUID());
        CompletableFuture<Network> ownerWhilePending = context.prepareMapNetwork(scope);
        require(ownerWhilePending == firstPreparation && !ownerWhilePending.isDone(),
                "metadata edit replaced pending preparation for identical topology and style");
        manager.completeNext();
        Network first = ownerWhilePending.join();
        require(first.nodes().size() == 2, "initial network lost nodes");
        require(firstPreparation.join() == first && manager.pending() == 0,
                "non-rendered metadata edit queued a redundant preparation");

        graph.setRecord(A.asLong(), PathNetwork.OWNER, UUID.randomUUID());
        Network retained = context.prepareMapNetwork(scope).join();
        require(retained == first, "record-only owner edit rebuilt identical network");
        require(context.getMapAreaMetadata(scope) == firstArea, "record-only edit evicted map area");
        require(manager.pending() == 0, "owner edit queued unnecessary preparation");

        graph.setRecord(A.asLong(), PathNetwork.STYLE, true);
        require(manager.pending() == 0, "style change eagerly queued preparation");
        CompletableFuture<Network> styledPreparation = context.prepareMapNetwork(scope);
        require(manager.pending() == 1 && !styledPreparation.isDone(), "style edit failed to queue preparation");
        require(context.getMapAreaMetadata(scope) == firstArea, "style edit evicted map area");
        manager.completeNext();
        Network styled = styledPreparation.join();
        require(styled != first, "style edit retained stale prepared network");
        require(styled.nodes().get(A).dashedConnections().contains(B), "new style was not captured");

        graph.createConnectedPath(List.of(sample(B), sample(C)), null);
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
        require(revised.nodes().size() == 3, "pending edit lost topology");
        require(revised.nodes().get(A).dashedConnections().isEmpty(), "pending edit retained stale style");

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
        CompletableFuture<MapScene> current = context.requestMapScene(scope, A);
        manager.completeNext();
        require(!current.isDone() && manager.pending() == 1, "scene was not queued on the worker");
        manager.completeNext();
        MapScene currentScene = current.join();
        require(currentScene != null && currentScene.waves().containsKey(D),
                "new scene did not use the current network");

        SceneConsumer viewport = new SceneConsumer();
        int submissions = Minecraft.getInstance().submissions;
        viewport.open(scope, A);
        require(viewport.scene == currentScene && manager.pending() == 0 && Minecraft.getInstance().submissions == submissions,
                "cached departure queued work or waited for a worker");
        graph.setRecord(A.asLong(), PathNetwork.OWNER, UUID.randomUUID());
        require(context.requestMapScene(scope, A).getNow(null) == currentScene,
                "owner-only edit discarded a valid scene");
        CompletableFuture<MapScene> other = context.requestMapScene(scope, B);
        require(other.isDone() && manager.pending() == 0 && other.join().waves().get(B) == 0,
                "ready network did not resolve a different departure synchronously");
        viewport.open(scope, B);
        MapScene replacement = viewport.scene;
        require(replacement == other.join() && Minecraft.getInstance().submissions == submissions,
                "sync departure did not resolve without an async bounce");
        graph.setRecord(A.asLong(), PathNetwork.STYLE, true);
        CompletableFuture<MapScene> restyled = context.requestMapScene(scope, B);
        require(!restyled.isDone() && manager.pending() == 1, "style edit retained stale scene");
        restyled.cancel(false);
        viewport.open(scope, B);
        require(manager.pending() == 1, "canceling a screen duplicated shared work");
        while (manager.pending() > 0) manager.completeNext();
        require(viewport.scene != replacement && viewport.scene.waves().get(B) == 0
                        && Minecraft.getInstance().submissions == submissions + 1,
                "pending scene did not publish through the client executor");

        PathNetwork.TYPE.fire(net.rasanovum.nexus.GraphChange.noop(), true);
        require(manager.pending() == 1, "snapshot sync did not pre-prepare root scope network");
        manager.completeNext();
        CompletableFuture<MapScene> prewarmed = context.requestMapScene(scope, A);
        require(prewarmed.isDone() && manager.pending() == 0 && prewarmed.join().waves().get(A) == 0,
                "first open after snapshot sync did not resolve synchronously");

        verifyRecursiveMapScopeProjection(context, graph);
        verifyPreviewMerge();

        System.out.println("ClientGraphContextTest passed: metadata retention, style reprepare, topology, pending, clear, recursive MapScope");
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
        MapScope.MapElement.Group projectedContinent =
                (MapScope.MapElement.Group) mapScope.elements().get(0);
        require(projectedContinent.id().equals(continentId), "wrong projected root");
        require(projectedContinent.children().size() == 1, "empty sibling branch should be pruned from MapScope");
        require(projectedContinent.color() == 0x778899, "group color lost in projection");
        require(projectedContinent.totalDestinations() == 2, "total destination count mismatch");
        MapScope.MapElement.Group projectedCountry = projectedContinent.children().get(0);
        require(projectedCountry.position().equals(A), "capital anchor override lost on MapScope projection");
        require(projectedCountry.members().size() == 1 && projectedCountry.children().size() == 1,
                "country should hold direct member + city child");
        require(projectedCountry.children().get(0).lineageNames()
                .equals(List.of("Europa", "Roman Empire", "Ostia")),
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
        require(scene.join().waves().get(A) == 0, "access sign did not seed the departure reveal");
        var picker = context.getMapScope(scopeId, B::equals, C).orElseThrow();
        MapScope.MapElement.Group pickerRoot = (MapScope.MapElement.Group) picker.elements().get(0);
        require(pickerRoot.totalDestinations() == 1,
                "picker counted destinations excluded by the server response");
        require(pickerRoot.children().get(0).outlinePositions().contains(C),
                "picker group outline must retain the current source sign");
        var bounds = pickerRoot.bounds();
        require(C.getX() >= bounds.minX() && C.getX() <= bounds.maxX()
                        && C.getZ() >= bounds.minZ() && C.getZ() <= bounds.maxZ(),
                "picker group bounds must enclose the current source sign");
        var external = ExternalMapOverlayData.capture(List.of(scopeId), List.of(), false);
        require(external.networks().get(0).destinations().stream().map(ExternalMapOverlayData.DestinationOverlay::position)
                .collect(java.util.stream.Collectors.toSet()).equals(Set.of(B, C)),
                "external map exposed an access sign as a destination");
        GroupStore.applyClientSync(new ResourceKey<>("overworld"), GroupSyncS2C.Mode.UPSERT, null,
                List.of(continent.with(d -> d.color(0x112233))));
        MapScope updated = context.getMapScope(scopeId).orElseThrow();
        require(((MapScope.MapElement.Group) updated.elements().get(0)).color() == 0x112233,
                "group color update lost in projection");
    }

    private static void verifyPreviewMerge() {
        Map<BlockPos, MapNodeInfo> established = Map.of(
                A, new MapNodeInfo(List.of(B), Set.of(B)),
                B, new MapNodeInfo(List.of(A), Set.of(A)));
        var merged = ClientMapGraphAdapter.withPreview(established, List.of(sample(B), sample(C), sample(D)));
        require(Set.copyOf(merged.get(B).connections()).equals(Set.of(A, C)), "preview lost established connection");
        require(merged.get(B).dashedConnections().equals(Set.of(A)), "preview changed established dash style");
        require(Set.copyOf(merged.get(C).connections()).equals(Set.of(B, D)), "preview adjacency missing");
        require(merged.get(C).dashedConnections().isEmpty(), "preview incorrectly dashed");
        require(established.get(B).connections().equals(List.of(A)), "preview mutated established graph");
        var repeated = ClientMapGraphAdapter.withPreview(established,
                List.of(sample(B), sample(C), sample(D), sample(C), sample(A)));
        require(Set.copyOf(repeated.get(C).connections()).equals(Set.of(A, B, D)),
                "revisited preview node lost an edge");
        require(Set.copyOf(repeated.get(A).connections()).equals(Set.of(B, C)),
                "revisited established node lost an edge");
        require(repeated.get(A).dashedConnections().equals(Set.of(B)), "revisited node changed dash style");
        var singleton = ClientMapGraphAdapter.withPreview(established, List.of(sample(D)));
        require(singleton.containsKey(D) && singleton.get(D).connections().isEmpty(),
                "single-node preview was dropped");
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
