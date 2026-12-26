package net.rasanovum.nexus.minecraft;

import io.netty.buffer.ByteBufUtil;
import java.util.*;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.rasanovum.nexus.GraphReplica;
import net.rasanovum.nexus.GraphSnapshot;
import net.rasanovum.nexus.NetworkNode;
import net.rasanovum.rosetta.network.PacketBuffers;
import net.rasanovum.rosetta.network.PacketPages;
import net.rasanovum.rosetta.network.RosettaPacket;
import net.rasanovum.rosetta.network.PacketCollections;

public final class NetworkSyncPacket implements RosettaPacket {
    static final int MAX_BYTES = PacketPages.MAX_BYTES;
    private static final int UUID_BYTES = 2 * Long.BYTES;
    // Mode, transaction, part index/count, and snapshot/deletion collection sizes.
    private static final int PART_FRAMING_BYTES = 1 + UUID_BYTES + 4 * 5;
    private final ResourceLocation networkId;
    private final ResourceKey<Level> dimension;
    private final UUID session;
    private final GraphReplica.Part<?> part;
    private final byte[] encodedPart;

    private NetworkSyncPacket(ResourceLocation networkId, ResourceKey<Level> dimension, UUID session,
                              GraphReplica.Part<?> part, byte[] encodedPart) {
        this.networkId = networkId;
        this.dimension = dimension;
        this.session = session;
        this.part = part;
        this.encodedPart = encodedPart;
    }

    public ResourceLocation networkId() { return networkId; }
    public ResourceKey<Level> dimension() { return dimension; }
    public UUID session() { return session; }
    public GraphReplica.Part<?> part() { return part; }

    static final class PreparedPart {
        private final byte[] bytes;

        private PreparedPart(byte[] bytes) { this.bytes = bytes; }

        NetworkSyncPacket packet(ResourceLocation id, ResourceKey<Level> dimension, UUID session) {
            return new NetworkSyncPacket(id, dimension, session, null, bytes);
        }
    }

    private static final class Batch {
        final List<byte[]> snapshots = new ArrayList<>();
        final List<UUID> deleted = new ArrayList<>();
        int bytes;
    }

    static <N extends NetworkNode> List<PreparedPart> prepare(
            ResourceLocation id, ResourceKey<Level> dimension, NetworkCodec<N> codec, List<GraphReplica.Part<N>> parts) {
        if (parts.isEmpty()) return List.of();
        int header = PacketBuffers.encodedSize(MAX_BYTES, framing -> {
            framing.writeResourceLocation(id);
            NetworkRuntime.writeDimension(framing, dimension);
        });
        int budget = MAX_BYTES - header - UUID_BYTES - PART_FRAMING_BYTES;
        if (budget < UUID_BYTES) throw oversized();
        return PacketBuffers.withBuffer(budget, scratch -> {
            List<Batch> batches = new ArrayList<>();
            for (var part : parts) {
                Batch batch = new Batch();
                batches.add(batch);
                List<byte[]> snapshots = new ArrayList<>();
                for (GraphSnapshot<N> snapshot : part.components()) {
                    encodeSnapshot(codec, snapshot, scratch, budget, snapshots);
                }
                for (byte[] snapshot : snapshots) {
                    if (batch.bytes + snapshot.length > budget) {
                        batch = new Batch();
                        batches.add(batch);
                    }
                    batch.snapshots.add(snapshot);
                    batch.bytes += snapshot.length;
                }
                for (UUID deleted : part.deleted()) {
                    if (batch.bytes + UUID_BYTES > budget) {
                        batch = new Batch();
                        batches.add(batch);
                    }
                    batch.deleted.add(deleted);
                    batch.bytes += UUID_BYTES;
                }
            }
            List<PreparedPart> prepared = new ArrayList<>(batches.size());
            for (int i = 0; i < batches.size(); i++) {
                Batch batch = batches.set(i, null);
                int index = i;
                byte[] bytes = PacketBuffers.encode(batch.bytes + PART_FRAMING_BYTES, buffer -> {
                    buffer.writeEnum(parts.get(0).mode());
                    buffer.writeUUID(parts.get(0).transaction());
                    buffer.writeVarInt(index);
                    buffer.writeVarInt(batches.size());
                    PacketCollections.write(buffer, batch.snapshots, (buf, snapshot) -> buf.writeBytes(snapshot));
                    PacketCollections.write(buffer, batch.deleted, (buf, deleted) -> buf.writeUUID(deleted));
                });
                prepared.add(new PreparedPart(bytes));
            }
            return prepared;
        });
    }

    private static <N extends NetworkNode> void encodeSnapshot(
            NetworkCodec<N> codec, GraphSnapshot<N> snapshot, FriendlyByteBuf scratch, int budget,
            List<byte[]> output) {
        long minimumBytes = UUID_BYTES + 1;
        for (GraphSnapshot.Entry<N> entry : snapshot.nodes()) {
            minimumBytes += 1 + (long) entry.connectionCount() * Long.BYTES;
        }
        if (minimumBytes <= budget) {
            scratch.clear();
            try {
                codec.writeSnapshot(scratch, snapshot);
                output.add(ByteBufUtil.getBytes(scratch));
                return;
            } catch (IndexOutOfBoundsException tooLarge) {
                // Variable-length node and record fields can exceed the adjacency estimate.
            }
        }
        if (snapshot.nodes().size() <= 1) throw oversized();
        int middle = snapshot.nodes().size() / 2;
        var nodes = snapshot.nodes();
        encodeSnapshot(codec, new GraphSnapshot<>(snapshot.id(), nodes.subList(0, middle)), scratch, budget, output);
        encodeSnapshot(codec, new GraphSnapshot<>(snapshot.id(), nodes.subList(middle, nodes.size())), scratch, budget, output);
    }

    private static IllegalArgumentException oversized() {
        return new IllegalArgumentException("An indivisible graph entry exceeds the " + MAX_BYTES + " byte packet budget");
    }

    public static NetworkSyncPacket read(FriendlyByteBuf buffer) {
        ResourceLocation id = buffer.readResourceLocation();
        ResourceKey<Level> dimension = NetworkRuntime.readDimension(buffer);
        UUID session = buffer.readUUID();
        GraphReplica.Part<?> part = new GraphReplica.Part<>(
                buffer.readEnum(GraphReplica.Mode.class), buffer.readUUID(), buffer.readVarInt(), buffer.readVarInt(),
                NetworkRuntime.network(id).codec().readSnapshots(buffer),
                PacketCollections.read(buffer, Math.min(65_536, buffer.readableBytes() / 16), buf -> buf.readUUID()));
        return new NetworkSyncPacket(id, dimension, session, part, null);
    }

    public void write(FriendlyByteBuf buffer) {
        buffer.writeResourceLocation(networkId);
        NetworkRuntime.writeDimension(buffer, dimension);
        buffer.writeUUID(session);
        buffer.writeBytes(Objects.requireNonNull(encodedPart, "Only prepared packets can be sent"));
    }

    public void handle(Level level, Player player) {
        if (level != null && level.isClientSide() && level.dimension().equals(dimension)) {
            NetworkRuntime.network(networkId).accept(dimension, session, part);
        }
    }

}
