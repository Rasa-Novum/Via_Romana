package net.rasanovum.viaromana.path;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.rasanovum.nexus.GraphChange;
import net.rasanovum.nexus.NetworkGraph;
import net.rasanovum.nexus.RecordType;
import net.rasanovum.nexus.RecordUpdate;
import net.rasanovum.viaromana.ViaRomanaPermissions;

public final class PathGraph extends NetworkGraph<Node> {
    private final Map<UUID, ScopeNetwork> scopes = new HashMap<>();
    private long topologyRevision;
    private Destinations lastDestinations;

    private record Destinations(UUID scope, List<Node> nodes) {}

    public PathGraph() {
        super(PathNetwork.DEFINITION);
        onChange(change -> {
            lastDestinations = null;
            if (change.topologyChanged()) {
                topologyRevision++;
                change.removedScopeIds().forEach(scopes::remove);
                change.updatedScopeIds().forEach(scopes::remove);
            }
        });
    }

    long topologyRevision() {
        return topologyRevision;
    }

    public boolean canEditNode(Player player, long position) {
        if (!ViaRomanaPermissions.has(player, ViaRomanaPermissions.PATH_EDIT)) return false;
        if (ViaRomanaPermissions.has(player, ViaRomanaPermissions.PATH_EDIT_ANY)) return true;
        UUID owner = records().get(position, PathNetwork.OWNER).orElse(null);
        return owner == null || owner.equals(player.getUUID());
    }

    public int claimNodes(UUID owner, boolean overwrite) {
        Map<Long, UUID> changed = new LinkedHashMap<>();
        for (Node node : nodes()) {
            UUID previous = records().get(node.getPos(), PathNetwork.OWNER).orElse(null);
            if ((overwrite || previous == null) && !owner.equals(previous)) {
                changed.put(node.getPos(), owner);
            }
        }
        setRecords(PathNetwork.OWNER, changed);
        return changed.size();
    }

    public Optional<Node> getNodeBySignPos(BlockPos signPos) {
        var positions = records().indexed(PathNetwork.DESTINATION, PathNetwork.SIGN, signPos.asLong());
        return positions.isEmpty()
                ? Optional.empty()
                : node(positions.iterator().nextLong());
    }

    public List<Node> destinationNodes(ScopeNetwork scope) {
        if (lastDestinations == null || !lastDestinations.scope().equals(scope.id())) {
            var nodes = nodesWithRecord(scope.id(), PathNetwork.DESTINATION);
            lastDestinations = new Destinations(scope.id(), Collections.unmodifiableList(nodes));
        }
        return lastDestinations.nodes();
    }

    public Optional<DestinationMetadata> getDestination(long position) {
        return records().get(position, PathNetwork.DESTINATION);
    }

    public boolean setDestination(long position, DestinationMetadata metadata) {
        if (metadata == null || node(position).isEmpty()) {
            return false;
        }
        var signs = records().indexed(PathNetwork.DESTINATION, PathNetwork.SIGN, metadata.signPos());
        if (!signs.isEmpty() && !signs.contains(position)) {
            return false;
        }
        return setRecord(position, PathNetwork.DESTINATION, metadata).changed();
    }

    private ScopeNetwork scope(Component component) {
        return scopes.computeIfAbsent(
                component.id(),
                id -> new ScopeNetwork(id, ScopeNetwork.fromPacked(component.nodes()), component.nodes()));
    }

    public ScopeNetwork getOrDiscoverNetwork(Node node) {
        if (node == null) {
            return null;
        }
        Component component = component(node.getPos());
        return component == null ? null : scope(component);
    }

    public Optional<ScopeNetwork> getScope(UUID id) {
        return component(id).map(this::scope);
    }

    public Collection<ScopeNetwork> getRootScopes() { return components().stream().map(this::scope).toList(); }

    /** Existing nodes keep their original sample and owner. */
    public GraphChange createConnectedPath(List<Node.NodeData> samples, UUID owner) {
        return createConnectedPath(samples, owner, List.of());
    }

    public GraphChange createConnectedPath(List<Node.NodeData> samples, UUID owner, List<RecordUpdate<?>> records) {
        if (samples == null || samples.size() < 2) {
            return GraphChange.noop();
        }
        Map<RecordType<?>, Object> initial = owner == null ? Map.of() : Map.of(PathNetwork.OWNER, owner);
        return connectPath(samples, Node.NodeData::create, node -> initial, records);
    }
}
