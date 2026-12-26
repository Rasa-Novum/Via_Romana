package net.rasanovum.nexus.minecraft;

import it.unimi.dsi.fastutil.objects.Object2IntLinkedOpenHashMap;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.rasanovum.nexus.RecordType;
import net.rasanovum.rosetta.nbt.NbtStreams;
import net.rasanovum.rosetta.network.PacketBuffers;
import net.rasanovum.rosetta.network.PacketCollections;

/** Only encode and decode own their buffers. Callers retain buffers passed to write and read. */
public record BufferCodec<T>(BiConsumer<FriendlyByteBuf, T> writer, Function<FriendlyByteBuf, T> reader,
                             Function<Boolean, BufferCodec<T>> disk)
        implements RecordType.Codec<T> {
    public static final BufferCodec<UUID> UUID =
            new BufferCodec<>((buffer, value) -> buffer.writeUUID(value), buffer -> buffer.readUUID());

    public BufferCodec(BiConsumer<FriendlyByteBuf, T> writer, Function<FriendlyByteBuf, T> reader) {
        this(writer, reader, null);
    }

    public BufferCodec {
        Objects.requireNonNull(writer);
        Objects.requireNonNull(reader);
    }

    public void write(FriendlyByteBuf buffer, T value) {
        writer.accept(buffer, value);
    }

    public T read(FriendlyByteBuf buffer) { return reader.apply(buffer); }

    @Override
    public byte[] encode(T value) {
        return PacketBuffers.encode(Integer.MAX_VALUE, buffer -> write(buffer, value));
    }

    @Override
    public T decode(byte[] bytes) {
        return decode(bytes, reader);
    }

    static <V> V decode(byte[] bytes, Function<FriendlyByteBuf, V> reader) {
        return PacketBuffers.decode(bytes, buffer -> {
            V value = reader.apply(buffer);
            if (buffer.isReadable()) throw new IllegalArgumentException("Trailing codec data");
            return value;
        });
    }

    public static <T> BufferCodec<T> nbt(Function<T, CompoundTag> toNbt, Function<CompoundTag, T> fromNbt) {
        return new BufferCodec<>(
                (buffer, value) -> buffer.writeNbt(Objects.requireNonNull(toNbt.apply(value))),
                buffer -> {
                    CompoundTag tag = buffer.readNbt();
                    if (tag == null) throw new IllegalArgumentException("Missing record NBT");
                    return fromNbt.apply(tag);
                },
                legacy -> new BufferCodec<>(
                        (buffer, value) -> NbtStreams.writeCompound(buffer, toNbt.apply(value)),
                        buffer -> fromNbt.apply(NbtStreams.readCompound(buffer, 2L << 20, legacy))));
    }

    /** The palette precedes the items. Each item starts with its palette index. */
    public static <T, P> BufferCodec<List<T>> palettedList(
            int maximum, Function<T, P> paletteValue, BufferCodec<P> paletteCodec,
            BiConsumer<FriendlyByteBuf, T> writeFields, BiFunction<FriendlyByteBuf, P, T> readFields) {
        if (maximum < 0) throw new IllegalArgumentException("Negative list limit");
        return new BufferCodec<>(
                (buffer, values) -> {
                    NetworkCodec.bounded(values.size(), maximum);
                    Palette<P> palette = new Palette<>();
                    int[] indices = new int[values.size()];
                    int index = 0;
                    for (T value : values) indices[index++] = palette.add(paletteValue.apply(value));
                    buffer.writeVarInt(values.size());
                    palette.write(buffer, paletteCodec::write);
                    index = 0;
                    for (T value : values) {
                        buffer.writeVarInt(indices[index++]);
                        writeFields.accept(buffer, value);
                    }
                },
                buffer -> {
                    int count = NetworkCodec.bounded(buffer.readVarInt(), Math.min(maximum, buffer.readableBytes()));
                    List<P> palette = PacketCollections.read(buffer, count, paletteCodec::read);
                    List<T> values = new ArrayList<>(Math.min(count, 1024));
                    for (int i = 0; i < count; i++) {
                        values.add(readFields.apply(buffer, Palette.readIndex(buffer, palette)));
                    }
                    return Collections.unmodifiableList(values);
                });
    }
    static final class Palette<P> {
        private final Object2IntLinkedOpenHashMap<P> values = new Object2IntLinkedOpenHashMap<>();

        Palette() {
            values.defaultReturnValue(-1);
        }

        int add(P value) {
            int next = values.size();
            int existing = values.putIfAbsent(value, next);
            return existing < 0 ? next : existing;
        }

        int index(P value) { return values.getInt(value); }

        void write(FriendlyByteBuf buffer, BiConsumer<FriendlyByteBuf, P> writer) {
            PacketCollections.write(buffer, values.keySet(), writer);
        }

        static <P> P readIndex(FriendlyByteBuf buffer, List<P> palette) {
            return palette.get(NetworkCodec.bounded(buffer.readVarInt(), palette.size() - 1));
        }
    }
}
