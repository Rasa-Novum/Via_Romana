package net.rasanovum.nexus;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;

public final class RecordType<T> {
    public interface Codec<T> {
        byte[] encode(T value);

        T decode(byte[] bytes);
    }

    public record Index<T, K>(String id, boolean unique, Function<T, K> key) {
        public Index {
            Objects.requireNonNull(id);
            Objects.requireNonNull(key);
        }
    }

    private final String id;
    private final Codec<T> codec;
    private final boolean persistent;
    private final boolean synced;
    private final boolean palette;
    private final List<Index<T, ?>> indexes;

    @SafeVarargs
    public RecordType(
            String id, Codec<T> codec, boolean persistent, boolean synced, boolean palette, Index<T, ?>... indexes) {
        this.id = Objects.requireNonNull(id);
        if (!id.contains(":")) throw new IllegalArgumentException("Record ID must be namespaced: " + id);
        this.codec = Objects.requireNonNull(codec);
        this.persistent = persistent;
        this.synced = synced;
        this.palette = palette;
        this.indexes = List.of(indexes);
    }

    public String id() { return id; }

    public Codec<T> codec() { return codec; }

    public boolean persistent() { return persistent; }

    public boolean synced() { return synced; }

    public boolean palette() { return palette; }

    public List<Index<T, ?>> indexes() { return indexes; }
}
