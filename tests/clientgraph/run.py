"""Compile the production graph/map adapter and ClientGraphContext without Gradle.

Only game, serialization, client manager, and destination/UI boundaries are
stubbed. Run with Python 3 and JDK 17+: python tests/clientgraph/run.py
"""

from pathlib import Path
import subprocess
import sys
sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from packet_stubs import PACKET_STUBS
from permission_stubs import PERMISSION_STUBS, PERMISSION_SOURCES
import os

ROOT = Path(__file__).resolve().parents[2]
BUILD = ROOT / "build/client-graph-tests"
STUBS = {
    **PACKET_STUBS,
    **PERMISSION_STUBS,
    "net/minecraft/network/chat/Component.java": "package net.minecraft.network.chat; public interface Component {}",
    "net/fabricmc/api/EnvType.java": "package net.fabricmc.api; public enum EnvType { CLIENT }",
    "net/fabricmc/api/Environment.java": "package net.fabricmc.api; public @interface Environment { EnvType value(); }",
    "net/minecraft/core/BlockPos.java": """package net.minecraft.core;
        import net.rasanovum.nexus.PackedPosition;
        public record BlockPos(int x, int y, int z) implements Comparable<BlockPos> {
            public static final BlockPos ZERO = new BlockPos(0, 0, 0);
            public int getX() { return x; } public int getY() { return y; } public int getZ() { return z; }
            public long asLong() { return PackedPosition.of(x, y, z); }
            public static BlockPos of(long value) { return new BlockPos(getX(value), getY(value), getZ(value)); }
            public static int getX(long value) { return PackedPosition.x(value); }
            public static int getY(long value) { return PackedPosition.y(value); }
            public static int getZ(long value) { return PackedPosition.z(value); }
            public BlockPos immutable() { return this; }
            public int compareTo(BlockPos other) {
                int result = Integer.compare(y, other.y);
                if (result == 0) result = Integer.compare(z, other.z);
                return result == 0 ? Integer.compare(x, other.x) : result;
            }
        }""",
    "net/minecraft/resources/ResourceKey.java": "package net.minecraft.resources; public record ResourceKey<T>(String id) {}",
    "net/minecraft/nbt/Tag.java": "package net.minecraft.nbt; public interface Tag {}",
    "net/minecraft/nbt/IntArrayTag.java": """package net.minecraft.nbt;
        public final class IntArrayTag implements Tag {
            private final int[] data;
            public IntArrayTag(int[] data) { this.data = data.clone(); }
            public int[] getAsIntArray() { return data.clone(); }
        }""",
    "net/minecraft/nbt/ListTag.java": """package net.minecraft.nbt;
        import java.util.ArrayList;
        public final class ListTag extends ArrayList<Tag> implements Tag {}""",
    "net/minecraft/nbt/CompoundTag.java": """package net.minecraft.nbt;
        public final class CompoundTag implements Tag {
            public void putString(String key, String value) {}
            public void putInt(String key, int value) {}
            public void putLong(String key, long value) {}
            public void put(String key, Tag value) {}
            public boolean contains(String key) { return false; }
            public boolean isEmpty() { return true; }
            public CompoundTag copy() { return new CompoundTag(); }
        }""",
    "net/minecraft/nbt/NbtOps.java": "package net.minecraft.nbt; public final class NbtOps { public static final NbtOps INSTANCE = new NbtOps(); }",
    "com/mojang/serialization/Codec.java": """package com.mojang.serialization;
        import java.util.function.Function;
        public interface Codec<T> {
            Codec<Dynamic<?>> PASSTHROUGH = new Codec<>() {};
            default <R> Codec<R> xmap(Function<T, R> to, Function<R, T> from) { return new Codec<>() {}; }
        }""",
    "com/mojang/serialization/Dynamic.java": """package com.mojang.serialization;
        public record Dynamic<T>(Object ops, T value) {
            public <R> Dynamic<R> convert(Object ops) { return new Dynamic<>(ops, (R) value); }
            public T getValue() { return value; }
        }""",
    "net/minecraft/world/item/DyeColor.java": """package net.minecraft.world.item;
        public enum DyeColor {
            WHITE("white"), ORANGE("orange"), MAGENTA("magenta"), LIGHT_BLUE("light_blue"),
            YELLOW("yellow"), LIME("lime"), PINK("pink"), GRAY("gray"),
            LIGHT_GRAY("light_gray"), CYAN("cyan"), PURPLE("purple"), BLUE("blue"),
            BROWN("brown"), GREEN("green"), RED("red"), BLACK("black");
            private final String name;
            DyeColor(String name) { this.name = name; }
            public String getName() { return name; }
            public static DyeColor byName(String name, DyeColor fallback) { return fallback; }
        }""",
    "net/minecraft/resources/ResourceLocation.java": """package net.minecraft.resources;
        public record ResourceLocation(String id) {
            public static ResourceLocation tryParse(String raw) { return new ResourceLocation(raw); }
            @Override public String toString() { return id; }
        }""",
    "net/minecraft/world/level/Level.java": "package net.minecraft.world.level; public class Level {}",
    "net/minecraft/world/level/ChunkPos.java": "package net.minecraft.world.level; public record ChunkPos(int x, int z) {}",
    "net/minecraft/world/level/levelgen/structure/BoundingBox.java": """package net.minecraft.world.level.levelgen.structure;
        public record BoundingBox(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {}""",
    "net/minecraft/util/Mth.java": "package net.minecraft.util; public final class Mth { public static int clamp(int n, int lo, int hi) { return Math.max(lo, Math.min(hi, n)); } }",
    "net/minecraft/world/item/ItemStack.java": """package net.minecraft.world.item;
        public final class ItemStack {
            public static final ItemStack EMPTY = new ItemStack();
            public boolean isEmpty() { return true; }
            public ItemStack copy() { return this; }
        }""",
    "net/minecraft/world/entity/player/Inventory.java": """package net.minecraft.world.entity.player;
        import net.minecraft.world.item.ItemStack;
        public final class Inventory {
            public int getContainerSize() { return 0; }
            public ItemStack getItem(int slot) { return ItemStack.EMPTY; }
        }""",
    "net/minecraft/world/entity/player/Player.java": """package net.minecraft.world.entity.player;
        import net.minecraft.world.item.ItemStack;
        public class Player {
            private final Inventory inventory = new Inventory();
            private final java.util.UUID uuid = java.util.UUID.randomUUID();
            public int permissionLevel;
            public java.util.UUID getUUID() { return uuid; }
            public ItemStack getMainHandItem() { return ItemStack.EMPTY; }
            public ItemStack getOffhandItem() { return ItemStack.EMPTY; }
            public Inventory getInventory() { return inventory; }
        }""",
    "net/minecraft/client/Minecraft.java": """package net.minecraft.client;
        import java.util.concurrent.Executor;
        import net.minecraft.core.BlockPos;
        public final class Minecraft implements Executor {
            private static final Minecraft INSTANCE = new Minecraft();
            public Player player;
            public static Minecraft getInstance() { return INSTANCE; }
            public int submissions;
            public void execute(Runnable job) {
                submissions++;
                job.run();
            }
            public static final class Player { public BlockPos blockPosition() { return BlockPos.ZERO; } public java.util.UUID getUUID() { return new java.util.UUID(0, 0); } }
        }""",
    "net/minecraft/network/FriendlyByteBuf.java": """package net.minecraft.network;
        import net.minecraft.core.BlockPos;
        import net.minecraft.nbt.CompoundTag;
        import net.minecraft.resources.ResourceLocation;
        public class FriendlyByteBuf {
            public FriendlyByteBuf() {}
            public FriendlyByteBuf(FriendlyByteBuf other) {}
            public FriendlyByteBuf slice(int start, int length) { return this; }
            public int readableBytes() { return 0; }
            public void skipBytes(int count) {}
            public void clear() {}
            public void release() {}
            public void writeBoolean(boolean b) {} public boolean readBoolean() { return false; }
            public int writerIndex() { return 0; }
            public int readerIndex() { return 0; }
            public void writeLong(long value) {} public long readLong() { return 0; }
            public void writeFloat(float value) {} public float readFloat() { return 0; }
            public void writeByte(int value) {} public int readUnsignedByte() { return 0; }
            public void writeInt(int value) {} public int readInt() { return 0; }
            public void writeVarInt(int value) {} public int readVarInt() { return 0; }
            public void writeEnum(Enum<?> value) {} public <E extends Enum<E>> E readEnum(Class<E> cls) { return cls.getEnumConstants()[0]; }
            public void writeNbt(CompoundTag tag) {} public CompoundTag readNbt() { return new CompoundTag(); }
            public void writeBlockPos(BlockPos value) {} public BlockPos readBlockPos() { return BlockPos.ZERO; }
            public void writeResourceLocation(ResourceLocation value) {}
            public ResourceLocation readResourceLocation() { return new ResourceLocation("test"); }
            public void writeUtf(String value, int limit) {}
            public String readUtf(int limit) { return ""; }
            public void writeUUID(java.util.UUID value) {}
            public java.util.UUID readUUID() { return java.util.UUID.randomUUID(); }
        }""",
    "net/rasanovum/rosetta/network/PacketCollections.java": """package net.rasanovum.rosetta.network;
        import java.util.*;
        import java.util.function.*;
        import net.minecraft.network.FriendlyByteBuf;
        public final class PacketCollections {
            public static <T> void writeNullable(FriendlyByteBuf buffer, T value,
                    BiConsumer<FriendlyByteBuf, T> write) {}
            public static <T> T readNullable(FriendlyByteBuf buffer,
                    Function<FriendlyByteBuf, T> read) { return null; }
            public static <T> void write(FriendlyByteBuf buffer, Collection<T> values,
                    BiConsumer<FriendlyByteBuf, T> write) {}
            public static <T> List<T> read(FriendlyByteBuf buffer, int max,
                    Function<FriendlyByteBuf, T> read) { return List.of(); }
        }""",
    "net/rasanovum/rosetta/nbt/NbtCompat.java": """package net.rasanovum.rosetta.nbt;
        import java.util.UUID;
        import net.minecraft.nbt.CompoundTag;
        import net.minecraft.nbt.ListTag;
        public final class NbtCompat {
            public static long getLong(CompoundTag tag, String key, long fallback) { return fallback; }
            public static int getInt(CompoundTag tag, String key, int fallback) { return fallback; }
            public static boolean contains(CompoundTag tag, String key) { return false; }
            public static CompoundTag getCompound(CompoundTag tag, String key) { return new CompoundTag(); }
            public static CompoundTag getCompound(ListTag list, int idx) { return new CompoundTag(); }
            public static ListTag getList(CompoundTag tag, String key, int type) { return new ListTag(); }
            public static UUID getUUID(CompoundTag tag, String key) { return null; }
            public static String getString(CompoundTag tag, String key, String fallback) { return fallback; }
            public static void putUUID(CompoundTag tag, String key, UUID value) {}
        }""",
    "net/rasanovum/rosetta/attachment/LevelAttachmentKey.java": """package net.rasanovum.rosetta.attachment;
        import java.util.*;
        import java.util.function.*;
        import net.minecraft.resources.ResourceKey;
        import net.minecraft.server.level.ServerLevel;
        import net.minecraft.server.level.ServerPlayer;
        import net.minecraft.world.level.Level;
        public final class LevelAttachmentKey<T> {
            private final Supplier<T> factory;
            private T client;
            private Consumer<T> clearClient;
            private ResourceKey<Level> clientDimension;
            private long clientRevision;
            public LevelAttachmentKey(Supplier<T> factory) { this.factory = factory; }
            public LevelAttachmentKey<T> customSynced(Consumer<T> clearClient, BiConsumer<ServerLevel, ServerPlayer> syncSender) {
                this.client = factory.get();
                this.clearClient = clearClient;
                return this;
            }
            public Optional<T> find(ServerLevel level) { return Optional.empty(); }
            public T getOrCreate(ServerLevel level) { return factory.get(); }
            public T get(Level level) { return level instanceof ServerLevel sl ? getOrCreate(sl) : client; }
            public T client() { return client; }
            public long clientRevision() { return clientRevision; }
            public void set(ServerLevel level, T value) {}
            public void markDirty(ServerLevel level) {}
            public void syncToPlayer(ServerPlayer player) {}
            public void applyClientSnapshot(ResourceKey<Level> dimension, Consumer<T> mutator) {
                clientDimension = dimension;
                mutator.accept(client);
                clientRevision++;
            }
            public boolean applyClientDelta(ResourceKey<Level> dimension, Consumer<T> mutator) {
                if (!Objects.equals(clientDimension, dimension)) return false;
                mutator.accept(client);
                clientRevision++;
                return true;
            }
            public void clearClient() { if (clearClient != null) clearClient.accept(client); clientDimension = null; clientRevision++; }
        }""",
    "net/rasanovum/rosetta/attachment/RosettaAttachments.java": """package net.rasanovum.rosetta.attachment;
        import com.mojang.serialization.Codec;
        import java.util.function.*;
        import net.minecraft.nbt.CompoundTag;
        public final class RosettaAttachments {
            public static <T> Codec<T> nbtCodec(Supplier<T> factory, Function<T, CompoundTag> save, BiConsumer<T, CompoundTag> load) {
                return new Codec<>() {};
            }
            public static LevelAttachments level(String ns) { return new LevelAttachments(); }
            public static final class LevelAttachments {
                public <T> LevelAttachmentKey<T> persistent(String path, Supplier<T> factory, Codec<T> codec) {
                    return new LevelAttachmentKey<>(factory);
                }
            }
        }""",
    "net/rasanovum/rosetta/network/RosettaNetwork.java": """package net.rasanovum.rosetta.network;
        import net.minecraft.server.level.ServerPlayer;
        public final class RosettaNetwork { public static void sendToPlayer(Object packet, ServerPlayer player) {} }""",
    "net/rasanovum/rosetta/network/RosettaPacket.java": "package net.rasanovum.rosetta.network; public interface RosettaPacket {}",
    "net/minecraft/server/level/ServerLevel.java": """package net.minecraft.server.level;
        import java.util.List;
        public final class ServerLevel extends net.minecraft.world.level.Level {
            public List<ServerPlayer> players() { return List.of(); }
            public net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension() { return new net.minecraft.resources.ResourceKey<>("overworld"); }
        }""",
    "net/minecraft/server/level/ServerPlayer.java": "package net.minecraft.server.level; public final class ServerPlayer extends net.minecraft.world.entity.player.Player {}",
    "org/jetbrains/annotations/Nullable.java": "package org.jetbrains.annotations; public @interface Nullable {}",
    "net/rasanovum/nexus/minecraft/BufferCodec.java": """package net.rasanovum.nexus.minecraft;
        import java.util.List;
        import java.util.function.*;
        import net.minecraft.network.FriendlyByteBuf;
        import net.rasanovum.nexus.RecordType;
        public record BufferCodec<T>(BiConsumer<FriendlyByteBuf, T> writer, Function<FriendlyByteBuf, T> reader)
                implements RecordType.Codec<T> {
            public void write(FriendlyByteBuf buffer, T value) { writer.accept(buffer, value); }
            public T read(FriendlyByteBuf buffer) { return reader.apply(buffer); }
            public static <T, P> BufferCodec<List<T>> palettedList(int max, Function<T, P> palette,
                    BufferCodec<P> codec, BiConsumer<FriendlyByteBuf, T> write,
                    BiFunction<FriendlyByteBuf, P, T> read) { return new BufferCodec<>((b, v) -> {}, b -> List.of()); }
            public byte[] encode(T value) { throw new UnsupportedOperationException(); }
            public T decode(byte[] bytes) { throw new UnsupportedOperationException(); }
        }""",
    "net/rasanovum/rosetta/util/RegistryCompat.java": """package net.rasanovum.rosetta.util;
        public final class RegistryCompat {
            public static net.minecraft.resources.ResourceLocation getLocation(String id) {
                return new net.minecraft.resources.ResourceLocation(id);
            }
        }""",
    "net/rasanovum/rosetta/util/EntityCompat.java": """package net.rasanovum.rosetta.util;
        public final class EntityCompat {
            public static boolean hasPermission(net.minecraft.world.entity.player.Player player, int level) { return player.permissionLevel >= level; }
            public static net.minecraft.server.level.ServerLevel getPlayerServerLevel(net.minecraft.server.level.ServerPlayer player) { return null; }
        }""",
    "net/rasanovum/rosetta/util/WorldCompat.java": """package net.rasanovum.rosetta.util;
        public final class WorldCompat {
            public static net.minecraft.world.level.ChunkPos chunkPosFromBlockPos(net.minecraft.core.BlockPos pos) {
                return new net.minecraft.world.level.ChunkPos(pos.getX() >> 4, pos.getZ() >> 4);
            }
        }""",
    "net/rasanovum/viaromana/ViaRomana.java": """package net.rasanovum.viaromana;
        public final class ViaRomana {
            public static final String MODID = "via_romana";
            public static final Logger LOGGER = new Logger();
            public static final class Logger {
                public void warn(String message, Object... values) {}
                public void error(String message, Object... values) { throw new AssertionError(message); }
            }
        }""",
    "net/rasanovum/viaromana/ViaRomanaConfig.java": """package net.rasanovum.viaromana;
        public final class ViaRomanaConfig {
            public static int fog_of_war_distance = 1;
        }""",
    "net/rasanovum/cartography/util/PerformanceEvent.java": """package net.rasanovum.cartography.util;
        public final class PerformanceEvent implements AutoCloseable {
            public static PerformanceEvent start(String name) { return new PerformanceEvent(); }
            public void close() {}
        }""",
    "net/rasanovum/cartography/map/MapCoverage.java": """package net.rasanovum.cartography.map;
        public record MapCoverage(int minX, int minZ, int maxX, int maxZ) {
            public static MapCoverage of(int minX, int minZ, int maxX, int maxZ) {
                return new MapCoverage(minX, minZ, maxX, maxZ);
            }
        }""",
    "net/rasanovum/cartography/map/storage/ClientMapManager.java": """package net.rasanovum.cartography.map.storage;
        import java.util.*;
        import java.util.concurrent.Executor;
        public final class ClientMapManager {
            private static final ClientMapManager INSTANCE = new ClientMapManager();
            private final Queue<Runnable> jobs = new ArrayDeque<>();
            public static ClientMapManager getInstance() { return INSTANCE; }
            public boolean isValidated() { return true; }
            public Executor mapSceneExecutor() { return jobs::add; }
            public int pending() { return jobs.size(); }
            public void completeNext() {
                jobs.remove().run();
            }
        }""",
    "net/rasanovum/cartography/client/gui/MapRenderer.java": """package net.rasanovum.cartography.client.gui;
        import java.util.Collection;
        import java.util.function.Supplier;
        import net.rasanovum.cartography.client.map.MapViewportConfig;
        import net.rasanovum.cartography.map.MapArea;
        public final class MapRenderer {
            public static void setWarmup(Collection<MapArea> areas, MapViewportConfig config, Supplier<?> style) {}
        }""",
    "net/rasanovum/cartography/client/gui/MapSurface.java": """package net.rasanovum.cartography.client.gui;
        public final class MapSurface {
            public static void clearScreenCache() {}
        }""",
    "net/rasanovum/cartography/client/map/MapViewportConfig.java": """package net.rasanovum.cartography.client.map;
        public final class MapViewportConfig {
            public static MapViewportConfig fitted(Object background) { return new MapViewportConfig(); }
        }""",
    "net/rasanovum/viaromana/client/map/PathMapStyle.java": """package net.rasanovum.viaromana.client.map;
        public final class PathMapStyle {
            public static final Object PARCHMENT_BACKGROUND = new Object();
            public static Object get() { return null; }
        }""",
    "net/rasanovum/viaromana/path/LinkRequest.java": """package net.rasanovum.viaromana.path;
        import net.minecraft.core.BlockPos;
        public record LinkRequest(BlockPos signPos, BlockPos nodePos, DestinationSettings settings) {}""",
    "net/rasanovum/viaromana/client/data/ChartingSession.java": """package net.rasanovum.viaromana.client.data;
        import java.util.List;
        import net.rasanovum.viaromana.path.LinkRequest;
        public final class ChartingSession {
            public boolean isActive() { return false; }
            public boolean isPending() { return false; }
            public void clear() {}
            public List<LinkRequest> getLinks() { return List.of(); }
        }""",
    "net/rasanovum/viaromana/client/HudMessageManager.java": """package net.rasanovum.viaromana.client;
        public final class HudMessageManager { public static void queueMessage(String text) {} }""",
    "net/rasanovum/rosetta/loaders/Platform.java": """package net.rasanovum.rosetta.loaders;
        public class Platform {
            public static final Platform INSTANCE = new Platform();
            public boolean isModLoaded(String modId) { return false; }
        }""",
    "net/rasanovum/viaromana/client/map/ViaRomapaOverlay.java": """package net.rasanovum.viaromana.client.map;
        public final class ViaRomapaOverlay {
            public static void clear() { throw new AssertionError("Via Romapa is absent"); }
        }""",
    "net/rasanovum/viaromana/path/DestinationIconAssets.java": """
        package net.rasanovum.viaromana.path;
        import net.minecraft.resources.ResourceLocation;
        final class DestinationIconAssets {
            static boolean isIconKey(ResourceLocation key) { return false; }
        }
    """,
    "net/rasanovum/viaromana/path/PathNetwork.java": """package net.rasanovum.viaromana.path;
        import java.util.*;
        import net.minecraft.resources.ResourceKey;
        import net.minecraft.world.level.Level;
        import net.rasanovum.nexus.*;
        public final class PathNetwork {
            public static final NetworkDefinition<Node> DEFINITION =
                    new NetworkDefinition<>("via_romana", node -> node.getType().canPathfind());
            public static final RecordType.Index<DestinationMetadata, Long> SIGN =
                    new RecordType.Index<>("sign", true, DestinationMetadata::signPos);
            public static final RecordType.Index<DestinationMetadata, UUID> GROUP =
                    new RecordType.Index<>("group", false,
                            value -> value.settings().group() == null ? null : value.settings().group().id());
            public static final RecordType<DestinationMetadata> DESTINATION = DEFINITION.register(
                    new RecordType<>("via_romana:destination", new Codec<>(), true, true, false, SIGN, GROUP), node -> true);
            public static final RecordType<UUID> OWNER = DEFINITION.register(
                    new RecordType<>("via_romana:owner", new Codec<>(), true, true, false), node -> true);
            public static final RecordType<Boolean> STYLE = DEFINITION.register(
                    new RecordType<>("via_romana:test_style", new Codec<>(), false, true, false), node -> true);
            public static final Manager TYPE = new Manager();
            private record Codec<T>() implements RecordType.Codec<T> {
                public byte[] encode(T value) { throw new UnsupportedOperationException(); }
                public T decode(byte[] data) { throw new UnsupportedOperationException(); }
            }
            public static final class Manager {
                private final PathGraph client = new PathGraph();
                private final List<ClientListener> listeners = new ArrayList<>();
                private ResourceKey<Level> dimension = new ResourceKey<>("overworld");
                private long revision;
                private Manager() { client.onChange(change -> fire(change, false)); }
                public PathGraph client() { return client; }
                public boolean ready() { return dimension != null; }
                public PathGraph server(net.minecraft.server.level.ServerLevel level) { return client; }
                public PathGraph get(net.minecraft.world.level.Level level) { return client; }
                public ResourceKey<Level> clientDimension() { return dimension; }
                public long revision() { return revision; }
                public void onClientChange(ClientListener listener) { listeners.add(listener); }
                public void fire(GraphChange change, boolean replaced) {
                    revision++;
                    listeners.forEach(listener -> listener.changed(dimension, change, replaced));
                }
                public void setDimension(ResourceKey<Level> next) { dimension = next; }
            }
            public interface ClientListener {
                void changed(ResourceKey<Level> dimension, GraphChange change, boolean replaced);
            }
        }""",
}

SOURCES = [
    *PERMISSION_SOURCES,
    "artifacts/nexus/core/src/main/java/net/rasanovum/nexus/GraphChange.java",
    "artifacts/nexus/core/src/main/java/net/rasanovum/nexus/GraphSnapshot.java",
    "artifacts/nexus/core/src/main/java/net/rasanovum/nexus/NetworkDefinition.java",
    "artifacts/nexus/core/src/main/java/net/rasanovum/nexus/NetworkGraph.java",
    "artifacts/nexus/core/src/main/java/net/rasanovum/nexus/NetworkNode.java",
    "artifacts/nexus/core/src/main/java/net/rasanovum/nexus/NearestCandidate.java",
    "artifacts/nexus/core/src/main/java/net/rasanovum/nexus/PackedPosition.java",
    "artifacts/nexus/core/src/main/java/net/rasanovum/nexus/RecordStore.java",
    "artifacts/nexus/core/src/main/java/net/rasanovum/nexus/RecordType.java",
    "artifacts/nexus/core/src/main/java/net/rasanovum/nexus/RecordUpdate.java",
    "artifacts/cartography/src/main/java/net/rasanovum/cartography/map/MapArea.java",
    "artifacts/cartography/src/main/java/net/rasanovum/cartography/map/TerrainClearing.java",
    "artifacts/cartography/src/main/java/net/rasanovum/cartography/client/map/MapScene.java",
    "artifacts/cartography/src/main/java/net/rasanovum/cartography/client/map/MapVectorPath.java",
    "artifacts/cartography/src/main/java/net/rasanovum/cartography/client/map/MapVectorStyle.java",
    "artifacts/cartography/src/main/java/net/rasanovum/cartography/client/map/MapVectorLayer.java",
    "artifacts/cartography/src/main/java/net/rasanovum/cartography/client/map/MapVectorTriangulation.java",
    "src/main/java/net/rasanovum/viaromana/path/Node.java",
    "src/main/java/net/rasanovum/viaromana/path/NodeType.java",
    "src/main/java/net/rasanovum/viaromana/path/BoundedKeyWarnings.java",
    "src/main/java/net/rasanovum/viaromana/path/KeyedRegistry.java",
    "src/main/java/net/rasanovum/viaromana/path/DestinationMetadata.java",
    "src/main/java/net/rasanovum/viaromana/path/DestinationSettings.java",
    "src/main/java/net/rasanovum/viaromana/path/DestinationIcon.java",
    "src/main/java/net/rasanovum/viaromana/path/DestinationLinkType.java",
    "src/main/java/net/rasanovum/viaromana/api/group/GroupEmblem.java",
    "src/main/java/net/rasanovum/viaromana/api/group/GroupApi.java",
    "src/main/java/net/rasanovum/viaromana/api/group/GroupEvents.java",
    "src/main/java/net/rasanovum/viaromana/api/group/GroupTerritory.java",
    "src/main/java/net/rasanovum/viaromana/api/group/Group.java",
    "src/main/java/net/rasanovum/viaromana/group/GroupRegistry.java",
    "src/main/java/net/rasanovum/viaromana/group/GroupStore.java",
    "../../Rosetta_Library/artifacts/networking/src/main/java/net/rasanovum/rosetta/network/PacketPages.java",
    "src/main/java/net/rasanovum/viaromana/path/PathGraph.java",
    "src/main/java/net/rasanovum/viaromana/path/ScopeNetwork.java",
    "src/main/java/net/rasanovum/viaromana/api/client/MapStyleApi.java",
    "src/main/java/net/rasanovum/viaromana/map/PathMapBounds.java",
    "src/main/java/net/rasanovum/viaromana/map/PathRasterizer.java",
    "src/main/java/net/rasanovum/viaromana/client/map/ClientMapGraphAdapter.java",
    "src/main/java/net/rasanovum/viaromana/client/map/MapNodeInfo.java",
    "src/main/java/net/rasanovum/viaromana/client/map/MapScope.java",
    "src/main/java/net/rasanovum/viaromana/client/integration/ExternalMapOverlayData.java",
    "src/main/java/net/rasanovum/viaromana/client/data/ClientGraphContext.java",
    "tests/clientgraph/ClientGraphContextTest.java",
]


def main():
    # Use the controller's real request path, leaving the game UI and rendering out of this suite.
    controller = (ROOT / "src/main/java/net/rasanovum/viaromana/client/gui/MapViewportController.java").read_text()
    start = controller.index("    private void requestScene(")
    end = controller.index("\n    }", start) + len("\n    }")
    STUBS["net/rasanovum/viaromana/client/data/SceneConsumer.java"] = """package net.rasanovum.viaromana.client.data;
        import java.util.UUID;
        import java.util.concurrent.*;
        import net.minecraft.client.Minecraft;
        import net.minecraft.core.BlockPos;
        import net.rasanovum.cartography.client.map.MapScene;
        import net.rasanovum.viaromana.ViaRomana;
        final class SceneConsumer {
            UUID scopeId;
            BlockPos source;
            CompletableFuture<MapScene> sceneRequest;
            MapScene scene;
            void open(UUID scopeId, BlockPos source) {
                this.scopeId = scopeId;
                this.source = source;
                requestScene(ClientGraphContext.getInstance());
            }
        """ + controller[start:end] + """
        }"""
    files = []
    for name, content in STUBS.items():
        path = BUILD / "stubs" / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8")
        files.append(path)
    files.extend(ROOT / name for name in SOURCES)
    classes = BUILD / "classes"
    classes.mkdir(parents=True, exist_ok=True)
    fastutil = next(Path.home().glob(".gradle/caches/modules-2/files-2.1/it.unimi.dsi/fastutil/8.5.12/*/fastutil-8.5.12.jar"))
    local_fastutil = BUILD / "fastutil.jar"
    if not local_fastutil.exists():
        local_fastutil.write_bytes(fastutil.read_bytes())
    args = BUILD / "javac.args"
    args.write_text("\n".join(f'"{value}"' for value in
                              ["-cp", local_fastutil.as_posix(), "-d", classes.as_posix(),
                               *(path.as_posix() for path in files)]), encoding="utf-8")
    java_home = Path(os.environ.get("JAVA_HOME", "C:/Program Files/Java/jdk-21"))
    javac = java_home / "bin/javac.exe" if (java_home / "bin/javac.exe").exists() else "javac"
    java = java_home / "bin/java.exe" if (java_home / "bin/java.exe").exists() else "java"
    subprocess.run([str(javac), f"@{args}"], cwd=ROOT, check=True)
    subprocess.run([str(java), "-cp", f"{classes};{local_fastutil}",
                    "net.rasanovum.viaromana.client.data.ClientGraphContextTest"], cwd=ROOT, check=True)


if __name__ == "__main__":
    main()
