package net.rasanovum.cartography.map;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.rasanovum.cartography.Cartography;
import net.rasanovum.cartography.map.storage.ServerMapManager;
import net.rasanovum.cartography.map.terrain.TerrainSection;
import net.rasanovum.cartography.network.packets.*;
import net.rasanovum.rosetta.network.RosettaNetwork;
import net.rasanovum.rosetta.util.EntityCompat;

public final class TerrainStreamService {
    private static final int DEFAULT_BYTES_PER_TICK = 128 * 1024;
    private static final int GLOBAL_BYTES_PER_TICK = 512 * 1024;
    private static final int MANIFEST_RETRY_TICKS = 60;
    private static final TerrainStreamQueue.Budget READ_AHEAD = new TerrainStreamQueue.Budget(16 * 1024 * 1024);
    private static final Map<ServerLevel, Dimension> dimensions = new HashMap<>();
    private static final Map<UUID, Delivery> players = new LinkedHashMap<>();
    private static final List<MapSource> sources = new CopyOnWriteArrayList<>();
    private static long nextEpoch;
    private static int budgetTick = Integer.MIN_VALUE;
    private static int globalBudget;
    private static int manifestPages;

    private static final class Dimension {
        ServerMapManager manager;
        long publicationRevision = -1;
        List<Long> authorizationRevisions = List.of();
        Map<Long, MapRegionVersion> manifest = Map.of();
        long manifestNanos;
        long authorizationNanos;
        int rebuilds;
        int manifestUpdates;
        int sentSections;
        long sentBytes;
        int lastReportTick;
    }

    private static final class Delivery {
        ServerPlayer player;
        ServerLevel level;
        int requestTick = Integer.MIN_VALUE;
        int requests;
        long epoch;
        int rate = DEFAULT_BYTES_PER_TICK;
        int offset;
        boolean acknowledged;
        int manifestSentTick;
        boolean reset;
        final Map<Long, MapRegionVersion> manifest = new LinkedHashMap<>();
        final Set<Long> changes = new LinkedHashSet<>();
        List<Long> inventory;
        int part;
        ServerMapManager manager;
        long sectionBatch;
        int failedUntil;
        TerrainStreamQueue queue;
        TerrainStreamQueue.Section section;

        void cancel() {
            if (queue != null) {
                queue.cancel();
            }
            queue = null;
            failedUntil = 0;
            releaseSection();
            offset = 0;
        }

        void releaseSection() {
            if (section != null) {
                section.close();
                section = null;
            }
        }
    }

    private TerrainStreamService() {}

    /** Replaces all sources. Use addSource to share authorization with other mods. */
    public static synchronized void setSource(MapSource mapSource) {
        Objects.requireNonNull(mapSource);
        requireInactive();
        sources.clear();
        sources.add(mapSource);
    }

    public static synchronized void addSource(MapSource mapSource) {
        Objects.requireNonNull(mapSource);
        requireInactive();
        if (!sources.contains(mapSource)) {
            sources.add(mapSource);
        }
    }

    private static void requireInactive() {
        if (!players.isEmpty() || !dimensions.isEmpty()) {
            throw new IllegalStateException("Cannot replace an active map source");
        }
    }

    public static void setRate(ServerPlayer player, int kibibytes) {
        if (!players.containsKey(player.getUUID())) syncPlayer(player);
        players.get(player.getUUID()).rate = kibibytes * 1024;
    }

    public static void resetPlayerCache(ServerPlayer player) {
        syncPlayer(player);
        players.get(player.getUUID()).reset = true;
    }

    public static void syncPlayer(ServerPlayer player) {
        Delivery delivery = players.computeIfAbsent(player.getUUID(), ignored -> new Delivery());
        resetDelivery(delivery, player, EntityCompat.getPlayerServerLevel(player));
    }

    private static void resetDelivery(Delivery delivery, ServerPlayer player, ServerLevel level) {
        delivery.cancel();
        delivery.player = player;
        delivery.level = level;
        delivery.requestTick = Integer.MIN_VALUE;
        delivery.epoch = 0;
        delivery.inventory = null;
        delivery.changes.clear();
        delivery.manifest.clear();
        delivery.sectionBatch = 0;
        delivery.acknowledged = false;
        delivery.manifestSentTick = Integer.MIN_VALUE;
        dimensions.computeIfAbsent(delivery.level, ignored -> new Dimension());
    }

    public static boolean isCurrentPlayer(ServerPlayer player) {
        return EntityCompat.getPlayerServerLevel(player).players().stream().anyMatch(current -> current == player);
    }

    public static void clearPlayer(ServerPlayer player) {
        Delivery delivery = players.get(player.getUUID());
        if (delivery != null && delivery.player == player) {
            clearPlayer(player.getUUID());
        }
    }

    public static void clearPlayer(UUID playerId) {
        Delivery delivery = players.remove(playerId);
        if (delivery != null) delivery.cancel();
    }

    private static boolean allowRequest(Delivery delivery, ServerLevel level) {
        int tick = level.getServer().getTickCount();
        if (delivery.requestTick != tick) {
            delivery.requestTick = tick;
            delivery.requests = 0;
        }
        return ++delivery.requests <= 8;
    }

    private static boolean authorize(Delivery delivery, Dimension state, Collection<Long> keys, boolean full) {
        boolean changed = false;
        for (long key : keys) {
            MapRegionVersion region = state.manifest.get(key);
            if (region != null
                    && sources.stream().anyMatch(source -> source.canViewRegion(delivery.level, delivery.player, region.x(), region.z()))) {
                if (region.equals(delivery.manifest.put(key, region))) continue;
            } else if (delivery.manifest.remove(key) == null) {
                continue;
            }
            if (!full) delivery.changes.add(key);
            changed = true;
        }
        return changed;
    }

    private static void publish(Delivery delivery, Dimension state) {
        delivery.cancel();
        delivery.manager = state.manager;
        delivery.sectionBatch = 0;
        delivery.epoch = ++nextEpoch;
        delivery.acknowledged = false;
        delivery.inventory = new ArrayList<>(delivery.manifest.keySet());
        delivery.part = 0;
        delivery.changes.clear();
    }

    private static void sendManifestPages(Delivery delivery, int tick) {
        int page = MapManifestS2C.PAGE_SIZE;
        for (int sent = 0; sent < 8 && manifestPages > 0; sent++) {
            boolean full = delivery.inventory != null;
            if (!full && delivery.changes.isEmpty()) return;
            List<MapRegionVersion> updated = new ArrayList<>();
            List<Long> removed = new ArrayList<>();
            int parts = 0;
            if (full) {
                int size = delivery.inventory.size();
                parts = Math.max(1, (size + page - 1) / page);
                int start = delivery.part * page;
                for (int i = start; i < Math.min(start + page, size); i++) {
                    var region = delivery.manifest.get(delivery.inventory.get(i));
                    if (region != null) updated.add(region);
                }
            } else {
                var iterator = delivery.changes.iterator();
                while (iterator.hasNext() && updated.size() + removed.size() < page) {
                    long key = iterator.next();
                    iterator.remove();
                    var region = delivery.manifest.get(key);
                    if (region == null) removed.add(key);
                    else updated.add(region);
                }
            }
            RosettaNetwork.sendToPlayer(new MapManifestS2C(delivery.level.dimension(), delivery.manager.world(),
                    delivery.epoch, full ? delivery.part : 0, parts, delivery.reset, updated, removed), delivery.player);
            delivery.reset = false;
            manifestPages--;
            if (full && ++delivery.part == parts) {
                delivery.inventory = null;
                delivery.manifestSentTick = tick;
            }
        }
    }

    private static Delivery packetDelivery(ServerLevel level, ServerPlayer player) {
        Delivery delivery = players.get(player.getUUID());
        if (delivery == null || delivery.level != level) return null;
        if (delivery.player != player) {
            if (!isCurrentPlayer(player)) return null;
            delivery.player = player;
        }
        return delivery;
    }

    public static void requestSections(ServerLevel level, ServerPlayer player, MapSectionRequestC2S packet) {
        Delivery delivery = packetDelivery(level, player);
        if (delivery == null || delivery.epoch != packet.epoch() || !allowRequest(delivery, level)) {
            return;
        }
        delivery.acknowledged = true;
        // A newer batch supersedes the sole outstanding request.
        if (packet.batch() <= delivery.sectionBatch) return;
        delivery.cancel();
        delivery.sectionBatch = packet.batch();
        var requested = new LinkedHashSet<TerrainStreamQueue.Source>();
        for (var entry : packet.entries()) {
            var source = new TerrainStreamQueue.Source(entry.section(), entry.x(), entry.z(), entry.revision());
            if (sectionAuthorized(delivery, source)) requested.add(source);
        }
        if (requested.isEmpty()) {
            RosettaNetwork.sendToPlayer(MapSectionS2C.finished(delivery.epoch, delivery.sectionBatch), player);
            return;
        }
        var store = delivery.manager.terrainStore();
        delivery.queue = new TerrainStreamQueue(requested, source -> {
            try {
                return store.readSection(source.x(), source.z(), source.section(), source.revision());
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        }, ServerMaps::executeMapWork, READ_AHEAD);
        delivery.queue.fill();
    }

    private static boolean sectionAuthorized(Delivery delivery, TerrainStreamQueue.Source source) {
        var current = delivery.manifest.get(MapRegionVersion.key(source.x(), source.z()));
        return current != null && source.revision() == (source.section() == TerrainSection.BIOME
                ? current.source()
                : current.terrain());
    }

    public static void tick(ServerLevel level) {
        for (ServerPlayer player : level.players()) {
            Delivery delivery = players.get(player.getUUID());
            if (delivery == null) continue;
            if (delivery.level != level) {
                resetDelivery(delivery, player, level);
            } else {
                delivery.player = player;
            }
        }
        Dimension state = dimensions.get(level);
        if (state == null) {
            return;
        }
        int tick = level.getServer().getTickCount();
        ServerMapManager manager = ServerMaps.getManager(level);
        if (state.manager != manager) {
            state.manager = manager;
            state.publicationRevision = -1;
        }
        List<Long> authorizationRevisions = sources.stream().map(source -> source.authorizationRevision(level)).toList();
        boolean authorizationChanged = !authorizationRevisions.equals(state.authorizationRevisions)
                || authorizationRevisions.stream().anyMatch(value -> value < 0);
        state.authorizationRevisions = authorizationRevisions;
        Collection<Long> candidates = authorizationChanged ? state.manifest.keySet() : List.of();
        long revision = manager.publicationRevision();
        if (revision != state.publicationRevision) {
            long started = System.nanoTime();
            var previous = state.manifest;
            state.manifest = manager.allManifest();
            List<Long> changedKeys = new ArrayList<>();
            state.manifest.forEach((key, region) -> {
                if (authorizationChanged || !region.equals(previous.get(key))) changedKeys.add(key);
            });
            for (long key : previous.keySet()) {
                if (!state.manifest.containsKey(key)) changedKeys.add(key);
            }
            candidates = changedKeys;
            state.publicationRevision = revision;
            state.manifestNanos += System.nanoTime() - started;
            state.rebuilds++;
        }
        if (tick != budgetTick) {
            budgetTick = tick;
            globalBudget = GLOBAL_BYTES_PER_TICK;
            manifestPages = 32;
        }
        for (ServerPlayer player : level.players()) {
            Delivery delivery = players.get(player.getUUID());
            if (manager.world() == null || delivery == null || delivery.level != level) {
                continue;
            }
            boolean full = delivery.epoch == 0 || delivery.manager != manager;
            if (full || !candidates.isEmpty()) {
                long authorizationStarted = System.nanoTime();
                if (full) delivery.manifest.clear();
                boolean updated = authorize(delivery, state, full ? state.manifest.keySet() : candidates, full);
                state.authorizationNanos += System.nanoTime() - authorizationStarted;
                if (full || updated && !delivery.acknowledged && delivery.inventory == null) {
                    publish(delivery, state);
                } else if (updated) {
                    state.manifestUpdates++;
                }
            } else
                if (!delivery.acknowledged && delivery.inventory == null
                        && tick - delivery.manifestSentTick >= MANIFEST_RETRY_TICKS) {
                            publish(delivery, state);
                        }
            sendManifestPages(delivery, tick);
        }
        int active = (int) players.values().stream()
                .filter(delivery -> delivery.queue != null)
                .count();
        int share = GLOBAL_BYTES_PER_TICK / Math.max(1, active);
        int activeDeliveries = 0;
        for (ServerPlayer player : level.players()) {
            Delivery delivery = players.get(player.getUUID());
            if (delivery == null || delivery.queue == null || delivery.level != level) {
                continue;
            }
            activeDeliveries++;
            delivery.queue.fill();
            int allowance = Math.min(share, Math.min(delivery.rate, globalBudget));
            while (allowance > 64) {
                if (delivery.section == null) {
                    delivery.section = delivery.queue.poll();
                    delivery.offset = 0;
                    if (delivery.section == null) break;
                    delivery.queue.fill();
                }
                var source = delivery.section.source();
                // A manifest delta can revoke an already-read section before it reaches the wire.
                if (!sectionAuthorized(delivery, source)) {
                    delivery.releaseSection();
                    continue;
                }
                byte[] data = delivery.section.bytes();
                int length = Math.min(Math.min(MapSectionS2C.FRAGMENT, data.length - delivery.offset), allowance - 48);
                byte[] fragment = Arrays.copyOfRange(data, delivery.offset, delivery.offset + length);
                RosettaNetwork.sendToPlayer(new MapSectionS2C(delivery.epoch, delivery.sectionBatch,
                        source.x(), source.z(), source.section(), source.revision(), data.length, delivery.offset, fragment), player);
                delivery.offset += length;
                allowance -= length + 48;
                globalBudget -= length + 48;
                state.sentBytes += length;
                if (delivery.offset == data.length) {
                    state.sentSections++;
                    delivery.releaseSection();
                }
            }
            delivery.queue.fill();
            if (delivery.section == null && delivery.queue.complete()) {
                if (delivery.queue.error != null) {
                    if (delivery.failedUntil == 0) {
                        Cartography.LOGGER.error("Skipping unreadable map sections for epoch " + delivery.epoch, delivery.queue.error);
                        delivery.failedUntil = tick + 20;
                    }
                    if (tick - delivery.failedUntil < 0) continue;
                }
                RosettaNetwork.sendToPlayer(MapSectionS2C.finished(delivery.epoch, delivery.sectionBatch), player);
                delivery.cancel();
            }
        }
        int pending = manager.pendingRegions();
        if (tick - state.lastReportTick >= 200
                && (state.rebuilds > 0 || state.sentBytes > 0 || pending > 0 || activeDeliveries > 0)) {
            Cartography.LOGGER.debug(
                    "Map streaming since last report: {} manifest rebuilds in {} ms, authorization {} ms, {} acknowledged manifest updates, {} sections / {} bytes sent, {} regions pending prep, {} active deliveries, {} global read-ahead bytes.",
                    state.rebuilds, state.manifestNanos / 1_000_000, state.authorizationNanos / 1_000_000,
                    state.manifestUpdates, state.sentSections, state.sentBytes, pending, activeDeliveries, READ_AHEAD.bytes());
            state.lastReportTick = tick;
            state.rebuilds = 0;
            state.manifestNanos = 0;
            state.authorizationNanos = 0;
            state.manifestUpdates = 0;
            state.sentSections = 0;
            state.sentBytes = 0;
        }
    }

    public static void clear() {
        players.values().forEach(Delivery::cancel);
        players.clear();
        dimensions.clear();
        budgetTick = Integer.MIN_VALUE;
    }
}
