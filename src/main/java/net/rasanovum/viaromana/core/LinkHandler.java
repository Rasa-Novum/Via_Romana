package net.rasanovum.viaromana.core;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.rasanovum.rosetta.util.EntityCompat;
import net.rasanovum.viaromana.ViaRomanaPermissions;
import net.rasanovum.viaromana.api.graph.DestinationEvents;
import net.rasanovum.viaromana.api.group.GroupApi;
import net.rasanovum.viaromana.api.group.Group;
import net.rasanovum.viaromana.group.GroupPermissions;
import net.rasanovum.viaromana.group.GroupRegistry;
import net.rasanovum.viaromana.group.GroupStore;
import net.rasanovum.viaromana.network.ServerRequestValidator;
import net.rasanovum.viaromana.path.DestinationMetadata;
import net.rasanovum.viaromana.path.DestinationSettings;
import net.rasanovum.viaromana.path.LinkRequest;
import net.rasanovum.viaromana.path.Node;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.path.PathNetwork;
import net.rasanovum.viaromana.tags.TagGenerator;
import net.rasanovum.viaromana.util.PathUtils;

public class LinkHandler {
    public static boolean isSignBlock(LevelAccessor world, BlockPos blockPos) {
        return world.getBlockState(blockPos).is(TagGenerator.WARP_BLOCK_TAG);
    }

    public static boolean linkSignToNode(ServerLevel level, ServerPlayer player, LinkRequest linkData) {
        PathGraph graph = PathNetwork.TYPE.server(level);
        DestinationEvents.Change change = prepareLink(level, player, graph, linkData, Set.of());
        if (change == null || !graph.setDestination(change.node(), change.current())) return false;
        DestinationEvents.changed(change);
        return true;
    }

    public static boolean withinLinkRange(BlockPos node, BlockPos sign) {
        double range = PathUtils.linkRange();
        return node.distSqr(sign) <= range * range;
    }

    /** Only chart commits can rely on earlier server-verified sign visits. */
    public static DestinationEvents.Change prepareLink(ServerLevel level, ServerPlayer player,
            PathGraph graph, LinkRequest linkData, Set<Long> samples) {
        if (linkData == null || !linkData.settings().linkType().selectable()) return null;
        long position = linkData.nodePos().asLong();
        if (!samples.contains(position) && graph.node(position).isEmpty()) return null;
        boolean observed = !samples.isEmpty() && ServerRequestValidator.visitedSign(
                player, linkData.signPos(), linkData.nodePos());
        DestinationMetadata previous = graph.getDestination(position).orElse(null);
        if (previous != null && previous.signPos() != linkData.signPos().asLong()) return null;
        if (previous == null && !withinLinkRange(linkData.nodePos(), linkData.signPos())) return null;
        if (!canEditDestination(player, graph, position)
                || (!observed && !ServerRequestValidator.canInteract(player, linkData.signPos()))
                || (level.hasChunkAt(linkData.signPos()) && !isSignBlock(level, linkData.signPos()))) return null;

        DestinationSettings settings = resolveGroupSettings(level, player, linkData, previous);
        if (settings == null) return null;
        UUID owner = settings.linkType().requiresOwner() ? player.getUUID() : null;
        String name = ServerRequestValidator.sanitizeName(settings.name(), 64);
        DestinationMetadata current = new DestinationMetadata(linkData.signPos().asLong(), owner, settings.withName(name));
        return new DestinationEvents.Change(level, player, position, previous, current);
    }

    private static DestinationSettings resolveGroupSettings(ServerLevel level, ServerPlayer player,
            LinkRequest linkData, DestinationMetadata previous) {
        DestinationSettings settings = linkData.settings();
        GroupRegistry registry = GroupStore.server(level);

        GroupApi.Assignment assignment =
                GroupApi.resolveAssignment(level, player, linkData.signPos(), linkData.nodePos());
        if (assignment.mode() == GroupApi.Assignment.Mode.ENFORCE && assignment.groupId() != null) {
            Group enforced = registry.get(assignment.groupId()).orElse(null);
            if (enforced != null) {
                settings = settings.withGroup(new DestinationSettings.GroupRef(enforced.id(), enforced.name()));
            }
        }

        DestinationSettings.GroupRef requested = settings.group();
        if (requested == null) return settings;
        Group group = registry.get(requested.id()).orElse(null);
        if (group == null) return settings.withGroup(null);

        UUID previousGroupId = previous == null || previous.settings().group() == null
                ? null
                : previous.settings().group().id();
        if (!Objects.equals(previousGroupId, group.id())) {
            GroupPermissions.Decision decision = GroupPermissions.check(
                    level, player, registry, GroupApi.Action.ATTACH_DESTINATION, group, null);
            if (!decision.allowed()) {
                if (decision.reason() != null && player != null) {
                    EntityCompat.displayClientMessage(player, decision.reason(), true);
                }
                return null;
            }
        }
        return settings.withGroup(new DestinationSettings.GroupRef(group.id(), group.name()));
    }

    public static void unlinkSignFromNode(ServerLevel level, ServerPlayer player, BlockPos signPos) {
        if (!ServerRequestValidator.canInteract(player, signPos) || !isSignBlock(level, signPos)) return;

        unlink(level, player, signPos);
    }

    /** An unloaded sign is insufficient evidence to remove a link. */
    public static boolean pruneIfAir(ServerLevel level, DestinationMetadata metadata) {
        if (metadata == null) return false;
        BlockPos signPos = BlockPos.of(metadata.signPos());
        if (!level.hasChunkAt(signPos) || isSignBlock(level, signPos)) return false;
        handleSignDestruction(level, signPos);
        return true;
    }

    public static void handleSignDestruction(ServerLevel level, BlockPos signPos) {
        unlink(level, null, signPos);
    }

    private static void unlink(ServerLevel level, ServerPlayer player, BlockPos signPos) {
        PathGraph graph = PathNetwork.TYPE.server(level);
        graph.getNodeBySignPos(signPos).ifPresent(node -> {
            if (player != null && !canEditDestination(player, graph, node.getPos())) return;
            DestinationMetadata previous = graph.getDestination(node.getPos()).orElse(null);
            if (previous == null || previous.signPos() != signPos.asLong()) return;
            graph.setRecord(node.getPos(), PathNetwork.DESTINATION, null);
            DestinationEvents.changed(new DestinationEvents.Change(level, player, node.getPos(), previous, null));
        });
    }

    public static boolean isSignLinked(LevelAccessor world, BlockPos signPos) {
        return world instanceof Level level
                && PathNetwork.TYPE.get(level).getNodeBySignPos(signPos).isPresent();
    }

    public static boolean canEditDestination(Player player, PathGraph graph, long nodePos) {
        if (!ViaRomanaPermissions.has(player, ViaRomanaPermissions.LINK) || !graph.canEditNode(player, nodePos)) return false;
        return graph.getDestination(nodePos)
                .map(meta -> meta.isAccessibleBy(player.getUUID()))
                .orElse(true);
    }

    public static Optional<LinkRequest> getLinkRequest(LevelAccessor level, BlockPos signPos) {
        if (!(level instanceof Level l)) return Optional.empty();
        PathGraph graph = PathNetwork.TYPE.get(l);
        Optional<LinkRequest> linkData = graph.getNodeBySignPos(signPos)
                .flatMap(node -> graph.getDestination(node.getPos())
                        .map(meta -> new LinkRequest(signPos, node.getBlockPos(), meta.settings())));
        return l.isClientSide()
                ? linkData.or(() -> net.rasanovum.viaromana.client.data.ClientGraphContext.getInstance()
                        .getCharting().getLinkForSign(signPos))
                : linkData;
    }
}
