package net.rasanovum.viaromana.client.integration;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.rasanovum.viaromana.client.data.ClientGraphContext.TopologyChanges;
import net.rasanovum.viaromana.client.map.ClientMapGraphAdapter;
import net.rasanovum.viaromana.client.map.MapNodeInfo;
import net.rasanovum.viaromana.path.DestinationIcon;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.path.PathNetwork;
import net.rasanovum.viaromana.path.ScopeNetwork;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public record ExternalMapOverlayData(
        ResourceKey<Level> dimension,
        List<NetworkOverlay> networks,
        Map<UUID, List<DestinationOverlay>> destinations,
        Set<UUID> deletedScopeIds,
        boolean fullClear) {
    public static ExternalMapOverlayData capture(TopologyChanges changes) {
        if (!PathNetwork.TYPE.ready()) return new ExternalMapOverlayData(null, List.of(), Map.of(), Set.of(), true);
        PathGraph graph = PathNetwork.TYPE.client();
        Collection<ScopeNetwork> scopes = changes.fullClear()
                ? graph.getRootScopes()
                : changes.changedScopeIds().stream().flatMap(id -> graph.getScope(id).stream()).toList();
        List<NetworkOverlay> networks = new ArrayList<>();
        Map<UUID, List<DestinationOverlay>> markers = new HashMap<>();
        for (ScopeNetwork scope : scopes) {
            if (changes.geometryChanged()) {
                networks.add(new NetworkOverlay(scope.id(), ClientMapGraphAdapter.networkNodes(scope, graph)));
            }
            markers.put(scope.id(), destinations(scope, graph));
        }
        return new ExternalMapOverlayData(PathNetwork.TYPE.clientDimension(), List.copyOf(networks),
                Map.copyOf(markers), changes.deletedScopeIds(), changes.fullClear());
    }

    private static List<DestinationOverlay> destinations(ScopeNetwork scope, PathGraph graph) {
        List<DestinationOverlay> destinations = new ArrayList<>();

        for (var node : graph.destinationNodes(scope)) {
            var settings = graph.getDestination(node.getPos()).orElseThrow().settings();
            if (!settings.linkType().teleportTarget()) continue;
            destinations.add(new DestinationOverlay(node.getBlockPos(),
                    settings.name() != null ? settings.name() : "Via Romana Destination", settings.icon()));
        }
        return List.copyOf(destinations);
    }

    public record NetworkOverlay(UUID id, Map<BlockPos, MapNodeInfo> nodes) {}

    public record DestinationOverlay(
            BlockPos position, String label, DestinationIcon icon) {}
}
