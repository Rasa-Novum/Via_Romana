package net.rasanovum.nexus.minecraft;

import io.netty.buffer.Unpooled;
import java.util.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.network.FriendlyByteBuf;
import net.rasanovum.nexus.*;
import net.rasanovum.rosetta.nbt.NbtCompat;
import net.rasanovum.rosetta.network.PacketBuffers;
import net.rasanovum.rosetta.network.PacketCollections;

public final class NetworkCodec<N extends NetworkNode> {
    private static final int VERSION = 1;
    private static final int MAX_DISK_COUNT = 4_000_000;
    private static final int MAX_WIRE_COUNT = 65_536;
    private enum Format { WIRE, DISK, LEGACY }

    private final NetworkDefinition<N> definition;
    private final BufferCodec<List<N>> nodes;

    public NetworkCodec(NetworkDefinition<N> definition, BufferCodec<List<N>> nodes) {
        this.definition = definition;
        this.nodes = nodes;
    }

    public List<GraphSnapshot<N>> snapshots(NetworkGraph<N> graph, boolean synced) {
        return graph.components().stream().map(component -> graph.snapshot(component.id(), synced)).toList();
    }

    public CompoundTag save(NetworkGraph<N> graph, CompoundTag tag) {
        if (!graph.available()) throw new IllegalStateException("Cannot save a disabled graph");
        var values = snapshots(graph, false);
        bounded(values.size(), MAX_DISK_COUNT);
        tag.putByteArray("graph", PacketBuffers.encode(Integer.MAX_VALUE, buffer ->
                PacketCollections.write(buffer, values, (buf, snapshot) -> writeSnapshot(buf, snapshot, Format.DISK))));
        tag.putInt("graph_version", VERSION);
        return tag;
    }

    public void load(NetworkGraph<N> graph, CompoundTag tag) {
        byte[] bytes = NbtCompat.getByteArray(tag, "graph");
        if (bytes.length == 0) throw new IllegalArgumentException("Missing or empty graph payload");
        boolean legacy = !tag.contains("graph_version");
        if (!legacy && (!(tag.get("graph_version") instanceof IntTag)
                || NbtCompat.getInt(tag, "graph_version", -1) != VERSION)) {
            throw new IllegalArgumentException("Unsupported graph_version");
        }
        Format format = legacy ? Format.LEGACY : Format.DISK;
        graph.apply(true, List.of(), BufferCodec.decode(bytes, buffer -> readSnapshots(buffer, format)));
    }

    public List<GraphSnapshot<N>> readSnapshots(FriendlyByteBuf buffer) {
        return readSnapshots(buffer, Format.WIRE);
    }

    private List<GraphSnapshot<N>> readSnapshots(FriendlyByteBuf buffer, Format format) {
        return PacketCollections.read(buffer, Math.min(limit(format), buffer.readableBytes() / 16),
                buf -> readSnapshot(buf, format));
    }

    private static int limit(Format format) {
        return format == Format.WIRE ? MAX_WIRE_COUNT : MAX_DISK_COUNT;
    }

    void writeSnapshot(FriendlyByteBuf buffer, GraphSnapshot<N> snapshot) {
        writeSnapshot(buffer, snapshot, Format.WIRE);
    }

    private void writeSnapshot(FriendlyByteBuf buffer, GraphSnapshot<N> snapshot, Format format) {
        buffer.writeUUID(snapshot.id());
        List<GraphSnapshot.Entry<N>> entries = snapshot.nodes();
        nodes.write(buffer, entries.stream().map(GraphSnapshot.Entry::node).toList());
        for (GraphSnapshot.Entry<N> entry : entries) {
            buffer.writeVarInt(bounded(entry.connectionCount(), limit(format)));
            for (int i = 0; i < entry.connectionCount(); i++) {
                buffer.writeLong(entry.connectionAt(i));
            }
        }
        Set<RecordType<?>> columns = new LinkedHashSet<>();
        for (var entry : entries) {
            columns.addAll(entry.records().keySet());
        }
        buffer.writeVarInt(bounded(columns.size(), 1024));
        for (RecordType<?> type : columns) {
            writeColumn(buffer, entries, type, format);
        }
    }

    private <T> void writeColumn(FriendlyByteBuf buffer, List<GraphSnapshot.Entry<N>> entries,
                                 RecordType<T> type, Format format) {
        buffer.writeUtf(type.id(), 256);
        buffer.writeBoolean(type.palette());
        BufferCodec.Palette<T> palette = type.palette() ? new BufferCodec.Palette<>() : null;
        int count = 0;
        for (var entry : entries) {
            @SuppressWarnings("unchecked")
            T value = (T) entry.records().get(type);
            if (value != null) {
                count++;
                if (palette != null) palette.add(value);
            }
        }
        RecordType.Codec<T> codec = codec(type, format);
        FriendlyByteBuf scratch = codec instanceof BufferCodec<T> ? new FriendlyByteBuf(Unpooled.buffer()) : null;
        try {
            if (palette != null) palette.write(buffer, (buf, value) -> writeRecord(buf, scratch, codec, value));
            buffer.writeVarInt(count);
            for (int index = 0; index < entries.size(); index++) {
                @SuppressWarnings("unchecked")
                T value = (T) entries.get(index).records().get(type);
                if (value == null) continue;
                buffer.writeVarInt(index);
                if (palette != null) buffer.writeVarInt(palette.index(value));
                else writeRecord(buffer, scratch, codec, value);
            }
        } finally {
            if (scratch != null) scratch.release();
        }
    }

    private static <T> void writeRecord(FriendlyByteBuf buffer, FriendlyByteBuf scratch,
                                        RecordType.Codec<T> codec, T value) {
        if (codec instanceof BufferCodec<T> bufferCodec) {
            scratch.clear();
            bufferCodec.write(scratch, value);
            buffer.writeVarInt(scratch.readableBytes());
            buffer.writeBytes(scratch);
        } else {
            buffer.writeByteArray(codec.encode(value));
        }
    }

    private GraphSnapshot<N> readSnapshot(FriendlyByteBuf buffer, Format format) {
        UUID id = buffer.readUUID();
        List<N> values = nodes.read(buffer);
        int count = bounded(values.size(), buffer.readableBytes());
        List<long[]> connections = new ArrayList<>(count);
        List<Map<RecordType<?>, Object>> records = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            long[] neighbors = new long[bounded(buffer.readVarInt(), Math.min(limit(format), buffer.readableBytes() / Long.BYTES))];
            for (int j = 0; j < neighbors.length; j++) {
                neighbors[j] = buffer.readLong();
            }
            connections.add(neighbors);
            records.add(Map.of());
        }
        int columns = bounded(buffer.readVarInt(), Math.min(1024, buffer.readableBytes()));
        for (int i = 0; i < columns; i++) {
            RecordType<?> type = definition.record(buffer.readUtf(256));
            RecordType.Codec<?> codec = type == null ? null : codec(type, format);
            boolean paletted = buffer.readBoolean();
            List<Object> palette = paletted
                    ? PacketCollections.read(buffer, Math.min(count, buffer.readableBytes()), buf -> readRecord(buf, codec))
                    : List.of();
            int entries = bounded(buffer.readVarInt(), Math.min(count, buffer.readableBytes() / 2));
            for (int j = 0; j < entries; j++) {
                int index = bounded(buffer.readVarInt(), count - 1);
                Object value = paletted ? BufferCodec.Palette.readIndex(buffer, palette) : readRecord(buffer, codec);
                if (type == null) continue;
                Map<RecordType<?>, Object> previous = records.get(index);
                if (previous.containsKey(type)) throw new IllegalArgumentException("Duplicate node record");
                records.set(index, GraphSnapshot.addRecord(previous, type, value));
            }
        }
        List<GraphSnapshot.Entry<N>> entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            entries.add(new GraphSnapshot.Entry<>(values.get(i), connections.get(i), records.get(i)));
        }
        return new GraphSnapshot<>(id, entries);
    }

    private static <T> RecordType.Codec<T> codec(RecordType<T> type, Format format) {
        if (format != Format.WIRE && type.codec() instanceof BufferCodec<T> value && value.disk() != null) {
            return value.disk().apply(format == Format.LEGACY);
        }
        return type.codec();
    }

    private static Object readRecord(FriendlyByteBuf buffer, RecordType.Codec<?> codec) {
        int length = bounded(buffer.readVarInt(), buffer.readableBytes());
        if (codec == null) {
            buffer.skipBytes(length);
            return null;
        }
        byte[] encoded = new byte[length];
        buffer.readBytes(encoded);
        Object value = codec.decode(encoded);
        if (value == null) throw new IllegalArgumentException("Null value for graph record");
        return value;
    }

    public static int bounded(int value, int maximum) {
        if (value < 0 || value > maximum) {
            throw new IllegalArgumentException("Invalid graph collection size/index: " + value);
        }
        return value;
    }
}
