package net.rasanovum.viaromana.network.packets;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.rasanovum.rosetta.network.PacketCollections;
import net.rasanovum.rosetta.network.RosettaPacket;
import net.rasanovum.rosetta.util.EntityCompat;
import net.rasanovum.rosetta.util.ResourceCompat;
import net.rasanovum.viaromana.api.group.Group.Governance;
import net.rasanovum.viaromana.api.group.Group;
import net.rasanovum.viaromana.api.group.GroupApi.Action;
import net.rasanovum.viaromana.api.group.GroupApi;
import net.rasanovum.viaromana.api.group.GroupEmblem;
import net.rasanovum.viaromana.core.LinkHandler;
import net.rasanovum.viaromana.group.GroupPermissions;
import net.rasanovum.viaromana.group.GroupRegistry;
import net.rasanovum.viaromana.group.GroupStore;
import net.rasanovum.viaromana.network.ServerRequestValidator;
import net.rasanovum.viaromana.path.DestinationIcon;
import net.rasanovum.viaromana.path.PathNetwork;
import net.rasanovum.viaromana.util.SyncedPngChannel;
import org.jetbrains.annotations.Nullable;

public record GroupMutationC2S(
        Operation operation,
        UUID groupId,
        @Nullable UUID parentId,
        @Nullable String name,
        @Nullable GroupEmblem emblem,
        @Nullable Governance governance,
        boolean updateCapital,
        @Nullable BlockPos capital) implements RosettaPacket {
    public enum Operation { CREATE, UPDATE, REPARENT, DISSOLVE }

    public static GroupMutationC2S create(
            UUID proposedId,
            @Nullable UUID parentId,
            String name,
            @Nullable GroupEmblem emblem,
            @Nullable Governance governance) {
        return new GroupMutationC2S(Operation.CREATE, proposedId, parentId, name, emblem, governance, false, null);
    }

    public static GroupMutationC2S update(
            UUID groupId,
            String name,
            GroupEmblem emblem,
            Governance governance,
            boolean updateCapital,
            @Nullable BlockPos capital) {
        return new GroupMutationC2S(Operation.UPDATE, groupId, null, name, emblem, governance, updateCapital, capital);
    }

    public static GroupMutationC2S reparent(UUID groupId, @Nullable UUID newParentId) {
        return new GroupMutationC2S(Operation.REPARENT, groupId, newParentId, null, null, null, false, null);
    }

    public static GroupMutationC2S dissolve(UUID groupId) {
        return new GroupMutationC2S(Operation.DISSOLVE, groupId, null, null, null, null, false, null);
    }

    public GroupMutationC2S(FriendlyByteBuf buf) {
        this(
                buf.readEnum(Operation.class),
                buf.readUUID(),
                PacketCollections.readNullable(buf, in -> in.readUUID()),
                PacketCollections.readNullable(buf, in -> in.readUtf(Group.MAX_NAME_LENGTH)),
                PacketCollections.readNullable(buf, GroupEmblem.CODEC::read),
                PacketCollections.readNullable(buf, in -> in.readEnum(Governance.class)),
                buf.readBoolean(),
                PacketCollections.readNullable(buf, in -> in.readBlockPos()));
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeEnum(operation);
        buf.writeUUID(groupId);
        PacketCollections.writeNullable(buf, parentId, (out, id) -> out.writeUUID(id));
        PacketCollections.writeNullable(buf, name, (out, value) -> out.writeUtf(value, Group.MAX_NAME_LENGTH));
        PacketCollections.writeNullable(buf, emblem, GroupEmblem.CODEC::write);
        PacketCollections.writeNullable(buf, governance, (out, gov) -> out.writeEnum(gov));
        buf.writeBoolean(updateCapital);
        PacketCollections.writeNullable(buf, capital, (out, pos) -> out.writeBlockPos(pos));
    }

    public void handle(ServerLevel level, ServerPlayer player) {
        if (!ServerRequestValidator.allowGroupMutation(player)) return;
        GroupRegistry registry = GroupStore.server(level);
        Group existing = registry.get(groupId).orElse(null);
        if (emblem != null && !allowedEmblem(level, player, existing)) return;
        if (capital != null && operation != Operation.UPDATE) return;
        Group parent = null;
        if (operation == Operation.CREATE || operation == Operation.REPARENT) {
            parent = registry.get(parentId).orElse(null);
            if (parentId != null && parent == null) return;
        }
        switch (operation) {
            case CREATE -> {
                String sanitized = ServerRequestValidator.sanitizeName(name, Group.MAX_NAME_LENGTH);
                if (sanitized.isEmpty() || existing != null) return;
                Action action = parent == null ? Action.CREATE_ROOT : Action.CREATE_CHILD;
                if (!checkAllowed(level, player, registry, action, null, parent)) return;
                try {
                    GroupApi.create(
                            level,
                            Group.draft(sanitized)
                                    .id(groupId)
                                    .parent(parentId)
                                    .owner(player.getUUID())
                                    .emblem(emblem)
                                    .governance(governance),
                            player);
                } catch (IllegalArgumentException ignored) {
                }
            }
            case UPDATE -> {
                if (existing == null || !checkAllowed(level, player, registry, Action.EDIT, existing, null)) return;
                if (updateCapital && capital != null && !canSetCapital(level, player)) return;
                String nextName = name == null
                        ? existing.name()
                        : ServerRequestValidator.sanitizeName(name, Group.MAX_NAME_LENGTH);
                if (nextName.isEmpty()) return;
                GroupApi.update(level, groupId, player, draft -> {
                    draft.name(nextName);
                    if (emblem != null) draft.emblem(emblem);
                    if (governance != null) draft.governance(governance);
                    if (updateCapital) draft.capital(capital);
                });
            }
            case REPARENT -> {
                if (existing == null || Objects.equals(existing.parentId(), parentId)) return;
                if (checkAllowed(level, player, registry, Action.MOVE, existing, parent)) {
                    GroupApi.reparent(level, groupId, parentId, player);
                }
            }
            case DISSOLVE -> {
                if (existing != null && checkAllowed(level, player, registry, Action.DISSOLVE, existing, null)) {
                    GroupApi.dissolve(level, groupId, player);
                }
            }
        }
    }

    private boolean canSetCapital(ServerLevel level, ServerPlayer player) {
        var graph = PathNetwork.TYPE.server(level);
        long position = capital.asLong();
        var metadata = graph.getDestination(position).orElse(null);
        return metadata != null && metadata.settings().group() != null
                && groupId.equals(metadata.settings().group().id())
                && LinkHandler.canEditDestination(player, graph, position);
    }

    private boolean allowedEmblem(ServerLevel level, ServerPlayer player, @Nullable Group existing) {
        if (!emblem.validSchema()) return false;
        if (emblem.isDefault() || (existing != null && emblem.equals(existing.emblem()))) return true;
        var key = emblem.iconKey().orElse(null);
        if (key != null) {
            return DestinationIcon.values().stream().anyMatch(icon -> icon.key().equals(key))
                    || (SyncedPngChannel.GROUP_EMBLEMS.isKey(key)
                    && ResourceCompat.hasResource(level.getServer().getResourceManager(), key));
        }
        return GroupEmblem.extractFromPlayer(player).stream().anyMatch(item -> emblem.equals(item.emblem()));
    }

    private static boolean checkAllowed(
            ServerLevel level,
            ServerPlayer player,
            GroupRegistry registry,
            Action action,
            @Nullable Group target,
            @Nullable Group newParent) {
        GroupPermissions.Decision decision = GroupPermissions.check(level, player, registry, action, target, newParent);
        if (!decision.allowed()) {
            Component reason = decision.reason();
            if (reason != null) EntityCompat.displayClientMessage(player, reason, true);
            return false;
        }
        return true;
    }
}
