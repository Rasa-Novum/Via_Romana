package net.rasanovum.viaromana.api.travel;

import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.rasanovum.viaromana.api.travel.RouteApi.RoutePlan;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelContext;
import net.rasanovum.viaromana.path.DestinationIcon;
import net.rasanovum.viaromana.path.DestinationMetadata;
import net.rasanovum.viaromana.path.Node;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.path.ScopeNetwork;

public final class DestinationApi {
    private DestinationApi() {}

    public record DestinationContext(
            ServerPlayer player,
            ServerLevel level,
            PathGraph graph,
            Node sourceNode,
            Node destinationNode,
            ScopeNetwork network,
            DestinationMetadata metadata,
            RoutePlan route) {
        public TravelContext toTravelContext(BlockPos sourceSignPos) {
            return new TravelContext(player, level, graph, sourceSignPos, sourceNode, destinationNode, network, route, null);
        }
    }

    public interface DestinationFilter {
        boolean allow(DestinationContext context);
    }

    public interface DestinationPresentationProvider {
        ResourceLocation id();

        default List<DestinationPresentationPayload> payloads(DestinationContext context) {
            return List.of();
        }
    }

    public record DestinationPresentationPayload(ResourceLocation providerId, CompoundTag data) {}

    /** Shared by local discovery, server responses and client pickers. */
    public record DestinationOption(
            BlockPos position,
            String name,
            double distance,
            DestinationIcon icon,
            List<DestinationPresentationPayload> presentationPayloads) {
        public DestinationOption {
            if (icon == null) icon = DestinationIcon.SIGNPOST;
            presentationPayloads = List.copyOf(presentationPayloads);
        }

        public static DestinationOption from(Node target, DestinationMetadata metadata, RoutePlan route, List<DestinationPresentationPayload> payloads) {
            var settings = metadata.settings();
            return new DestinationOption(target.getBlockPos(), settings.name(), route.distance(), settings.icon(), payloads);
        }
    }

    public record DestinationRequestContext(
            ServerPlayer player,
            ServerLevel level,
            PathGraph graph,
            BlockPos sourceSignPos,
            Node sourceNode,
            ScopeNetwork network,
            List<DestinationContext> destinations) {}

    public interface DestinationSelectionPolicy {
        Optional<Node> selectDestination(DestinationRequestContext context);
    }
}
