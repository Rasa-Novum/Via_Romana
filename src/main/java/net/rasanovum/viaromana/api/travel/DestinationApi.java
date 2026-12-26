package net.rasanovum.viaromana.api.travel;

import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.rasanovum.viaromana.api.travel.RouteApi.RoutePlan;
import net.rasanovum.viaromana.api.travel.RouteApi.RouteResolver;
import net.rasanovum.viaromana.api.travel.TravelApi.TravelContext;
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
            RouteResolver routeResolver) {
        public RoutePlan route() {
            return routeResolver.resolve();
        }

        public TravelContext toTravelContext(BlockPos sourceSignPos) {
            return new TravelContext(player, level, graph, sourceSignPos, sourceNode, destinationNode, network, route(), null);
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
