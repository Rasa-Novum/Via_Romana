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
import net.rasanovum.viaromana.map.PathMapBounds;
import net.rasanovum.viaromana.path.Node.NodeData;
import net.rasanovum.viaromana.path.NodeType;
import net.rasanovum.viaromana.network.packets.ChartVisitC2S;
import net.rasanovum.viaromana.core.LinkHandler;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.path.PathNetwork;
import net.rasanovum.viaromana.util.PathUtils;

public final class ServerRequestValidator {
    private static final double INTERACTION_DISTANCE_SQR = 64.0D;
    private static final int MAX_PREPROCESS_CHUNKS = 8192;
    private static final Map<UUID, PlayerRequests> PLAYERS = new HashMap<>();

    private enum Request { GROUP, DESTINATIONS, PREPROCESS }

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

        Visits(ServerLevel level) { this.level = level; }
    }

    private ServerRequestValidator() {}

    /** Verify visits while the player's chunk is still loaded. */
    public static void visit(ServerLevel level, ServerPlayer player, ChartVisitC2S visit) {
        PlayerRequests state = requests(player);
        boolean start = visit.kind() == ChartVisitC2S.Kind.START;
        if (start || visit.kind() == ChartVisitC2S.Kind.CANCEL) state.visits = null;
        if (visit.kind() == ChartVisitC2S.Kind.CANCEL) return;
        if (!player.isAlive() || PathUtils.isInvalidDimension(level)
                || !ViaRomanaPermissions.has(player, ViaRomanaPermissions.CHARTING)) return;
        Visits visits = start ? new Visits(level) : state.visits;
        if (visits == null || visits.level != level) return;
        BlockPos node = visit.node();
        PathGraph graph = PathNetwork.TYPE.server(level);
        if (!graph.available()) return;
        if (visit.kind() == ChartVisitC2S.Kind.SIGN) {
            if (visits.signs.size() >= NodeData.MAX_NODES || !canInteract(player, visit.sign())
                    || !LinkHandler.isSignBlock(level, visit.sign())
                    || !LinkHandler.withinLinkRange(node, visit.sign())
                    || !LinkHandler.canEditDestination(player, graph, node.asLong())) return;
            visits.signs.put(visit.sign(), node);
            return;
        }
        if (visits.samples.size() >= NodeData.MAX_NODES || !canInteract(player, node)) return;
        var existing = graph.node(node.asLong()).orElse(null);
        if (existing == null && !PathUtils.infrastructureLoaded(level, node)) return;
        float quality = existing == null ? PathUtils.calculateInfrastructureQuality(level, node) : existing.getQuality();
        if (existing == null && quality < ViaRomanaConfig.path_quality_threshold) return;
        visits.samples.add(new NodeData(node, quality, NodeType.TELEPORT));
        if (start) state.visits = visits;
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

    public static String chartNodesRejectionReason(ServerPlayer player, List<NodeData> nodes, boolean preprocess) {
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
        double maxSegmentSqr = maxSegment * maxSegment;
        BlockPos previous = null;

        for (int i = 0; i < nodes.size(); i++) {
            NodeData node = nodes.get(i);
            if (!visits.samples.get(i).pos().equals(node.pos())) return "unverified chart sample";
            if (node.type() != (preprocess ? NodeType.CHARTING_PREVIEW : NodeType.TELEPORT)) {
                return "invalid walking sample type";
            }
            if (!Float.isFinite(node.quality()) || node.quality() < 0.0F || node.quality() > 1.0F) {
                return "node " + i + " has invalid quality " + node.quality();
            }
            if (previous != null && previous.distSqr(node.pos()) > maxSegmentSqr) {
                return "segment " + (i - 1) + "-" + i + " exceeds the " + maxSegment + " block limit";
            }
            previous = node.pos();
        }

        if (!PathUtils.isWithinChartReach(player, nodes.get(nodes.size() - 1).pos())) {
            return "final node is more than " + maxSegment + " blocks from the player";
        }
        long area = PathMapBounds.calculateMapBounds(
                        nodes.stream().map(node -> node.pos().asLong()).toList())
                .coverage()
                .chunks();
        if (area > MAX_PREPROCESS_CHUNKS) {
            return "padded map coverage exceeds " + MAX_PREPROCESS_CHUNKS + " chunks (was " + area + ")";
        }

        if (preprocess) {
            return allow(player, Request.PREPROCESS, 20)
                    ? null : "preprocess request rate limit exceeded";
        }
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
