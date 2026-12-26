"""Exercise the production block-change mixin with lightweight game boundary stubs.

This checks callback logic, not Mixin injection into a running Minecraft instance.
"""
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parents[2]
BUILD = ROOT / "build/block-update-tests"
SOURCES = ROOT / "src/main/java/net/rasanovum/viaromana"
MAPS = ROOT / "artifacts/cartography/src/main/java/net/rasanovum/cartography"
STUBS = {
    "org/spongepowered/asm/mixin/Mixin.java": "package org.spongepowered.asm.mixin; public @interface Mixin { Class<?> value(); }",
    "org/spongepowered/asm/mixin/Unique.java": "package org.spongepowered.asm.mixin; public @interface Unique {}",
    "org/spongepowered/asm/mixin/injection/At.java": "package org.spongepowered.asm.mixin.injection; public @interface At { String value(); }",
    "org/spongepowered/asm/mixin/injection/Inject.java": "package org.spongepowered.asm.mixin.injection; public @interface Inject { String method(); At at(); }",
    "org/spongepowered/asm/mixin/injection/callback/CallbackInfo.java": "package org.spongepowered.asm.mixin.injection.callback; public class CallbackInfo {}",
    "net/minecraft/core/BlockPos.java": """package net.minecraft.core;
        public record BlockPos(int x, int y, int z) {
            public BlockPos offset(int dx, int dy, int dz) { return new BlockPos(x + dx, y + dy, z + dz); }
            public long asLong() { return ((long)x << 38) | ((long)(z & 0x3ffffff) << 12) | (y & 4095); }
            public int getX() { return x; } public int getY() { return y; } public int getZ() { return z; }
        }""",
    "net/minecraft/world/level/ChunkPos.java": "package net.minecraft.world.level; public record ChunkPos(int x, int z) {}",
    "net/minecraft/world/level/dimension/DimensionType.java": """package net.minecraft.world.level.dimension;
        public record DimensionType(boolean hasCeiling, int logicalHeight) {}""",
    "net/minecraft/world/level/material/MapColor.java": "package net.minecraft.world.level.material; public record MapColor(int id) { public static final MapColor NONE = new MapColor(0); }",
    "net/minecraft/world/level/levelgen/Heightmap.java": """package net.minecraft.world.level.levelgen;
        public class Heightmap { public enum Types { WORLD_SURFACE, MOTION_BLOCKING } }""",
    "net/minecraft/world/level/block/state/BlockState.java": """package net.minecraft.world.level.block.state;
        import net.minecraft.world.level.material.MapColor;
        public record BlockState(MapColor color, boolean warp, int getLightEmission) {
            public BlockState(MapColor color, boolean warp) { this(color, warp, 0); }
            public MapColor getMapColor(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos) { return color; }
            public boolean is(Object tag) { return warp; }
        }""",
    "net/minecraft/world/level/chunk/LevelChunk.java": """package net.minecraft.world.level.chunk;
        public class LevelChunk {
            public int height = 64;
            public int getHeight(net.minecraft.world.level.levelgen.Heightmap.Types type, int x, int z) { return height; }
        }""",
    "net/minecraft/server/level/ServerLevel.java": """package net.minecraft.server.level;
        import net.minecraft.world.level.chunk.LevelChunk;
        import net.minecraft.world.level.dimension.DimensionType;
        public class ServerLevel extends net.rasanovum.viaromana.mixins.ServerLevelMixin {
            public final Source source = new Source();
            public boolean loaded = true;
            public int minY;
            public DimensionType dimension = new DimensionType(false, 384);
            public DimensionType dimensionType() { return dimension; }
            public boolean hasChunksAt(net.minecraft.core.BlockPos a, net.minecraft.core.BlockPos b) { return loaded; }
            public Source getChunkSource() { return source; }
            public static class Source {
                public LevelChunk chunk = new LevelChunk();
                public LevelChunk getChunkNow(int x, int z) { return chunk; }
            }
        }""",
    "net/rasanovum/rosetta/util/WorldCompat.java": """package net.rasanovum.rosetta.util;
        import net.minecraft.world.level.ChunkPos;
        import net.minecraft.core.BlockPos;
        public class WorldCompat {
            public static int minBuildHeight(net.minecraft.server.level.ServerLevel level) { return level.minY; }
            public static ChunkPos chunkPosFromBlockPos(BlockPos pos) { return new ChunkPos(pos.getX() >> 4, pos.getZ() >> 4); }
            public static int chunkX(ChunkPos pos) { return pos.x(); }
            public static int chunkZ(ChunkPos pos) { return pos.z(); }
        }""",
    "net/rasanovum/viaromana/ViaRomanaConfig.java": """package net.rasanovum.viaromana;
        public class ViaRomanaConfig {
            public static int map_refresh_interval = 10, node_utility_distance = 8, infrastructure_check_radius = 2;
            public static float path_quality_threshold = 0.3f;
            public static boolean display_all_blocks = true, remove_node_on_invalid_path;
        }""",
    "net/rasanovum/viaromana/core/LinkHandler.java": """package net.rasanovum.viaromana.core;
        public class LinkHandler {
            public static int destroyed;
            public static void handleSignDestruction(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos) { destroyed++; }
        }""",
    "net/rasanovum/viaromana/init/GameRuleInit.java": """package net.rasanovum.viaromana.init;
        public class GameRuleInit {
            public static final Object REMOVE_NODE_ON_INVALID_PATH = new Object();
            public static boolean enabled;
            public static boolean getBool(net.minecraft.server.level.ServerLevel level, Object rule) { return enabled; }
        }""",
    "net/rasanovum/viaromana/util/PathUtils.java": """package net.rasanovum.viaromana.util;
        public class PathUtils {
            public static int checks;
            public static float quality;
            public static boolean isBlockValidPath(net.minecraft.world.level.block.state.BlockState state) { return state.color().id() == 1; }
            public static float calculateInfrastructureQuality(net.minecraft.server.level.ServerLevel world, net.minecraft.core.BlockPos pos) { checks++; return quality; }
            public static boolean hasInsufficientInfrastructure(net.minecraft.server.level.ServerLevel world, net.minecraft.core.BlockPos pos, float threshold) { return world.loaded && calculateInfrastructureQuality(world, pos) < threshold; }
        }""",
    "net/rasanovum/cartography/map/ChunkPixelRenderer.java": """package net.rasanovum.cartography.map;
        public final class ChunkPixelRenderer {
            public static final int SURFACE_SCAN_DEPTH = 8;
        }""",
    "net/rasanovum/viaromana/api/graph/DestinationEvents.java": """package net.rasanovum.viaromana.api.graph;
        public class DestinationEvents {
            public static int changes;
            public record Change(Object level, Object player, long position, Object previous, Object current) {}
            public static void changed(Change change) { changes++; }
        }""",
    "net/rasanovum/viaromana/tags/TagGenerator.java": """package net.rasanovum.viaromana.tags;
        public class TagGenerator { public static final Object WARP_BLOCK_TAG = new Object(); }""",
    "net/rasanovum/viaromana/path/Node.java": "package net.rasanovum.viaromana.path; public record Node(net.minecraft.core.BlockPos position) { public net.minecraft.core.BlockPos getBlockPos() { return position; } public long getPos() { return position.asLong(); } }",
    "net/rasanovum/viaromana/path/PathGraph.java": """package net.rasanovum.viaromana.path;
        import java.util.*;
        import net.minecraft.core.BlockPos;
        public class PathGraph {
            public record Removal(boolean changed) {}
            public int queries, removed;
            public List<Node> nearby = List.of();
            public List<Node> nearby(long pos, double radius) { queries++; return nearby; }
            public Optional<Node> getNearestNode(BlockPos pos, int distance) { return Optional.empty(); }
            public Optional<Object> getDestination(long pos) { return Optional.empty(); }
            public Removal remove(long pos) { removed++; return new Removal(true); }
        }""",

    "net/rasanovum/cartography/map/storage/ServerMapManager.java": """package net.rasanovum.cartography.map.storage;
        public class ServerMapManager {
            public boolean charted = true;
            public final java.util.Set<net.minecraft.world.level.ChunkPos> uncharted = new java.util.HashSet<>();
            public boolean hasWorldChunk(int x, int z) {
                return charted && !uncharted.contains(new net.minecraft.world.level.ChunkPos(x, z));
            }
        }""",

    "net/rasanovum/cartography/map/ServerMaps.java": """package net.rasanovum.cartography.map;
        public class ServerMaps {
            public static net.rasanovum.cartography.map.storage.ServerMapManager createManagerForLevel(net.minecraft.server.level.ServerLevel level) { return new net.rasanovum.cartography.map.storage.ServerMapManager(); }
            public static net.rasanovum.cartography.map.storage.ServerMapManager getManager(net.minecraft.server.level.ServerLevel level) { return level.cartography$getMapManager(); }

            public static final java.util.List<net.minecraft.world.level.ChunkPos> marks = new java.util.ArrayList<>();
            public static int dirty;
            public static net.minecraft.world.level.ChunkPos last;
            public static void markChunkDirty(net.minecraft.server.level.ServerLevel level, net.rasanovum.cartography.map.storage.ServerMapManager manager, net.minecraft.world.level.ChunkPos pos) {
                dirty++; last = pos; marks.add(pos);
            }
        }""",
}
STUBS["net/rasanovum/cartography/Cartography.java"] = """package net.rasanovum.cartography;
    public class Cartography {
        public static MapSettings settings() { return new MapSettings(net.rasanovum.viaromana.ViaRomanaConfig.display_all_blocks, net.rasanovum.viaromana.ViaRomanaConfig.map_refresh_interval); }
        public record MapSettings(boolean allBlocks, int refreshSeconds) {}
    }"""
STUBS["net/rasanovum/viaromana/path/PathNetwork.java"] = """package net.rasanovum.viaromana.path;
    public class PathNetwork {
        public static final PathGraph graph = new PathGraph();
        public static final PathNetwork TYPE = new PathNetwork();
        public PathGraph server(net.minecraft.server.level.ServerLevel level) { return graph; }
    }"""
# Compose both mixins in the test boundary so either callback sees the same level.
STUBS["net/rasanovum/viaromana/mixins/ServerLevelMixin.java"] = (SOURCES / "mixins/ServerLevelMixin.java").read_text().replace(
    "public abstract class ServerLevelMixin {",
    "public abstract class ServerLevelMixin extends net.rasanovum.cartography.mixins.ServerLevelMixin {")
paths = []
for name, source in STUBS.items():
    path = BUILD / "stubs" / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(source, encoding="utf-8")
    paths.append(path)
classes = BUILD / "classes"
classes.mkdir(parents=True, exist_ok=True)
subprocess.run(["javac", "--release", "17", "-d", str(classes), *map(str, paths),
    str(MAPS / "map/storage/ServerMapManagerHolder.java"),
    str(MAPS / "mixins/ServerLevelMixin.java"),
    str(ROOT / "tests/mapview/MapBlockUpdateTest.java")], check=True)
subprocess.run(["java", "-ea", "-cp", str(classes), "MapBlockUpdateTest"], check=True)
