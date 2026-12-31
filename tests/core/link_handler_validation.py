"""Headless regression coverage for LinkHandler and chart-node validation.

The real production classes are compiled. Only Minecraft, Rosetta, and unrelated
graph/network boundaries are replaced with narrow stubs.
"""
from pathlib import Path
import subprocess
import sys
sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from permission_stubs import PERMISSION_STUBS, PERMISSION_SOURCES

ROOT = Path(__file__).resolve().parents[2]
BUILD = ROOT / "build" / "core-logic-tests"
SOURCES = ROOT / "src" / "main" / "java" / "net" / "rasanovum" / "viaromana"

STUBS = {
    **PERMISSION_STUBS,
    "net/minecraft/network/FriendlyByteBuf.java": "package net.minecraft.network; public class FriendlyByteBuf { public <T extends Enum<T>> T readEnum(Class<T> type) { return null; } public void writeEnum(Enum<?> val) {} public net.minecraft.core.BlockPos readBlockPos() { return null; } public void writeBlockPos(net.minecraft.core.BlockPos val) {} public int readVarInt() { return 0; } public void writeVarInt(int v) {} }",
    "net/rasanovum/rosetta/network/RosettaPacket.java": "package net.rasanovum.rosetta.network; public interface RosettaPacket {}",
    "net/rasanovum/rosetta/network/RosettaNetwork.java": "package net.rasanovum.rosetta.network; public class RosettaNetwork { public static void sendToPlayer(Object packet, net.minecraft.server.level.ServerPlayer player) {} }",
    "net/minecraft/resources/ResourceLocation.java": "package net.minecraft.resources; public record ResourceLocation(String id) {}",
    "net/minecraft/world/phys/Vec3.java": """package net.minecraft.world.phys;
        import net.minecraft.core.BlockPos;
        public record Vec3(BlockPos pos) { public static Vec3 atCenterOf(BlockPos pos) { return new Vec3(pos); } }""",
    "net/minecraft/nbt/CompoundTag.java": "package net.minecraft.nbt; public class CompoundTag {}",
    "net/minecraft/core/BlockPos.java": """package net.minecraft.core;
        public record BlockPos(int x, int y, int z) {
            public Object getCenter() { return this; }
            public long asLong() { return ((long) x << 32) ^ (z & 0xffffffffL); }
            public double distSqr(BlockPos other) { long dx = x - other.x; long dy = y - other.y; long dz = z - other.z; return dx * dx + dy * dy + dz * dz; }
            public static BlockPos of(long value) { return new BlockPos((int) (value >> 32), 0, (int) value); }
        }""",
    "net/minecraft/world/level/block/state/BlockState.java": "package net.minecraft.world.level.block.state; public record BlockState(boolean isAir, boolean warp) { public boolean is(Object tag) { return warp; } }",
    "net/minecraft/world/level/LevelAccessor.java": "package net.minecraft.world.level; import net.minecraft.core.BlockPos; import net.minecraft.world.level.block.state.BlockState; public interface LevelAccessor { BlockState getBlockState(BlockPos pos); }",
    "net/minecraft/world/level/Level.java": """package net.minecraft.world.level;
        import net.minecraft.core.BlockPos; import net.minecraft.world.level.block.state.BlockState;
        import net.rasanovum.viaromana.path.PathGraph;
        public class Level implements LevelAccessor {
            private final boolean client; public PathGraph graph; public long gameTime;
            public Level(boolean client) { this.client = client; } public boolean isClientSide() { return client; }
            public boolean loaded = true;
            public BlockState state = new BlockState(false, true);
            public boolean hasChunkAt(BlockPos pos) { return loaded; } public long getGameTime() { return gameTime; }
            public BlockState getBlockState(BlockPos pos) { assert loaded; return state; }
        }""",
    "net/minecraft/world/entity/Entity.java": "package net.minecraft.world.entity; import java.util.UUID; public class Entity { public boolean isShiftKeyDown() { return false; } public UUID getUUID() { return new UUID(0, 0); } public double distanceToSqr(Object center) { return 0; } }",
    "net/minecraft/world/entity/player/Player.java": "package net.minecraft.world.entity.player; public abstract class Player extends net.minecraft.world.entity.Entity { public abstract net.minecraft.world.level.Level level(); }",
    "net/minecraft/server/level/ServerLevel.java": "package net.minecraft.server.level; public class ServerLevel extends net.minecraft.world.level.Level { public ServerLevel() { super(false); this.graph = new net.rasanovum.viaromana.path.PathGraph(); } public Object dimension() { return \"minecraft:overworld\"; } }",
    "net/minecraft/server/level/ServerPlayer.java": """package net.minecraft.server.level;
        public class ServerPlayer extends net.minecraft.world.entity.player.Player {
            private final ServerLevel level; public ServerPlayer(ServerLevel level) { this.level = level; }
            public boolean isAlive() { return true; }
            public ServerLevel level() { return level; } public double distanceToSqr(Object center) { return 0; }
        }""",
    "net/minecraft/util/Mth.java": "package net.minecraft.util; public class Mth { public static int clamp(int value, int min, int max) { return Math.max(min, Math.min(max, value)); } }",
    "net/minecraft/network/chat/Component.java": "package net.minecraft.network.chat; public interface Component { static Component translatable(String k) { return null; } }",
    "net/rasanovum/rosetta/util/EntityCompat.java": "package net.rasanovum.rosetta.util; import net.minecraft.network.chat.Component; public class EntityCompat { public static boolean hasPermission(net.minecraft.world.entity.player.Player player, int level) { return true; } public static void displayClientMessage(net.minecraft.server.level.ServerPlayer player, Component msg, boolean bar) {} }",
    "net/rasanovum/rosetta/util/RegistryCompat.java": "package net.rasanovum.rosetta.util; public class RegistryCompat { public static Object keyLocation(Object key) { return key; } }",
    "net/rasanovum/viaromana/util/PathUtils.java": "package net.rasanovum.viaromana.util; import net.minecraft.core.BlockPos; import net.minecraft.world.entity.Entity; import net.minecraft.world.phys.Vec3; import net.rasanovum.viaromana.ViaRomanaConfig; public class PathUtils { public static boolean insufficient; public static boolean infrastructureLoaded(net.minecraft.world.level.Level level, BlockPos pos) { return level.loaded; } public static float calculateInfrastructureQuality(net.minecraft.world.level.Level level, BlockPos pos) { return insufficient ? 0 : 1; } public static boolean isInvalidDimension(net.minecraft.world.level.Level level) { return false; } public static double linkRange() { return Math.max(1.0D, ViaRomanaConfig.node_utility_distance * 2.0D); } public static double maxChartSegmentDistance() { return 32.0D; } public static boolean isWithinChartReach(Entity entity, BlockPos pos) { double max = maxChartSegmentDistance(); return entity != null && pos != null && entity.distanceToSqr(Vec3.atCenterOf(pos)) <= max * max; } public static boolean hasInsufficientInfrastructure(net.minecraft.server.level.ServerLevel level, BlockPos pos, float minQuality) { return level.loaded && insufficient; } }",
    "net/rasanovum/viaromana/ViaRomanaConfig.java": "package net.rasanovum.viaromana; import java.util.*; public class ViaRomanaConfig { public static int node_utility_distance = 3, node_distance_maximum = 8; public static float path_quality_threshold = 0.3f; public static List<String> invalid_dimensions = List.of(); }",
    "net/rasanovum/viaromana/ViaRomana.java": "package net.rasanovum.viaromana; public class ViaRomana { public static final Logger LOGGER = new Logger(); public static class Logger { public void warn(String message, Object... values) {} } }",
    "net/rasanovum/viaromana/tags/TagGenerator.java": "package net.rasanovum.viaromana.tags; public class TagGenerator { public static final Object WARP_BLOCK_TAG = new Object(); }",
    "net/rasanovum/viaromana/map/PathMapBounds.java": """package net.rasanovum.viaromana.map;
        import java.util.Collection; public class PathMapBounds {
            public record Coverage(long chunks) {} public record MapBounds(Coverage coverage) {}
            public static long chunks = 1; public static MapBounds paddedBounds(int count) { return new MapBounds(new Coverage(chunks)); }
        }""",
    "net/rasanovum/viaromana/path/NodeType.java": "package net.rasanovum.viaromana.path; public class NodeType { public static final NodeType TELEPORT = new NodeType(), CHARTING_PREVIEW = new NodeType(); }",
    "net/rasanovum/viaromana/path/ScopeNetwork.java": """package net.rasanovum.viaromana.path;
        public class ScopeNetwork {
            public static class PositionStats {
                int count; public void add(net.minecraft.core.BlockPos p) { count++; }
                public int bounds() { return count; }
            }
        }""",
    "net/rasanovum/viaromana/path/PathMaps.java": """package net.rasanovum.viaromana.path;
        import java.util.*;
        public class PathMaps {
            public static final List<Integer> batches = new ArrayList<>();
            public static void preparePreview(net.minecraft.server.level.ServerLevel level, int bounds, List<Node.NodeData> added) {
                batches.add(added.size());
            }
        }""",
    "net/rasanovum/viaromana/api/charting/ChartingApi.java": """package net.rasanovum.viaromana.api.charting;
        import net.rasanovum.viaromana.path.Node.NodeData;
        import java.util.List;
        public class ChartingApi {
            public static List<NodeData> observed;
            public static boolean hasRules() { return true; }
            public static void observe(net.minecraft.server.level.ServerLevel level, net.minecraft.server.level.ServerPlayer player,
                    List<NodeData> nodes) { observed = nodes; }
        }""",
    "net/rasanovum/viaromana/path/Node.java": """package net.rasanovum.viaromana.path;
        import net.minecraft.core.BlockPos; public class Node {
            public record NodeData(BlockPos pos, float quality, NodeType type) { public static final int MAX_NODES = 4096; }
            private final BlockPos pos; public Node(BlockPos pos) { this.pos = pos; }
            public BlockPos getBlockPos() { return pos; } public long getPos() { return pos.asLong(); }
            public float getQuality() { return 0; } public NodeType getType() { return NodeType.TELEPORT; }
            public long[] getConnectedNodes() { return new long[0]; }
        }""",
    "net/rasanovum/viaromana/path/DestinationIcon.java": "package net.rasanovum.viaromana.path; public class DestinationIcon { public static final DestinationIcon SIGNPOST = new DestinationIcon(); }",
    "net/rasanovum/viaromana/path/DestinationLinkType.java": "package net.rasanovum.viaromana.path; public class DestinationLinkType { public static final DestinationLinkType DESTINATION = new DestinationLinkType(); public static final DestinationLinkType PRIVATE = new DestinationLinkType(); public boolean selectable() { return true; } public boolean requiresOwner() { return this == PRIVATE; } }",
    "net/rasanovum/viaromana/path/DestinationSettings.java": """package net.rasanovum.viaromana.path;
        import java.util.UUID;
        public record DestinationSettings(DestinationLinkType linkType, String name, DestinationIcon icon, GroupRef group, Object directTarget) {
            public record GroupRef(UUID id, String name) {}
            public DestinationSettings withName(String value) { return new DestinationSettings(linkType, value, icon, group, directTarget); }
            public DestinationSettings withGroup(GroupRef value) { return new DestinationSettings(linkType, name, icon, value, directTarget); }
        }""",
    "net/rasanovum/viaromana/api/group/Group.java": "package net.rasanovum.viaromana.api.group; import java.util.UUID; public record Group(UUID id, String name) {}",
    "net/rasanovum/viaromana/api/group/GroupApi.java": """package net.rasanovum.viaromana.api.group;
        import java.util.UUID; import net.minecraft.core.BlockPos; import net.minecraft.server.level.ServerLevel; import net.minecraft.server.level.ServerPlayer;
        public final class GroupApi {
            public enum Action { ATTACH_DESTINATION }
            public record Assignment(Mode mode, UUID groupId) {
                public enum Mode { NONE, SUGGEST, ENFORCE }
            }
            public static Assignment forced = new Assignment(Assignment.Mode.NONE, null);
            public static Assignment resolveAssignment(ServerLevel l, ServerPlayer p, BlockPos s, BlockPos n) { return forced; }
        }""",
    "net/rasanovum/viaromana/group/GroupRegistry.java": """package net.rasanovum.viaromana.group;
        import java.util.*; import net.rasanovum.viaromana.api.group.Group;
        public final class GroupRegistry {
            private final Map<UUID, Group> groups = new HashMap<>();
            public void put(Group g) { groups.put(g.id(), g); }
            public Optional<Group> get(UUID id) { return Optional.ofNullable(groups.get(id)); }
        }""",
    "net/rasanovum/viaromana/group/GroupStore.java": """package net.rasanovum.viaromana.group;
        import net.minecraft.server.level.ServerLevel;
        public final class GroupStore {
            public static final GroupRegistry REGISTRY = new GroupRegistry();
            public static GroupRegistry server(ServerLevel l) { return REGISTRY; }
        }""",
    "net/rasanovum/viaromana/group/GroupPermissions.java": """package net.rasanovum.viaromana.group;
        import net.minecraft.network.chat.Component; import net.minecraft.world.entity.player.Player; import net.minecraft.world.level.Level;
        import net.rasanovum.viaromana.api.group.GroupApi; import net.rasanovum.viaromana.api.group.Group;
        public final class GroupPermissions {
            public record Decision(boolean allowed, Component reason) {}
            public static boolean allowAttach = true;
            public static Decision check(Level l, Player p, GroupRegistry r, GroupApi.Action a, Group t, Group np) {
                return new Decision(allowAttach, null);
            }
        }""",
    "net/rasanovum/viaromana/path/LinkRequest.java": """package net.rasanovum.viaromana.path;
        import net.minecraft.core.BlockPos;
        public record LinkRequest(BlockPos signPos, BlockPos nodePos, DestinationSettings settings) {}""",
    "net/rasanovum/viaromana/path/DestinationMetadata.java": """package net.rasanovum.viaromana.path;
        import java.util.UUID;
        public record DestinationMetadata(long signPos, UUID privateOwner, DestinationSettings settings) {
            public boolean isAccessibleBy(UUID owner) { return !settings.linkType().requiresOwner() || java.util.Objects.equals(privateOwner, owner); }
        }""",
    "net/rasanovum/viaromana/path/PathGraph.java": """package net.rasanovum.viaromana.path;
        import java.util.Optional; import net.minecraft.core.BlockPos; import net.minecraft.world.entity.player.Player;
        public class PathGraph {
            public boolean available() { return true; }
            public Optional<Node> node(long pos) { return Optional.empty(); }
            public boolean setDestination(long pos, DestinationMetadata metadata) { return false; }
            public void setRecord(long pos, Object type, Object value) {}
            public boolean canEditNode(Player player, long pos) { return true; }
            public Optional<Node> getNodeBySignPos(BlockPos pos) { return Optional.empty(); }
            public Optional<DestinationMetadata> getDestination(long pos) { return Optional.empty(); }
        }""",
    "net/rasanovum/viaromana/path/PathNetwork.java": """package net.rasanovum.viaromana.path;
        import net.minecraft.world.level.Level; import net.minecraft.server.level.ServerLevel;
        public class PathNetwork {
            public static final Network TYPE = new Network(); public static final Object DESTINATION = new Object();
            public static class Network {
                public PathGraph get(Level level) { return level.graph; }
                public PathGraph server(ServerLevel level) { return level.graph; }
            }
        }""",
    "net/rasanovum/viaromana/client/data/ClientGraphContext.java": """package net.rasanovum.viaromana.client.data;
        import java.util.Optional; import net.minecraft.core.BlockPos; import net.rasanovum.viaromana.path.LinkRequest;
        public class ClientGraphContext { public static boolean failOnAccess; private static final ClientGraphContext INSTANCE = new ClientGraphContext(); private final Charting charting = new Charting();
            public static ClientGraphContext getInstance() { if (failOnAccess) throw new AssertionError(\"server accessed client state\"); return INSTANCE; }
            public Charting getCharting() { return charting; } public static class Charting { public Optional<LinkRequest> link = Optional.empty(); public Optional<LinkRequest> getLinkForSign(BlockPos pos) { return link; } }
        }""",
}

paths = []
for name, source in STUBS.items():
    path = BUILD / "stubs" / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(source, encoding="utf-8")
    paths.append(path)

classes = BUILD / "classes"
classes.mkdir(parents=True, exist_ok=True)
subprocess.run([
    "javac", "--release", "17", "-d", str(classes), *map(str, paths),
    *(str(ROOT / source) for source in PERMISSION_SOURCES),
    str(SOURCES / "core" / "LinkHandler.java"),
    str(SOURCES / "api" / "graph" / "DestinationEvents.java"),
    str(SOURCES / "network" / "ServerRequestValidator.java"),
    str(SOURCES / "network" / "packets" / "ChartVisitC2S.java"),
    str(ROOT / "tests" / "core" / "LinkHandlerValidationTest.java"),
], check=True)
subprocess.run(["java", "-ea", "-cp", str(classes), "LinkHandlerValidationTest"], check=True)
