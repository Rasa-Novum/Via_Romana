package net.rasanovum.viaromana.client.map;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.rasanovum.viaromana.api.group.Group;
import net.rasanovum.viaromana.group.GroupRegistry;
import net.rasanovum.viaromana.path.DestinationIcon;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.path.ScopeNetwork;
import org.jetbrains.annotations.Nullable;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public record MapScope(BoundingBox bounds, List<MapElement> elements) {
    public sealed interface MapElement permits DestinationMarker, GroupMarker {
        BlockPos position();
        String name();
        @Nullable
        UUID parentId();
    }

    public record DestinationMarker(BlockPos position, String name, DestinationIcon icon, @Nullable UUID parentId) implements MapElement {}

    public record GroupMarker(
            Group metadata,
            BlockPos position,
            BoundingBox bounds,
            List<GroupMarker> children,
            List<DestinationMarker> members,
            List<BlockPos> outlinePositions,
            int totalDestinations,
            String lineage) implements MapElement {
        public UUID id() { return metadata.id(); }
        public String name() { return metadata.name(); }
        public @Nullable UUID parentId() { return metadata.parentId(); }

        public void visitGroups(Consumer<GroupMarker> visitor) {
            visitor.accept(this);
            for (GroupMarker child : children) child.visitGroups(visitor);
        }

        public void visitOutline(Consumer<BlockPos> visitor) {
            visitGroups(group -> group.outlinePositions.forEach(visitor));
        }

        public boolean anyMember(Predicate<DestinationMarker> predicate) {
            for (DestinationMarker member : members) {
                if (predicate.test(member)) return true;
            }
            for (GroupMarker child : children) {
                if (child.anyMember(predicate)) return true;
            }
            return false;
        }
    }

    public static MapScope project(PathGraph graph, ScopeNetwork scope, GroupRegistry registry, UUID player, Predicate<BlockPos> includes, BlockPos source) {
        List<MapElement> elements = new ArrayList<>();
        Map<UUID, Membership> groups = new LinkedHashMap<>();
        Map<UUID, List<BlockPos>> entrances = new LinkedHashMap<>();
        for (var node : graph.destinationNodes(scope)) {
            var meta = graph.getDestination(node.getPos()).orElseThrow();
            var settings = meta.settings();
            var ref = settings.group();
            BlockPos pos = node.getBlockPos();
            if (!settings.linkType().teleportTarget()) {
                if (ref != null && (player == null || meta.isAccessibleBy(player))) {
                    entrances.computeIfAbsent(ref.id(), ignored -> new ArrayList<>()).add(pos);
                }
                continue;
            }
            // A grouped departure counts towards its group even when the picker excludes it.
            if (!includes.test(pos)) {
                if (ref == null || !pos.equals(source)) continue;
                if (player != null && !meta.isAccessibleBy(player)) continue;
            }
            var marker = new DestinationMarker(pos, settings.name(), settings.icon(), ref == null ? null : ref.id());
            if (ref == null) {
                elements.add(marker);
                continue;
            }
            Membership members = groups.computeIfAbsent(ref.id(), ignored -> new Membership());
            // Register ancestors at first sight so equally named roots keep discovery order.
            if (members.destinations.isEmpty()) {
                for (Group parent : registry.ancestors(ref.id())) {
                    groups.computeIfAbsent(parent.id(), ignored -> new Membership());
                }
            }
            members.destinations.add(marker);
            members.outline.add(pos);
            if (ref.name() != null) members.savedName = ref.name();
        }
        if (!groups.isEmpty()) elements.addAll(projectRoots(registry, groups, entrances));
        return new MapScope(scope.bounds(), List.copyOf(elements));
    }

    private static final class Membership {
        final List<DestinationMarker> destinations = new ArrayList<>();
        final List<BlockPos> outline = new ArrayList<>();
        String savedName;
    }

    private static List<GroupMarker> projectRoots(GroupRegistry registry, Map<UUID, Membership> groups, Map<UUID, List<BlockPos>> entrances) {
        // An entrance can extend the nearest visible ancestor, but never creates a marker on its own.
        entrances.forEach((id, positions) -> {
            Membership target = groups.get(id);
            if (target == null) {
                for (Group parent : registry.ancestors(id)) {
                    target = groups.get(parent.id());
                    if (target != null) break;
                }
            }
            if (target != null) target.outline.addAll(positions);
        });

        List<GroupMarker> roots = new ArrayList<>();
        groups.forEach((id, members) -> {
            Group group = registry.get(id).orElseGet(() -> Group.fallback(id, members.savedName));
            if (group.parentId() == null) roots.add(projectGroup(group, registry, groups, ""));
        });
        roots.sort(Comparator.comparing(GroupMarker::name, String.CASE_INSENSITIVE_ORDER));
        return roots;
    }

    private static GroupMarker projectGroup(Group group, GroupRegistry registry, Map<UUID, Membership> groups, String parent) {
        Membership members = groups.get(group.id());
        String lineage = parent.isEmpty() ? group.name() : parent + Group.LINEAGE_SEPARATOR + group.name();
        List<GroupMarker> children = new ArrayList<>();
        var positions = new ScopeNetwork.PositionStats();
        members.outline.forEach(positions::add);
        int total = members.destinations.size();
        for (Group child : registry.children(group.id())) {
            if (!groups.containsKey(child.id())) continue;
            var marker = projectGroup(child, registry, groups, lineage);
            children.add(marker);
            marker.visitOutline(positions::add);
            total += marker.totalDestinations();
        }
        BlockPos anchor = group.capital() != null ? group.capital() : positions.center();
        return new GroupMarker(group, anchor, positions.bounds(), List.copyOf(children),
                List.copyOf(members.destinations), List.copyOf(members.outline), total, lineage);
    }
}
