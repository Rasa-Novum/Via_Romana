package net.rasanovum.cartography.map;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseRouter;
//? if >=26.3 {
/*import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
*///?} else {
import net.minecraft.world.level.levelgen.DensityFunction;
//?}
import net.minecraft.world.level.storage.LevelResource;
import net.rasanovum.cartography.Cartography;
import net.rasanovum.cartography.map.storage.MapRegion;
import net.rasanovum.cartography.map.biome.BiomeModel;
import net.rasanovum.cartography.map.biome.BiomeModelCompiler;
import net.rasanovum.cartography.map.biome.ServerBiomeGpu;
import net.rasanovum.cartography.map.storage.ServerMapManager;
import net.rasanovum.cartography.map.storage.ServerMapManagerHolder;
import net.rasanovum.cartography.map.storage.TerrainServerStore;
import net.rasanovum.rosetta.util.BiomeCompat;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.rosetta.util.WorldCompat;

public final class ServerMaps {
    private static volatile ThreadPoolExecutor workers;
    private static volatile ThreadPoolExecutor computeWorkers;
    private static Semaphore regionSlots;
    private static final Map<ServerLevel, CompletableFuture<Void>> wipes = new HashMap<>();
    private static final SubmergedColumns DRY_COLUMNS = (x, z) -> false;

    private ServerMaps() {}

    public static ServerMapManager getManager(ServerLevel level) {
        return ((ServerMapManagerHolder) level).cartography$getMapManager();
    }

    public static ServerMapManager createManagerForLevel(ServerLevel level) {
        Path directory = getDimensionDir(level)
                .resolve(Cartography.settings().storageNamespace() + "/map/v8");
        return new ServerMapManager(new TerrainServerStore(directory), ServerMaps::executeMapWork,
                level.getServer(), regionSlots, new WorldSource(level),
                error -> Cartography.LOGGER.error(
                        "Map preparation failed in " + RegistryCompat.keyLocation(level.dimension()), error));
    }

    public static Path getDimensionDir(ServerLevel level) {
        return DimensionType.getStorageFolder(
                level.dimension(), level.getServer().getWorldPath(LevelResource.ROOT));
    }

    /** Close before deleting so late writes cannot recreate the store. */
    public static CompletableFuture<Void> wipeData(ServerLevel level) {
        var pending = wipes.get(level);
        if (pending != null) return pending.copy();

        ServerMapManagerHolder holder = (ServerMapManagerHolder) level;
        ServerMapManager manager = getManager(level);

        var result = new CompletableFuture<Void>();
        wipes.put(level, result);
        try {
            var closed = manager.close(false, ServerMaps::executeFinalWork);
            CompletableFuture.runAsync(() -> {
                closed.join();
                try {
                    manager.terrainStore().wipe();
                } catch (IOException error) {
                    throw new CompletionException(error);
                }
            }, ServerMaps::executeFinalWork).whenCompleteAsync((unused, error) -> {
                if (wipes.remove(level, result) && holder.cartography$peekMapManager() == manager) {
                    holder.cartography$clearMapManager();
                }
                if (error == null) result.complete(null);
                else result.completeExceptionally(error);
            }, level.getServer());
        } catch (RejectedExecutionException stopped) {
            wipes.remove(level, result);
            if (holder.cartography$peekMapManager() == manager) holder.cartography$clearMapManager();
            result.completeExceptionally(stopped);
        }
        return result.copy();
    }

    public static void init() {
        ServerBiomeGpu.resume(Cartography.server());
        if (workers != null && !workers.isTerminated()) {
            if (workers.isShutdown()) {
                throw new IllegalStateException("Previous map workers have not stopped");
            }
            return;
        }
        int threads = Math.min(2, Math.max(1, Runtime.getRuntime().availableProcessors()));
        workers = workerPool(threads, 0, 128, "Cartography-Map");
        int computeThreads = Math.min(8, Math.max(1, Runtime.getRuntime().availableProcessors() - 2));
        if (computeThreads > 1) {
            ThreadPoolExecutor compute = workerPool(computeThreads - 1, 30, 64, "Cartography-Compute");
            compute.allowCoreThreadTimeOut(true);
            computeWorkers = compute;
        }
        regionSlots = new Semaphore(2);
    }

    private static ThreadPoolExecutor workerPool(int threads, long keepAliveSeconds, int capacity, String name) {
        return new ThreadPoolExecutor(threads, threads, keepAliveSeconds, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(capacity), runnable -> {
                    Thread thread = new Thread(runnable, name);
                    thread.setPriority(Thread.NORM_PRIORITY - 1);
                    thread.setDaemon(true);
                    return thread;
                });
    }

    static void runParallel(int taskCount, Runnable workerLoop) {
        ThreadPoolExecutor pool = computeWorkers;
        if (taskCount <= 1 || pool == null || pool.isShutdown()) {
            workerLoop.run();
            return;
        }
        int helpers = Math.min(taskCount - 1, pool.getMaximumPoolSize());
        List<Future<?>> futures = new ArrayList<>(helpers);
        for (int i = 0; i < helpers; i++) {
            try {
                futures.add(pool.submit(workerLoop));
            } catch (RejectedExecutionException full) {
                break;
            }
        }
        Throwable failure = null;
        boolean interrupted = false;
        try {
            workerLoop.run();
        } catch (RuntimeException | Error error) {
            failure = error;
        }
        // A helper may still be reading the caller's open region file.
        for (Future<?> future : futures) {
            while (true) {
                try {
                    future.get();
                    break;
                } catch (InterruptedException error) {
                    interrupted = true;
                    if (failure == null) failure = error;
                } catch (ExecutionException error) {
                    if (failure == null || error.getCause() instanceof Error) failure = error.getCause();
                    break;
                }
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
        if (failure instanceof Error fatal) throw fatal;
        if (failure instanceof RuntimeException runtime) throw runtime;
        if (failure != null) throw new IllegalStateException("Parallel map work failed", failure);
    }

    private static ThreadPoolExecutor requireWorkers() {
        ThreadPoolExecutor pool = workers;
        if (pool == null) {
            throw new RejectedExecutionException("Map workers are stopped");
        }
        return pool;
    }

    public static void executeMapWork(Runnable job) {
        requireWorkers().execute(job);
    }

    /** Only shutdown and flush may block for queue space. Tick work retries later. */
    public static void executeFinalWork(Runnable job) {
        ThreadPoolExecutor pool = requireWorkers();
        try {
            pool.execute(job);
        } catch (RejectedExecutionException full) {
            try {
                while (!pool.isShutdown()) {
                    if (pool.getQueue().offer(job, 100, TimeUnit.MILLISECONDS)) {
                        if (pool.isShutdown() && pool.remove(job)) throw full;
                        return;
                    }
                }
                throw full;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new RejectedExecutionException(interrupted);
            }
        }
    }

    private static CompletableFuture<Void> settle(Object label, Supplier<CompletableFuture<Void>> save) {
        try {
            return save.get().exceptionally(error -> {
                Cartography.LOGGER.error("Failed to finalize map data for {}", label, error);
                return null;
            });
        } catch (RuntimeException error) {
            Cartography.LOGGER.error("Could not schedule map finalizer for {}", label, error);
            return CompletableFuture.completedFuture(null);
        }
    }

    public static void shutdown() {
        Cartography.shutdownStep("biome GPU", () -> ServerBiomeGpu.stop(Cartography.server()));
        if (workers == null) return;
        List<CompletableFuture<Void>> saves = new ArrayList<>();
        try {
            for (ServerLevel level : Cartography.server().getAllLevels()) {
                saves.add(settle(level.dimension(), () -> {
                    var manager = ((ServerMapManagerHolder) level).cartography$peekMapManager();
                    return manager == null ? CompletableFuture.completedFuture(null)
                            : manager.close(true, ServerMaps::executeFinalWork);
                }));
            }
            saves.add(settle("biome palette", BiomeProfiler::savePalette));
            workers.shutdown();
            if (!workers.awaitTermination(30, TimeUnit.SECONDS)) {
                Cartography.LOGGER.error("Map workers still draining after 30 seconds. Restart waits for termination.");
            } else {
                CompletableFuture.allOf(saves.toArray(new CompletableFuture<?>[0])).join();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            Cartography.LOGGER.error("Interrupted while saving map sources", interrupted);
        } finally {
            if (workers.isTerminated()) workers = null;
            ThreadPoolExecutor compute = computeWorkers;
            computeWorkers = null;
            if (compute != null) {
                compute.shutdown();
                try {
                    compute.awaitTermination(10, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            for (ServerLevel level : Cartography.server().getAllLevels()) {
                Cartography.shutdownStep("map manager", () -> ((ServerMapManagerHolder) level).cartography$clearMapManager());
            }
            var cancelled = List.copyOf(wipes.values());
            wipes.clear();
            cancelled.forEach(future -> future.cancel(false));
        }
    }

    private static final class WorldSource implements ServerMapManager.ChunkSource {
        private final ServerLevel level;
        private final MinecraftServer server;
        private final BiomeModel model;
        private final BiomeRaster raster = new BiomeRaster(BiomeProfiler.palette());
        private final BiomeRaster.Sampler biomeSampler;
        private final Heightmap.Types heightmap;
        private final Path regionDir;
        private final AnvilChunkReader.Context context;
        private boolean gpuReported;
        private boolean fallbackReported;

        WorldSource(ServerLevel level) {
            this.level = level;
            server = level.getServer();
            var biomes = level.getChunkSource().getGenerator().getBiomeSource();
            var climate = BiomeCompat.climateSampler(level);
            var dimension = level.dimensionType();
            int biomeSampleY = dimension.hasCeiling()
                    ? WorldCompat.minBuildHeight(level) + dimension.logicalHeight() / 2
                    : WorldCompat.maxBuildHeight(level);
            var submerged = submergedColumns(level);
            MultiNoiseBiomeSource multiNoise = biomes instanceof MultiNoiseBiomeSource source ? source : null;
            model = BiomeModelCompiler.compile(level, climate, multiNoise, biomeSampleY, submerged != DRY_COLUMNS);
            biomeSampler = coarseBiomeSampler(biomes, climate, biomeSampleY >> 2, submerged);
            boolean allBlocks = Cartography.settings().allBlocks();
            heightmap = allBlocks ? Heightmap.Types.WORLD_SURFACE : Heightmap.Types.MOTION_BLOCKING;
            regionDir = getDimensionDir(level).resolve("region");
            context = AnvilChunkReader.context(level, allBlocks);
        }

        @Override
        public byte[][] coarseBatch(int regionX, int regionZ, BitSet requested) {
            byte[][] results = new byte[MapRegion.CHUNKS][];
            if (requested.isEmpty()) return results;
            int minX = 31;
            int minZ = 31;
            int maxX = 0;
            int maxZ = 0;
            for (int index = requested.nextSetBit(0); index >= 0; index = requested.nextSetBit(index + 1)) {
                minX = Math.min(minX, index & 31);
                minZ = Math.min(minZ, index >> 5);
                maxX = Math.max(maxX, index & 31);
                maxZ = Math.max(maxZ, index >> 5);
            }
            int originX = (regionX * 32 + minX) * 16;
            int originZ = (regionZ * 32 + minZ) * 16;
            int edge = (Math.max(maxX - minX, maxZ - minZ) + 1) * 16;
            byte[] gpu = null;
            BiomeRaster.Input input = null;
            if (model != null) {
                input = raster.gpuInput(originX, originZ, edge);
                long started = System.nanoTime();
                gpu = ServerBiomeGpu.generate(server, model, input);
                if (gpu != null && !gpuReported) {
                    gpuReported = true;
                    Cartography.LOGGER.info("Server GPU biome raster active for {}: {}x{}, {} ms including first request",
                            context.dimension(), edge, edge, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
                } else if (gpu == null && !fallbackReported) {
                    fallbackReported = true;
                    Cartography.LOGGER.info("Server GPU biome raster not available for {}; using CPU material raster", context.dimension());
                }
            }
            if (gpu != null) {
                for (int index = requested.nextSetBit(0); index >= 0; index = requested.nextSetBit(index + 1)) {
                    results[index] = BiomeRaster.chunk(input, gpu, regionX * 32 + (index & 31), regionZ * 32 + (index >> 5));
                }
                return results;
            }
            var cpu = raster.prepare(originX, originZ, edge, biomeSampler);
            AtomicInteger nextRow = new AtomicInteger(minZ);
            int lastRow = maxZ;
            runParallel(maxZ - minZ + 1, () -> {
                int row;
                while ((row = nextRow.getAndIncrement()) <= lastRow) {
                    int start = row * 32;
                    int end = start + 32;
                    for (int index = requested.nextSetBit(start); index >= 0 && index < end; index = requested.nextSetBit(index + 1)) {
                        results[index] = raster.cpuChunk(cpu, regionX * 32 + (index & 31), regionZ * 32 + row);
                    }
                }
            });
            return results;
        }
        private void requireServerThread() {
            if (!server.isSameThread()) throw new IllegalStateException("Live map capture must run on the server thread");
        }

        @Override
        public byte[] captureLive(int x, int z) {
            requireServerThread();
            LevelChunk chunk = level.getChunkSource().getChunkNow(x, z);
            return chunk == null ? null : ChunkPixelRenderer.renderWorldChunk(level, chunk, heightmap);
        }
        @Override
        public List<ServerMapManager.DiskChunk> read(int regionX, int regionZ, BitSet requested)
                throws IOException {
            List<ChunkPos> positions = new ArrayList<>(requested.cardinality());
            for (int index = requested.nextSetBit(0); index >= 0; index = requested.nextSetBit(index + 1)) {
                positions.add(new ChunkPos(regionX * 32 + (index & 31), regionZ * 32 + (index >> 5)));
            }
            List<ServerMapManager.DiskChunk> captures = new ArrayList<>();
            var rasters = AnvilChunkReader.readBatchFromDisk(context, regionDir, positions);
            int deferred = 0;
            for (var raster : rasters) {
                if (raster.deferred()) deferred++;
                int index = MapRegion.index(WorldCompat.chunkX(raster.pos()), WorldCompat.chunkZ(raster.pos()));
                captures.add(new ServerMapManager.DiskChunk(index, () -> {
                    requireServerThread();
                    return raster.capture().apply((state, pos) -> state.getMapColor(level, pos));
                }));
            }
            Cartography.LOGGER.debug("World disk raster {} {}: {} worker-rendered, {} deferred colors",
                    regionX, regionZ, rasters.size() - deferred, deferred);
            return captures;
        }
    }

    static BiomeRaster.Sampler coarseBiomeSampler(BiomeSource biomes, Climate.Sampler climate, int quartY,
                                                  SubmergedColumns submerged) {
        var resolver = BiomeCompat.resolver(biomes, climate);
        return (blockX, blockZ) -> {
            BiomePalette palette = BiomeProfiler.palette();
            var holder = resolver.getNoiseBiome(blockX >> 2, quartY, blockZ >> 2);
            int id = BiomeProfiler.biomeId(holder);
            BiomePalette.Entry entry = palette != null ? palette.entry(id) : null;
            if (id != 0 && (entry == null || !entry.aquatic()) && submerged.isColumnSubmerged(blockX, blockZ)) {
                id |= BiomePalette.SUBMERGED_BIT;
            }
            return id;
        };
    }

    @FunctionalInterface
    interface SubmergedColumns {
        boolean isColumnSubmerged(int blockX, int blockZ);
    }

    @FunctionalInterface
    private interface ColumnDensity {
        double at(int x, int y, int z);
    }

    private static SubmergedColumns submergedColumns(ServerLevel level) {
        if (level.dimensionType().hasCeiling()
                || !(level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator generator)) {
            return DRY_COLUMNS;
        }
        var settings = BiomeCompat.generatorSettings(generator);
        if (!settings.defaultFluid().getFluidState().is(FluidTags.WATER)) {
            return DRY_COLUMNS;
        }
        int minY = WorldCompat.minBuildHeight(level);
        int maxY = WorldCompat.maxBuildHeight(level) - 1;
        int seaLevel = generator.getSeaLevel();
        //? if <1.19 {
        /*return submergedColumns(generator.router(), seaLevel, minY, maxY);
        *///?} else if >=26.3 {
        /*return submergedColumns(settings.noiseRouter(), level.getChunkSource().randomState(), seaLevel, minY, maxY);
        *///?} else {
        return submergedColumns(level.getChunkSource().randomState().router(), seaLevel, minY, maxY);
        //?}
    }

    //? if >=26.3 {
    /*static SubmergedColumns submergedColumns(
            NoiseRouter router, RandomState state, int seaLevel, int minY, int maxY) {
        var depth = state.getSampler(router.depth());
        var context = SamplerContext.EMPTY_UNCACHED;
        return submergedColumns((x, y, z) -> depth.sampleValue(context, x, y, z), seaLevel, minY, maxY);
    }
    *///?} else {
    static SubmergedColumns submergedColumns(NoiseRouter router, int seaLevel, int minY, int maxY) {
        DensityFunction depth = router.depth();
        return submergedColumns((x, y, z) -> depth.compute(new DensityFunction.SinglePointContext(x, y, z)),
                seaLevel, minY, maxY);
    }
    //?}

    private static SubmergedColumns submergedColumns(
            ColumnDensity depth, int seaLevel, int minY, int maxY) {
        if (!BiomeProfiler.hasVerticalDepth(depth.at(0, minY, 0), depth.at(0, maxY, 0))) {
            return DRY_COLUMNS;
        }
        return (x, z) -> depth.at(x, seaLevel, z) < BiomeRaster.SUBMERGED_DEPTH_THRESHOLD;
    }

    public static void tick(ServerLevel level) {
        ServerMapManager manager = ((ServerMapManagerHolder) level).cartography$peekMapManager();
        if (manager != null) {
            manager.tick(level.getGameTime());
        }
    }

    public static void markChunkDirty(ServerLevel level, ServerMapManager manager, ChunkPos pos) {
        manager.refresh(WorldCompat.chunkX(pos), WorldCompat.chunkZ(pos),
                level.getGameTime() + Math.max(0L, Cartography.settings().refreshSeconds() * 20L));
    }

    public static CompletableFuture<Void> prepare(ServerLevel level, Collection<MapCoverage> areas) {
        return prepare(level, areas, MapDetail.empty(), false);
    }

    public static CompletableFuture<Void> prepare(ServerLevel level, Collection<MapCoverage> areas, int focusX, int focusZ) {
        return prepare(level, areas, Map.of(), false, MapRegionVersion.key(focusX >> 9, focusZ >> 9));
    }

    public static CompletableFuture<Void> prepare(
            ServerLevel level, Collection<MapCoverage> areas, MapDetail detail, boolean regenerateCoarse) {
        return prepare(level, areas, detail == null ? Map.of() : detail.regions(), regenerateCoarse);
    }

    public static CompletableFuture<Void> prepare(
            ServerLevel level, Collection<MapCoverage> areas, Map<Long, BitSet> detail, boolean regenerateCoarse) {
        return prepare(level, areas, detail, regenerateCoarse, null);
    }

    private static CompletableFuture<Void> prepare(ServerLevel level, Collection<MapCoverage> areas,
            Map<Long, BitSet> detail, boolean regenerateCoarse, Long focus) {
        try {
            Map<Long, ServerMapManager.Request> requests = new LinkedHashMap<>();
            MapCoverage.enumerate(areas, (coverage, key) ->
                    requests.computeIfAbsent(key, ignored -> new ServerMapManager.Request()).coarse
                            .or(coverage.chunks((int) (long) key, (int) (key >> 32))), requests::size);
            if (!regenerateCoarse) {
                detail.forEach((region, chunks) -> {
                    ServerMapManager.Request request = requests.get(region);
                    if (request == null || chunks.length() > 1024) {
                        throw new IllegalArgumentException("Detail chunks outside map coverage");
                    }
                    BitSet outside = (BitSet) chunks.clone();
                    outside.andNot(request.coarse);
                    if (!outside.isEmpty()) {
                        throw new IllegalArgumentException("Detail chunks outside map coverage");
                    }
                    request.detail.or(chunks);
                });
            }
            requests.values().forEach(request -> request.regenerateCoarse = regenerateCoarse);
            ServerMapManager manager = getManager(level);
            Map<Long, ServerMapManager.Request> ordered = requests;
            if (focus != null) {
                int x = (int) (long) focus;
                int z = (int) (focus >> 32);
                ordered = new LinkedHashMap<>();
                var sorted = new ArrayList<>(requests.keySet());
                sorted.sort(Comparator.comparingLong(key -> ServerMapManager.distanceSquared(key, x, z)));
                for (long key : sorted) {
                    ordered.put(key, requests.get(key));
                }
            }
            return manager.request(ordered).whenComplete((unused, error) -> {
                while (error instanceof CompletionException && error.getCause() != null) {
                    error = error.getCause();
                }
                if (error != null && !(error instanceof CancellationException)) {
                    Cartography.LOGGER.error("Could not prepare map coverage", error);
                }
            });
        } catch (IllegalArgumentException error) {
            Cartography.LOGGER.error("Map coverage rejected: {}", error.getMessage());
            return CompletableFuture.failedFuture(error);
        }
    }
}
