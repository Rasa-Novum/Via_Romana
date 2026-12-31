package net.rasanovum.cartography.map.storage;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.rasanovum.cartography.Cartography;
import net.rasanovum.cartography.client.gui.MapView;
import net.rasanovum.cartography.client.gui.TerrainTileRegistry;
import net.rasanovum.cartography.map.*;
import net.rasanovum.cartography.map.terrain.*;
import net.rasanovum.cartography.network.packets.*;
import net.rasanovum.cartography.util.PerformanceEvent;
import net.rasanovum.rosetta.network.RosettaNetwork;

public final class ClientMapManager {
    private static final ClientMapManager INSTANCE = new ClientMapManager();
    private static final long CACHE_PAYLOAD_BUDGET = 1536L * 1024 * 1024;
    private static final long FINE_DISK_BUDGET = 160L * 1024 * 1024;
    private static final long WORLD_GROUP_BACKGROUND_LIMIT = FINE_DISK_BUDGET - 4L * 1024 * 1024;
    private static final long CACHE_FILE_TARGET = 2048L * 1024 * 1024;
    private static final long DECODED_BUDGET = 32L * 1024 * 1024;
    private static final long BATCH_TIMEOUT = 8_000_000_000L;
    private static final long FLUSH_INTERVAL = 5_000_000_000L;
    private static final long WARMUP_SETTLE = 1_500_000_000L;
    private static final int RECEIVE_BUDGET = 8 * 1024 * 1024;

    private record Demand(int minX, int minZ, int maxX, int maxZ, int level, int focusX, int focusZ) {
        boolean intersects(MapRegionVersion region) {
            return region.x() >= minX >> 9 && region.x() <= maxX >> 9
                    && region.z() >= minZ >> 9 && region.z() <= maxZ >> 9;
        }
        long groups(MapRegionVersion region) {
            if (level >= 3 || !intersects(region)) return 0;
            int x0 = Math.max(minX, region.x() * 512);
            int z0 = Math.max(minZ, region.z() * 512);
            int x1 = Math.min(maxX, region.x() * 512 + 511);
            int z1 = Math.min(maxZ, region.z() * 512 + 511);
            long mask = 0;
            for (int z = (z0 & 511) >> 6; z <= (z1 & 511) >> 6; z++) {
                for (int x = (x0 & 511) >> 6; x <= (x1 & 511) >> 6; x++) mask |= 1L << (z * 8 + x);
            }
            return mask;
        }
        long distance(MapRegionVersion region) {
            long dx = region.x() * 512L + 256 - focusX;
            long dz = region.z() * 512L + 256 - focusZ;
            return dx * dx + dz * dz;
        }
    }

    private static ExecutorService daemonWorker(String name) {
        return Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, name);
            thread.setDaemon(true);
            return thread;
        });
    }

    private final ExecutorService terrainWork = daemonWorker("Cartography-client-terrain");
    private final ExecutorService overlayWork = daemonWorker("Cartography-client-overlay");
    private final ExecutorService mapSceneWork = daemonWorker("Cartography-client-scene");
    private final Map<Long, MapRegionVersion> authorized = new HashMap<>();
    private final Set<MapView> views = new LinkedHashSet<>();
    private final List<MapRegionVersion> manifestParts = new ArrayList<>();
    private final TerrainTileRegistry tiles = new TerrainTileRegistry(this);
    private List<Demand> demands = List.of();
    private volatile long session;
    private volatile long epoch;
    private volatile boolean syncIdle;
    private ResourceKey<Level> dimension;
    private UUID world;
    private int manifestPart;
    private int manifestCount;
    private boolean resetManifest;
    private int resetCount;
    private int pendingBytes;
    private boolean validated;
    private long warmAfter;
    private boolean planning;
    private boolean needsPlan;
    private long batchCounter;
    private long activeBatch;
    private long batchProgress;
    private long nextPlan;
    private MapSectionS2C assembling;
    private byte[] fragment;
    private int received;
    private long compactAfter;
    private TerrainProjection projection; // worker-owned
    private TerrainTileStage staging;
    private Path projectionFile;
    private long[] exploredBounds;
    private Map<Long, MapRegionVersion> workerManifest = new HashMap<>();
    private final Set<Long> missingRegionSections = new HashSet<>();
    private final Set<Long> missingWorldRegions = new LinkedHashSet<>();
    private boolean dirtyStore;
    private long flushAfter;

    public static ClientMapManager getInstance() { return INSTANCE; }
    public TerrainTileRegistry tiles() { return tiles; }
    public long[] exploredBounds() { return exploredBounds; }
    public int resetCount() { return resetCount; }
    public long epoch() { return epoch; }
    public ResourceKey<Level> dimension() { return dimension; }
    public boolean isValidated() { return validated; }
    public boolean isWarmupReady() {
        return validated && syncIdle && activeBatch == 0 && !planning
                && demands.isEmpty() && System.nanoTime() >= warmAfter;
    }
    public boolean isAuthorized(int x, int z) { return authorized.containsKey(MapRegionVersion.key(x, z)); }
    public boolean isFullyPrepared(int x, int z) {
        var region = authorized.get(MapRegionVersion.key(x, z));
        return region != null && region.complete();
    }

    private static Path cacheDirectory() {
        return Minecraft.getInstance().gameDirectory.toPath()
                .resolve(Cartography.settings().storageNamespace() + "/cache-v8");
    }

    public void acceptManifest(MapManifestS2C packet) {
        if (packet.delta()) {
            acceptManifestDelta(packet);
            return;
        }
        if (!Objects.equals(world, packet.world()) || !Objects.equals(dimension, packet.dimension()) || packet.reset()) {
            if (packet.part() != 0) return;
            clear(false);
            world = packet.world();
            dimension = packet.dimension();
            if (packet.reset()) resetCount++;
        }
        if (packet.epoch() < epoch) return;
        if (packet.part() == 0) {
            epoch = packet.epoch();
            resetManifest = packet.reset();
            pendingBytes = 0;
            validated = false;
            tiles.reset(false);
            resetBatch();
            planning = false;
            manifestPart = 0;
            manifestCount = packet.parts();
            manifestParts.clear();
        }
        if (packet.epoch() != epoch || packet.part() != manifestPart || packet.parts() != manifestCount) return;
        manifestParts.addAll(packet.regions());
        if (++manifestPart != manifestCount) return;
        authorized.clear();
        for (var region : manifestParts) authorized.put(region.key(), region);
        rebuildBounds();
        Map<Long, MapRegionVersion> manifest = new HashMap<>(authorized);
        UUID identity = world;
        Path file = cacheDirectory().resolve(identity + "-"
                + Integer.toUnsignedString(net.rasanovum.rosetta.util.RegistryCompat.keyLocation(dimension).toString().hashCode()) + ".mv");
        boolean reset = resetManifest;
        // Acknowledge before disk validation so later deltas keep this epoch.
        sendBatch(List.of());
        submitTerrain((connection, stream) -> {
            workerManifest = manifest;
            projectionFile = file;
            initializeProjection(connection, stream, identity, reset, 0);
        });
    }

    private void initializeProjection(long connection, long stream, UUID identity, boolean reset, int attempt) {
        if (connection != session || stream != epoch) return;
        try {
            closeProjection();
            if (reset) Files.deleteIfExists(projectionFile);
            try {
                openProjection(identity, connection, stream);
            } catch (IOException | RuntimeException cacheError) {
                if (attempt != 0 || connection != session || stream != epoch) throw cacheError;
                Cartography.LOGGER.warn("Reopening disposable terrain cache after validation failure", cacheError);
                closeProjection();
                quarantine(projectionFile);
                openProjection(identity, connection, stream);
            }
            trimCache(List.of(), connection, stream);
            publishProjection(connection, stream, attempt != 0);
        } catch (IOException | RuntimeException error) {
            try {
                closeProjection();
            } catch (IOException | RuntimeException closeError) {
                error.addSuppressed(closeError);
            }
            if (connection != session || stream != epoch) return;
            if (attempt < 3) {
                CompletableFuture.delayedExecutor(1L << attempt, TimeUnit.SECONDS, terrainWork)
                        .execute(() -> initializeProjection(connection, stream, identity, reset, attempt + 1));
            }
            Cartography.LOGGER.error("Could not open terrain projection", error);
        }
    }

    private void publishProjection(long connection, long stream, boolean recovered) {
        missingRegionSections.clear();
        missingWorldRegions.clear();
        dirtyStore = false;
        syncIdle = false;
        flushAfter = System.nanoTime() + FLUSH_INTERVAL;
        for (var region : workerManifest.values()) updateMissing(region);
        publish(connection, stream, () -> {
            if (recovered) tiles.invalidateAll();
            validated = true;
            warmAfter = System.nanoTime() + WARMUP_SETTLE;
            needsPlan = true;
        });
    }

    @FunctionalInterface
    private interface TerrainAction {
        void run(long connection, long stream) throws IOException;
    }

    @FunctionalInterface
    private interface TerrainTask<T> {
        T run(long connection, long stream) throws IOException;
    }

    private void submitTerrain(TerrainAction action) {
        submitTerrain((connection, stream) -> {
            action.run(connection, stream);
            return null;
        }, null, null);
    }

    // Even failed reads must release receive bytes and unblock planning.
    private <T> void submitTerrain(TerrainTask<T> task, T fallback, Consumer<T> publication) {
        long connection = session;
        long stream = epoch;
        terrainWork.execute(() -> {
            if (connection != session || stream != epoch) return;
            T result = fallback;
            try {
                result = task.run(connection, stream);
            } catch (IOException | RuntimeException error) {
                projectionError(connection, stream, error);
            } finally {
                if (publication != null) {
                    T completed = result;
                    publish(connection, stream, () -> publication.accept(completed));
                }
            }
        });
    }

    private void publish(long connection, long stream, Runnable publication) {
        Minecraft.getInstance().execute(() -> {
            if (connection == session && stream == epoch) publication.run();
        });
    }

    private static void quarantine(Path file) throws IOException {
        if (Files.exists(file)) {
            Files.move(file, file.resolveSibling(file.getFileName() + ".invalid-" + System.currentTimeMillis()));
        }
    }

    private void openProjection(UUID identity, long connection, long stream) throws IOException {
        projection = new TerrainProjection(projectionFile, identity, 1L, DECODED_BUDGET);
        projection.authorize(stream, workerManifest, true);
        // The pull planner may still be iterating the missing set.
        projection.invalidated = region -> terrainWork.execute(() -> {
            if (connection != session || stream != epoch || projection == null) return;
            MapRegionVersion current = workerManifest.get(region.key());
            if (current == null) return;
            updateMissing(current);
            dirtyStore = true;
            syncIdle = false;
            publish(connection, stream, () -> {
                tiles.invalidate(current.x(), current.z());
                needsPlan = true;
            });
        });
        staging = new TerrainTileStage(projection);
    }

    private void acceptManifestDelta(MapManifestS2C packet) {
        if (packet.epoch() != epoch || !Objects.equals(packet.world(), world)
                || !Objects.equals(packet.dimension(), dimension))
            return;
        for (long key : packet.removed()) {
            authorized.remove(key);
            tiles.revoke((int) key, (int) (key >>> 32));
        }
        for (MapRegionVersion region : packet.regions()) {
            MapRegionVersion previous = authorized.put(region.key(), region);
            include(region);
            if (previous != null && (previous.source() != 0 && region.source() == 0
                    || previous.terrain() != 0 && region.terrain() == 0)) {
                tiles.revoke(region.x(), region.z());
            }
        }
        if (!packet.removed().isEmpty()) rebuildBounds();
        submitTerrain((connection, stream) -> {
            for (long key : packet.removed()) {
                workerManifest.remove(key);
                missingRegionSections.remove(key);
                missingWorldRegions.remove(key);
            }
            for (var region : packet.regions()) workerManifest.put(region.key(), region);
            if (projection == null) return;
            var regions = packet.regions();
            int[] before = new int[regions.size()];
            for (int i = 0; i < before.length; i++) before[i] = sectionMask(regions.get(i));
            projection.authorizeDelta(stream, regions, packet.removed());
            List<MapRegionVersion> changed = new ArrayList<>();
            for (int i = 0; i < before.length; i++) {
                var region = regions.get(i);
                updateMissing(region);
                if (sectionMask(region) != before[i]) changed.add(region);
            }
            syncIdle = false;
            publish(connection, stream, () -> {
                for (var region : changed) tiles.invalidate(region.x(), region.z());
                needsPlan = true;
            });
        });
    }

    private int sectionMask(MapRegionVersion region) {
        return (projection.current(region, TerrainSection.BIOME) ? 1 : 0)
                | (projection.current(region, TerrainSection.WORLD_OVERVIEW) ? 2 : 0);
    }

    private void rebuildBounds() {
        exploredBounds = null;
        for (var region : authorized.values()) include(region);
    }

    private void include(MapRegionVersion region) {
        long x = region.x() * 512L;
        long z = region.z() * 512L;
        if (exploredBounds == null) exploredBounds = new long[]{ x, z, x + 512, z + 512 };
        else {
            exploredBounds[0] = Math.min(exploredBounds[0], x);
            exploredBounds[1] = Math.min(exploredBounds[1], z);
            exploredBounds[2] = Math.max(exploredBounds[2], x + 512);
            exploredBounds[3] = Math.max(exploredBounds[3], z + 512);
        }
    }

    private void updateMissing(MapRegionVersion region) {
        boolean biomeCurrent = projection.current(region, TerrainSection.BIOME);
        boolean overviewCurrent = projection.current(region, TerrainSection.WORLD_OVERVIEW);
        if (region.source() != 0 && !biomeCurrent || region.terrain() != 0 && !overviewCurrent) {
            missingRegionSections.add(region.key());
        } else {
            missingRegionSections.remove(region.key());
        }
        if (region.terrain() != 0 && overviewCurrent) {
            missingWorldRegions.add(region.key());
        } else {
            missingWorldRegions.remove(region.key());
        }
    }

    private void resetBatch() {
        activeBatch = 0;
        resetFragment();
    }

    private void resetFragment() {
        assembling = null;
        fragment = null;
    }

    private void sendBatch(List<MapSectionRequestC2S.Entry> entries) {
        activeBatch = ++batchCounter;
        batchProgress = System.nanoTime();
        RosettaNetwork.sendToServer(new MapSectionRequestC2S(epoch, activeBatch, entries));
    }

    public void acceptSection(MapSectionS2C packet) {
        if (packet.epoch() != epoch || packet.batch() != activeBatch) return;
        batchProgress = System.nanoTime();
        if (packet.total() == 0) {
            resetBatch();
            needsPlan = true;
            nextPlan = 0;
            List<Demand> wanted = demands;
            submitTerrain((connection, stream) -> {
                if (projection != null && (projection.cacheBytes() > CACHE_PAYLOAD_BUDGET
                        || projection.worldGroupBytes() > FINE_DISK_BUDGET
                        || dirtyStore && System.nanoTime() >= flushAfter)) {
                    trimCache(wanted, connection, stream);
                }
            });
            return;
        }
        if (packet.offset() == 0) {
            assembling = packet;
            fragment = new byte[packet.total()];
            received = 0;
        }
        if (assembling == null || assembling.x() != packet.x() || assembling.z() != packet.z()
                || assembling.section() != packet.section() || assembling.revision() != packet.revision()
                || fragment.length != packet.total() || received != packet.offset()) {
            resetFragment();
            return;
        }
        System.arraycopy(packet.data(), 0, fragment, received, packet.data().length);
        received += packet.data().length;
        if (received != fragment.length) return;
        byte[] complete = fragment;
        resetFragment();
        MapRegionVersion version = authorized.get(MapRegionVersion.key(packet.x(), packet.z()));
        if (version == null || packet.revision() != (packet.section() == TerrainSection.BIOME
                ? version.source()
                : version.terrain()) || pendingBytes + complete.length > RECEIVE_BUDGET)
            return;
        pendingBytes += complete.length;
        long[] overviewGroups = { 0L };
        submitTerrain((connection, stream) -> {
            if (projection == null) return false;
            boolean overview = packet.section() == TerrainSection.WORLD_OVERVIEW;
            long before = overview ? projection.worldGroupMask(packet.x(), packet.z()) : 0L;
            boolean accepted = switch (packet.section()) {
                case TerrainSection.BIOME, TerrainSection.WORLD_OVERVIEW ->
                    projection.acceptRegionSection(stream, packet.x(), packet.z(), complete, overview);
                default -> projection.acceptWorldGroup(stream, packet.x(), packet.z(), TerrainSection.group(packet.section()), complete);
            };
            if (accepted) {
                dirtyStore = true;
                if (overview) overviewGroups[0] = before ^ projection.worldGroupMask(packet.x(), packet.z());
                if (packet.section() < TerrainSection.FIRST_WORLD_GROUP) {
                    MapRegionVersion current = workerManifest.get(version.key());
                    if (current != null) updateMissing(current);
                }
            }
            return accepted;
        }, false, changed -> {
            pendingBytes -= complete.length;
            if (!changed) return;
            if (packet.section() >= TerrainSection.FIRST_WORLD_GROUP) {
                tiles.invalidateWorldGroup(packet.x(), packet.z(), TerrainSection.group(packet.section()));
            } else if (packet.section() == TerrainSection.WORLD_OVERVIEW) {
                tiles.invalidate(packet.x(), packet.z(), 3);
                for (long mask = overviewGroups[0]; mask != 0; mask &= mask - 1) {
                    tiles.invalidateWorldGroup(packet.x(), packet.z(), Long.numberOfTrailingZeros(mask));
                }
            } else {
                tiles.invalidate(packet.x(), packet.z());
            }
        });
    }

    private void trimCache(List<Demand> wanted, long connection, long stream) throws IOException {
        Set<Long> evicted = projection.trimCache(CACHE_PAYLOAD_BUDGET, FINE_DISK_BUDGET,
                key -> {
                    MapRegionVersion region = workerManifest.get(key);
                    return region != null && distance(wanted, region) < 4096L * 4096;
                });
        for (long key : evicted) {
            MapRegionVersion region = workerManifest.get(key);
            if (region != null) updateMissing(region);
        }
        if (!evicted.isEmpty()) {
            publish(connection, stream, () -> {
                for (long key : evicted) tiles.invalidate((int) key, (int) (key >>> 32));
            });
        }
        long now = System.nanoTime();
        dirtyStore = false;
        flushAfter = now + FLUSH_INTERVAL;
        if (now >= compactAfter && Files.size(projectionFile) > CACHE_FILE_TARGET) {
            projection.compactCache();
            compactAfter = now + 30_000_000_000L;
        }
    }

    private void plan() {
        if (!validated || !needsPlan || planning || activeBatch != 0 || System.nanoTime() < nextPlan) return;
        planning = true;
        needsPlan = false;
        List<Demand> wanted = demands;
        List<MapSectionRequestC2S.Entry> entries = new ArrayList<>();
        submitTerrain((connection, stream) -> {
            if (projection == null) return entries;
            List<MapRegionVersion> ordered = missingRegionSections.stream().map(workerManifest::get)
                    .filter(Objects::nonNull).sorted(Comparator.<MapRegionVersion>comparingLong(r -> distance(wanted, r))
                            .thenComparingInt(MapRegionVersion::z).thenComparingInt(MapRegionVersion::x))
                    .toList();
            for (var region : ordered) {
                long distance = distance(wanted, region);
                if (distance >= (1L << 62) || projection.cacheLimited() && distance >= 4096L * 4096) break;
                if (entries.size() >= MapSectionRequestC2S.MAX_ENTRIES - 1) break;
                addMissingRegionSections(entries, region);
            }
            // Wait for the matching overview before requesting its world groups.
            if (entries.size() < MapSectionRequestC2S.MAX_ENTRIES) {
                Map<Long, Long> groups = new LinkedHashMap<>();
                for (Demand demand : wanted) {
                    if (demand.level >= 3) continue;
                    int radius = 16;
                    int x0 = Math.max(demand.minX >> 9, (demand.focusX >> 9) - radius);
                    int z0 = Math.max(demand.minZ >> 9, (demand.focusZ >> 9) - radius);
                    int x1 = Math.min(demand.maxX >> 9, (demand.focusX >> 9) + radius);
                    int z1 = Math.min(demand.maxZ >> 9, (demand.focusZ >> 9) + radius);
                    for (int z = z0; z <= z1; z++) {
                        for (int x = x0; x <= x1; x++) {
                            long key = MapRegionVersion.key(x, z);
                            var region = workerManifest.get(key);
                            if (region != null) groups.merge(key, demand.groups(region), (a, b) -> a | b);
                        }
                    }
                }
                for (var entry : groups.entrySet()) {
                    var region = workerManifest.get(entry.getKey());
                    addMissingWorldGroups(entries, region, projection.missingWorldGroups(region, entry.getValue()));
                    if (entries.size() >= MapSectionRequestC2S.MAX_ENTRIES) break;
                }
            }
            for (var region : ordered) {
                if (projection.cacheLimited()) break;
                if (distance(wanted, region) < (1L << 62)) continue;
                if (entries.size() >= MapSectionRequestC2S.MAX_ENTRIES - 1) break;
                addMissingRegionSections(entries, region);
            }
            if (entries.size() < MapSectionRequestC2S.MAX_ENTRIES && !projection.cacheLimited()
                    && projection.worldGroupBytes() < WORLD_GROUP_BACKGROUND_LIMIT) {
                var iterator = missingWorldRegions.iterator();
                while (iterator.hasNext() && entries.size() < MapSectionRequestC2S.MAX_ENTRIES) {
                    var region = workerManifest.get(iterator.next());
                    if (region == null || region.terrain() == 0
                            || !projection.current(region, TerrainSection.WORLD_OVERVIEW)) {
                        iterator.remove();
                        continue;
                    }
                    long missing = projection.missingWorldGroups(region, ~0L);
                    if (missing == 0) {
                        iterator.remove();
                        continue;
                    }
                    addMissingWorldGroups(entries, region, missing);
                }
            }
            if (entries.isEmpty() && dirtyStore) trimCache(wanted, connection, stream);
            syncIdle = entries.isEmpty();
            return entries;
        }, entries, planned -> {
            planning = false;
            if (!planned.isEmpty() && activeBatch == 0) {
                sendBatch(planned);
            } else {
                nextPlan = System.nanoTime() + 100_000_000L;
            }
        });
    }

    private static void addMissingWorldGroups(List<MapSectionRequestC2S.Entry> entries, MapRegionVersion region, long missing) {
        while (missing != 0 && entries.size() < MapSectionRequestC2S.MAX_ENTRIES) {
            int group = Long.numberOfTrailingZeros(missing);
            missing &= missing - 1;
            entries.add(new MapSectionRequestC2S.Entry(
                    region.x(), region.z(), TerrainSection.FIRST_WORLD_GROUP + group, region.terrain()));
        }
    }

    private void addMissingRegionSections(List<MapSectionRequestC2S.Entry> entries, MapRegionVersion region) {
        if (region.source() != 0 && !projection.current(region, TerrainSection.BIOME))
            entries.add(new MapSectionRequestC2S.Entry(region.x(), region.z(), TerrainSection.BIOME, region.source()));
        if (region.terrain() != 0 && !projection.current(region, TerrainSection.WORLD_OVERVIEW))
            entries.add(new MapSectionRequestC2S.Entry(region.x(), region.z(), TerrainSection.WORLD_OVERVIEW, region.terrain()));
    }

    private static long distance(List<Demand> demands, MapRegionVersion region) {
        long best = Long.MAX_VALUE;
        for (Demand demand : demands) {
            long distance = demand.distance(region);
            if (!demand.intersects(region)) distance |= 1L << 62;
            best = Math.min(best, distance);
        }
        return best;
    }

    public CompletableFuture<TerrainTile.Pixels> stage(TerrainTile.Key key) {
        long connection = session;
        long stream = epoch;
        var result = new CompletableFuture<TerrainTile.Pixels>();
        terrainWork.execute(() -> {
            if (result.isCancelled() || connection != session || stream != epoch || projection == null) {
                result.complete(null);
                return;
            }
            try (PerformanceEvent event = PerformanceEvent.start("map.terrain staging")) {
                result.complete(staging.prepare(key, () -> !result.isCancelled() && connection == session && stream == epoch));
            } catch (CancellationException error) {
                result.complete(null);
            } catch (IOException | RuntimeException error) {
                result.completeExceptionally(error);
            }
        });
        return result;
    }

    public void viewChanged(MapView view) { views.add(view); }
    public void removeView(MapView view) { views.remove(view); }

    public void tick() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level != null && dimension != null && !minecraft.level.dimension().equals(dimension)) clear();
        if (minecraft.player == null || !validated) return;
        if (!views.isEmpty() || !demands.isEmpty()) updateDemands();
        if (activeBatch != 0 && System.nanoTime() - batchProgress > BATCH_TIMEOUT) {
            resetBatch();
            needsPlan = true;
        }
        plan();
    }

    private void updateDemands() {
        List<Demand> next = new ArrayList<>();
        for (MapView view : views) {
            if (view.isVisible())
                next.add(new Demand(view.interestMinX(), view.interestMinZ(),
                        view.interestMaxX(), view.interestMaxZ(), view.detailLod(), view.focusX(), view.focusZ()));
        }
        if (!demands.equals(next)) {
            demands = List.copyOf(next);
            needsPlan = true;
        }
    }

    public <T> CompletableFuture<T> prepareOverlay(Supplier<T> task) {
        return CompletableFuture.supplyAsync(task, overlayWork);
    }

    public Executor mapSceneExecutor() { return mapSceneWork; }

    private void projectionError(long connection, long stream, Throwable error) {
        UUID identity = world;
        if (connection != session || stream != epoch) return;
        Cartography.LOGGER.error("Terrain projection update failed", error);
        if (projection == null || !projection.failed() || identity == null) return;
        publish(connection, stream, () -> validated = false);
        initializeProjection(connection, stream, identity, false, 1);
    }

    private void closeProjection() throws IOException {
        if (projection != null) {
            try {
                projection.close();
            } finally {
                projection = null;
                staging = null;
            }
        }
    }

    public void clear() { clear(false); }

    public void clear(boolean releaseTextures) {
        session++;
        epoch = 0;
        validated = false;
        syncIdle = false;
        warmAfter = 0;
        planning = false;
        needsPlan = false;
        resetBatch();
        pendingBytes = 0;
        world = null;
        dimension = null;
        manifestPart = 0;
        manifestCount = 0;
        manifestParts.clear();
        authorized.clear();
        exploredBounds = null;
        demands = List.of();
        tiles.reset(releaseTextures);
        for (MapView view : List.copyOf(views)) view.reset();
        terrainWork.execute(() -> {
            try {
                closeProjection();
            } catch (IOException | RuntimeException error) {
                Cartography.LOGGER.error("Could not close terrain projection", error);
            }
            workerManifest = new HashMap<>();
            missingRegionSections.clear();
            missingWorldRegions.clear();
            dirtyStore = false;
        });
    }
}
