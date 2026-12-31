package net.rasanovum.viaromana.network;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.rasanovum.viaromana.ViaRomanaPermissions;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.api.charting.ChartingApi;
import net.rasanovum.viaromana.map.PathMapBounds;
import net.rasanovum.viaromana.path.PathMaps;
import net.rasanovum.viaromana.path.ScopeNetwork;
import net.rasanovum.viaromana.path.Node.NodeData;
import net.rasanovum.viaromana.path.NodeType;
import net.rasanovum.viaromana.network.packets.ChartVisitC2S;
import net.rasanovum.viaromana.core.LinkHandler;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.path.PathNetwork;
import net.rasanovum.viaromana.util.PathUtils;

public final class ServerRequestValidator {
    private static final double INTERACTION_DISTANCE_SQR = 64.0D;
    private static final int PREPROCESS_INTERVAL = 5;
    private static final int MAX_PREPROCESS_CHUNKS = 8192;
    private static final Map<UUID, PlayerRequests> PLAYERS = new HashMap<>();

    private enum Request {
        GROUP, DESTINATIONS, PREPROCESS
    }

    private static final class PlayerRequests {
        final Map<Request, Long> last = new EnumMap<>(Request.class);
        Visits visits;
    }

    private static PlayerRequests requests(ServerPlayer player) {
        return PLAYERS.computeIfAbsent(player.getUUID(), ignored -> new PlayerRequests());
    }

    private static final class Visits {
        final ServerLevel level;
        final List<NodeData> samples = new ArrayList<>();
        final Map<BlockPos, BlockPos> signs = new HashMap<>();
        final ScopeNetwork.PositionStats positions = new ScopeNetwork.PositionStats();
        int prepared;

        Visits(ServerLevel level) { this.level = level; }

        BlockPos lastPosition() { return samples.get(samples.size() - 1).pos(); }

        String extentRejection(ServerPlayer player) {
            if (!PathUtils.isWithinChartReach(player, lastPosition())) {
                return "final node is more than " + PathUtils.maxChartSegmentDistance() + " blocks from the player";
            }
            long chunks = PathMapBounds.paddedBounds(positions.bounds()).coverage().chunks();
            return chunks > MAX_PREPROCESS_CHUNKS
                    ? "padded map coverage exceeds " + MAX_PREPROCESS_CHUNKS + " chunks (was " + chunks + ")"
                    : null;
        }
    }

    private ServerRequestValidator() {}

    /** Verify visits while the player's chunk is still loaded. */
    public static void visit(ServerLevel level, ServerPlayer player, ChartVisitC2S visit) {
        PlayerRequests state = requests(player);
        boolean start = visit.kind() == ChartVisitC2S.Kind.START;
        if (start || visit.kind() == ChartVisitC2S.Kind.CANCEL) state.visits = null;
        if (visit.kind() == ChartVisitC2S.Kind.CANCEL) return;
        if (!player.isAlive() || PathUtils.isInvalidDimension(level)
                || !ViaRomanaPermissions.has(player, ViaRomanaPermissions.CHARTING))
            return;
        Visits visits = start ? new Visits(level) : state.visits;
        if (visits == null || visits.level != level) return;
        BlockPos node = visit.node();
        PathGraph graph = PathNetwork.TYPE.server(level);
        if (!graph.available()) return;
        if (visit.kind() == ChartVisitC2S.Kind.SIGN) {
            if (visits.signs.size() >= NodeData.MAX_NODES || !canInteract(player, visit.sign())
                    || !LinkHandler.isSignBlock(level, visit.sign())
                    || !LinkHandler.withinLinkRange(node, visit.sign())
                    || !LinkHandler.canEditDestination(player, graph, node.asLong()))
                return;
            visits.signs.put(visit.sign(), node);
            return;
        }
        if (visits.samples.size() >= NodeData.MAX_NODES || !canInteract(player, node)) return;
        var existing = graph.node(node.asLong()).orElse(null);
        if (existing == null && !PathUtils.infrastructureLoaded(level, node)) return;
        float quality = existing == null ? PathUtils.calculateInfrastructureQuality(level, node) : existing.getQuality();
        if (existing == null && quality < ViaRomanaConfig.path_quality_threshold) return;
        if (!validQuality(quality) || (!start && tooFar(visits.lastPosition(), node, PathUtils.maxChartSegmentDistance()))) return;
        visits.samples.add(new NodeData(node, quality, NodeType.TELEPORT));
        visits.positions.add(node);
        if (start) state.visits = visits;
        preprocess(player, visits);
    }

    private static void preprocess(ServerPlayer player, Visits visits) {
        int count = visits.samples.size();
        if (count != 2 && count % PREPROCESS_INTERVAL != 0) return;
        if (visits.extentRejection(player) != null || !allow(player, Request.PREPROCESS, 20)) return;
        if (ChartingApi.hasRules()) {
            ChartingApi.observe(visits.level, player, visits.samples.stream()
                    .map(sample -> new NodeData(sample.pos(), sample.quality(), NodeType.CHARTING_PREVIEW)).toList());
        }
        PathMaps.preparePreview(visits.level, visits.positions.bounds(), visits.samples.subList(visits.prepared, count));
        visits.prepared = count;
    }

    public static boolean visitedSign(ServerPlayer player, BlockPos sign, BlockPos node) {
        Visits visits = requests(player).visits;
        return visits != null && visits.level == player.level() && node.equals(visits.signs.get(sign));
    }

    public static List<NodeData> verifiedSamples(ServerPlayer player) {
        return List.copyOf(requests(player).visits.samples);
    }

    public static void clearVisits(ServerPlayer player) { requests(player).visits = null; }
    public static void clearPlayer(ServerPlayer player) { PLAYERS.remove(player.getUUID()); }
    public static void clearServer() { PLAYERS.clear(); }

    public static boolean allowGroupMutation(ServerPlayer player) {
        return allow(player, Request.GROUP, 4);
    }

    public static boolean allowDestinationRequest(ServerPlayer player) {
        return allow(player, Request.DESTINATIONS, 10);
    }

    private static boolean allow(ServerPlayer player, Request request, int interval) {
        var last = requests(player).last;
        long now = player.level().getGameTime();
        Long previous = last.get(request);
        if (previous != null && now - previous < interval) return false;
        last.put(request, now);
        return true;
    }

    public static boolean canInteract(Player player, BlockPos pos) {
        return pos != null
                && player.level().hasChunkAt(pos)
                && player.distanceToSqr(Vec3.atCenterOf(pos)) <= INTERACTION_DISTANCE_SQR;
    }

    private static boolean validQuality(float quality) {
        return quality >= 0 && quality <= 1;
    }

    private static boolean tooFar(BlockPos from, BlockPos to, double max) {
        return from.distSqr(to) > max * max;
    }

    public static String chartNodesRejectionReason(ServerPlayer player, List<NodeData> nodes) {
        if (!ViaRomanaPermissions.has(player, ViaRomanaPermissions.CHARTING)) {
            return "requires permission " + ViaRomanaPermissions.CHARTING.id();
        }
        ServerLevel level = (ServerLevel) player.level();
        if (PathUtils.isInvalidDimension(level)) return "charting disabled in this dimension";
        if (nodes.size() < 2) return "path contains fewer than 2 nodes";

        Visits visits = requests(player).visits;
        if (!player.isAlive() || visits == null || visits.level != level || visits.samples.size() != nodes.size()) {
            return "no matching charting session";
        }
        double maxSegment = PathUtils.maxChartSegmentDistance();
        for (int i = 0; i < nodes.size(); i++) {
            NodeData node = nodes.get(i);
            if (!visits.samples.get(i).pos().equals(node.pos())) return "unverified chart sample";
            if (node.type() != NodeType.TELEPORT) return "invalid walking sample type";
            if (!validQuality(node.quality())) return "node " + i + " has invalid quality " + node.quality();
            if (i > 0 && tooFar(nodes.get(i - 1).pos(), node.pos(), maxSegment)) {
                return "segment " + (i - 1) + "-" + i + " exceeds the " + maxSegment + " block limit";
            }
        }
        String rejection = visits.extentRejection(player);
        if (rejection != null) return rejection;

        PathGraph graph = PathNetwork.TYPE.server(level);
        if (!graph.available()) return "path graph unavailable";
        for (NodeData node : nodes) {
            if (graph.node(node.pos().asLong()).isPresent()) continue;
            if (PathUtils.hasInsufficientInfrastructure(level, node.pos(), ViaRomanaConfig.path_quality_threshold)) {
                return "insufficient path infrastructure at " + node.pos();
            }
        }
        return null;
    }

    public static String sanitizeName(String value, int maxLength) {
        if (value == null) return "";
        String trimmed = value.trim();
        return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength);
    }
}
