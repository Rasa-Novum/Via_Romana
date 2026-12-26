package net.rasanovum.nexus;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** A null replacement deletes the record. */
public record RecordUpdate<T>(RecordType<T> type, Map<Long, T> values) {
    public RecordUpdate {
        Objects.requireNonNull(type);
        values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }
}
