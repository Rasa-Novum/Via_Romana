"""Shared Rosetta permission API boundary for the headless Minecraft fixtures."""

PERMISSION_STUBS = {
    "net/rasanovum/rosetta/permission/Permissions.java": """package net.rasanovum.rosetta.permission;
        import java.util.*;
        import net.minecraft.server.MinecraftServer;
        import net.minecraft.server.level.ServerPlayer;
        public final class Permissions {
            public static final Map<String, PermissionNode> NODES = new LinkedHashMap<>();
            public static final List<Map<String, Boolean>> SYNCED_PACKETS = new ArrayList<>();
            private static volatile Map<String, Boolean> clientValues;
            public static PermissionNode register(String id, int defaultLevel) {
                PermissionNode node = new PermissionNode(id, defaultLevel);
                if (NODES.putIfAbsent(id, node) != null) throw new IllegalArgumentException(id);
                return node;
            }
            public static Collection<PermissionNode> syncedNodes() {
                return NODES.values().stream().filter(PermissionNode::isSynced).toList();
            }
            public static void sync(ServerPlayer player) {
                Map<String, Boolean> values = new LinkedHashMap<>();
                for (PermissionNode node : syncedNodes()) values.put(node.id(), node.test(player));
                SYNCED_PACKETS.add(values);
            }
            public static void syncAll(MinecraftServer server) {
                server.getPlayerList().getPlayers().forEach(Permissions::sync);
            }
            public static void applyClientSync(Map<String, Boolean> values) {
                clientValues = values == null ? null : Map.copyOf(values);
            }
            static Boolean clientValue(String id) {
                Map<String, Boolean> values = clientValues;
                return values == null ? null : values.get(id);
            }
        }""",
    "net/rasanovum/rosetta/permission/PermissionNode.java": """package net.rasanovum.rosetta.permission;
        import java.util.*;
        import net.minecraft.server.level.ServerPlayer;
        import net.minecraft.world.entity.player.Player;
        import net.rasanovum.rosetta.util.EntityCompat;
        public final class PermissionNode {
            private static final Map<ServerPlayer, Map<String, Boolean>> overrides = new IdentityHashMap<>();
            private final String id;
            private final int defaultLevel;
            private volatile boolean synced;
            public PermissionNode(String id, int defaultLevel) { this.id = id; this.defaultLevel = defaultLevel; }
            public String id() { return id; }
            public int defaultLevel() { return defaultLevel; }
            public PermissionNode synced() { synced = true; return this; }
            public boolean isSynced() { return synced; }
            public void override(ServerPlayer player, boolean allowed) {
                overrides.computeIfAbsent(player, p -> new HashMap<>()).put(id, allowed);
            }
            public boolean test(ServerPlayer player) {
                return overrides.getOrDefault(player, Map.of()).getOrDefault(id, EntityCompat.hasPermission(player, defaultLevel));
            }
            public boolean test(Player player) {
                if (player instanceof ServerPlayer serverPlayer) return test(serverPlayer);
                if (synced) {
                    Boolean value = Permissions.clientValue(id);
                    if (value != null) return value;
                }
                return EntityCompat.hasPermission(player, defaultLevel);
            }
        }""",
    "net/minecraft/server/MinecraftServer.java": """package net.minecraft.server;
        import java.util.*;
        import net.minecraft.server.level.ServerPlayer;
        public class MinecraftServer {
            public final PlayerList players = new PlayerList();
            public PlayerList getPlayerList() { return players; }
            public static class PlayerList {
                public final List<ServerPlayer> players = new ArrayList<>();
                public List<ServerPlayer> getPlayers() { return players; }
            }
        }""",
}

PERMISSION_SOURCES = [
    "src/main/java/net/rasanovum/viaromana/ViaRomanaPermissions.java",
]
