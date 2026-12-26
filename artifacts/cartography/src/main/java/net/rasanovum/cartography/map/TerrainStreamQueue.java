package net.rasanovum.cartography.map;

import java.util.*;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Function;
import net.rasanovum.cartography.map.terrain.TerrainSection;

public final class TerrainStreamQueue {
    public record Source(int section, int x, int z, long revision) {}

    /** Keep the byte reservation until delivery or cancellation. */
    public static final class Section implements AutoCloseable {
        private final Source source;
        private final byte[] bytes;
        private Budget budget;

        private Section(Source source, byte[] bytes, Budget budget) {
            this.source = source;
            this.bytes = bytes;
            this.budget = budget;
        }

        public Source source() {
            return source;
        }

        public byte[] bytes() {
            return bytes;
        }

        @Override
        public synchronized void close() {
            if (budget != null) {
                budget.release(bytes.length);
                budget = null;
            }
        }
    }

    public static final int MAX_SECTION = TerrainSection.MAX_BYTES;
    private static final int LIMIT = 2 * 1024 * 1024;

    /** Read-ahead and in-flight data share a budget independent of the per-tick send limit. */
    public static final class Budget {
        private final int limit;
        private int bytes;

        public Budget(int limit) {
            this.limit = limit;
        }

        private synchronized boolean reserve(int amount) {
            if (amount > limit - bytes) {
                return false;
            }
            bytes += amount;
            return true;
        }

        private synchronized void release(int amount) {
            bytes -= amount;
        }

        public synchronized int bytes() {
            return bytes;
        }
    }

    private Iterator<Source> sources;
    private final Function<Source, byte[]> reader;
    private final Executor executor;
    private final Budget budget;
    private final ArrayDeque<Section> ready = new ArrayDeque<>();
    private int queuedBytes;
    private boolean running;
    private boolean cancelled;
    public volatile Throwable error;

    public TerrainStreamQueue(Iterable<Source> sources, Function<Source, byte[]> reader,
                              Executor executor, Budget budget) {
        this.sources = sources.iterator();
        this.reader = reader;
        this.executor = executor;
        this.budget = budget;
    }

    public synchronized void fill() {
        if (running || cancelled || sources == null) return;
        if (!reserveRead()) return;
        running = true;
        try {
            executor.execute(this::produce);
        } catch (RuntimeException failure) {
            running = false;
            budget.release(MAX_SECTION);
            if (!(failure instanceof RejectedExecutionException)) {
                error = failure;
                sources = null;
            }
        }
    }

    private boolean reserveRead() {
        return queuedBytes + MAX_SECTION <= LIMIT && budget.reserve(MAX_SECTION);
    }

    private void produce() {
        int reserved = MAX_SECTION;
        try {
            while (true) {
                Source source;
                synchronized (this) {
                    if (cancelled || !sources.hasNext()) {
                        sources = null;
                        return;
                    }
                    source = sources.next();
                }
                byte[] data;
                try {
                    data = reader.apply(source);
                    if (data == null) continue;
                    if (data.length < 1 || data.length > MAX_SECTION) {
                        throw new IllegalArgumentException("Invalid compressed terrain section");
                    }
                } catch (RuntimeException failure) {
                    // Keep the reservation for the next read and drain healthy siblings.
                    if (error == null) error = failure;
                    continue;
                }
                synchronized (this) {
                    if (cancelled) return;
                    ready.add(new Section(source, data, budget));
                    queuedBytes += data.length;
                    budget.release(reserved - data.length);
                    reserved = 0;
                    if (!sources.hasNext()) {
                        sources = null;
                        return;
                    }
                    if (!reserveRead()) return;
                    reserved = MAX_SECTION;
                }
            }
        } catch (Throwable failure) {
            synchronized (this) {
                sources = null;
                error = failure;
            }
        } finally {
            synchronized (this) {
                budget.release(reserved);
                running = false;
            }
        }
    }

    public synchronized Section poll() {
        Section section = ready.poll();
        if (section != null) queuedBytes -= section.bytes.length;
        return section;
    }

    public synchronized boolean complete() {
        return cancelled || sources == null && !running && ready.isEmpty();
    }

    public synchronized void cancel() {
        cancelled = true;
        sources = null;
        ready.forEach(Section::close);
        ready.clear();
        queuedBytes = 0;
    }
}
