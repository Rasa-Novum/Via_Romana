package net.rasanovum.nexus.minecraft;

import io.netty.buffer.ByteBufUtil;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.rasanovum.rosetta.network.PacketBuffers;
import net.rasanovum.rosetta.network.RosettaNetwork;
import net.rasanovum.rosetta.network.RosettaPacket;
import net.rasanovum.rosetta.util.EntityCompat;

public final class NetworkEdits {
    public record Result(UUID request, boolean accepted) {}

    public record Action<T>(ResourceLocation id, BufferCodec<T> codec, BiFunction<ServerPlayer, T, Boolean> apply) {}

    private static final Map<ResourceLocation, Action<?>> ACTIONS = new ConcurrentHashMap<>();
    private static final Map<UUID, Consumer<Result>> PENDING = new HashMap<>();
    public static final int MAX_REQUEST_BYTES = 28 * 1024;

    public static <T> boolean fits(Action<T> action, ResourceKey<Level> dimension, T value) {
        try {
            PacketBuffers.encodedSize(MAX_REQUEST_BYTES, buffer -> writeRequest(buffer, action, dimension, value));
            return true;
        } catch (RuntimeException error) {
            return false;
        }
    }

    private static <T> int writeRequest(FriendlyByteBuf buffer, Action<T> action, ResourceKey<Level> dimension, T value) {
        writeHeader(buffer, action.id(), dimension, new UUID(0, 0));
        buffer.writeZero(3); // Reserve the longest possible VarInt within the request limit.
        int start = buffer.writerIndex();
        action.codec().write(buffer, value);
        return start;
    }

    private static void writeHeader(FriendlyByteBuf buffer, ResourceLocation action, ResourceKey<Level> dimension, UUID request) {
        buffer.writeResourceLocation(action);
        NetworkRuntime.writeDimension(buffer, dimension);
        buffer.writeUUID(request);
    }

    private NetworkEdits() {}

    public static <T> Action<T> register(Action<T> action) {
        if (ACTIONS.putIfAbsent(action.id(), action) != null) {
            throw new IllegalArgumentException("Duplicate edit " + action.id());
        }
        return action;
    }

    /** Send the acknowledgement after the graph updates on the same connection. */
    public static <T> UUID submit(Action<T> action, T request, Consumer<Result> completion) {
        Objects.requireNonNull(completion);
        UUID id = UUID.randomUUID();
        var dimension = Client.dimension();
        byte[] bytes = PacketBuffers.withBuffer(MAX_REQUEST_BYTES, buffer -> {
            int start = writeRequest(buffer, action, dimension, request);
            return ByteBufUtil.getBytes(buffer, start, buffer.writerIndex() - start);
        });
        PENDING.put(id, completion);
        try {
            RosettaNetwork.sendToServer(new RequestPacket(action.id(), dimension, id, bytes));
        } catch (RuntimeException exception) {
            PENDING.remove(id);
            throw exception;
        }
        return id;
    }

    static void registerPackets(RosettaNetwork.Channel channel) {
        channel.serverbound(
                "edit", RequestPacket.class, RequestPacket::read, RequestPacket::handle);
        channel.clientbound(
                "edit_result", ResultPacket.class, ResultPacket::read,
                (packet, player) -> acknowledge(packet).thenAccept(result -> complete(PENDING.remove(result.request()), result)));
    }

    static CompletableFuture<Result> acknowledge(ResultPacket packet) {
        // Edit actions may modify more than one network. Wait only for packets that preceded the acknowledgement.
        var updates = NetworkRuntime.networks().stream()
                .map(MinecraftNetwork::pendingPublications)
                .toArray(CompletableFuture[]::new);
        return CompletableFuture.allOf(updates)
                .handle((ignored, error) -> new Result(packet.request(), error == null && packet.accepted()));
    }

    static void clearClient() {
        Map<UUID, Consumer<Result>> pending = new HashMap<>(PENDING);
        PENDING.clear();
        pending.forEach((id, callback) -> {
            try {
                complete(callback, new Result(id, false));
            } catch (RuntimeException exception) {
                NetworkRuntime.LOGGER.warn("Graph edit cancellation callback failed for {}", id, exception);
            }
        });
    }

    private static void complete(Consumer<Result> callback, Result result) {
        if (callback != null) callback.accept(result);
    }

    private static <T> boolean apply(Action<T> action, ServerPlayer player, byte[] bytes) {
        return action.apply().apply(player, action.codec().decode(bytes));
    }

    private static final class Client {
        static ResourceKey<Level> dimension() {
            Level level = net.minecraft.client.Minecraft.getInstance().level;
            if (level == null) throw new IllegalStateException("No client level for graph edit");
            return level.dimension();
        }
    }

    public record RequestPacket(ResourceLocation action, ResourceKey<Level> dimension, UUID request, byte[] bytes)
            implements
                RosettaPacket {
        static RequestPacket read(FriendlyByteBuf buffer) {
            NetworkCodec.bounded(buffer.readableBytes(), MAX_REQUEST_BYTES);
            return new RequestPacket(
                    buffer.readResourceLocation(), NetworkRuntime.readDimension(buffer), buffer.readUUID(),
                    buffer.readByteArray(buffer.readableBytes()));
        }

        public void write(FriendlyByteBuf buffer) {
            int start = buffer.writerIndex();
            writeHeader(buffer, action, dimension, request);
            buffer.writeByteArray(bytes);
            NetworkCodec.bounded(buffer.writerIndex() - start, MAX_REQUEST_BYTES);
        }

        private void handle(ServerPlayer player) {
            boolean accepted = false;
            try {
                Action<?> handler = ACTIONS.get(action);
                accepted = dimension.equals(EntityCompat.getPlayerServerLevel(player).dimension())
                        && handler != null && apply(handler, player, bytes);
            } catch (RuntimeException exception) {
                NetworkRuntime.LOGGER.warn("Failed graph edit {} from {}", action, player.getUUID(), exception);
            }
            RosettaNetwork.sendToPlayer(new ResultPacket(request, accepted), player);
        }
    }

    public record ResultPacket(UUID request, boolean accepted) implements RosettaPacket {
        static ResultPacket read(FriendlyByteBuf buffer) {
            return new ResultPacket(buffer.readUUID(), buffer.readBoolean());
        }

        public void write(FriendlyByteBuf buffer) {
            buffer.writeUUID(request);
            buffer.writeBoolean(accepted);
        }
    }
}
