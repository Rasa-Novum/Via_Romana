package net.rasanovum.nexus;

import java.util.*;
import java.util.function.ToLongFunction;

/** Keep the proposal visible until its acknowledgement arrives. */
public final class EditSession<S> {
    private final ToLongFunction<S> position;
    private final List<S> samples = new ArrayList<>();
    private final RecordStore records = new RecordStore();
    private UUID pending;

    public EditSession(ToLongFunction<S> position) {
        this.position = position;
    }

    public List<S> samples() { return Collections.unmodifiableList(samples); }

    public RecordStore records() { return records; }

    public boolean active() { return pending == null && !samples.isEmpty(); }

    public boolean pending() { return pending != null; }

    public void add(S sample) {
        requireNotPending();
        samples.add(sample);
    }

    public Optional<S> nearest(long origin, double radius) {
        if (!NearestCandidate.validRadius(radius)) return Optional.empty();
        NearestCandidate<S> query = new NearestCandidate<>(origin, radius, position, sample -> true, (next, previous) -> true);
        samples.forEach(query::test);
        return query.result();
    }

    public <T> void setRecord(long node, RecordType<T> type, T value) {
        requireNotPending();
        records.set(node, type, value);
    }

    public void submitted(UUID request) {
        requireNotPending();
        pending = Objects.requireNonNull(request);
    }

    private void requireNotPending() {
        if (pending != null) throw new IllegalStateException("The edit is awaiting acknowledgement");
    }

    public void acknowledge(UUID request, boolean accepted) {
        if (pending == null || !pending.equals(request)) return;
        if (accepted) clear();
        else pending = null;
    }

    public void clear() {
        samples.clear();
        records.clear();
        pending = null;
    }
}
