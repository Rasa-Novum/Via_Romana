package net.rasanovum.nexus;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import java.util.*;
import java.util.function.LongPredicate;

public final class RecordStore {
    private final Map<RecordType<?>, Column<?>> columns = new LinkedHashMap<>();

    @SuppressWarnings("unchecked")
    private <T> Column<T> column(RecordType<T> type) {
        return (Column<T>) columns.computeIfAbsent(type, ignored -> new Column<>(type));
    }

    @SuppressWarnings("unchecked")
    private <T> Column<T> findColumn(RecordType<T> type) { return (Column<T>) columns.get(type); }

    public <T> Optional<T> get(long position, RecordType<T> type) {
        Column<T> column = findColumn(type);
        return column == null ? Optional.empty() : Optional.ofNullable(column.values.get(position));
    }

    LongSet positions(RecordType<?> type) {
        var column = columns.get(type);
        return column == null ? LongSets.EMPTY_SET : column.values.keySet();
    }

    private <T, K> Map<Object, LongSet> indexGroups(RecordType<T> type, RecordType.Index<T, K> index) {
        if (!type.indexes().contains(index)) throw new IllegalArgumentException("Index does not belong to " + type.id());
        Column<?> column = columns.get(type);
        return column == null ? Map.of() : column.indexes.get(index);
    }

    public <T, K> LongSet indexed(RecordType<T> type, RecordType.Index<T, K> index, K key) {
        Map<Object, LongSet> groups = indexGroups(type, index);
        LongSet members = key == null ? null : groups.get(key);
        return members == null ? LongSets.EMPTY_SET : LongSets.unmodifiable(members);
    }

    public <T, K> Set<K> keys(RecordType<T> type, RecordType.Index<T, K> index) {
        Map<Object, LongSet> groups = indexGroups(type, index);
        @SuppressWarnings("unchecked")
        Set<K> keys = (Set<K>) (Set<?>) groups.keySet();
        return Collections.unmodifiableSet(keys);
    }

    boolean remove(long position, RecordType<?> type) {
        Column<?> column = columns.get(type);
        return column != null && column.set(position, null);
    }

    <T> boolean set(long position, RecordType<T> type, T value) {
        return value == null ? remove(position, type) : column(type).set(position, value);
    }

    <T> void validate(long position, RecordType<T> type, T value, LongPredicate replaced) {
        Column<T> column = findColumn(type);
        if (column != null) column.validate(position, value, replaced);
    }

    <T> void replace(RecordType<T> type, Map<Long, T> values) {
        values.keySet().forEach(pos -> remove(pos, type));
        values.forEach((pos, value) -> set(pos, type, value));
    }

    void copyNode(long position, RecordStore target) {
        for (Column<?> column : columns.values()) column.copyTo(position, target);
    }

    void removeNode(long position) {
        columns.values().forEach(column -> column.set(position, null));
    }

    void removeSynced(long position) {
        columns.forEach((type, column) -> {
            if (type.synced()) column.set(position, null);
        });
    }

    void replaceAll(RecordStore incoming) {
        columns.clear();
        columns.putAll(incoming.columns);
    }

    void validateMerge(RecordStore incoming, LongPredicate replacing) {
        incoming.columns.values().forEach(column -> column.validateMerge(this, replacing));
    }

    void merge(RecordStore incoming) {
        incoming.columns.values().forEach(column -> column.mergeInto(this));
    }

    void clear() {
        columns.clear();
    }

    Map<RecordType<?>, Object> snapshot(long position, boolean network) {
        Map<RecordType<?>, Object> result = Map.of();
        for (var entry : columns.entrySet()) {
            RecordType<?> type = entry.getKey();
            Object value = entry.getValue().values.get(position);
            if (value != null && (network ? type.synced() : type.persistent())) {
                result = GraphSnapshot.addRecord(result, type, value);
            }
        }
        return result;
    }

    private static final class Column<T> {
        final RecordType<T> type;
        final Long2ObjectOpenHashMap<T> values = new Long2ObjectOpenHashMap<>();
        final Map<RecordType.Index<T, ?>, Map<Object, LongSet>> indexes = new LinkedHashMap<>();

        Column(RecordType<T> type) {
            this.type = type;
            for (RecordType.Index<T, ?> index : type.indexes()) {
                indexes.put(index, new HashMap<>());
            }
        }

        void validate(long position, T value, LongPredicate replaced) {
            if (value == null) return;
            for (var entry : indexes.entrySet()) {
                if (!entry.getKey().unique()) continue;
                Object key = entry.getKey().key().apply(value);
                LongSet members = key == null ? null : entry.getValue().get(key);
                if (members == null || (members.size() == 1 && members.contains(position))) continue;
                for (var it = members.iterator(); it.hasNext();) {
                    long existing = it.nextLong();
                    if (existing != position && !replaced.test(existing)) {
                        throw new IllegalArgumentException("Duplicate key in " + type.id() + "/" + entry.getKey().id());
                    }
                }
            }
        }

        void validateMerge(RecordStore target, LongPredicate replacing) {
            if (!indexes.isEmpty()) values.forEach((position, value) -> target.validate(position, type, value, replacing));
        }

        void copyTo(long position, RecordStore target) {
            T value = values.get(position);
            if (value != null) target.set(position, type, value);
        }

        void mergeInto(RecordStore target) {
            Column<T> destination = target.column(type);
            values.forEach((position, value) -> destination.set(position, value));
        }

        boolean set(long position, T value) {
            if (indexes.isEmpty()) {
                return value == null ? values.remove(position) != null : !Objects.equals(values.put(position, value), value);
            }
            T previous = values.get(position);
            if (Objects.equals(previous, value)) return false;
            validate(position, value, ignored -> false);
            for (var entry : indexes.entrySet()) {
                Object oldKey = previous == null ? null : entry.getKey().key().apply(previous);
                Object newKey = value == null ? null : entry.getKey().key().apply(value);
                if (Objects.equals(oldKey, newKey)) continue;
                if (oldKey != null) {
                    LongSet members = entry.getValue().get(oldKey);
                    members.remove(position);
                    if (members.isEmpty()) entry.getValue().remove(oldKey);
                }
                if (newKey != null) entry.getValue().computeIfAbsent(newKey, ignored -> new LongOpenHashSet()).add(position);
            }
            if (value == null) values.remove(position);
            else values.put(position, value);
            return true;
        }
    }
}
