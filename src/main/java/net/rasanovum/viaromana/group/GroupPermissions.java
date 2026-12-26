package net.rasanovum.viaromana.group;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.rasanovum.viaromana.ViaRomanaPermissions;
import net.rasanovum.viaromana.api.group.GroupApi;
import net.rasanovum.viaromana.api.group.GroupApi.Action;
import net.rasanovum.viaromana.api.group.Group;
import net.rasanovum.viaromana.api.group.Group.Governance;
import org.jetbrains.annotations.Nullable;

public final class GroupPermissions {
    public record Decision(boolean allowed, @Nullable Component reason) {
        public static Decision allow() { return new Decision(true, null); }

        public static Decision deny(Component reason) { return new Decision(false, Objects.requireNonNull(reason)); }
    }

    private static final Component DENIED_ROOT = Component.translatable("message.via_romana.group_denied_root");
    private static final Component DENIED_SEALED = Component.translatable("message.via_romana.group_denied_sealed");
    private static final Component DENIED_EDIT = Component.translatable("message.via_romana.group_denied_edit");

    public static boolean isOperator(Player player) {
        return ViaRomanaPermissions.has(player, ViaRomanaPermissions.GROUP_ADMIN);
    }

    public static boolean canUseOpen(Player player) {
        return ViaRomanaPermissions.has(player, ViaRomanaPermissions.PATH_EDIT);
    }

    public static boolean canCreateRootLevel(Player player) {
        return canUseOpen(player) && ViaRomanaPermissions.has(player, ViaRomanaPermissions.GROUP_CREATE_ROOT);
    }

    /** Ownership of any ancestor extends to this group. */
    public static boolean ownsOrGoverns(GroupRegistry registry, Player player, @Nullable Group group) {
        if (registry == null || player == null || group == null) return false;
        UUID playerId = player.getUUID();
        return playerId.equals(group.owner())
                || registry.ancestors(group.id()).stream().anyMatch(ancestor -> playerId.equals(ancestor.owner()));
    }

    public static boolean canMove(
            Level level, Player player, Group target, @Nullable Group newParent) {
        return check(level, player, GroupStore.get(level), Action.MOVE, target, newParent).allowed();
    }

    public static boolean canMove(
            Level level, Player player, UUID groupId, @Nullable UUID newParentId) {
        GroupRegistry registry = GroupStore.get(level);
        Group target = registry.get(groupId).orElse(null);
        if (target == null) return false;
        Group newParent = registry.get(newParentId).orElse(null);
        return (newParentId == null || newParent != null) && canMove(level, player, target, newParent);
    }

    public static Decision check(@Nullable Level level, Player player, GroupRegistry registry, Action action,
            @Nullable Group target, @Nullable Group newParent) {
        if (player == null) return Decision.deny(DENIED_EDIT);

        if (level instanceof ServerLevel serverLevel && player instanceof ServerPlayer serverPlayer) {
            for (GroupApi.PermissionProvider provider : GroupApi.permissionProviders()) {
                GroupApi.PermissionDecision verdict =
                        provider.check(serverLevel, serverPlayer, action, target, newParent);
                if (verdict == null || verdict.outcome() == GroupApi.PermissionDecision.Outcome.PASS) continue;
                return verdict.outcome() == GroupApi.PermissionDecision.Outcome.ALLOW
                        ? Decision.allow()
                        : Decision.deny(verdict.reason() != null ? verdict.reason() : DENIED_EDIT);
            }
        }

        return switch (action) {
            case CREATE_ROOT, CREATE_CHILD -> action == Action.CREATE_ROOT || newParent == null
                    ? (canCreateRootLevel(player) ? Decision.allow() : Decision.deny(DENIED_ROOT))
                    : checkGovernance(player, registry, newParent, false);
            case ATTACH_DESTINATION -> target == null
                    ? (canUseOpen(player) ? Decision.allow() : Decision.deny(DENIED_EDIT))
                    : checkGovernance(player, registry, target, false);
            case EDIT, DISSOLVE -> checkGovernance(player, registry, target, true);
            case DETACH_CHILD -> target == null ? Decision.allow() : checkGovernance(player, registry, target, true);
            case MOVE -> checkMove(level, player, registry, target, newParent);
        };
    }

    private static boolean isSteward(Player player, GroupRegistry registry, Group group) {
        return isOperator(player) || ownsOrGoverns(registry, player, group);
    }

    private static Decision checkGovernance(Player player, GroupRegistry registry,
                                            @Nullable Group group, boolean modifying) {
        if (group == null) return Decision.deny(DENIED_EDIT);
        Governance governance = group.governance();
        boolean restricted = governance == Governance.CLOSED || (modifying && governance == Governance.PROTECTED);
        if (!restricted) return canUseOpen(player) ? Decision.allow() : Decision.deny(DENIED_EDIT);
        return isSteward(player, registry, group) ? Decision.allow()
                : Decision.deny(modifying ? DENIED_EDIT : DENIED_SEALED);
    }

    private static Decision checkMove(@Nullable Level level, Player player, GroupRegistry registry,
            @Nullable Group target, @Nullable Group newParent) {
        if (target == null) return Decision.deny(DENIED_EDIT);
        UUID newParentId = newParent == null ? null : newParent.id();
        if (!registry.canReparent(target.id(), newParentId)) return Decision.deny(DENIED_EDIT);
        Decision editDecision = check(level, player, registry, Action.EDIT, target, null);
        if (!editDecision.allowed()) return editDecision;
        if (Objects.equals(target.parentId(), newParentId)) return Decision.allow();
        Group oldParent = registry.get(target.parentId()).orElse(null);
        if (oldParent != null) {
            Decision detachDecision = check(level, player, registry, Action.DETACH_CHILD, oldParent, target);
            if (!detachDecision.allowed()) return detachDecision;
        }
        return newParent == null
                ? check(level, player, registry, Action.CREATE_ROOT, null, null)
                : check(level, player, registry, Action.CREATE_CHILD, null, newParent);
    }

    private GroupPermissions() {}
}
