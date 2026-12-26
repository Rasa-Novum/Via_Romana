package net.rasanovum.nexus;

import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

public final class NetworkDefinition<N extends NetworkNode> {
    private final String id;
    private final Predicate<N> traversable;
    private final Map<String, Registration<N>> records = new ConcurrentHashMap<>();

    private record Registration<N>(RecordType<?> type, Predicate<N> supports) {}

    public NetworkDefinition(String id, Predicate<N> traversable) {
        this.id = Objects.requireNonNull(id);
        this.traversable = Objects.requireNonNull(traversable);
    }

    public synchronized <T> RecordType<T> register(RecordType<T> type, Predicate<N> supports) {
        Objects.requireNonNull(supports);
        if (records.putIfAbsent(type.id(), new Registration<>(type, supports)) != null) {
            throw new IllegalArgumentException("Duplicate record: " + type.id());
        }
        return type;
    }

    public String id() { return id; }

    public boolean traversable(N node) { return traversable.test(node); }

    public Collection<RecordType<?>> records() { return records.values().stream().map(Registration::type).toList(); }

    /** Unknown columns must be consumed to keep the next record aligned. */
    public RecordType<?> record(String id) {
        Registration<N> registration = records.get(id);
        return registration == null ? null : registration.type();
    }

    public boolean supports(N node, RecordType<?> type) {
        Registration<N> registration = records.get(type.id());
        return registration != null && registration.type() == type && registration.supports().test(node);
    }
}
