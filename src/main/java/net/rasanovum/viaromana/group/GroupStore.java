package net.rasanovum.viaromana.group;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.rasanovum.rosetta.network.PacketBuffers;
import net.rasanovum.rosetta.attachment.LevelAttachmentKey;
import net.rasanovum.rosetta.attachment.RosettaAttachments;
import net.rasanovum.rosetta.network.PacketPages;
import net.rasanovum.rosetta.network.RosettaNetwork;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.api.group.Group;
import net.rasanovum.viaromana.network.packets.GroupSyncS2C;
import net.rasanovum.viaromana.path.DestinationMetadata;
import net.rasanovum.viaromana.path.DestinationSettings;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.path.PathNetwork;
import org.jetbrains.annotations.Nullable;

public final class GroupStore {
    private static final LevelAttachmentKey<GroupRegistry> ATTACHMENT = RosettaAttachments.level(ViaRomana.MODID)
            .persistent("groups", GroupRegistry::new, GroupRegistry.CODEC)
            .customSynced(GroupRegistry::clear, GroupStore::sendSnapshotToPlayer);

    public static void register() {
        Objects.requireNonNull(ATTACHMENT);
    }

    public static GroupRegistry get(Level level) { return ATTACHMENT.get(level); }

    public static GroupRegistry client() { return ATTACHMENT.client(); }

    public static long clientRevision() { return ATTACHMENT.clientRevision(); }

    public static GroupRegistry server(ServerLevel level) { return ATTACHMENT.getOrCreate(level); }

    public static void markDirtyAndSyncUpsert(ServerLevel level, Collection<Group> changed) {
        markDirtyAndSync(level, GroupSyncS2C.Mode.UPSERT, null, changed);
    }

    public static void markDirtyAndSyncDelete(
            ServerLevel level, UUID deletedId, List<Group> reparentedChildren) {
        markDirtyAndSync(level, GroupSyncS2C.Mode.DELETE, deletedId, reparentedChildren);
    }

    private static void markDirtyAndSync(ServerLevel level, GroupSyncS2C.Mode mode,
                                         @Nullable UUID deletedId, Collection<Group> changed) {
        ATTACHMENT.markDirty(level);
        send(level, level.players(), mode, deletedId, changed);
    }

    public static void syncToPlayer(ServerPlayer player) {
        ATTACHMENT.syncToPlayer(player);
    }

    private static void sendSnapshotToPlayer(ServerLevel level, ServerPlayer player) {
        send(level, List.of(player), GroupSyncS2C.Mode.SNAPSHOT, null, server(level).all());
    }

    private static void send(ServerLevel level, List<ServerPlayer> recipients, GroupSyncS2C.Mode mode,
                             @Nullable UUID deletedId, Collection<Group> groups) {
        if (recipients.isEmpty()) return;
        GroupRegistry registry = server(level);
        // Send parents first because each page is applied before the next one arrives.
        List<Group> ordered = groups.stream()
                .sorted(Comparator.comparingInt(group -> registry.depth(group.id()))).toList();
        var header = new GroupSyncS2C(level.dimension(), mode, deletedId, List.of());
        int framing = PacketBuffers.encodedSize(PacketPages.MAX_BYTES, header::write);
        for (List<Group> page : PacketPages.split(ordered, framing, GroupRegistry.MAX_GROUPS, Group.CODEC::write)) {
            var packet = new GroupSyncS2C(level.dimension(), mode, deletedId, page);
            recipients.forEach(player -> RosettaNetwork.sendToPlayer(packet, player));
            mode = GroupSyncS2C.Mode.UPSERT;
            deletedId = null;
        }
    }

    public static void applyClientSync(
            ResourceKey<Level> dimension,
            GroupSyncS2C.Mode mode,
            @Nullable UUID deletedId,
            List<Group> groups) {
        if (mode == GroupSyncS2C.Mode.SNAPSHOT) {
            ATTACHMENT.applyClientSnapshot(dimension, registry -> registry.replaceAll(groups));
            return;
        }
        ATTACHMENT.applyClientDelta(dimension, registry -> {
            if (mode == GroupSyncS2C.Mode.DELETE && deletedId != null) registry.dissolve(deletedId);
            for (Group group : groups) {
                try {
                    registry.put(group);
                } catch (RuntimeException error) {
                    ViaRomana.LOGGER.warn("Ignoring out-of-order group sync {}", group.id(), error);
                }
            }
        });
    }

    /** Destinations inherit the dissolved group's parent, or lose membership at the root. */
    public static void reassignDestinationsOnDissolve(
            ServerLevel level, UUID dissolvedId, @Nullable Group newParent) {
        PathGraph graph = PathNetwork.TYPE.server(level);
        var members = graph.records().indexed(PathNetwork.DESTINATION, PathNetwork.GROUP, dissolvedId);
        DestinationSettings.GroupRef replacement =
                newParent == null ? null : new DestinationSettings.GroupRef(newParent.id(), newParent.name());
        Map<Long, DestinationMetadata> updates = new HashMap<>();
        for (var iterator = members.iterator(); iterator.hasNext(); ) {
            long pos = iterator.nextLong();
            graph.getDestination(pos).ifPresent(meta -> updates.put(
                    pos,
                    new DestinationMetadata(
                            meta.signPos(),
                            meta.privateOwner(),
                            meta.settings().withGroup(replacement))));
        }
        if (!updates.isEmpty()) graph.setRecords(PathNetwork.DESTINATION, updates);
    }

    private GroupStore() {}
}
