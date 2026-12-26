package net.rasanovum.nexus;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;

public record GraphSnapshot<N extends NetworkNode>(UUID id, List<Entry<N>> nodes) {
    public GraphSnapshot {
        nodes = List.copyOf(nodes);
    }

    /** An empty row revokes previously visible records, so it must survive filtering. */
    public GraphSnapshot<N> filterRecords(UnaryOperator<Map<RecordType<?>, Object>> filter) {
        var changed = mapChanged(nodes, entry -> {
            var visible = filter.apply(entry.records());
            return visible == entry.records() ? entry : new Entry<>(entry.node(), entry.adjacency(), visible);
        });
        return changed == nodes ? this : new GraphSnapshot<>(id, changed);
    }

    public static <N extends NetworkNode> List<GraphSnapshot<N>> filterRecords(
            List<GraphSnapshot<N>> snapshots, UnaryOperator<Map<RecordType<?>, Object>> filter) {
        return filter == null ? snapshots : mapChanged(snapshots, snapshot -> snapshot.filterRecords(filter));
    }

    /** Preserve unchanged instances so recipients can share the public encoding. */
    private static <T> List<T> mapChanged(List<T> values, UnaryOperator<T> transform) {
        List<T> result = values;
        for (int i = 0; i < values.size(); i++) {
            T value = values.get(i);
            T changed = transform.apply(value);
            if (changed == value) continue;
            if (result == values) result = new ArrayList<>(values);
            result.set(i, changed);
        }
        return result;
    }

    public static Map<RecordType<?>, Object> addRecord(
            Map<RecordType<?>, Object> row, RecordType<?> type, Object value) {
        if (row.isEmpty()) return Map.of(type, value);
        if (row.size() == 1) row = new LinkedHashMap<>(row);
        row.put(type, value);
        return row;
    }

    /** Values must be immutable. The snapshot stores adjacency separately. */
    public record Entry<N extends NetworkNode>(N node, long[] connections, Map<RecordType<?>, Object> records) {
        public Entry {
            connections = connections.clone();
            records = Map.copyOf(records);
        }

        @Override
        public long[] connections() { return connections.clone(); }

        public int connectionCount() { return connections.length; }

        public long connectionAt(int index) { return connections[index]; }

        long[] adjacency() { return connections; }
    }
}
