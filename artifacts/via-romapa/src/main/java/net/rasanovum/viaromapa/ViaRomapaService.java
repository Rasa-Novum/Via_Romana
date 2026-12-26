package net.rasanovum.viaromapa;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.rasanovum.cartography.map.*;
import net.rasanovum.cartography.map.storage.ServerMapManager;
import net.rasanovum.rosetta.network.RosettaNetwork;
import net.rasanovum.viaromapa.network.ViaRomapaRequestC2S;
import net.rasanovum.viaromapa.network.ViaRomapaResponseS2C;

public final class ViaRomapaService {
    public static final int MIN_REGION_COORD = Math.floorDiv(-30_000_000, 512);
    public static final int MAX_REGION_COORD = Math.floorDiv(30_000_000, 512);
    // Reserve space for padding and other sources in the shared dimension store.
    public static final int MAX_EXPLORED_REGIONS = MapCoverage.MAX_REGIONS / 2;
    private static final int MAX_REQUEST_REGIONS = 256;
    private static final int RATE_WINDOW_TICKS = 20;
    private static final int MAX_REQUESTS_PER_WINDOW = 10;
    private static final int EXPLORED_MAGIC = 0x574D4150;
    private static final int EXPLORED_VERSION = 1;
    private static final int SAVE_INTERVAL_TICKS = 200;
    private static final int MAX_QUEUED_REGIONS = 512;

    // One FIFO orders reads, replacements and deletions even across reconnects.
    private static final ThreadPoolExecutor HISTORY_IO = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(32), task -> {
                Thread thread = new Thread(task, "ViaRomapa-history");
                thread.setDaemon(true);
                return thread;
            });

    static {
        HISTORY_IO.allowCoreThreadTimeOut(true);
    }

    private record PlayerDimension(UUID playerId, ResourceKey<Level> dimension) {}
    private enum Rejection { INVALID, RATE_LIMIT, PENDING_CAP, PREPARATION_FAILED, EXPLORATION_QUOTA }

    private record Location(ResourceKey<Level> dimension, int x, int z) {}

    private static final class RateLimit {
        int windowStart = Integer.MIN_VALUE;
        int count;
        final Map<Rejection, Integer> rejectionLogs = new EnumMap<>(Rejection.class);

        boolean allow(int tick) {
            if (windowStart == Integer.MIN_VALUE || tick - windowStart >= RATE_WINDOW_TICKS) {
                windowStart = tick;
                count = 0;
            }
            if (count >= MAX_REQUESTS_PER_WINDOW) {
                return false;
            }
            count++;
            return true;
        }
    }

    private static final class ExplorationHistory {
        final LinkedHashSet<Long> regions = new LinkedHashSet<>();
        boolean dirty;
        boolean unreadable;
        boolean loading;
        boolean writing;
        boolean departed;

        long[] snapshot() {
            return regions.stream().mapToLong(Long::longValue).toArray();
        }
    }

    private static final Map<PlayerDimension, ExplorationHistory> explored = new HashMap<>();
    private static final Map<ResourceKey<Level>, CompletableFuture<Void>> resets = new HashMap<>();
    private static final Map<UUID, RateLimit> rateLimits = new HashMap<>();
    private static final Map<UUID, Location> prewarmed = new HashMap<>();

    private static final Map<ResourceKey<Level>, Long> authorizationRevisions = new HashMap<>();

    public static final MapSource SOURCE = MapSource.regions(ViaRomapaService::canViewRegion,
            level -> authorizationRevisions.getOrDefault(level.dimension(), 0L));

    private static void authorizationChanged(ResourceKey<Level> dimension) {
        authorizationRevisions.merge(dimension, 1L, Long::sum);
    }

    private ViaRomapaService() {}

    private static boolean canViewRegion(ServerLevel level, ServerPlayer player, int regionX, int regionZ) {
        var history = explored.get(new PlayerDimension(player.getUUID(), level.dimension()));
        return history != null && history.regions.contains(MapRegionVersion.key(regionX, regionZ));
    }

    private static Path exploredDir(ServerLevel level) {
        return ServerMaps.getDimensionDir(level).resolve("via_romapa").resolve("explored");
    }

    private static Path exploredFile(ServerLevel level, UUID playerId) {
        return exploredDir(level).resolve(playerId + ".dat");
    }

    private static ExplorationHistory history(ServerLevel level, ServerPlayer player) {
        PlayerDimension key = new PlayerDimension(player.getUUID(), level.dimension());
        ExplorationHistory current = explored.get(key);
        if (current != null) {
            current.departed = false;
            return current.loading ? null : current;
        }
        if (HISTORY_IO.getQueue().remainingCapacity() == 0) return null;
        Path file = exploredFile(level, key.playerId());
        var pending = new ExplorationHistory();
        pending.loading = true;
        explored.put(key, pending);
        CompletableFuture.supplyAsync(() -> readExplored(file), HISTORY_IO).whenCompleteAsync((loaded, error) -> {
            if (error != null) {
                explored.remove(key, pending);
                ViaRomapa.LOGGER.warn("Failed to read {}", file, error);
                return;
            }
            if (!explored.replace(key, pending, loaded)) return;
            if (!loaded.regions.isEmpty()) authorizationChanged(key.dimension());
            if (level.players().contains(player)) prewarmAround(level, player);
        }, level.getServer());
        return null;
    }

    private static ExplorationHistory readExplored(Path file) {
        var history = new ExplorationHistory();
        var regions = history.regions;
        try (var input = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            if (input.readInt() != EXPLORED_MAGIC || input.readInt() != EXPLORED_VERSION) {
                throw new IOException("Unsupported explored via-romapa format");
            }
            int count = input.readInt();
            if (count < 0 || count > MAX_EXPLORED_REGIONS) {
                throw new IOException("Invalid explored region count: " + count);
            }
            for (int i = 0; i < count; i++) {
                long key = input.readLong();
                int x = (int) key;
                int z = (int) (key >> 32);
                if (x < MIN_REGION_COORD || x > MAX_REGION_COORD || z < MIN_REGION_COORD || z > MAX_REGION_COORD
                        || !regions.add(key)) {
                    throw new IOException("Invalid explored region key");
                }
            }
            if (input.read() != -1) {
                throw new IOException("Unexpected trailing explored region data");
            }
        } catch (NoSuchFileException ignored) {
            return history;
        } catch (IOException error) {
            history.unreadable = true;
            regions.clear();
            ViaRomapa.LOGGER.warn("Failed to load explored via-romapa regions from {}", file, error);
            return history;
        }
        return history;
    }

    private static boolean saveExplored(Path file, long[] regions) {
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.createDirectories(file.getParent());
            try (var output = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temporary)))) {
                output.writeInt(EXPLORED_MAGIC);
                output.writeInt(EXPLORED_VERSION);
                output.writeInt(regions.length);
                for (long key : regions) {
                    output.writeLong(key);
                }
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            ViaRomapa.LOGGER.debug("Saved explored via-romapa history to {}: records={}, bytes={}",
                    file, regions.length, 12L + 8L * regions.length);
            return true;
        } catch (IOException error) {
            ViaRomapa.LOGGER.warn("Failed to save explored via-romapa regions to {}", file, error);
            return false;
        } finally {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException error) {
                ViaRomapa.LOGGER.warn("Failed to delete temporary explored via-romapa file {}", temporary, error);
            }
        }
    }

    private static void flush(ServerLevel level, UUID playerId) {
        if (resets.containsKey(level.dimension())) return;
        for (var entry : List.copyOf(explored.entrySet())) {
            var key = entry.getKey();
            var history = entry.getValue();
            if (!history.dirty || history.writing || !key.dimension().equals(level.dimension())
                    || playerId != null && !key.playerId().equals(playerId)
                    || HISTORY_IO.getQueue().remainingCapacity() == 0) continue;
            Path file = exploredFile(level, key.playerId());
            long[] snapshot = history.snapshot();
            history.writing = true;
            CompletableFuture.supplyAsync(() -> saveExplored(file, snapshot), HISTORY_IO)
                    .whenCompleteAsync((saved, error) -> {
                        if (explored.get(key) != history) return;
                        history.writing = false;
                        if (error != null) ViaRomapa.LOGGER.warn("Failed to write {}", file, error);
                        if (!Boolean.TRUE.equals(saved)) return;
                        // A later admission still needs its own flush.
                        history.dirty = history.regions.size() != snapshot.length;
                        if (history.departed && !history.dirty) {
                            explored.remove(key);
                            authorizationChanged(key.dimension());
                        }
                    }, level.getServer());
        }
    }

    public static void flush(MinecraftServer server, UUID playerId) {
        for (ServerLevel level : server.getAllLevels()) {
            flush(level, playerId);
        }
    }

    // Reset and shutdown can wait because the I/O worker never calls back into the server.
    private static void finishIo(Runnable task) {
        try {
            HISTORY_IO.execute(task);
        } catch (RejectedExecutionException full) {
            try {
                HISTORY_IO.getQueue().put(task);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new CompletionException(interrupted);
            }
        }
    }

    static void stop(MinecraftServer server) {
        for (var entry : explored.entrySet()) {
            var key = entry.getKey();
            var history = entry.getValue();
            if (!history.dirty) continue;
            ServerLevel level = server.getLevel(key.dimension());
            if (level == null) continue;
            Path file = exploredFile(level, key.playerId());
            long[] snapshot = history.snapshot();
            CompletableFuture.runAsync(() -> saveExplored(file, snapshot), ViaRomapaService::finishIo).join();
        }
        CompletableFuture.runAsync(() -> {}, ViaRomapaService::finishIo).join();
        clearAll();
    }

    private static void logRejection(ServerLevel level, UUID playerId, Rejection reason) {
        int tick = level.getServer().getTickCount();
        var logs = rateLimits.computeIfAbsent(playerId, ignored -> new RateLimit()).rejectionLogs;
        Integer last = logs.get(reason);
        if (last == null || tick - last >= RATE_WINDOW_TICKS) {
            logs.put(reason, tick);
            ViaRomapa.LOGGER.debug("Rejected via-romapa request for {} in {}: {}", playerId, level.dimension(), reason);
        }
    }

    private static boolean reject(ServerLevel level, ServerPlayer player, int requestId,
            ResourceKey<Level> dimension, MapCoverage coverage, int remaining, Rejection reason) {
        if (reason != null) logRejection(level, player.getUUID(), reason);
        reply(player, requestId, dimension, coverage, false, remaining);
        return false;
    }

    public static void handleRequest(ServerLevel level, ServerPlayer player, ViaRomapaRequestC2S packet) {
        if (resets.containsKey(level.dimension())) {
            reject(level, player, packet.requestId(), packet.dimension(), new MapCoverage(0, 0, 0, 0), -1, null);
            return;
        }
        Rejection rejection = null;
        if (!packet.dimension().equals(level.dimension()) || !valid(packet)) {
            rejection = Rejection.INVALID;
        } else if (!rateLimits.computeIfAbsent(player.getUUID(), ignored -> new RateLimit())
                .allow(level.getServer().getTickCount())) {
            rejection = Rejection.RATE_LIMIT;
        }
        if (rejection != null) {
            reject(level, player, packet.requestId(), packet.dimension(), new MapCoverage(0, 0, 0, 0), -1, rejection);
            return;
        }
        var history = history(level, player);
        if (history == null) {
            reject(level, player, packet.requestId(), packet.dimension(), new MapCoverage(0, 0, 0, 0), -1, null);
            return;
        }
        admit(level, player, history, packet.requestId(), packet.minRegionX(), packet.minRegionZ(),
                packet.maxRegionX(), packet.maxRegionZ());
    }

    private static boolean admit(ServerLevel level, ServerPlayer player, ExplorationHistory history, int requestId,
            int minX, int minZ, int maxX, int maxZ) {
        UUID playerId = player.getUUID();
        var regions = history.regions;
        ServerMapManager manager = ServerMaps.getManager(level);
        int newCount = 0;
        int prepareMinX = Integer.MAX_VALUE;
        int prepareMinZ = Integer.MAX_VALUE;
        int prepareMaxX = Integer.MIN_VALUE;
        int prepareMaxZ = Integer.MIN_VALUE;
        for (int z = minZ; z <= maxZ; z++) {
            for (int x = minX; x <= maxX; x++) {
                boolean known = regions.contains(MapRegionVersion.key(x, z));
                if (!known) {
                    newCount++;
                }
                // Admission can survive a shutdown that interrupted terrain preparation.
                if (!known || !manager.isFullyPrepared(x, z)) {
                    prepareMinX = Math.min(prepareMinX, x);
                    prepareMinZ = Math.min(prepareMinZ, z);
                    prepareMaxX = Math.max(prepareMaxX, x);
                    prepareMaxZ = Math.max(prepareMaxZ, z);
                }
            }
        }
        MapCoverage coverage = wholeRegionCoverage(minX, minZ, maxX, maxZ);
        int remaining = MAX_EXPLORED_REGIONS - regions.size();
        if (newCount > remaining) {
            return reject(level, player, requestId, level.dimension(), coverage, remaining, Rejection.EXPLORATION_QUOTA);
        }
        if (prepareMinX <= prepareMaxX) {
            if (manager.pendingRegions() >= MAX_QUEUED_REGIONS) {
                return reject(level, player, requestId, level.dimension(), coverage, -1, Rejection.PENDING_CAP);
            }
            MapCoverage prepareCoverage = wholeRegionCoverage(prepareMinX, prepareMinZ, prepareMaxX, prepareMaxZ);
            CompletableFuture<Void> future = requestId == 0
                    ? ServerMaps.prepare(level, List.of(prepareCoverage))
                    : ServerMaps.prepare(level, List.of(prepareCoverage),
                            ((minX + maxX) << 8) + 256, ((minZ + maxZ) << 8) + 256);
            if (future.isCompletedExceptionally()) {
                return reject(level, player, requestId, level.dimension(), coverage, -1, Rejection.PREPARATION_FAILED);
            }
            if (requestId == 0) {
                Location attempt = prewarmed.get(playerId);
                future.exceptionallyAsync(error -> {
                    // Leave newer attempts intact when scheduling a retry.
                    if (attempt != null && prewarmed.get(playerId) == attempt) prewarmed.remove(playerId);
                    return null;
                }, level.getServer());
            }
        }
        if (newCount > 0) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    regions.add(MapRegionVersion.key(x, z));
                }
            }
            history.dirty = !history.unreadable;
            authorizationChanged(level.dimension());
            ViaRomapa.LOGGER.debug("Admitted via-romapa batch for {} in {}: new={}, explored={}, pending={}",
                    playerId, level.dimension(), newCount, regions.size(), manager.pendingRegions());
        }
        reply(player, requestId, level.dimension(), coverage, true, remaining - newCount);
        return true;
    }

    private static MapCoverage wholeRegionCoverage(int minX, int minZ, int maxX, int maxZ) {
        return new MapCoverage(minX << 9, minZ << 9, (maxX << 9) + 511, (maxZ << 9) + 511);
    }

    public static void prewarmAround(ServerLevel level, ServerPlayer player) {
        if (resets.containsKey(level.dimension())) {
            return;
        }
        var history = history(level, player);
        if (history == null) return;
        int x = player.blockPosition().getX() >> 9;
        int z = player.blockPosition().getZ() >> 9;
        Location location = new Location(level.dimension(), x, z);
        if (location.equals(prewarmed.get(player.getUUID()))) {
            return;
        }
        var regions = history.regions;
        int remaining = MAX_EXPLORED_REGIONS - regions.size();
        int radius = remaining < 25 ? 0 : 2;
        if (remaining == 0 && !regions.contains(MapRegionVersion.key(x, z))) {
            reject(level, player, 0, level.dimension(), wholeRegionCoverage(x, z, x, z), 0, null);
            prewarmed.put(player.getUUID(), location);
            return;
        }
        prewarmed.put(player.getUUID(), location);
        if (!admit(level, player, history, 0, clampRegion(x - radius), clampRegion(z - radius),
                clampRegion(x + radius), clampRegion(z + radius))) {
            prewarmed.remove(player.getUUID());
        }
    }

    private static int clampRegion(int region) {
        return Math.max(MIN_REGION_COORD, Math.min(MAX_REGION_COORD, region));
    }

    private static boolean valid(ViaRomapaRequestC2S packet) {
        return packet.minRegionX() <= packet.maxRegionX() && packet.minRegionZ() <= packet.maxRegionZ()
                && packet.minRegionX() >= MIN_REGION_COORD && packet.maxRegionX() <= MAX_REGION_COORD
                && packet.minRegionZ() >= MIN_REGION_COORD && packet.maxRegionZ() <= MAX_REGION_COORD
                && (long) (packet.maxRegionX() - packet.minRegionX() + 1)
                        * (packet.maxRegionZ() - packet.minRegionZ() + 1) <= MAX_REQUEST_REGIONS;
    }

    private static void reply(ServerPlayer player, int requestId, ResourceKey<Level> dimension,
            MapCoverage coverage, boolean accepted, int remaining) {
        RosettaNetwork.sendToPlayer(new ViaRomapaResponseS2C(requestId, dimension,
                coverage.minX(), coverage.minZ(), coverage.maxX(), coverage.maxZ(), accepted, remaining), player);
    }

    public static void tick(ServerLevel level) {
        if (resets.containsKey(level.dimension())) {
            return;
        }
        if (level.getGameTime() % SAVE_INTERVAL_TICKS == 0) {
            flush(level, null);
        }
        if (level.getGameTime() % 40 != 0) {
            return;
        }
        for (ServerPlayer player : level.players()) {
            prewarmAround(level, player);
        }
    }

    public static void clear(ServerPlayer player) {
        UUID playerId = player.getUUID();
        explored.entrySet().removeIf(entry -> {
            if (!entry.getKey().playerId().equals(playerId)) return false;
            if (entry.getValue().dirty) {
                entry.getValue().departed = true;
                return false;
            }
            authorizationChanged(entry.getKey().dimension());
            return true;
        });
        rateLimits.remove(playerId);
        prewarmed.remove(playerId);
    }

    public static CompletableFuture<Void> resetDimension(ServerLevel level) {
        ResourceKey<Level> dimension = level.dimension();
        CompletableFuture<Void> existing = resets.get(dimension);
        if (existing != null) {
            return existing.copy();
        }
        CompletableFuture<Void> result = new CompletableFuture<>();
        resets.put(dimension, result);
        Path directory = exploredDir(level);
        ServerMaps.wipeData(level)
                .thenRunAsync(() -> {
                    if (resets.get(dimension) != result) throw new CancellationException();
                    clearDimensionState(dimension);
                }, level.getServer())
                .thenRunAsync(() -> deleteExploredFiles(directory), ViaRomapaService::finishIo)
                .whenCompleteAsync((unused, error) -> {
                    if (!resets.remove(dimension, result)) return;
                    if (error == null) {
                        level.players().forEach(TerrainStreamService::resetPlayerCache);
                        ViaRomapa.LOGGER.info("Reset via-romapa explored history and terrain cache for {}", dimension);
                        result.complete(null);
                    } else {
                        ViaRomapa.LOGGER.error("Failed to reset via-romapa data for {}", dimension, error);
                        result.completeExceptionally(error);
                    }
                }, level.getServer());
        return result.copy();
    }

    private static void clearDimensionState(ResourceKey<Level> dimension) {
        explored.keySet().removeIf(entry -> entry.dimension().equals(dimension));
        prewarmed.values().removeIf(location -> location.dimension().equals(dimension));
        authorizationChanged(dimension);
    }

    private static void deleteExploredFiles(Path directory) {
        if (!Files.exists(directory)) {
            return;
        }
        try (var entries = Files.list(directory)) {
            for (Path entry : entries.toList()) {
                if (Files.isRegularFile(entry)) {
                    Files.deleteIfExists(entry);
                }
            }
        } catch (NoSuchFileException ignored) {
        } catch (IOException error) {
            throw new CompletionException(error);
        }
    }

    public static void clearAll() {
        explored.keySet().forEach(entry -> authorizationChanged(entry.dimension()));
        explored.clear();
        resets.values().forEach(reset -> reset.cancel(false));
        resets.clear();
        rateLimits.clear();
        prewarmed.clear();
    }
}
