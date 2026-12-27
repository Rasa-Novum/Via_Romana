package net.rasanovum.cartography.map.storage;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.rasanovum.cartography.Cartography;
import net.rasanovum.cartography.map.MapCoverage;
import net.rasanovum.cartography.map.MapRegionVersion;
import net.rasanovum.cartography.util.PerformanceEvent;

/** The server thread schedules work. Each worker sees only its assigned batch. */
public final class ServerMapManager {
    public static final int DISK_BATCH = 512;
    public static final int SAVE_BATCH = 8;
    private static final int PUBLICATION_TICKS = 4;
    private static final int MAX_RETRIES = 2;
    public static final int CAPTURE_CHUNKS = 1024;
    public static final long CAPTURE_NANOS = 4_000_000L;

    public interface ChunkSource {
        byte[][] coarseBatch(int regionX, int regionZ, BitSet chunks);

        byte[] captureLive(int chunkX, int chunkZ);

        List<DiskChunk> read(int regionX, int regionZ, BitSet chunks) throws IOException;
    }

    /** Resolve level-dependent colours on the server thread after disk parsing. */
    public record DiskChunk(int index, Supplier<byte[]> capture) {}

    public static final class Request {
        public final BitSet coarse = new BitSet(1024);
        public final BitSet detail = new BitSet(1024);
        public final BitSet refresh = new BitSet(1024);
        public boolean regenerateCoarse;
        public long due;
        private boolean awaited;
        private int retries;

        private Request merge(Request other) {
            coarse.or(other.coarse);
            detail.or(other.detail);
            refresh.or(other.refresh);
            regenerateCoarse |= other.regenerateCoarse;
            awaited |= other.awaited;
            due = Math.min(due, other.due);
            retries = Math.max(retries, other.retries);
            return this;
        }

        private boolean hasDetail() {
            return !detail.isEmpty() || !refresh.isEmpty();
        }

        private boolean isEmpty() {
            return coarse.isEmpty() && !hasDetail();
        }

        private void filterCoarse(BitSet chunks, BitSet prepared) {
            if (!regenerateCoarse) chunks.andNot(prepared);
        }

        private void filterPrepared(BitSet generated, BitSet charted) {
            filterCoarse(coarse, generated);
            detail.andNot(charted);
        }
    }

    private static final class Job {
        final long key;
        final int x;
        final int z;
        final Request request;
        final BitSet remaining;
        final BitSet disk = new BitSet(1024);
        final ArrayDeque<DiskChunk> captures = new ArrayDeque<>();
        volatile MapRegion region;
        int coarseChunks;
        long coarseNanos;
        int detailChunks;
        long detailNanos;
        long loadNanos;
        long readNanos;
        boolean loadFailed;

        Job(long key, Request request) {
            this.key = key;
            this.x = (int) key;
            this.z = (int) (key >> 32);
            this.request = request;
            remaining = (BitSet) request.detail.clone();
            remaining.or(request.refresh);
        }
    }

    private final TerrainServerStore store;
    private final Executor worker;
    private final Executor owner;
    private final Semaphore slots;
    private final ChunkSource source;
    private final Consumer<Throwable> errors;
    private final Map<Long, MapRegion.Index> regions = new HashMap<>();
    private final Set<Long> damaged = new HashSet<>();
    private final Map<Long, MapRegionVersion> published = new HashMap<>();
    private final LinkedHashMap<Long, Request> pending = new LinkedHashMap<>();
    // Count the active capture against the same batch limit as queued rasters.
    private final LinkedHashMap<Long, Job> batch = new LinkedHashMap<>();
    private long batchAt;
    private CompletableFuture<Void> work;
    private Map<Long, MapRegion.Index> loadedIndex;
    private UUID loadedWorld;
    private TerrainServerStore.SaveTiming saveTiming;
    private CompletableFuture<Void> closing;
    private CompletableFuture<Void> completion = new CompletableFuture<>();
    private Job active;
    private boolean changed;
    private long publicationRevision;
    private long retryAt;
    private int openFailures;
    private int saveRetries;
    private long tick;
    private UUID world;
    private long captureThisTick;
    private int chunksThisTick;
    private long announcedAt;
    private final Set<Long> batchRegions = new HashSet<>();
    private long batchStarted;
    private int batchCoarseChunks;
    private long batchCoarseNanos;
    private int batchDetailChunks;
    private long batchDetailNanos;
    private long batchLoadNanos;
    private long batchReadNanos;
    private long batchSaveNanos;
    private long batchCommitNanos;
    private long batchSyncNanos;
    private int batchCommits;

    public ServerMapManager(
            TerrainServerStore store,
            Executor worker,
            Executor owner,
            Semaphore slots,
            ChunkSource source,
            Consumer<Throwable> errors) {
        this.store = store;
        this.worker = worker;
        this.owner = owner;
        this.slots = slots;
        this.source = source;
        this.errors = errors;
    }

    public TerrainServerStore terrainStore() {
        return store;
    }

    public UUID world() {
        return world;
    }

    public long publicationRevision() {
        return publicationRevision;
    }

    public boolean hasWorldChunk(int chunkX, int chunkZ) {
        long key = MapRegionVersion.key(chunkX >> 5, chunkZ >> 5);
        MapRegion.Index region = regions.get(key);
        Job job = batch.get(key);
        int index = MapRegion.index(chunkX, chunkZ);
        return region != null && region.charted().get(index)
                || job != null && job.region != null && job.region.hasWorldChunk(index);
    }

    /** Reject the entire union before queuing any of its regions. */
    public CompletableFuture<Void> request(Map<Long, Request> additions) {
        if (closing != null) {
            return CompletableFuture.failedFuture(new CancellationException("Map preparation is closed"));
        }
        boolean expandsCoverage = additions.keySet().stream().anyMatch(key -> !regions.containsKey(key)
                && !damaged.contains(key) && !pending.containsKey(key) && !batch.containsKey(key));
        if (expandsCoverage) {
            Set<Long> union = new HashSet<>(regions.keySet());
            union.addAll(damaged);
            union.addAll(pending.keySet());
            union.addAll(batch.keySet());
            union.addAll(additions.keySet());
            if (union.size() > MapCoverage.MAX_REGIONS) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("Map sources exceed the region budget"));
            }
        }
        for (var entry : additions.entrySet()) {
            long key = entry.getKey();
            if (damaged.contains(key)) {
                return CompletableFuture.failedFuture(new IOException("Damaged authoritative map source at " + key));
            }
        }
        if (completion.isDone()) {
            completion = new CompletableFuture<>();
        }
        additions.forEach((key, addition) -> {
            Request request = new Request();
            request.due = addition.due;
            request.awaited = true;
            request.merge(addition);
            Job job = batch.get(key);
            MapRegion.Index region = job == null || job == active ? regions.get(key) : job.region.index();
            filterPrepared(request, region);
            if (job != null) {
                request.filterPrepared(job.request.coarse, job.request.detail);
            }
            if (!request.isEmpty() || !published.containsKey(key) && !batch.containsKey(key)) {
                pending.merge(key, request, Request::merge);
            }
        });
        return completion.copy(); // Cancelling this copy leaves other callers' preparation running.
    }

    public void refresh(int chunkX, int chunkZ, long due) {
        if (closing != null || !hasWorldChunk(chunkX, chunkZ)) return;
        long key = MapRegionVersion.key(chunkX >> 5, chunkZ >> 5);
        Request request = pending.computeIfAbsent(key, ignored -> {
            Request added = new Request();
            added.due = due;
            return added;
        });
        request.due = Math.min(request.due, due);
        request.refresh.set(MapRegion.index(chunkX, chunkZ));
    }

    public CompletableFuture<Void> regenerateBiomeChunks() {
        return request(Map.of()).thenComposeAsync(unused -> {
            Map<Long, Request> requests = new LinkedHashMap<>();
            regions.forEach((key, index) -> {
                if (index.generated().isEmpty()) return;
                Request request = new Request();
                request.coarse.or(index.generated());
                request.regenerateCoarse = true;
                requests.put(key, request);
            });
            return request(requests);
        }, owner);
    }

    public int pendingRegions() {
        return pending.size() + (int) batch.keySet().stream().filter(key -> !pending.containsKey(key)).count();
    }

    /** Publication may cover only the chunks requested by a smaller map. */
    public boolean isFullyPrepared(int regionX, int regionZ) {
        long key = MapRegionVersion.key(regionX, regionZ);
        MapRegionVersion version = published.get(key);
        return version != null && version.complete();
    }

    /** Revision zero is valid and must remain distinct from missing authorization. */
    public Map<Long, MapRegionVersion> allManifest() {
        return new LinkedHashMap<>(published);
    }

    public static long distanceSquared(long key, int regionX, int regionZ) {
        long dx = (long) (int) key - regionX;
        long dz = (long) (int) (key >> 32) - regionZ;
        return dx * dx + dz * dz;
    }

    private Map.Entry<Long, Request> pickNext(long tick) {
        Map.Entry<Long, Request> next = null;
        for (var candidate : pending.entrySet()) {
            Request request = candidate.getValue();
            if (request.due > tick || damaged.contains(candidate.getKey())) {
                continue;
            }
            if (!request.coarse.isEmpty()) return candidate;
            if (next == null) next = candidate;
        }
        return next;
    }

    public void tick(long tick) {
        if (this.tick != tick) {
            captureThisTick = 0;
            chunksThisTick = 0;
        }
        this.tick = tick;
        if (changed && tick - announcedAt >= PUBLICATION_TICKS) {
            publicationRevision++;
            changed = false;
            announcedAt = tick;
        }
        advance();
    }

    private void advance() {
        if (closing != null || tick < retryAt) return;
        if (work != null) {
            if (!work.isDone()) return;
            try {
                work.join();
            } catch (RuntimeException error) {
                fail(error);
                return;
            } finally {
                work = null;
            }
        }
        if (world == null) {
            if (loadedIndex == null) {
                submit(() -> {
                    loadedIndex = store.loadIndex(MapCoverage.MAX_REGIONS);
                    loadedWorld = store.worldIdentity();
                });
                return;
            }
            initialize();
        }
        if (saveTiming != null) {
            saveRetries = 0;
            batch.values().forEach(this::publish);
            batch.clear();
            batchSaveNanos += saveTiming.totalNanos();
            batchCommitNanos += saveTiming.commitNanos();
            batchSyncNanos += saveTiming.syncNanos();
            batchCommits += saveTiming.commits();
            saveTiming = null;
        }
        if (active != null && !advanceActive(active)) return;
        scheduleNext();
    }

    /** Release the job slot before scheduling its successor. */
    private boolean advanceActive(Job job) {
        if (job.region == null) {
            if (!submit(() -> load(job))) {
                pending.merge(job.key, job.request, Request::merge);
                batch.remove(job.key);
                endActive();
            }
            return false;
        }
        try {
            if (job.disk.isEmpty() && (!job.remaining.isEmpty() || !job.captures.isEmpty())) capture(job);
            if (!job.disk.isEmpty()) {
                submit(() -> {
                    long started = System.nanoTime();
                    job.captures.addAll(source.read(job.x, job.z, job.disk));
                    job.readNanos += System.nanoTime() - started;
                    job.disk.clear();
                });
                return false;
            }
            if (!job.remaining.isEmpty() || !job.captures.isEmpty()) return false;
            endActive();
            return true;
        } catch (RuntimeException error) {
            fail(error);
            return false;
        }
    }

    private void scheduleNext() {
        var next = pickNext(tick);
        if (shouldFlush(next)) {
            flushBatch();
            return;
        }
        if (next != null) {
            if (!slots.tryAcquire()) {
                if (!batch.isEmpty()) flushBatch();
                return;
            }
            Request request = next.getValue();
            if (!request.coarse.isEmpty() && request.hasDetail()) {
                Request coarse = new Request();
                coarse.coarse.or(request.coarse);
                coarse.regenerateCoarse = request.regenerateCoarse;
                coarse.awaited = request.awaited;
                request.coarse.clear();
                active = new Job(next.getKey(), coarse);
            } else {
                active = new Job(next.getKey(), request);
                pending.remove(next.getKey());
            }
            if (batch.isEmpty()) batchAt = tick;
            batch.put(active.key, active);
            if (batchStarted == 0) batchStarted = System.nanoTime();
            advance();
        } else {
            if (changed) {
                publicationRevision++;
                changed = false;
            }
            if (pending.values().stream().noneMatch(r -> r.awaited)) {
                if (batchStarted != 0) finishBatch();
                completion.complete(null);
            }
        }
    }

    private static void filterPrepared(Request request, MapRegion.Index region) {
        if (region == null) return;
        request.filterPrepared(region.generated(), region.charted());
    }

    private void initialize() {
        Set<Long> union = new HashSet<>(loadedIndex.keySet());
        union.addAll(pending.keySet());
        if (union.size() > MapCoverage.MAX_REGIONS) {
            // Requests accepted before the index loaded may already have stored coverage.
            pending.clear();
            completion.completeExceptionally(new IOException("Stored and requested maps exceed the region budget"));
        }
        openFailures = 0;
        world = loadedWorld;
        regions.putAll(loadedIndex);
        loadedIndex = null;
        regions.forEach((key, index) -> {
            Request request = pending.get(key);
            if (request != null) {
                filterPrepared(request, index);
                if (request.isEmpty()) pending.remove(key);
            }
            published.put(key, index.version((int) (long) key, (int) (key >> 32)));
        });
        publicationRevision++;
    }

    private void load(Job job) throws IOException {
        long started = System.nanoTime();
        MapRegion region;
        try {
            region = store.readOrCreate(job.x, job.z);
        } catch (IOException error) {
            job.loadFailed = true;
            throw error;
        }
        job.loadNanos = System.nanoTime() - started;
        started = System.nanoTime();
        MapRegion.Index prepared = region.index();
        BitSet missing = (BitSet) job.request.coarse.clone();
        job.request.filterCoarse(missing, prepared.generated());
        if (!missing.isEmpty()) {
            byte[][] samples = source.coarseBatch(job.x, job.z, missing);
            for (int index = missing.nextSetBit(0); index >= 0; index = missing.nextSetBit(index + 1)) {
                region.setBiomeChunk(job.x * 32 + (index & 31), job.z * 32 + (index >> 5),
                        samples[index], job.request.regenerateCoarse);
                if (samples[index] != null) job.coarseChunks++;
            }
        }
        job.coarseNanos = System.nanoTime() - started;
        job.remaining.andNot(prepared.charted());
        job.remaining.or(job.request.refresh);
        job.region = region;
    }

    private void capture(Job job) {
        try (PerformanceEvent event = PerformanceEvent.start("map.capture")) {
            long started = System.nanoTime();
            int attempts = 0;
            while (chunksThisTick + attempts < CAPTURE_CHUNKS
                    && captureThisTick + System.nanoTime() - started < CAPTURE_NANOS) {
                DiskChunk disk = job.captures.poll();
                int index = disk == null ? job.remaining.nextSetBit(0) : disk.index();
                if (index < 0) break;
                if (disk == null) job.remaining.clear(index);
                attempts++;
                int x = job.x * 32 + (index & 31);
                int z = job.z * 32 + (index >> 5);
                long captureStarted = System.nanoTime();
                byte[] pixels = source.captureLive(x, z);
                if (pixels == null && disk == null) {
                    job.disk.set(index);
                    if (job.disk.cardinality() == DISK_BATCH) break;
                    continue;
                }
                if (pixels == null) pixels = disk.capture().get();
                if (pixels != null) {
                    job.region.setWorldChunk(x, z, pixels);
                    job.detailChunks++;
                    job.detailNanos += System.nanoTime() - captureStarted;
                }
            }
            long elapsed = System.nanoTime() - started;
            chunksThisTick += attempts;
            captureThisTick += elapsed;
        }
    }

    private boolean shouldFlush(Map.Entry<Long, Request> next) {
        if (batch.isEmpty()) return false;
        if (batch.size() >= SAVE_BATCH || next == null || batch.containsKey(next.getKey())
                || tick - batchAt >= PUBLICATION_TICKS) return true;
        // Publish the coarse map while detailed terrain is still pending.
        return batch.values().iterator().next().request.coarse.isEmpty() != next.getValue().coarse.isEmpty();
    }

    private void flushBatch() {
        List<MapRegion> sources = batch.values().stream().map(job -> job.region).toList();
        submit(() -> saveTiming = store.saveSources(sources));
    }

    private void finishBatch() {
        if (batchCoarseChunks > 0 || batchDetailChunks > 0) {
            Cartography.LOGGER.debug(
                    "Map preparation complete: {} regions ({} biome chunks in {} ms, {} world chunks in {} ms, disk read {} ms, save {} ms, {} ms total). Save breakdown: encode/write/lock {} ms, commit {} ms, sync {} ms; source load {} ms; {} durable commits.",
                    batchRegions.size(), batchCoarseChunks, TimeUnit.NANOSECONDS.toMillis(batchCoarseNanos),
                    batchDetailChunks, TimeUnit.NANOSECONDS.toMillis(batchDetailNanos),
                    TimeUnit.NANOSECONDS.toMillis(batchReadNanos), TimeUnit.NANOSECONDS.toMillis(batchSaveNanos),
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - batchStarted),
                    TimeUnit.NANOSECONDS.toMillis(batchSaveNanos - batchCommitNanos - batchSyncNanos),
                    TimeUnit.NANOSECONDS.toMillis(batchCommitNanos), TimeUnit.NANOSECONDS.toMillis(batchSyncNanos),
                    TimeUnit.NANOSECONDS.toMillis(batchLoadNanos), batchCommits);
        }
        batchRegions.clear();
        batchStarted = 0;
        batchCoarseChunks = 0;
        batchCoarseNanos = 0;
        batchDetailChunks = 0;
        batchDetailNanos = 0;
        batchLoadNanos = 0;
        batchReadNanos = 0;
        batchSaveNanos = 0;
        batchCommitNanos = 0;
        batchSyncNanos = 0;
        batchCommits = 0;
    }

    private void publish(Job job) {
        MapRegion.Index index = job.region.index();
        regions.put(job.key, index);
        MapRegionVersion version = index.version(job.x, job.z);
        if (!version.equals(published.get(job.key))) {
            published.put(job.key, version);
            changed = true;
        }
        batchRegions.add(job.key);
        batchCoarseChunks += job.coarseChunks;
        batchCoarseNanos += job.coarseChunks == 0 ? 0 : job.coarseNanos;
        batchDetailChunks += job.detailChunks;
        batchDetailNanos += job.detailNanos;
        batchLoadNanos += job.loadNanos;
        batchReadNanos += job.readNanos;
    }

    private void fail(RuntimeException error) {
        if (active != null) {
            Job job = batch.remove(active.key);
            endActive();
            if (job.loadFailed) {
                damaged.add(job.key);
                pending.remove(job.key);
                published.remove(job.key);
                publicationRevision++;
            } else if (job.request.retries++ < MAX_RETRIES) {
                job.request.due = tick + 100;
                pending.merge(job.key, job.request, Request::merge);
                return;
            }
        } else {
            retryAt = tick + (world == null ? 100L << Math.min(6, openFailures++) : 100L);
            if (!batch.isEmpty() && saveRetries++ < MAX_RETRIES) return;
            saveRetries = 0;
            batch.clear();
            loadedIndex = null;
        }
        completion.completeExceptionally(error);
        errors.accept(error);
    }

    private void endActive() {
        if (active != null) slots.release();
        active = null;
    }

    private interface Task {
        void run() throws IOException;
    }

    private boolean submit(Task task) {
        try {
            work = CompletableFuture.runAsync(() -> {
                try (PerformanceEvent event = PerformanceEvent.start("map.region preparation")) {
                    task.run();
                } catch (IOException error) {
                    throw new CompletionException(error);
                }
            }, worker);
            work.whenComplete((unused, error) -> owner.execute(this::advance));
            return true;
        } catch (RejectedExecutionException full) {
            return false;
        }
    }

    /** Shutdown cannot depend on a callback to the waiting server thread. */
    public CompletableFuture<Void> close(boolean save, Executor finalizer) {
        if (closing != null) return closing;
        closing = new CompletableFuture<>();
        publicationRevision++;
        completion.cancel(false);
        pending.clear();
        published.clear();
        List<Job> accepted = List.copyOf(batch.values());
        batch.clear();
        boolean heldSlot = active != null;
        active = null;
        if (!save) store.close();
        CompletableFuture<Void> drained = work == null
                ? CompletableFuture.completedFuture(null) : work.handle((unused, error) -> null);
        drained = drained.thenRun(() -> {
            if (heldSlot) slots.release();
        });
        if (!save || accepted.isEmpty()) {
            drained.thenRun(store::close).whenComplete(this::finishClose);
        } else {
            CompletableFuture<Void> settled = drained;
            try {
                CompletableFuture.runAsync(() -> {
                    try {
                        settled.join();
                        if (saveTiming == null) {
                            var sources = accepted.stream().map(job -> job.region).filter(Objects::nonNull).toList();
                            if (!sources.isEmpty()) store.saveSources(sources);
                        }
                    } catch (IOException error) {
                        throw new CompletionException(error);
                    } finally {
                        store.close();
                    }
                }, finalizer).whenComplete(this::finishClose);
            } catch (RuntimeException error) {
                settled.thenRun(store::close).whenComplete((unused, failure) -> finishClose(null, error));
            }
        }
        return closing;
    }

    private void finishClose(Void unused, Throwable error) {
        if (error == null) closing.complete(null);
        else closing.completeExceptionally(error);
    }
}
