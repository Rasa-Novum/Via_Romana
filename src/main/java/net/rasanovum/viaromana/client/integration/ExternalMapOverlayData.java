package net.rasanovum.viaromana.client.integration;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.rasanovum.viaromana.client.map.ClientMapGraphAdapter;
import net.rasanovum.viaromana.client.map.MapNodeInfo;
import net.rasanovum.viaromana.path.DestinationIcon;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.path.PathNetwork;
import net.rasanovum.viaromana.path.ScopeNetwork;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public record ExternalMapOverlayData(
        ResourceKey<Level> dimension,
        boolean ready,
        List<NetworkOverlay> networks,
        List<UUID> deletedScopeIds,
        boolean fullClear) {
    public static ExternalMapOverlayData capture(
            Collection<UUID> scopeIds, Collection<UUID> deletedScopeIds, boolean fullClear) {
        List<UUID> deleted = deletedScopeIds == null ? List.of() : List.copyOf(deletedScopeIds);
        if (!PathNetwork.TYPE.ready()) {
            return new ExternalMapOverlayData(null, false, List.of(), deleted, fullClear);
        }

        PathGraph graph = PathNetwork.TYPE.client();
        List<NetworkOverlay> networks = new ArrayList<>();
        if (fullClear) {
            for (ScopeNetwork scope : graph.getRootScopes()) {
                networks.add(captureNetwork(scope, graph));
            }
        } else {
            for (UUID scopeId : scopeIds) {
                graph.getScope(scopeId).ifPresent(scope -> networks.add(captureNetwork(scope, graph)));
            }
        }
        return new ExternalMapOverlayData(PathNetwork.TYPE.clientDimension(), true, List.copyOf(networks), deleted, fullClear);
    }

    private static NetworkOverlay captureNetwork(ScopeNetwork scope, PathGraph graph) {
        List<DestinationOverlay> destinations = new ArrayList<>();

        ClientMapGraphAdapter.forEachMapDestination(scope, graph, (packed, meta) ->
                destinations.add(new DestinationOverlay(BlockPos.of(packed),
                        meta.settings().name() != null ? meta.settings().name() : "Via Romana Destination",
                        meta.settings().icon())));

        return new NetworkOverlay(scope.id(), ClientMapGraphAdapter.networkNodes(scope, graph), List.copyOf(destinations));
    }

    public record NetworkOverlay(UUID id, Map<BlockPos, MapNodeInfo> nodes, List<DestinationOverlay> destinations) {}

    public record DestinationOverlay(
            BlockPos position, String label, DestinationIcon icon) {}
}
