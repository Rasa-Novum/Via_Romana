package net.rasanovum.viaromana;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.rasanovum.rosetta.permission.PermissionNode;
import net.rasanovum.rosetta.permission.Permissions;

public final class ViaRomanaPermissions {
    public static final PermissionNode CHARTING = Permissions.register("via_romana.charting", 0).synced();
    public static final PermissionNode PATH_EDIT = Permissions.register("via_romana.path.edit", 0).synced();
    public static final PermissionNode PATH_EDIT_ANY = Permissions.register("via_romana.path.edit_any", 0).synced();
    public static final PermissionNode LINK = Permissions.register("via_romana.link", 0).synced();
    public static final PermissionNode TELEPORT = Permissions.register("via_romana.teleport", 0).synced();
    public static final PermissionNode GROUP_CREATE_ROOT = Permissions.register("via_romana.group.create_root", 0).synced();
    public static final PermissionNode GROUP_ADMIN = Permissions.register("via_romana.group.admin", 2).synced();
    public static final PermissionNode PATHS_COMMAND = Permissions.register("via_romana.command.paths", 2);
    public static final PermissionNode MAP_COMMAND = Permissions.register("via_romana.command.map", 2);
    public static final PermissionNode CONFIG_COMMAND = Permissions.register("via_romana.command.config", 2);

    private ViaRomanaPermissions() {}

    public static void register() {}

    public static boolean has(Player player, PermissionNode node) {
        return player != null && node.test(player);
    }

    public static void sync(ServerPlayer player) {
        Permissions.sync(player);
    }

    public static void syncAll(MinecraftServer server) {
        Permissions.syncAll(server);
    }
}
