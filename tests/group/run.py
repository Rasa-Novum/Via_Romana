"""Headless regression suite for hierarchical groups, permissions, emblems, territories, and GroupApi."""

from pathlib import Path
import os
import subprocess
import sys
sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from packet_stubs import PACKET_STUBS
from permission_stubs import PERMISSION_STUBS, PERMISSION_SOURCES

ROOT = Path(__file__).resolve().parents[2]
BUILD = ROOT / "build" / "group-tests"

STUBS = {
    **PACKET_STUBS,
    **PERMISSION_STUBS,
    "org/jetbrains/annotations/Nullable.java": "package org.jetbrains.annotations; public @interface Nullable {}",
    "com/mojang/serialization/Codec.java": """package com.mojang.serialization;
        import java.util.function.Function;
        public interface Codec<T> {
            Codec<Dynamic<?>> PASSTHROUGH = new Codec<>() {};
            default <R> Codec<R> xmap(Function<T, R> to, Function<R, T> from) { return new Codec<>() {}; }
        }""",
    "com/mojang/serialization/Dynamic.java": """package com.mojang.serialization;
        public record Dynamic<T>(Object ops, T value) {
            public <R> Dynamic<R> convert(Object targetOps) { return new Dynamic<>(targetOps, (R) value); }
            public T getValue() { return value; }
        }""",
    "net/minecraft/nbt/Tag.java": "package net.minecraft.nbt; public interface Tag {}",
    "net/minecraft/nbt/NbtOps.java": "package net.minecraft.nbt; public final class NbtOps { public static final NbtOps INSTANCE = new NbtOps(); }",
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
        import java.util.LinkedHashMap;
        import java.util.Map;
        import java.util.Objects;
        public final class CompoundTag implements Tag {
            private final Map<String, Object> map = new LinkedHashMap<>();
            public void putString(String key, String value) { map.put(key, value); }
            public void putInt(String key, int value) { map.put(key, value); }
            public void putLong(String key, long value) { map.put(key, value); }
            public void put(String key, Tag value) { map.put(key, value); }
            public boolean contains(String key) { return map.containsKey(key); }
            public boolean isEmpty() { return map.isEmpty(); }
            public Object raw(String key) { return map.get(key); }
            public CompoundTag copy() {
                CompoundTag copy = new CompoundTag();
                for (var entry : map.entrySet()) {
                    Object v = entry.getValue();
                    if (v instanceof CompoundTag ct) copy.map.put(entry.getKey(), ct.copy());
                    else if (v instanceof ListTag lt) {
                        ListTag nl = new ListTag();
                        for (Tag t : lt) nl.add(t instanceof CompoundTag c ? c.copy() : t);
                        copy.map.put(entry.getKey(), nl);
                    } else if (v instanceof IntArrayTag ia) copy.map.put(entry.getKey(), new IntArrayTag(ia.getAsIntArray()));
                    else copy.map.put(entry.getKey(), v);
                }
                return copy;
            }
            @Override public boolean equals(Object o) { return o instanceof CompoundTag c && Objects.equals(map, c.map); }
            @Override public int hashCode() { return Objects.hashCode(map); }
        }""",
    "net/rasanovum/rosetta/nbt/NbtCompat.java": """package net.rasanovum.rosetta.nbt;
        import java.util.UUID;
        import net.minecraft.nbt.CompoundTag;
        import net.minecraft.nbt.ListTag;
        public final class NbtCompat {
            public static String getString(CompoundTag tag, String key, String fallback) {
                Object v = tag.raw(key);
                return v instanceof String s ? s : fallback;
            }
            public static int getInt(CompoundTag tag, String key, int fallback) {
                Object v = tag.raw(key);
                return v instanceof Integer i ? i : fallback;
            }
            public static long getLong(CompoundTag tag, String key, long fallback) {
                Object v = tag.raw(key);
                return v instanceof Long l ? l : fallback;
            }
            public static boolean contains(CompoundTag tag, String key) { return tag.contains(key); }
            public static CompoundTag getCompound(CompoundTag tag, String key) {
                Object v = tag.raw(key);
                return v instanceof CompoundTag ct ? ct : new CompoundTag();
            }
            public static CompoundTag getCompound(ListTag list, int i) {
                Object v = list.get(i);
                return v instanceof CompoundTag ct ? ct : new CompoundTag();
            }
            public static ListTag getList(CompoundTag tag, String key, int type) {
                Object v = tag.raw(key);
                return v instanceof ListTag lt ? lt : new ListTag();
            }
            public static UUID getUUID(CompoundTag tag, String key) {
                Object v = tag.raw(key);
                return v instanceof UUID u ? u : null;
            }
            public static void putUUID(CompoundTag tag, String key, UUID uuid) {
                tag.put(key, null);
                tag.putString(key + "__uuid", uuid.toString());
            }
        }""",
    "net/minecraft/resources/ResourceLocation.java": """package net.minecraft.resources;
        public record ResourceLocation(String namespace, String path) {
            public static ResourceLocation tryParse(String raw) { return parse(raw); }
            public static ResourceLocation parse(String raw) {
                int idx = raw.indexOf(':');
                return idx < 0 ? new ResourceLocation("minecraft", raw) : new ResourceLocation(raw.substring(0, idx), raw.substring(idx + 1));
            }
            public String getNamespace() { return namespace; }
            public String getPath() { return path; }
            @Override public String toString() { return namespace + ":" + path; }
        }""",
    "net/minecraft/resources/ResourceKey.java": "package net.minecraft.resources; public record ResourceKey<T>(String id) {}",
    "net/rasanovum/rosetta/util/RegistryCompat.java": """package net.rasanovum.rosetta.util;
        import net.minecraft.resources.ResourceKey;
        import net.minecraft.resources.ResourceLocation;
        public final class RegistryCompat {
            public static ResourceLocation getLocation(String id) { return ResourceLocation.parse(id); }
            public static ResourceLocation getLocation(String ns, String path) { return new ResourceLocation(ns, path); }
            public static ResourceLocation keyLocation(ResourceKey<?> key) { return ResourceLocation.parse(key.id()); }
        }""",
    "net/minecraft/core/BlockPos.java": """package net.minecraft.core;
        import net.rasanovum.nexus.PackedPosition;
        public record BlockPos(int x, int y, int z) {
            public static final BlockPos ZERO = new BlockPos(0, 0, 0);
            public int getX() { return x; }
            public int getY() { return y; }
            public int getZ() { return z; }
            public long asLong() { return PackedPosition.of(x, y, z); }
            public static BlockPos of(long v) { return new BlockPos(PackedPosition.x(v), PackedPosition.y(v), PackedPosition.z(v)); }
            public BlockPos immutable() { return this; }
        }""",
    "net/minecraft/world/level/levelgen/structure/BoundingBox.java": """package net.minecraft.world.level.levelgen.structure;
        public record BoundingBox(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {}""",
    "net/minecraft/world/item/DyeColor.java": """package net.minecraft.world.item;
        public enum DyeColor {
            WHITE("white"), ORANGE("orange"), MAGENTA("magenta"), LIGHT_BLUE("light_blue"),
            YELLOW("yellow"), LIME("lime"), PINK("pink"), GRAY("gray"),
            LIGHT_GRAY("light_gray"), CYAN("cyan"), PURPLE("purple"), BLUE("blue"),
            BROWN("brown"), GREEN("green"), RED("red"), BLACK("black");
            private final String name;
            DyeColor(String name) { this.name = name; }
            public String getName() { return name; }
            public static DyeColor byName(String name, DyeColor fallback) {
                for (DyeColor c : values()) if (c.name.equals(name)) return c;
                return fallback;
            }
            public static DyeColor byId(int id) {
                DyeColor[] v = values();
                return id >= 0 && id < v.length ? v[id] : WHITE;
            }
        }""",
    "net/minecraft/world/item/ItemStack.java": """package net.minecraft.world.item;
        public final class ItemStack {
            public static final ItemStack EMPTY = new ItemStack(true);
            private final boolean empty;
            public ItemStack() { this(false); }
            private ItemStack(boolean empty) { this.empty = empty; }
            public boolean isEmpty() { return empty; }
            public ItemStack copy() { return this; }
        }""",
    "net/minecraft/world/entity/player/Inventory.java": """package net.minecraft.world.entity.player;
        import net.minecraft.world.item.ItemStack;
        public final class Inventory {
            private final ItemStack[] stacks = new ItemStack[41];
            public Inventory() { java.util.Arrays.fill(stacks, ItemStack.EMPTY); }
            public int getContainerSize() { return stacks.length; }
            public ItemStack getItem(int slot) { return stacks[slot]; }
            public void setItem(int slot, ItemStack stack) { stacks[slot] = stack; }
        }""",
    "net/minecraft/world/entity/player/Player.java": """package net.minecraft.world.entity.player;
        import java.util.UUID;
        import net.minecraft.world.item.ItemStack;
        public class Player {
            private final UUID uuid;
            public int permissionLevel = 0;
            private final Inventory inventory = new Inventory();
            public Player(UUID uuid) { this.uuid = uuid; }
            public UUID getUUID() { return uuid; }
            public ItemStack getMainHandItem() { return inventory.getItem(0); }
            public ItemStack getOffhandItem() { return inventory.getItem(40); }
            public Inventory getInventory() { return inventory; }
        }""",
    "net/minecraft/network/chat/Component.java": """package net.minecraft.network.chat;
        public interface Component {
            static Component literal(String text) { return new Literal(text); }
            static Component translatable(String key, Object... args) { return new Literal(key); }
            String getString();
            record Literal(String text) implements Component {
                public String getString() { return text; }
            }
        }""",
    "net/minecraft/network/FriendlyByteBuf.java": """package net.minecraft.network;
        import java.util.UUID;
        import net.minecraft.core.BlockPos;
        import net.minecraft.nbt.CompoundTag;
        import net.minecraft.resources.ResourceLocation;
        public final class FriendlyByteBuf {
            public FriendlyByteBuf() {}
            public FriendlyByteBuf(FriendlyByteBuf other) {}
            public FriendlyByteBuf slice(int start, int length) { return this; }
            public int readableBytes() { return 0; }
            public void skipBytes(int count) {}
            // Simulate a 2 KiB encoded group to exercise real byte paging in this isolated hierarchy suite.
            private int bytes;
            public void clear() { bytes = 0; }
            public void release() {}
            public int writerIndex() { return bytes; }
            public int readerIndex() { return 0; }
            public void writeUUID(UUID v) { bytes += 2048; } public UUID readUUID() { return UUID.randomUUID(); }
            public void writeUtf(String s, int max) {} public String readUtf(int max) { return ""; }
            public void writeResourceLocation(ResourceLocation l) {} public ResourceLocation readResourceLocation() { return ResourceLocation.parse("a:b"); }
            public void writeNbt(CompoundTag t) {} public CompoundTag readNbt() { return new CompoundTag(); }
            public void writeInt(int v) {} public int readInt() { return 0; }
            private final java.util.Queue<Integer> varInts = new java.util.ArrayDeque<>();
            public void writeVarInt(int v) { varInts.add(v); } public int readVarInt() { return varInts.remove(); }
            public void writeBlockPos(BlockPos p) {} public BlockPos readBlockPos() { return BlockPos.ZERO; }
            public <E extends Enum<E>> void writeEnum(E e) {} public <E extends Enum<E>> E readEnum(Class<E> cls) { return cls.getEnumConstants()[0]; }
            private final java.util.Queue<Boolean> booleans = new java.util.ArrayDeque<>();
            public void writeBoolean(boolean b) { booleans.add(b); } public boolean readBoolean() { return booleans.remove(); }
        }""",
    "net/rasanovum/nexus/minecraft/BufferCodec.java": """package net.rasanovum.nexus.minecraft;
        import java.util.function.*;
        import net.minecraft.network.FriendlyByteBuf;
        import net.rasanovum.nexus.RecordType;
        public record BufferCodec<T>(BiConsumer<FriendlyByteBuf, T> writer, Function<FriendlyByteBuf, T> reader) implements RecordType.Codec<T> {
            public void write(FriendlyByteBuf b, T v) { writer.accept(b, v); }
            public T read(FriendlyByteBuf b) { return reader.apply(b); }
            public byte[] encode(T v) { return new byte[0]; }
            public T decode(byte[] d) { return null; }
        }""",
    "net/rasanovum/rosetta/network/PacketCollections.java": """package net.rasanovum.rosetta.network;
        import java.util.*;
        import java.util.function.*;
        import net.minecraft.network.FriendlyByteBuf;
        public final class PacketCollections {
            public static <T> void writeNullable(FriendlyByteBuf b, T v, BiConsumer<FriendlyByteBuf, T> w) {}
            public static <T> T readNullable(FriendlyByteBuf b, Function<FriendlyByteBuf, T> r) { return null; }
            public static <T> void write(FriendlyByteBuf b, Collection<T> c, BiConsumer<FriendlyByteBuf, T> w) {}
            public static <T> List<T> read(FriendlyByteBuf b, int max, Function<FriendlyByteBuf, T> r) { return List.of(); }
        }""",
    "net/rasanovum/rosetta/network/RosettaPacket.java": "package net.rasanovum.rosetta.network; public interface RosettaPacket {}",
    "net/rasanovum/rosetta/network/RosettaNetwork.java": """package net.rasanovum.rosetta.network;
        import net.minecraft.server.level.ServerPlayer;
        public final class RosettaNetwork {
            public static final java.util.List<Object> SENT = new java.util.ArrayList<>();
            public static void sendToPlayer(Object p, ServerPlayer player) { SENT.add(p); }
        }""",
    "net/rasanovum/rosetta/attachment/LevelAttachmentKey.java": """package net.rasanovum.rosetta.attachment;
        import java.util.*;
        import java.util.function.*;
        import net.minecraft.resources.ResourceKey;
        import net.minecraft.server.level.ServerLevel;
        import net.minecraft.server.level.ServerPlayer;
        import net.minecraft.world.level.Level;
        import net.rasanovum.rosetta.util.EntityCompat;
        public final class LevelAttachmentKey<T> {
            private final Supplier<T> factory;
            private final Map<ServerLevel, T> data = new IdentityHashMap<>();
            private T client;
            private Consumer<T> clearClient;
            private BiConsumer<ServerLevel, ServerPlayer> syncSender;
            private ResourceKey<Level> clientDimension;
            private long clientRevision;
            public LevelAttachmentKey(Supplier<T> factory) { this.factory = factory; }
            public LevelAttachmentKey<T> customSynced(Consumer<T> clearClient, BiConsumer<ServerLevel, ServerPlayer> syncSender) {
                this.client = factory.get();
                this.clearClient = clearClient;
                this.syncSender = syncSender;
                return this;
            }
            public Optional<T> find(ServerLevel level) { return Optional.ofNullable(data.get(level)); }
            public T getOrCreate(ServerLevel level) { return data.computeIfAbsent(level, ignored -> factory.get()); }
            public T get(Level level) { return level instanceof ServerLevel sl ? getOrCreate(sl) : client; }
            public T client() { return client; }
            public long clientRevision() { return clientRevision; }
            public void set(ServerLevel level, T value) { data.put(level, value); }
            public void markDirty(ServerLevel level) {}
            public void syncToPlayer(ServerPlayer player) { if (player != null && syncSender != null) syncSender.accept(EntityCompat.getPlayerServerLevel(player), player); }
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
    "net/rasanovum/rosetta/util/EntityCompat.java": """package net.rasanovum.rosetta.util;
        import net.minecraft.network.chat.Component;
        import net.minecraft.server.level.ServerLevel;
        import net.minecraft.server.level.ServerPlayer;
        import net.minecraft.world.entity.player.Player;
        public final class EntityCompat {
            public static boolean hasPermission(Player p, int lvl) { return p.permissionLevel >= lvl; }
            public static ServerLevel getPlayerServerLevel(ServerPlayer p) { return p.level(); }
            public static void displayClientMessage(Player p, Component m, boolean bar) {}
        }""",
    "net/minecraft/util/Mth.java": "package net.minecraft.util; public final class Mth { public static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); } }",
    "net/minecraft/world/level/Level.java": """package net.minecraft.world.level;
        import net.minecraft.resources.ResourceKey;
        public class Level {
            private final boolean client;
            public Level(boolean client) { this.client = client; }
            public boolean isClientSide() { return client; }
            public ResourceKey<Level> dimension() { return new ResourceKey<>("overworld"); }
        }""",
    "net/minecraft/server/level/ServerLevel.java": """package net.minecraft.server.level;
        import java.util.List;
        public final class ServerLevel extends net.minecraft.world.level.Level {
            public ServerLevel() { super(false); }
            public ServerLevel getServer() { return this; }
            public ServerLevel getResourceManager() { return this; }
            public final List<ServerPlayer> online = new java.util.ArrayList<>();
            public List<ServerPlayer> players() { return online; }
        }""",
    "net/minecraft/server/level/ServerPlayer.java": """package net.minecraft.server.level;
        import java.util.UUID;
        public final class ServerPlayer extends net.minecraft.world.entity.player.Player {
            private final ServerLevel level;
            public ServerPlayer(ServerLevel level, UUID uuid) { super(uuid); this.level = level; }
            public ServerLevel level() { return level; }
        }""",
    "net/rasanovum/viaromana/ViaRomana.java": """package net.rasanovum.viaromana;
        public final class ViaRomana {
            public static final String MODID = "via_romana";
            public static final Logger LOGGER = new Logger();
            public static final class Logger { public void warn(String msg, Object... args) {} }
        }""",
    "net/rasanovum/rosetta/util/ResourceCompat.java": """package net.rasanovum.rosetta.util;
        public class ResourceCompat { public static boolean hasResource(Object manager, Object key) { return false; } }""",
    "net/rasanovum/viaromana/network/ServerRequestValidator.java": """package net.rasanovum.viaromana.network;
        public class ServerRequestValidator {
            public static String sanitizeName(String name, int max) { return name.trim(); }
            public static boolean allowGroupMutation(Object player) { return true; }
        }""",
    "net/rasanovum/viaromana/core/LinkHandler.java": """package net.rasanovum.viaromana.core;
        public class LinkHandler {
            public static boolean canEditDestination(Object player, Object graph, long pos) { return true; }
        }""",
    "net/rasanovum/viaromana/util/SyncedPngChannel.java": """package net.rasanovum.viaromana.util;
        public enum SyncedPngChannel {
            GROUP_EMBLEMS;
            public boolean isKey(Object key) { return false; }
        }""",
    "net/rasanovum/viaromana/path/DestinationIconAssets.java": """package net.rasanovum.viaromana.path;
        import net.minecraft.resources.ResourceLocation;
        public final class DestinationIconAssets {
            static boolean isIconKey(ResourceLocation key) { return false; }
        }""",
    "net/rasanovum/viaromana/path/DestinationLinkType.java": "package net.rasanovum.viaromana.path; public class DestinationLinkType {}",
    "net/rasanovum/viaromana/path/DestinationSettings.java": """package net.rasanovum.viaromana.path;
        import java.util.UUID;
        public record DestinationSettings(Object linkType, String name, Object icon, GroupRef group, Object directTarget) {
            public record GroupRef(UUID id, String name) {}
            public DestinationSettings withGroup(GroupRef g) { return new DestinationSettings(linkType, name, icon, g, directTarget); }
        }""",
    "net/rasanovum/viaromana/path/DestinationMetadata.java": """package net.rasanovum.viaromana.path;
        import java.util.UUID;
        public record DestinationMetadata(long signPos, UUID privateOwner, DestinationSettings settings) {}""",
    "net/rasanovum/viaromana/path/Node.java": """package net.rasanovum.viaromana.path;
        import net.rasanovum.nexus.NetworkNode;
        public final class Node extends NetworkNode {
            public Node(long pos) { super(pos); }
            @Override public NetworkNode detached() { return new Node(getPos()); }
        }""",
    "net/rasanovum/viaromana/path/PathGraph.java": """package net.rasanovum.viaromana.path;
        import java.util.*;
        import net.rasanovum.nexus.*;
        public final class PathGraph extends NetworkGraph<Node> {
            public PathGraph() { super(PathNetwork.DEFINITION); }
            public Optional<DestinationMetadata> getDestination(long pos) { return records().get(pos, PathNetwork.DESTINATION); }
            public boolean setDestination(long pos, DestinationMetadata meta) { return setRecord(pos, PathNetwork.DESTINATION, meta).changed(); }
        }""",
    "net/rasanovum/viaromana/path/PathNetwork.java": """package net.rasanovum.viaromana.path;
        import java.util.*;
        import net.minecraft.server.level.ServerLevel;
        import net.minecraft.world.level.Level;
        import net.rasanovum.nexus.*;
        public final class PathNetwork {
            public static final NetworkDefinition<Node> DEFINITION = new NetworkDefinition<>("via_romana", node -> true);
            public static final RecordType.Index<DestinationMetadata, UUID> GROUP = new RecordType.Index<>(
                    "group", false, meta -> meta.settings().group() == null ? null : meta.settings().group().id());
            public static final RecordType<DestinationMetadata> DESTINATION = DEFINITION.register(
                    new RecordType<>("via_romana:destination", new StubCodec<>(), true, true, false, GROUP), node -> true);
            public static final Manager TYPE = new Manager();
            private record StubCodec<T>() implements RecordType.Codec<T> {
                public byte[] encode(T v) { return new byte[0]; }
                public T decode(byte[] d) { return null; }
            }
            public static final class Manager {
                private final Map<ServerLevel, PathGraph> serverGraphs = new IdentityHashMap<>();
                private final PathGraph client = new PathGraph();
                public PathGraph get(Level l) { return l instanceof ServerLevel sl ? server(sl) : client; }
                public PathGraph server(ServerLevel sl) { return serverGraphs.computeIfAbsent(sl, ignored -> new PathGraph()); }
            }
        }""",
}

SOURCES = [
    *PERMISSION_SOURCES,
    "artifacts/nexus/core/src/main/java/net/rasanovum/nexus/GraphChange.java",
    "artifacts/nexus/core/src/main/java/net/rasanovum/nexus/GraphSnapshot.java",
    "artifacts/nexus/core/src/main/java/net/rasanovum/nexus/NetworkDefinition.java",
    "artifacts/nexus/core/src/main/java/net/rasanovum/nexus/NetworkGraph.java",
    "artifacts/nexus/core/src/main/java/net/rasanovum/nexus/NearestCandidate.java",
    "artifacts/nexus/core/src/main/java/net/rasanovum/nexus/NetworkNode.java",
    "artifacts/nexus/core/src/main/java/net/rasanovum/nexus/PackedPosition.java",
    "artifacts/nexus/core/src/main/java/net/rasanovum/nexus/RecordStore.java",
    "artifacts/nexus/core/src/main/java/net/rasanovum/nexus/RecordType.java",
    "artifacts/nexus/core/src/main/java/net/rasanovum/nexus/RecordUpdate.java",
    "src/main/java/net/rasanovum/viaromana/api/group/GroupApi.java",
    "src/main/java/net/rasanovum/viaromana/api/group/GroupEmblem.java",
    "src/main/java/net/rasanovum/viaromana/path/BoundedKeyWarnings.java",
    "src/main/java/net/rasanovum/viaromana/path/KeyedRegistry.java",
    "src/main/java/net/rasanovum/viaromana/path/DestinationIcon.java",
    "src/main/java/net/rasanovum/viaromana/api/group/GroupEvents.java",
    "src/main/java/net/rasanovum/viaromana/api/group/GroupTerritory.java",
    "src/main/java/net/rasanovum/viaromana/api/group/Group.java",
    "src/main/java/net/rasanovum/viaromana/group/GroupPermissions.java",
    "src/main/java/net/rasanovum/viaromana/group/GroupRegistry.java",
    "src/main/java/net/rasanovum/viaromana/group/GroupStore.java",
    "src/main/java/net/rasanovum/viaromana/network/packets/GroupMutationC2S.java",
    "../../Rosetta_Library/artifacts/networking/src/main/java/net/rasanovum/rosetta/network/PacketPages.java",
    "artifacts/cartography/src/main/java/net/rasanovum/cartography/client/map/MapVectorPath.java",
    "artifacts/cartography/src/main/java/net/rasanovum/cartography/client/map/MapVectorTriangulation.java",
    "src/main/java/net/rasanovum/viaromana/client/gui/RoundedHull.java",
    "tests/group/RoundedHullTest.java",
    "tests/group/GroupSystemTest.java",
]


def main():
    # Enhance NbtCompat stub slightly to store UUID directly by adapting putUUID/getUUID in stub cleanly
    STUBS["net/rasanovum/rosetta/nbt/NbtCompat.java"] = """package net.rasanovum.rosetta.nbt;
        import java.util.UUID;
        import net.minecraft.nbt.CompoundTag;
        import net.minecraft.nbt.ListTag;
        public final class NbtCompat {
            public static String getString(CompoundTag tag, String key, String fallback) {
                Object v = tag.raw(key);
                return v instanceof String s ? s : fallback;
            }
            public static int getInt(CompoundTag tag, String key, int fallback) {
                Object v = tag.raw(key);
                return v instanceof Integer i ? i : fallback;
            }
            public static long getLong(CompoundTag tag, String key, long fallback) {
                Object v = tag.raw(key);
                return v instanceof Long l ? l : fallback;
            }
            public static boolean contains(CompoundTag tag, String key) { return tag.contains(key); }
            public static CompoundTag getCompound(CompoundTag tag, String key) {
                Object v = tag.raw(key);
                return v instanceof CompoundTag ct ? ct : new CompoundTag();
            }
            public static CompoundTag getCompound(ListTag list, int i) {
                Object v = list.get(i);
                return v instanceof CompoundTag ct ? ct : new CompoundTag();
            }
            public static ListTag getList(CompoundTag tag, String key, int type) {
                Object v = tag.raw(key);
                return v instanceof ListTag lt ? lt : new ListTag();
            }
            public static UUID getUUID(CompoundTag tag, String key) {
                String raw = getString(tag, key + "__uuid", null);
                return raw == null ? null : UUID.fromString(raw);
            }
            public static void putUUID(CompoundTag tag, String key, UUID uuid) {
                tag.putString(key + "__uuid", uuid.toString());
            }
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
    fastutil = next(
        Path.home().glob(
            ".gradle/caches/modules-2/files-2.1/it.unimi.dsi/fastutil/8.5.12/*/fastutil-8.5.12.jar"
        )
    )
    local_fastutil = BUILD / "fastutil.jar"
    if not local_fastutil.exists():
        local_fastutil.write_bytes(fastutil.read_bytes())
    args = BUILD / "javac.args"
    args.write_text(
        "\n".join(
            f'"{value}"'
            for value in ["-cp", local_fastutil.as_posix(), "-d", classes.as_posix(), *(p.as_posix() for p in files)]
        ),
        encoding="utf-8",
    )
    java_home = Path(os.environ.get("JAVA_HOME", "C:/Program Files/Java/jdk-21"))
    javac = java_home / "bin/javac.exe" if (java_home / "bin/javac.exe").exists() else "javac"
    java = java_home / "bin/java.exe" if (java_home / "bin/java.exe").exists() else "java"
    subprocess.run([str(javac), f"@{args}"], cwd=ROOT, check=True)
    subprocess.run([str(java), "-ea", "-cp", f"{classes};{local_fastutil}", "GroupSystemTest"], cwd=ROOT, check=True)


if __name__ == "__main__":
    main()
