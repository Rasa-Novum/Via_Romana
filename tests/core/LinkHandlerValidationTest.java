import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.rasanovum.viaromana.ViaRomanaPermissions;
import net.rasanovum.viaromana.api.charting.ChartingApi;
import net.rasanovum.viaromana.api.graph.DestinationEvents;
import net.rasanovum.viaromana.map.PathMapBounds;
import net.rasanovum.viaromana.path.PathMaps;
import net.rasanovum.viaromana.client.data.ClientGraphContext;
import net.rasanovum.viaromana.core.LinkHandler;
import net.rasanovum.viaromana.network.ServerRequestValidator;
import net.rasanovum.viaromana.network.packets.ChartVisitC2S;
import net.rasanovum.viaromana.path.DestinationIcon;
import net.rasanovum.viaromana.path.DestinationLinkType;
import net.rasanovum.viaromana.path.DestinationMetadata;
import net.rasanovum.viaromana.path.DestinationSettings;
import net.rasanovum.viaromana.path.LinkRequest;
import net.rasanovum.viaromana.path.Node;
import net.rasanovum.viaromana.path.Node.NodeData;
import net.rasanovum.viaromana.path.NodeType;
import net.rasanovum.viaromana.path.PathGraph;

public final class LinkHandlerValidationTest {
    private static final BlockPos SIGN = new BlockPos(4, 70, 8);
    private static final BlockPos PERSISTENT_NODE = new BlockPos(5, 70, 8);
    private static final BlockPos TEMPORARY_NODE = new BlockPos(6, 70, 8);

    public static void main(String[] args) {
        persistedLinkWinsOverTemporaryLink();
        temporaryLinkIsAvailableOnClientWhenPersistentGraphHasNoLink();
        serverLookupDoesNotAccessClientState();
        chartQualityMustUseTheNormalizedRange();
        incrementalCharting();
        serverAssignsPrivateOwner();
        occupiedDestinationRejectsAnotherSign();
        onlyExistingLongLinksCanBeEdited();
        chartedSignLinkSkipsPlayerReachButKeepsNodeDistanceCheck();
        unlinkAndDestructionShareMutationAndNotification();
        System.out.println("LinkHandlerValidationTest passed");
    }

    private static void persistedLinkWinsOverTemporaryLink() {
        Level level = new Level(true);
        LinkRequest persistent = link(PERSISTENT_NODE, "Persistent");
        LinkRequest temporary = link(TEMPORARY_NODE, "Temporary");
        level.graph = new TestGraph(SIGN, persistent);
        ClientGraphContext.getInstance().getCharting().link = Optional.of(temporary);

        LinkRequest result = LinkHandler.getLinkRequest(level, SIGN).orElseThrow();
        assert result.nodePos().equals(PERSISTENT_NODE) : "persisted link must take precedence";
    }

    private static void temporaryLinkIsAvailableOnClientWhenPersistentGraphHasNoLink() {
        Level level = new Level(true);
        LinkRequest temporary = link(TEMPORARY_NODE, "Temporary");
        level.graph = new TestGraph(null, null);
        ClientGraphContext.getInstance().getCharting().link = Optional.of(temporary);

        LinkRequest result = LinkHandler.getLinkRequest(level, SIGN).orElseThrow();
        assert result.nodePos().equals(TEMPORARY_NODE)
                : "missing persistent link must fall through to the charting session";
    }

    private static void serverLookupDoesNotAccessClientState() {
        ServerLevel level = new ServerLevel();
        level.graph = new TestGraph(null, null);
        ClientGraphContext.failOnAccess = true;
        try {
            assert LinkHandler.getLinkRequest(level, SIGN).isEmpty()
                    : "server lookup should return the persistent result";
        } finally {
            ClientGraphContext.failOnAccess = false;
        }
    }

    private static void incrementalCharting() {
        ServerRequestValidator.clearServer();
        PathMaps.batches.clear();
        var level = new ServerLevel();
        var player = new ServerPlayer(level);
        for (int i = 1; i <= 20; i++) {
            if (i == 6) level.gameTime += 20;
            if (i == 11) {
                level.gameTime += 20;
                PathMapBounds.chunks = 8193;
            }
            if (i == 16) PathMapBounds.chunks = 1;
            new ChartVisitC2S(i == 1 ? ChartVisitC2S.Kind.START : ChartVisitC2S.Kind.SAMPLE,
                    new BlockPos(i * 4, 64, 0), SIGN).handle(level, player);
            if (i == 5) assert ChartingApi.observed.size() == 2 : "cooldown ignored";
            if (i == 15) assert ChartingApi.observed.size() == 10 : "oversized area prepared";
        }
        assert PathMaps.batches.equals(List.of(2, 8, 10)) : "deferred visits skipped or repeated";
        assert ChartingApi.observed.size() == 20;
        assert ChartingApi.observed.stream().allMatch(n -> n.type() == NodeType.CHARTING_PREVIEW && n.quality() == 1f);
        new ChartVisitC2S(ChartVisitC2S.Kind.SAMPLE, new BlockPos(999, 64, 0), SIGN).handle(level, player);
        assert ServerRequestValidator.verifiedSamples(player).size() == 20 : "accepted oversized segment";
        level.gameTime += 20;
        new ChartVisitC2S(ChartVisitC2S.Kind.START, new BlockPos(0, 64, 0), SIGN).handle(level, player);
        new ChartVisitC2S(ChartVisitC2S.Kind.SAMPLE, new BlockPos(4, 64, 0), SIGN).handle(level, player);
        assert PathMaps.batches.equals(List.of(2, 8, 10, 2)) : "restart retained preview cursor";
        ServerRequestValidator.clearServer();
    }

    private static void chartQualityMustUseTheNormalizedRange() {
        ServerPlayer player = new ServerPlayer(new ServerLevel());
        List<NodeData> valid = List.of(
                new NodeData(new BlockPos(0, 64, 0), 0.0F, NodeType.TELEPORT),
                new NodeData(new BlockPos(4, 64, 0), 1.0F, NodeType.TELEPORT));
        assert ServerRequestValidator.chartNodesRejectionReason(player, valid) != null : "no visits";
        ServerLevel level = player.level();
        level.loaded = false;
        new ChartVisitC2S(ChartVisitC2S.Kind.START, valid.get(0).pos(), SIGN).handle(level, player);
        level.loaded = true;
        new ChartVisitC2S(ChartVisitC2S.Kind.SAMPLE, valid.get(1).pos(), SIGN).handle(level, player);
        assert ServerRequestValidator.chartNodesRejectionReason(player, valid) != null : "unloaded start";
        new ChartVisitC2S(ChartVisitC2S.Kind.START, valid.get(0).pos(), SIGN).handle(level, player);
        new ChartVisitC2S(ChartVisitC2S.Kind.SAMPLE, valid.get(1).pos(), SIGN).handle(level, player);
        assert ServerRequestValidator.chartNodesRejectionReason(player, valid) == null;
        level.loaded = false;
        assert ServerRequestValidator.chartNodesRejectionReason(player, valid) == null : "verified visit lost";
        level.loaded = true;
        var forged = List.of(new NodeData(new BlockPos(20, 64, 0), 1, NodeType.TELEPORT), valid.get(1));
        assert ServerRequestValidator.chartNodesRejectionReason(player, forged) != null : "forged sample";
        assert ServerRequestValidator.verifiedSamples(player).get(0).quality() == 1.0F : "trusted client quality";
        var charting = net.rasanovum.viaromana.ViaRomanaPermissions.CHARTING;
        charting.override(player, false);
        assert ServerRequestValidator.chartNodesRejectionReason(player, valid).contains(charting.id());
        charting.override(player, true);

        List<NodeData> invalid = List.of(
                new NodeData(new BlockPos(0, 64, 0), 1.001F, NodeType.TELEPORT),
                new NodeData(new BlockPos(4, 64, 0), 1.0F, NodeType.TELEPORT));
        assert ServerRequestValidator.chartNodesRejectionReason(player, invalid)
                .contains("invalid quality");
        level.gameTime += 1200;
        new ChartVisitC2S(ChartVisitC2S.Kind.SAMPLE, valid.get(0).pos(), SIGN).handle(level, player);
        var doubledBack = List.of(valid.get(0), valid.get(1), valid.get(0));
        assert ServerRequestValidator.chartNodesRejectionReason(player, doubledBack) == null
                : "backtracking after a pause must preserve visit order";
        new ChartVisitC2S(ChartVisitC2S.Kind.CANCEL, SIGN, SIGN).handle(level, player);
        assert ServerRequestValidator.chartNodesRejectionReason(player, doubledBack) != null : "canceled visits";
        assert ServerRequestValidator.allowDestinationRequest(player);
        assert !ServerRequestValidator.allowDestinationRequest(player);
        assert ServerRequestValidator.allowGroupMutation(player) : "independent cooldowns";
        ServerRequestValidator.clearVisits(player);
        assert !ServerRequestValidator.allowGroupMutation(player) : "chart cancel reset mutation cooldown";
        assert !ServerRequestValidator.allowDestinationRequest(player) : "chart cancel reset destination cooldown";
        ServerRequestValidator.clearPlayer(player);
        assert ServerRequestValidator.allowDestinationRequest(player) : "cooldown leaked across reconnect";
        ServerRequestValidator.clearServer();
        assert ServerRequestValidator.allowDestinationRequest(player) : "cooldown leaked across worlds";
    }

    private static PathGraph editableGraph(BlockPos nodePos, DestinationMetadata[] stored) {
        return new PathGraph() {
            @Override
            public Optional<Node> node(long position) {
                return Optional.of(new Node(nodePos));
            }

            @Override
            public Optional<DestinationMetadata> getDestination(long position) {
                return Optional.ofNullable(stored[0]);
            }

            @Override
            public boolean setDestination(long position, DestinationMetadata metadata) {
                stored[0] = metadata;
                return true;
            }
        };
    }

    private static void serverAssignsPrivateOwner() {
        ServerLevel level = new ServerLevel();
        ServerPlayer player = new ServerPlayer(level);
        DestinationMetadata[] stored = new DestinationMetadata[1];
        level.graph = editableGraph(PERSISTENT_NODE, stored);
        LinkRequest request = new LinkRequest(
                SIGN,
                PERSISTENT_NODE,
                new DestinationSettings(DestinationLinkType.PRIVATE, "  Home  ", DestinationIcon.SIGNPOST, null, null));
        ViaRomanaPermissions.LINK.override(player, false);
        assert !LinkHandler.linkSignToNode(level, player, request) : "link denial must block mutation";
        assert LinkHandler.prepareLink(level, player, level.graph, request, Set.of(PERSISTENT_NODE.asLong())) == null
                : "staged link must also respect link denial";
        assert stored[0] == null;
        ViaRomanaPermissions.LINK.override(player, true);
        assert LinkHandler.linkSignToNode(level, player, request);
        assert player.getUUID().equals(stored[0].privateOwner()) : "server must assign the authenticated player";
        assert stored[0].settings().name().equals("Home") : "server must sanitize names";
        stored[0] = new DestinationMetadata(SIGN.asLong(), java.util.UUID.randomUUID(), request.settings());
        DestinationMetadata foreignDestination = stored[0];
        assert !LinkHandler.linkSignToNode(level, player, link(PERSISTENT_NODE, "Public"))
                : "private destination cannot be overwritten by another player";
        assert stored[0] == foreignDestination;
    }

    private static void occupiedDestinationRejectsAnotherSign() {
        ServerLevel level = new ServerLevel();
        ServerPlayer player = new ServerPlayer(level);
        DestinationMetadata[] stored = new DestinationMetadata[1];
        level.graph = editableGraph(PERSISTENT_NODE, stored);
        LinkRequest original = link(PERSISTENT_NODE, "First");
        LinkRequest stale = new LinkRequest(TEMPORARY_NODE, PERSISTENT_NODE, original.settings());
        assert LinkHandler.linkSignToNode(level, player, original);
        DestinationMetadata first = stored[0];
        assert !LinkHandler.linkSignToNode(level, player, stale);
        assert LinkHandler.prepareLink(level, player, level.graph, stale, Set.of(PERSISTENT_NODE.asLong())) == null;
        assert stored[0] == first;
        assert LinkHandler.linkSignToNode(level, player, link(PERSISTENT_NODE, "Edited"));
        assert stored[0].settings().name().equals("Edited");
    }

    private static void onlyExistingLongLinksCanBeEdited() {
        ServerLevel level = new ServerLevel();
        ServerPlayer player = new ServerPlayer(level);
        BlockPos farNode = new BlockPos(500, 70, 500);
        DestinationMetadata[] stored = new DestinationMetadata[1];
        level.graph = editableGraph(farNode, stored);
        LinkRequest edit = link(farNode, "Renamed");
        assert !LinkHandler.linkSignToNode(level, player, edit);
        stored[0] = new DestinationMetadata(SIGN.asLong(), null, link(farNode, "Original").settings());
        assert !LinkHandler.linkSignToNode(level, player, new LinkRequest(TEMPORARY_NODE, farNode, edit.settings()));
        assert LinkHandler.linkSignToNode(level, player, edit);
        assert stored[0].settings().name().equals("Renamed");
    }

    private static void chartedSignLinkSkipsPlayerReachButKeepsNodeDistanceCheck() {
        ServerLevel level = new ServerLevel();
        ServerPlayer distantPlayer = new ServerPlayer(level) {
            @Override
            public double distanceToSqr(Object center) {
                return 10_000.0D;
            }
        };
        level.graph = new TestGraph(null, null);
        var samples = Set.of(PERSISTENT_NODE.asLong());
        LinkRequest nearNode = link(PERSISTENT_NODE, "Origin");
        assert !LinkHandler.linkSignToNode(level, distantPlayer, nearNode)
                : "regular sign link must enforce player reach";
        assert LinkHandler.prepareLink(level, distantPlayer, level.graph, nearNode, samples) == null : "unobserved remote link";
        ServerPlayer nearby = new ServerPlayer(level);
        new ChartVisitC2S(ChartVisitC2S.Kind.START, PERSISTENT_NODE, SIGN).handle(level, nearby);
        new ChartVisitC2S(ChartVisitC2S.Kind.SIGN, PERSISTENT_NODE, SIGN).handle(level, distantPlayer);
        assert LinkHandler.prepareLink(level, distantPlayer, level.graph, nearNode, samples) == null : "forged sign visit";
        new ChartVisitC2S(ChartVisitC2S.Kind.SIGN, PERSISTENT_NODE, SIGN).handle(level, nearby);
        level.loaded = false;
        var change = LinkHandler.prepareLink(level, distantPlayer, level.graph, nearNode, samples);
        level.loaded = true;
        assert change != null && change.current().settings().name().equals("Origin")
                : "staged charted sign link must succeed beyond 8-block player reach";

        LinkRequest farFromNode = new LinkRequest(
                new BlockPos(500, 70, 500),
                PERSISTENT_NODE,
                new DestinationSettings(DestinationLinkType.DESTINATION, "TooFar", DestinationIcon.SIGNPOST, null, null));
        assert LinkHandler.prepareLink(level, distantPlayer, level.graph, farFromNode, samples) == null
                : "staged charted sign link must still enforce node-to-sign distance";
    }

    private static void unlinkAndDestructionShareMutationAndNotification() {
        ServerLevel level = new ServerLevel();
        ServerPlayer player = new ServerPlayer(level);
        DestinationMetadata initial = new DestinationMetadata(SIGN.asLong(), null, link(PERSISTENT_NODE, "Home").settings());
        DestinationMetadata[] stored = { initial };
        boolean[] editable = { false };
        level.graph = new PathGraph() {
            @Override
            public Optional<Node> getNodeBySignPos(BlockPos signPos) {
                return stored[0] != null && stored[0].signPos() == signPos.asLong()
                        ? Optional.of(new Node(PERSISTENT_NODE))
                        : Optional.empty();
            }

            @Override
            public Optional<DestinationMetadata> getDestination(long position) {
                return Optional.ofNullable(stored[0]);
            }

            @Override
            public boolean canEditNode(Player player, long position) {
                return editable[0];
            }

            @Override
            public void setRecord(long position, Object type, Object value) {
                assert position == PERSISTENT_NODE.asLong() && value == null;
                stored[0] = null;
            }
        };
        List<DestinationEvents.Change> changes = new ArrayList<>();
        DestinationEvents.register(change -> {
            assert stored[0] == null : "event must follow mutation";
            changes.add(change);
        });

        LinkHandler.unlinkSignFromNode(level, player, SIGN);
        assert stored[0] == initial && changes.isEmpty() : "protected destinations must not be manually unlinked";
        editable[0] = true;
        ViaRomanaPermissions.LINK.override(player, false);
        LinkHandler.unlinkSignFromNode(level, player, SIGN);
        assert stored[0] == initial && changes.isEmpty() : "link denial must block unlink";
        ViaRomanaPermissions.LINK.override(player, true);
        DestinationMetadata privateDestination = new DestinationMetadata(SIGN.asLong(), java.util.UUID.randomUUID(),
                new DestinationSettings(DestinationLinkType.PRIVATE, "Private", DestinationIcon.SIGNPOST, null, null));
        stored[0] = privateDestination;
        assert !LinkHandler.canEditDestination(player, level.graph, PERSISTENT_NODE.asLong());
        LinkHandler.unlinkSignFromNode(level, player, SIGN);
        assert stored[0] == privateDestination && changes.isEmpty() : "private destinations must respect ownership";
        stored[0] = initial;
        LinkHandler.unlinkSignFromNode(level, player, SIGN);
        assert stored[0] == null && changes.size() == 1;
        assert changes.get(0).player() == player && changes.get(0).previous() == initial
                && changes.get(0).current() == null;

        editable[0] = false;
        stored[0] = initial;
        LinkHandler.handleSignDestruction(level, SIGN);
        assert stored[0] == null && changes.size() == 2 : "block destruction must bypass player permissions";
        assert changes.get(1).player() == null && changes.get(1).previous() == initial
                && changes.get(1).current() == null;
        LinkHandler.handleSignDestruction(level, SIGN);
        assert changes.size() == 2 : "missing link must not emit another event";

        stored[0] = initial;
        level.loaded = false;
        level.state = new BlockState(true, false);
        assert !LinkHandler.pruneIfAir(level, initial);
        assert stored[0] == initial && changes.size() == 2;
        level.loaded = true;
        level.state = new BlockState(false, true);
        assert !LinkHandler.pruneIfAir(level, initial);
        assert stored[0] == initial && changes.size() == 2;
        level.state = new BlockState(false, false);
        assert LinkHandler.pruneIfAir(level, initial);
        assert stored[0] == null && changes.size() == 3;
        stored[0] = initial;
        level.state = new BlockState(true, false);
        assert LinkHandler.pruneIfAir(level, initial);
        assert stored[0] == null && changes.size() == 4;
    }

    private static LinkRequest link(BlockPos nodePos, String name) {
        return new LinkRequest(
                SIGN,
                nodePos,
                new DestinationSettings(DestinationLinkType.DESTINATION, name, DestinationIcon.SIGNPOST, null, null));
    }

    private static final class TestGraph extends PathGraph {
        private final BlockPos linkedSign;
        private final LinkRequest linkData;

        private TestGraph(BlockPos linkedSign, LinkRequest linkData) {
            this.linkedSign = linkedSign;
            this.linkData = linkData;
        }

        @Override
        public Optional<Node> getNodeBySignPos(BlockPos signPos) {
            return linkedSign != null && linkedSign.equals(signPos)
                    ? Optional.of(new Node(linkData.nodePos()))
                    : Optional.empty();
        }

        @Override
        public Optional<DestinationMetadata> getDestination(long nodePos) {
            return linkData != null && linkData.nodePos().asLong() == nodePos
                    ? Optional.of(new DestinationMetadata(linkedSign.asLong(), null, linkData.settings()))
                    : Optional.empty();
        }
    }
}
