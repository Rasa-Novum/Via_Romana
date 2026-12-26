package net.rasanovum.viaromana.charting;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.rasanovum.nexus.RecordUpdate;
import net.rasanovum.nexus.minecraft.BufferCodec;
import net.rasanovum.nexus.minecraft.NetworkEdits;
import net.rasanovum.rosetta.network.PacketCollections;
import net.rasanovum.rosetta.util.EntityCompat;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.api.charting.ChartingApi;
import net.rasanovum.viaromana.api.graph.DestinationEvents;
import net.rasanovum.viaromana.core.LinkHandler;
import net.rasanovum.viaromana.init.StatInit;
import net.rasanovum.viaromana.network.ServerRequestValidator;
import net.rasanovum.viaromana.path.DestinationMetadata;
import net.rasanovum.viaromana.path.LinkRequest;
import net.rasanovum.viaromana.path.Node;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.path.PathNetwork;

public final class ChartingService {
    public record Request(List<Node.NodeData> nodes, List<LinkRequest> links) {
        public Request {
            nodes = List.copyOf(nodes);
            links = List.copyOf(links);
        }
    }

    public static final NetworkEdits.Action<Request> EDIT = new NetworkEdits.Action<>(
            RegistryCompat.getLocation("via_romana:chart"),
            new BufferCodec<Request>(
                    (buffer, request) -> {
                        Node.NodeData.CODEC.write(buffer, request.nodes());
                        PacketCollections.write(buffer, request.links(), LinkRequest.CODEC::write);
                    },
                    buffer -> new Request(
                            Node.NodeData.CODEC.read(buffer),
                            PacketCollections.read(buffer, Node.NodeData.MAX_NODES, LinkRequest.CODEC::read))),
            (player, request) -> {
                String rejection = ServerRequestValidator.chartNodesRejectionReason(player, request.nodes(), false);
                if (rejection != null) {
                    ViaRomana.LOGGER.warn("Rejected charted path from {}: {}", player.getUUID(), rejection);
                    return false;
                }
                return commitChartedPath((ServerLevel) player.level(), player, request);
            });

    private ChartingService() {}

    private static boolean commitChartedPath(ServerLevel level, ServerPlayer player, Request request) {
        // Use the quality measured during each visit, even if the chunk has since unloaded.
        List<Node.NodeData> nodes = ServerRequestValidator.verifiedSamples(player);
        try {
            PathGraph graph = PathNetwork.TYPE.server(level);
            ChartingApi.Decision decision = ChartingApi.prepare(level, player, graph, nodes);
            if (decision.rejection() != null) {
                EntityCompat.displayClientMessage(player, decision.rejection(), true);
                return false;
            }
            List<RecordUpdate<?>> records = new ArrayList<>(decision.records());
            List<DestinationEvents.Change> events = new ArrayList<>();
            if (!request.links().isEmpty()) {
                Set<Long> samples = new HashSet<>();
                for (Node.NodeData node : nodes) samples.add(node.pos().asLong());
                Map<Long, DestinationMetadata> links = new LinkedHashMap<>();
                for (LinkRequest link : request.links()) {
                    DestinationEvents.Change change = LinkHandler.prepareLink(
                            level, player, graph, link, samples);
                    if (change == null || links.putIfAbsent(change.node(), change.current()) != null) return false;
                    if (!change.current().equals(change.previous())) events.add(change);
                }
                records.add(new RecordUpdate<>(PathNetwork.DESTINATION, links));
            }
            double distance = graph.createConnectedPath(nodes, player.getUUID(), records).addedDistance();
            ServerRequestValidator.clearVisits(player);
            events.forEach(DestinationEvents::changed);
            ChartingApi.clearPlayer(player);
            if (distance == 0.0) return true;

            var chartedStat = Stats.CUSTOM.get(StatInit.DISTANCE_CHARTED);
            player.awardStat(chartedStat, (int) (distance * 100));
            EntityCompat.awardAdvancement(player, "via_romana:story/a_strand_type_game");
            int totalCharted = player.getStats().getValue(chartedStat);
            if (totalCharted >= 5000 * 100) {
                EntityCompat.awardAdvancement(player, "via_romana:story/straight_up_pathing_it");
            }
            ViaRomana.LOGGER.debug(
                    "Created charted path with {} nodes for player {} ({}m charted, {}m total)",
                    nodes.size(),
                    player.getName().getString(),
                    (int) distance,
                    totalCharted);
            return true;
        } catch (Exception e) {
            ViaRomana.LOGGER.error(
                    "Failed to create charted path for player {}: {}",
                    player.getName().getString(),
                    e.getMessage());
            return false;
        }
    }

    public static double distance(List<Node.NodeData> nodes) {
        double totalDistance = 0.0D;
        for (int i = 1; i < nodes.size(); i++) {
            BlockPos prev = nodes.get(i - 1).pos();
            BlockPos curr = nodes.get(i).pos();
            totalDistance += Math.sqrt(prev.distSqr(curr));
        }
        return totalDistance;
    }
}
