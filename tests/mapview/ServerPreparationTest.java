import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import net.rasanovum.cartography.Cartography;
import net.rasanovum.cartography.map.MapCoverage;
import net.rasanovum.cartography.map.MapRegionVersion;
import net.rasanovum.cartography.map.TerrainSampleCodec;
import net.rasanovum.cartography.map.storage.*;

/** Production preparation loop with controlled worker/world boundaries and real persistence. */
public final class ServerPreparationTest {
    private static final long KEY = MapRegionVersion.key(0, 0);

    private static final class Worker implements Executor {
        final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
        boolean running;
        int reject;

        public void execute(Runnable task) {
            if (reject-- > 0) throw new RejectedExecutionException();
            tasks.add(task);
        }

        void next() {
            Runnable task = tasks.poll();
            if (task == null) return;
            running = true;
            try {
                task.run();
            } finally {
                running = false;
            }
        }
    }

    private static final class Sources implements ServerMapManager.ChunkSource {
        final Worker worker;
        int biomeChunks;
        int worldChunks;
        int disk;
        byte colour = 40;
        short coarseBiome;
        boolean live = true;
        boolean failRead;

        Sources(Worker worker) {
            this.worker = worker;
        }

        public byte[][] coarseBatch(int x, int z, BitSet chunks) {
            assert worker.running : "Detached biome sampling escaped the worker";
            byte[][] results = new byte[MapRegion.CHUNKS][];
            for (int index = chunks.nextSetBit(0); index >= 0; index = chunks.nextSetBit(index + 1)) {
                biomeChunks++;
                results[index] = new byte[256];
                Arrays.fill(results[index], (byte) coarseBiome);
            }
            return results;
        }

        public byte[] captureLive(int x, int z) {
            assert !worker.running : "Live capture escaped the owning thread";
            if (!live) return null;
            worldChunks++;
            byte[] result = new byte[TerrainSampleCodec.CHUNK_BYTES];
            Arrays.fill(result, 0, TerrainSampleCodec.CHUNK_COLOR_BYTES, colour);
            return result;
        }

        public List<ServerMapManager.DiskChunk> read(int x, int z, BitSet chunks) throws IOException {
            assert worker.running : "Disk I/O escaped the worker";
            assert chunks.cardinality() <= ServerMapManager.DISK_BATCH;
            if (failRead && x == 0) throw new IOException("Corrupt region");
            List<ServerMapManager.DiskChunk> captures = new ArrayList<>();
            for (int index = chunks.nextSetBit(0); index >= 0; index = chunks.nextSetBit(index + 1)) {
                disk++;
                captures.add(new ServerMapManager.DiskChunk(index, () -> {
                    assert !worker.running : "Disk map-colour lookup escaped the owning thread";
                    worldChunks++;
                    return new byte[TerrainSampleCodec.CHUNK_BYTES];
                }));
            }
            return captures;
        }
    }

    private static final class Harness {
        final Path directory;
        final Worker worker = new Worker();
        final Sources source = new Sources(worker);
        final ArrayDeque<Runnable> callbacks = new ArrayDeque<>();
        final Semaphore slots = new Semaphore(2);
        final List<Throwable> errors = new ArrayList<>();
        final TerrainServerStore store;
        final ServerMapManager manager;
        long tick;

        Harness() throws IOException {
            this(Files.createTempDirectory(Path.of("."), "prepare-"));
        }

        Harness(Path directory) {
            this.directory = directory;
            store = new TerrainServerStore(directory);
            manager = new ServerMapManager(store, worker, callbacks::add, slots, source, errors::add);
        }

        void step() {
            manager.tick(++tick);
            worker.next();
            while (!callbacks.isEmpty()) callbacks.remove().run();
        }

        void until(BooleanSupplier ready) {
            for (int i = 0; !ready.getAsBoolean() && i < 20000; i++) step();
            assert ready.getAsBoolean() : "Preparation failed to make progress: " + errors;
        }

        void captureUntil(int count) {
            for (int i = 0; source.worldChunks < count && i < 1000; i++) {
                manager.tick(++tick);
                if (source.worldChunks >= count) break;
                worker.next();
                while (!callbacks.isEmpty()) callbacks.remove().run();
            }
            assert source.worldChunks >= count;
        }

        void finish(CompletableFuture<Void> completion) {
            until(completion::isDone);
            completion.join();
            step();
            assert errors.isEmpty() : errors;
        }

        MapRegionVersion version() {
            return manager.allManifest().get(KEY);
        }
    }

    public static void main(String[] args) throws Exception {
        coverage();
        coalescing();
        deferredRefresh();
        backgroundRefreshDoesNotDelayCompletion();
        biomeRefresh();
        partialSourceCompletion();
        wipedMapRebuild();
        diskCapture();
        diskBackpressure();
        failedRegionRead();
        cancellation();
        closeWaitsForInFlightSave();
        runningCancellation();
        workerProgress();
        coarseBeforeDetail();
        warmStartup();
        insertionOrder();
        batchOrder();
        batchedDurability();
        stagedShutdown();
        identityLifecycle();
        diskThroughput();
        batchSummary();
        System.out.println(
                "ServerPreparationTest passed: union admission, coalescing, capture boundaries, cancellation, durable shutdown, derivative repair");
    }

    private static ServerMapManager.Request request(int chunks) {
        var request = new ServerMapManager.Request();
        request.coarse.set(0, chunks);
        request.detail.set(0, chunks);
        return request;
    }

    private static void partialSourceCompletion() throws Exception {
        Harness original = new Harness();
        var partial = new ServerMapManager.Request();
        partial.coarse.set(0, 100);
        original.finish(original.manager.request(Map.of(KEY, partial)));
        assert original.manager.allManifest().containsKey(KEY);
        assert !original.manager.isFullyPrepared(0, 0);
        original.manager.close(false, original.worker);

        Harness reopened = new Harness(original.directory);
        var full = new ServerMapManager.Request();
        full.coarse.set(0, MapRegion.CHUNKS);
        reopened.finish(reopened.manager.request(Map.of(KEY, full)));
        assert reopened.manager.isFullyPrepared(0, 0);
        assert reopened.source.biomeChunks == MapRegion.CHUNKS - 100 : "Only missing chunks should be regenerated";
    }

    private static void wipedMapRebuild() throws Exception {
        Harness h = new Harness();
        h.finish(h.manager.request(Map.of(KEY, request(3))));
        long previousSource = h.version().source();
        h.manager.close(false, h.worker);
        h.store.wipe();
        Harness rebuilt = new Harness(h.directory);
        rebuilt.source.coarseBiome = 18;
        rebuilt.source.colour = 80;
        rebuilt.finish(rebuilt.manager.request(Map.of(KEY, request(1))));
        MapRegion region = rebuilt.store.readOrCreate(0, 0);
        assert region.index().generated().cardinality() == 1 : "Wipe retained obsolete biome coverage";
        assert region.index().charted().cardinality() == 1 : "Wipe retained obsolete world coverage";
        assert region.getWorldChunk(0, 0)[0] == 80;
        assert (region.getBiomeChunk(0, 0)[0] & 255) == 18;
        assert rebuilt.version().source() != previousSource : "Rebuild reused the old client revision";
    }

    private static void biomeRefresh() throws Exception {
        Harness h = new Harness();
        h.finish(h.manager.request(Map.of(KEY, request(2))));
        long terrain = h.version().terrain();
        long source = h.version().source();
        int captures = h.source.worldChunks;
        h.source.coarseBiome = 25;
        h.finish(h.manager.regenerateBiomeChunks());
        assert h.version().source() != source : "Biome regeneration was filtered out";
        assert h.version().terrain() == terrain && h.source.worldChunks == captures : "Biome refresh changed world";
        assert (h.store.readOrCreate(0, 0).getBiomeChunk(0, 0)[0] & 255) == 25;
        h.finish(h.manager.request(Map.of(KEY, request(2))));
        assert h.source.biomeChunks == 4 : "Ordinary preparation overwrote regenerated biome";

        h.manager.close(false, h.worker);
        Harness reopened = new Harness(h.directory);
        reopened.source.coarseBiome = 30;
        reopened.finish(reopened.manager.regenerateBiomeChunks());
        assert (reopened.store.readOrCreate(0, 0).getBiomeChunk(0, 0)[0] & 255) == 30
                : "Startup filtered out explicit biome regeneration";
        assert reopened.version().terrain() == terrain;
    }

    private static void batchSummary() throws Exception {
        var harness = new Harness();
        var summaries = Cartography.debugLogs;
        summaries.clear();

        var request = new ServerMapManager.Request();
        request.coarse.set(0, 2);
        request.detail.set(0);
        var outcome = harness.manager.request(Map.of(KEY, request));
        harness.until(() -> harness.source.worldChunks == 1);
        assert !outcome.isDone() && summaries.isEmpty() : "Summary must wait for the complete batch";
        harness.finish(outcome);
        assert summaries.size() == 1;
        Object[] summary = summaries.get(0);
        assert summary.length == 13;
        assert summary[0].equals(1) && summary[1].equals(2) && summary[3].equals(1)
                : "Coarse and detail phases on one region count as one region: " + Arrays.toString(summary);

        harness.finish(harness.manager.request(Map.of(KEY, request)));
        assert summaries.size() == 1 : "A fully cached request should be quiet";

        var next = new ServerMapManager.Request();
        next.coarse.set(0);
        harness.finish(harness.manager.request(Map.of(MapRegionVersion.key(1, 0), next)));
        assert summaries.size() == 2;
        Object[] nextSummary = summaries.get(1);
        assert nextSummary[0].equals(1) && nextSummary[1].equals(1) && nextSummary[3].equals(0)
                : "Next batch must start with fresh counters: " + Arrays.toString(nextSummary);
    }

    private static void coverage() throws Exception {
        // Uniform padding on a long thin scope expands its actual preparation area dramatically.
        var thin = MapCoverage.of(-13107, -13107, 144179, 13123);
        assert thin.chunks() > 8192 : "Padded admission counted the raw thin rectangle";
        var wholeRegion = new MapCoverage(-512, 0, -1, 511);
        assert MapCoverage.union(List.of(wholeRegion)).equals(Set.of(MapRegionVersion.key(-1, 0)));
        assert wholeRegion.chunks(-1, 0).cardinality() == MapRegion.CHUNKS;
        var partialRegion = new MapRegion(-1, 0);
        partialRegion.setBiomeChunk(-32, 0, raster(40, 40, 40, 40));
        assert !partialRegion.index().version(-1, 0).complete();
        for (int z = 0; z < 32; z++) {
            for (int x = -32; x < 0; x++) {
                partialRegion.setBiomeChunk(x, z, raster(40, 40, 40, 40));
            }
        }
        assert partialRegion.index().version(-1, 0).complete();
        var small = MapCoverage.of(-17, -17, 1040, 527);
        var union = MapCoverage.union(List.of(small, small));
        assert union.size() == small.regions() : "Overlapping coverage was double-counted";
        long chunks = 0;
        for (long key : union)
            chunks += small.chunks((int) key, (int) (key >> 32)).cardinality();
        assert chunks == small.chunks() : "Preparation chunks differ from the admitted definition";
        try {
            MapCoverage.union(List.of(new MapCoverage(0, 0, 512 * 400 - 1, 512 * 400 - 1)));
            throw new AssertionError("Oversized scope accepted");
        } catch (IllegalArgumentException expected) {
        }
        try {
            MapCoverage.union(List.of(
                    new MapCoverage(0, 0, 512 * 256 - 1, 512 * 128 - 1),
                    new MapCoverage(0, 512 * 128, 512 * 256 - 1, 512 * 257 - 1)));
            throw new AssertionError("Oversized scope union accepted");
        } catch (IllegalArgumentException expected) {
        }
        Harness h = new Harness();
        Map<Long, ServerMapManager.Request> oversized = new HashMap<>();
        var shared = request(1);
        for (int i = 0; i <= MapCoverage.MAX_REGIONS; i++) oversized.put((long) i, shared);
        assert h.manager.request(oversized).isCompletedExceptionally();
        h.finish(h.manager.request(Map.of(KEY, request(1))));
        assert h.source.biomeChunks == 1 && h.source.worldChunks == 1 : "Rejected request partially queued work";
    }

    private static void coalescing() throws Exception {
        Harness h = new Harness();
        h.worker.reject = 3;
        var first = h.manager.request(Map.of(KEY, request(4)));
        for (int i = 0; i < 20; i++) h.manager.request(Map.of(KEY, request(4)));
        var cancelledCaller = h.manager.request(Map.of(KEY, request(4)));
        cancelledCaller.cancel(false);
        h.finish(first);
        assert h.source.biomeChunks == 4 && h.source.worldChunks == 4 : "Overlapping requests rendered duplicate source chunks";
        long biomeRevision = h.version().source();
        h.finish(h.manager.request(Map.of(KEY, request(4))));
        assert h.source.biomeChunks == 4 && h.source.worldChunks == 4 : "Generated zero biome was treated as missing";

        var refresh = new ServerMapManager.Request();
        refresh.refresh.set(0);
        h.source.colour = 60;
        var next = h.manager.request(Map.of(KEY, refresh));
        int before = h.source.worldChunks;
        h.captureUntil(before + 1);
        var old = h.version();
        h.source.colour = 80;
        for (int i = 0; i < 20; i++) h.manager.request(Map.of(KEY, refresh));
        h.until(() -> h.version().terrain() != old.terrain());
        byte[] intermediate = h.store.readOrCreate(0, 0).getWorldChunk(0, 0);
        assert intermediate[0] == 60 : "Completed capture was withheld by a pending refresh";
        h.finish(next);
        assert h.source.worldChunks == before + 2 : "Running invalidations did not coalesce to one replacement";
        assert h.source.biomeChunks == 4 && h.version().source() == biomeRevision;
        assert h.version().terrain() != old.terrain();
        byte[] pixels = h.store.readOrCreate(0, 0).getWorldChunk(0, 0);
        assert pixels[0] == 80 : "Pending refresh did not replace the completed capture";
        assert h.slots.availablePermits() == 2;
    }

    private static void backgroundRefreshDoesNotDelayCompletion() throws Exception {
        Harness h = new Harness();
        h.finish(h.manager.request(Map.of(KEY, request(1))));
        var completion = h.manager.request(Map.of(KEY, request(2)));
        h.captureUntil(2);
        assert !completion.isDone() : "Explicit work completed before its save";
        long due = h.tick + 100;
        h.manager.refresh(0, 0, due);
        h.step();
        assert completion.isDone() : "A delayed dirty chunk blocked the explicit save";
        completion.join();
        assert h.store.readOrCreate(0, 0).hasWorldChunk(1);
        assert h.manager.pendingRegions() == 1;
        while (h.tick < due - 1) h.step();
        assert h.source.worldChunks == 2 : "Dirty chunk refreshed early";
        h.until(() -> h.manager.pendingRegions() == 0);
        assert h.source.worldChunks == 3 : "Dirty chunk was dropped";
        assert h.errors.isEmpty() : h.errors;
    }

    private static void deferredRefresh() throws Exception {
        Harness h = new Harness();
        h.finish(h.manager.request(Map.of(KEY, request(1))));
        assert h.manager.hasWorldChunk(0, 0);
        assert !h.manager.hasWorldChunk(1, 0);
        MapRegionVersion old = h.version();
        long publication = h.manager.publicationRevision();
        int before = h.source.worldChunks;
        h.source.colour = 60;
        var refresh = new ServerMapManager.Request();
        refresh.refresh.set(0);
        refresh.due = h.tick + 20;
        var completion = h.manager.request(Map.of(KEY, refresh));
        while (h.tick < refresh.due - 1) {
            var repeated = new ServerMapManager.Request();
            repeated.refresh.set(0);
            repeated.due = h.tick + 20;
            h.manager.request(Map.of(KEY, repeated));
            h.step();
            assert h.source.worldChunks == before : "Deferred block refresh captured before its deadline";
            assert h.version().equals(old) : "Deferred refresh changed the published manifest early";
        }
        h.finish(completion);
        assert h.source.worldChunks == before + 1 : "Repeated block updates did not coalesce";
        assert h.manager.publicationRevision() > publication : "Changed pixels did not trigger a manifest publication";
        assert h.version().terrain() != old.terrain();
        byte[] pixels = h.store.readOrCreate(0, 0).getWorldChunk(0, 0);
        assert pixels[0] == 60 : "Changed pixels were not available for delivery";
        MapRegionVersion updated = h.version();
        h.finish(h.manager.request(Map.of(KEY, refresh)));
        assert h.version().equals(updated) : "Identical pixels published a redundant revision";
    }

    private static void diskCapture() throws Exception {
        Harness h = new Harness();
        h.source.live = false;
        h.finish(h.manager.request(Map.of(KEY, request(35))));
        assert h.source.biomeChunks == 35 && h.source.worldChunks == 35 && h.source.disk == 35;
    }

    private static void diskBackpressure() throws Exception {
        Harness h = new Harness();
        var detail = new ServerMapManager.Request();
        detail.detail.set(0, 4);
        h.source.live = false;
        var prepared = h.manager.request(Map.of(KEY, detail));
        h.manager.tick(1);
        h.worker.next();
        while (!h.callbacks.isEmpty()) h.callbacks.remove().run();
        h.worker.reject = 1;
        h.worker.next(); // Load succeeds; the next disk submission is rejected.
        while (!h.callbacks.isEmpty()) h.callbacks.remove().run();
        assert !prepared.isDone() && h.source.disk == 0;
        h.finish(prepared);
        assert h.source.disk == 4 && h.source.worldChunks == 4;
        assert h.slots.availablePermits() == 2;
    }

    private static void failedRegionRead() throws Exception {
        Harness h = new Harness();
        h.source.live = false;
        h.source.failRead = true;
        long nextKey = MapRegionVersion.key(1, 0);
        var failing = new ServerMapManager.Request();
        failing.detail.set(0);
        var failed = h.manager.request(Map.of(KEY, failing));
        h.until(failed::isDone);
        assert failed.isCompletedExceptionally() && h.errors.size() == 1;
        assert h.slots.availablePermits() == 2 : "A failed read retained a global preparation permit";
        h.errors.clear();
        h.finish(h.manager.request(Map.of(nextKey, request(1))));
        assert h.manager.allManifest().containsKey(nextKey);
        h.source.failRead = false;
        h.finish(h.manager.request(Map.of(KEY, failing)));
        assert h.manager.hasWorldChunk(0, 0) : "A later request cannot retry the failed region";
    }

    private static void cancellation() throws Exception {
        Harness queued = new Harness();
        var pending = queued.manager.request(Map.of(KEY, request(1)));
        queued.manager.tick(1); // Index load is queued but has never run.
        queued.manager.close(false, queued.worker);
        assert pending.isCompletedExceptionally() : "Queued cancellation left its coordinating future incomplete";
        while (!queued.worker.tasks.isEmpty()) queued.worker.next();
        assert queued.source.biomeChunks == 0;
        assert queued.version() == null;

        Harness captured = new Harness();
        var preparing = captured.manager.request(Map.of(KEY, request(4)));
        captured.captureUntil(4);
        var saved = captured.manager.close(true, captured.worker);
        assert preparing.isCompletedExceptionally();
        assert !saved.isDone() : "Source flushing ran on the owning thread";
        while (!captured.worker.tasks.isEmpty()) captured.worker.next();
        saved.join();
        assert captured.version() == null && captured.slots.availablePermits() == 2;
        try (var reader = new TerrainServerStore(captured.directory)) {
            var source = reader.readOrCreate(0, 0);
            assert source.hasBiomeChunk(0) && source.getWorldChunk(0, 0)[0] == 40 : "Shutdown lost accepted source pixels";
        }
        Harness reloaded = new Harness(captured.directory);
        reloaded.finish(reloaded.manager.request(Map.of()));
        assert reloaded.version() != null && reloaded.source.worldChunks == 0 && reloaded.source.biomeChunks == 0
                : "Reload must recover prepared data from sources without world capture";
    }

    private static void runningCancellation() throws Exception {
        Path directory = Files.createTempDirectory(Path.of("."), "running-cancel-");
        var worker = Executors.newSingleThreadExecutor();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var store = new TerrainServerStore(directory);
        var callbacks = new ConcurrentLinkedQueue<Runnable>();
        var manager = new ServerMapManager(
                store,
                worker,
                callbacks::add,
                new Semaphore(2),
                new ServerMapManager.ChunkSource() {
                    public byte[][] coarseBatch(int x, int z, BitSet chunks) {
                        entered.countDown();
                        try {
                            if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("Timed out");
                        } catch (InterruptedException error) {
                            throw new AssertionError(error);
                        }
                        byte[][] results = new byte[MapRegion.CHUNKS][];
                        for (int index = chunks.nextSetBit(0); index >= 0; index = chunks.nextSetBit(index + 1)) {
                            results[index] = new byte[256];
                        }
                        return results;
                    }

                    public byte[] captureLive(int x, int z) {
                        throw new AssertionError("Capture after close");
                    }

                    public List<ServerMapManager.DiskChunk> read(int x, int z, BitSet chunks) throws IOException {
                        throw new AssertionError();
                    }
                },
                error -> {
                    throw new AssertionError(error);
                });
        var pending = manager.request(Map.of(KEY, request(1)));
        for (int tick = 0; entered.getCount() > 0 && tick < 1000; tick++) {
            manager.tick(tick);
            Runnable callback;
            while ((callback = callbacks.poll()) != null) callback.run();
            Thread.sleep(1);
        }
        assert entered.getCount() == 0;
        var closed = manager.close(false, worker);
        assert pending.isCompletedExceptionally();
        assert !closed.isDone() && closed == manager.close(false, worker)
                : "Wipe could race a running worker or a second close";
        release.countDown();
        closed.get(5, TimeUnit.SECONDS);
        store.wipe();
        worker.shutdown();
        assert worker.awaitTermination(5, TimeUnit.SECONDS);
        try (var reader = new TerrainServerStore(directory)) {
            assert reader.loadIndex(1).isEmpty() : "Late work installed a source after cancellation";
        }
        assert manager.allManifest().isEmpty();
    }

    private static void closeWaitsForInFlightSave() throws Exception {
        Harness h = new Harness();
        h.manager.request(Map.of(KEY, request(4)));
        h.captureUntil(4);
        assert !h.worker.tasks.isEmpty() : "Expected the source save to be queued";
        MapRegion before = h.store.readOrCreate(0, 0);
        assert before.hasBiomeChunk(0) && !before.hasWorldChunk(0) : "Expected only the preceding coarse source save";

        CountDownLatch finalizerStarted = new CountDownLatch(1);
        AtomicReference<Thread> finalizerThread = new AtomicReference<>();
        ExecutorService finalizer = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "map-finalizer-test");
            thread.setDaemon(true);
            return thread;
        });
        try {
            CompletableFuture<Void> saved = h.manager.close(
                    true,
                    task -> finalizer.execute(() -> {
                        finalizerThread.set(Thread.currentThread());
                        finalizerStarted.countDown();
                        task.run();
                    }));
            assert finalizerStarted.await(5, TimeUnit.SECONDS) : "Final source flush was not scheduled";
            boolean waitingForSave = false;
            for (int attempt = 0; attempt < 1000 && !saved.isDone(); attempt++) {
                if (finalizerThread.get().getState() == Thread.State.WAITING) {
                    waitingForSave = true;
                    break;
                }
                Thread.sleep(1);
            }
            assert waitingForSave : "Final source flush did not wait for the in-flight save";
            assert !saved.isDone() : "Final source flush raced the in-flight save";
            MapRegion unchanged = h.store.readOrCreate(0, 0);
            assert !unchanged.hasWorldChunk(0) : "Final source flush wrote before the worker save settled";

            h.worker.next();
            saved.join();
            try (var reader = new TerrainServerStore(h.directory)) {
                assert reader.readOrCreate(0, 0).hasWorldChunk(0) : "Shutdown did not retain captured source pixels";
            }
        } finally {
            while (!h.worker.tasks.isEmpty()) {
                h.worker.next();
            }
            finalizer.shutdownNow();
            assert finalizer.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    private static void insertionOrder() throws Exception {
        Harness h = new Harness();
        Map<Long, ServerMapManager.Request> requests = new LinkedHashMap<>();
        requests.put(KEY, request(1));
        for (int i = 1; i < ServerMapManager.SAVE_BATCH; i++) {
            requests.put(MapRegionVersion.key(100 + i, 100), request(1));
        }
        long later = MapRegionVersion.key(1, 0);
        requests.put(later, request(1));
        h.manager.request(requests);
        h.until(() -> h.manager.allManifest().containsKey(KEY));
        assert h.manager.allManifest().size() <= ServerMapManager.SAVE_BATCH;
        assert !h.manager.allManifest().containsKey(later) : "Preparation lost insertion order";
    }

    private static void batchOrder() throws Exception {
        Harness h = new Harness();
        Map<Long, ServerMapManager.Request> requests = new LinkedHashMap<>();
        for (int i = 0; i < ServerMapManager.SAVE_BATCH; i++) requests.put(MapRegionVersion.key(i, 0), request(1));
        long later = MapRegionVersion.key(100, 100);
        h.manager.request(requests);
        h.manager.request(Map.of(later, request(1)));
        h.until(() -> h.manager.allManifest().containsKey(KEY));
        assert !h.manager.allManifest().containsKey(later) : "New batch jumped over queued neighbors";
    }

    private static void batchedDurability() throws Exception {
        Harness h = new Harness();
        Map<Long, ServerMapManager.Request> requests = new LinkedHashMap<>();
        for (int i = 0; i <= ServerMapManager.SAVE_BATCH; i++) {
            var request = new ServerMapManager.Request();
            request.coarse.set(0);
            requests.put(MapRegionVersion.key(i, 0), request);
        }
        Cartography.debugLogs.clear();
        var completion = h.manager.request(requests);
        h.manager.tick(1);
        h.worker.next(); // Initial index.
        while (!h.callbacks.isEmpty()) h.callbacks.remove().run();
        for (int i = 0; i < ServerMapManager.SAVE_BATCH; i++) {
            h.worker.next();
            while (!h.callbacks.isEmpty()) h.callbacks.remove().run();
            assert h.manager.allManifest().isEmpty() : "Staged raster published before commit";
            assert h.store.loadIndex(100).isEmpty() : "Staged raster exposed to storage readers";
            if (i == 0) h.manager.request(Map.of(KEY, requests.get(KEY)));
        }
        assert h.source.biomeChunks == ServerMapManager.SAVE_BATCH;
        h.worker.next(); // Durable commit, but its owner callback has not run.
        assert h.store.loadIndex(100).size() == ServerMapManager.SAVE_BATCH;
        assert h.manager.allManifest().isEmpty();
        while (!h.callbacks.isEmpty()) h.callbacks.remove().run();
        assert h.manager.allManifest().size() == ServerMapManager.SAVE_BATCH;
        h.finish(completion);
        assert h.manager.allManifest().size() == ServerMapManager.SAVE_BATCH + 1;
        assert h.source.biomeChunks == ServerMapManager.SAVE_BATCH + 1 : "A staged source was regenerated";
        assert Cartography.debugLogs.size() == 1;
        assert Cartography.debugLogs.get(0)[12].equals(2) : "Expected two durable commits";
    }

    private static void stagedShutdown() throws Exception {
        for (boolean save : new boolean[]{ false, true }) {
            Harness h = new Harness();
            Map<Long, ServerMapManager.Request> requests = new LinkedHashMap<>();
            for (int i = 0; i < ServerMapManager.SAVE_BATCH; i++) {
                var request = new ServerMapManager.Request();
                request.coarse.set(0);
                requests.put(MapRegionVersion.key(i, 0), request);
            }
            h.manager.request(requests);
            h.manager.tick(1);
            h.worker.next();
            while (!h.callbacks.isEmpty()) h.callbacks.remove().run();
            for (int i = 0; i < 3; i++) {
                h.worker.next();
                while (!h.callbacks.isEmpty()) h.callbacks.remove().run();
            }
            assert h.manager.allManifest().isEmpty();
            var closed = h.manager.close(save, h.worker);
            while (!h.worker.tasks.isEmpty()) h.worker.next();
            closed.join();
            assert h.slots.availablePermits() == 2;
            try (var reader = new TerrainServerStore(h.directory)) {
                assert reader.loadIndex(100).size() == (save ? 4 : 0) : "Staged shutdown did not honor save/discard";
            }
        }
    }

    private static void identityLifecycle() throws Exception {
        Harness h = new Harness();
        Files.writeString(h.directory.resolve("cache-id"), "obsolete sidecar");
        h.finish(h.manager.request(Map.of(KEY, request(1))));
        UUID identity = h.manager.world();
        assert identity != null && h.version() != null;
        h.manager.close(false, h.worker);
        try (var reopened = new TerrainServerStore(h.directory)) {
            assert reopened.worldIdentity().equals(identity) : "Source reopen changed identity";
            assert reopened.readOrCreate(0, 0).hasBiomeChunk(0);
            reopened.close();
            reopened.wipe();
        }
        try (var reset = new TerrainServerStore(h.directory)) {
            assert !reset.worldIdentity().equals(identity) : "Dimension wipe retained identity";
            assert reset.loadIndex(1).isEmpty();
        }
    }

    private static void diskThroughput() throws Exception {
        Harness h = new Harness();
        h.source.live = false;
        var complete = h.manager.request(Map.of(KEY, request(256)));
        h.manager.tick(1);
        for (int i = 0; i < 100 && !h.worker.tasks.isEmpty(); i++) {
            h.worker.next();
            while (!h.callbacks.isEmpty()) h.callbacks.remove().run();
        }
        assert h.source.worldChunks > 16 : "Disk capture still has the old 16 chunks per tick bottleneck";
        assert h.source.worldChunks <= ServerMapManager.CAPTURE_CHUNKS;
        h.finish(complete);
        assert h.source.worldChunks == 256;
    }

    private static void warmStartup() throws Exception {
        Harness first = new Harness();
        Map<Long, ServerMapManager.Request> requests = new LinkedHashMap<>();
        for (int x = 0; x < 20; x++) {
            long key = MapRegionVersion.key(x, 0);
            requests.put(key, request(1));
        }
        first.finish(first.manager.request(requests));
        var expected = first.manager.allManifest();
        assert expected.keySet().equals(requests.keySet());
        first.manager.close(false, first.worker);
        Harness reload = new Harness(first.directory);
        var ready = reload.manager.request(requests);
        reload.manager.tick(1);
        reload.worker.next();
        while (!reload.callbacks.isEmpty()) reload.callbacks.remove().run();
        assert ready.isDone() && !ready.isCompletedExceptionally();
        assert reload.manager.allManifest().equals(expected)
                : "Warm startup dribbled cached regions through preparation";
        assert reload.source.worldChunks == 0 && reload.source.biomeChunks == 0;
        assert reload.worker.tasks.isEmpty() : "Warm startup queued redundant source work";
    }

    private static void coarseBeforeDetail() throws Exception {
        Harness h = new Harness();
        int regionCount = ServerMapManager.CAPTURE_CHUNKS + 44;
        Map<Long, ServerMapManager.Request> requests = new LinkedHashMap<>();
        for (int x = 0; x < regionCount; x++) {
            long key = MapRegionVersion.key(x, 0);
            requests.put(key, request(1));
        }
        var completion = h.manager.request(requests);
        h.manager.tick(1);
        // Workers may finish biome while world capture is unavailable between ticks.
        for (int i = 0; i < regionCount * 4 && !h.worker.tasks.isEmpty(); i++) {
            h.worker.next();
            while (!h.callbacks.isEmpty()) h.callbacks.remove().run();
        }
        var manifest = h.manager.allManifest();
        assert manifest.keySet().equals(requests.keySet()) : "World capture blocked later biome coverage";
        assert manifest.values().stream().allMatch(region -> region.source() != 0);
        assert h.source.worldChunks <= ServerMapManager.CAPTURE_CHUNKS && !completion.isDone();
        long revision = h.manager.publicationRevision();
        h.manager.tick(11);
        assert h.manager.publicationRevision() > revision : "Completed biome chunks waited for all world chunks before announcement";
        h.finish(completion);
        assert h.source.biomeChunks == regionCount && h.source.worldChunks == regionCount;
    }

    private static void workerProgress() throws Exception {
        Harness h = new Harness();
        Map<Long, ServerMapManager.Request> requests = new LinkedHashMap<>();
        for (int x = 0; x < 40; x++) {
            var request = new ServerMapManager.Request();
            request.coarse.set(0);
            requests.put(MapRegionVersion.key(x, 0), request);
        }
        var completion = h.manager.request(requests);
        h.manager.tick(1);
        for (int i = 0; !completion.isDone() && i < 200; i++) {
            h.worker.next();
            while (!h.callbacks.isEmpty()) h.callbacks.remove().run();
        }
        assert completion.isDone() && !completion.isCompletedExceptionally()
                : "IO-only preparation waited one server tick per phase/region";
        assert h.source.biomeChunks == 40 && h.source.worldChunks == 0;
    }

    private static byte[] raster(int... quadrants) {
        byte[] pixels = new byte[256];
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                pixels[z * 16 + x] = (byte) quadrants[(z / 8) * 2 + x / 8];
            }
        }
        return pixels;
    }
}
