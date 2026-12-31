package net.rasanovum.cartography.client.gui;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.rasanovum.cartography.Cartography;
import net.rasanovum.cartography.map.storage.ClientMapManager;
import net.rasanovum.cartography.map.terrain.TerrainTile;
import net.rasanovum.cartography.map.terrain.TerrainTile.Key;

/** Keep the last valid texture resident until its replacement is ready. */
public final class TerrainTileRegistry {
    private static final int SLOTS = Math.max(32, Math.min(256, Integer.getInteger("cartography.tileSlots", 192)));
    private static final int MAX_STAGING = 4;
    private static final int MAX_UPLOADS = 2;
    private static final int OVERVIEW_TILES = 8;
    private final TerrainAtlas atlas;
    private final int maxEntries;
    private final BooleanSupplier validated;
    private final Function<Key, CompletableFuture<TerrainTile.Pixels>> stage;
    private final Map<Key, Entry> entries = new LinkedHashMap<>();
    private final Set<Key> floor = new LinkedHashSet<>();
    private final Set<Key> recentOverview = new LinkedHashSet<>();
    private Set<Key> warmup;
    private Set<Key> lastTarget = Set.of();
    private int lastLevel = -1;
    private long use;
    private int staging;
    private int pendingCount;
    private int residentCount;
    private long revision = 1;
    private SelectionQuery cachedQuery;
    private Selection cachedSelection;
    private boolean refreshDeferred;

    private record Pending(TerrainTile.Pixels pixels, TerrainTile.Metadata metadata) {}

    private record SelectionQuery(long x0, long z0, long x1, long z1, int desired,
            boolean opening, long[] explored, long[] destination, int destinationLevel,
            long revision) {
        boolean matches(long left, long top, long right, long bottom, int d, boolean open, long[] exp, long[] dest, int destLevel, long rev) {
            return x0 == left && z0 == top && x1 == right && z1 == bottom
                    && desired == d && opening == open
                    && destinationLevel == destLevel && revision == rev
                    && Arrays.equals(explored, exp) && Arrays.equals(destination, dest);
        }
    }

    private final class Entry {
        final Key key;
        TerrainTile.Metadata metadata;
        Pending pending;
        int slot = -1;
        CompletableFuture<TerrainTile.Pixels> work;
        boolean dirty = true;
        boolean empty;
        long started;
        long used;

        Entry(Key key) { this.key = key; }
        boolean ready() { return metadata != null; }

        void discardPending() {
            if (pending != null) {
                pending = null;
                pendingCount--;
                dirty = true;
            }
        }
    }

    public record Slice(Key footprint, Key representation, int slot, TerrainTile.Metadata metadata) {}

    public record Selection(List<Slice> slices, int target, boolean targetReady) {
        public Selection { slices = List.copyOf(slices); }
        public Selection(List<Slice> slices, int target) { this(slices, target, false); }
    }

    public TerrainTileRegistry(ClientMapManager manager) {
        this(manager::isValidated, manager::stage);
    }

    TerrainTileRegistry(BooleanSupplier validated, Function<Key, CompletableFuture<TerrainTile.Pixels>> stage) {
        this(validated, stage, SLOTS);
    }

    TerrainTileRegistry(BooleanSupplier validated, Function<Key, CompletableFuture<TerrainTile.Pixels>> stage, int slots) {
        this.validated = validated;
        this.stage = stage;
        atlas = new TerrainAtlas(slots);
        maxEntries = slots * 4;
    }

    Selection select(long x0, long z0, long x1, long z1, int desired, long[] explored, long[] destination, int destinationLevel, boolean opening) {
        if (!validated.getAsBoolean() || x0 >= x1 || z0 >= z1) return new Selection(List.of(), desired);
        if (stagingCount() == 0 && cachedQuery != null && cachedQuery.matches(x0, z0, x1, z1,
                desired, opening, explored, destination, destinationLevel, revision)) {
            return cachedSelection;
        }
        int budget = Math.max(1, atlas.capacity() - 16);
        int target = targetLevel(x0, z0, x1, z1, desired, budget);
        refreshDeferred = false;
        use++;
        Set<Key> requestedFloor = new LinkedHashSet<>();
        if (explored != null) {
            int globalLevel = targetLevel(explored[0], explored[1], explored[2], explored[3], 9, 4);
            addKeys(requestedFloor, explored[0], explored[1], explored[2], explored[3], globalLevel);
        }
        floor.removeIf(key -> !requestedFloor.contains(key) && (!complete(key) || requestedFloor.stream().allMatch(this::complete)));
        floor.addAll(requestedFloor);
        while (floor.size() > 8) {
            Key oldest = floor.stream().filter(key -> !requestedFloor.contains(key)).findFirst().orElseThrow();
            floor.remove(oldest);
        }
        Set<Key> wanted = new LinkedHashSet<>();
        addKeys(wanted, x0, z0, x1, z1, target);
        int localLevel = targetLevel(x0, z0, x1, z1, target, OVERVIEW_TILES);
        int baseTarget = target;
        if (opening && localLevel != target && wanted.stream().filter(key -> !complete(key)).count() > MAX_STAGING) {
            target = localLevel;
            wanted.clear();
            addKeys(wanted, x0, z0, x1, z1, target);
        }
        if (lastLevel > target) {
            for (Key key : lastTarget) if (complete(key)) {
                recentOverview.remove(key);
                recentOverview.add(key);
            }
            int retention = atlas.capacity() / 4;
            while (recentOverview.size() > retention) recentOverview.remove(recentOverview.iterator().next());
        }
        List<Slice> visible = partitionVisible(x0, z0, x1, z1, target);
        Set<Key> ahead = new LinkedHashSet<>();
        if (destination != null && destinationLevel != desired && destination[0] < destination[2] && destination[1] < destination[3]) {
            int level = targetLevel(destination[0], destination[1], destination[2], destination[3],
                    destinationLevel, budget);
            addKeys(ahead, destination[0], destination[1], destination[2], destination[3], level);
        }
        Set<Key> local = new LinkedHashSet<>();
        addKeys(local, x0, z0, x1, z1, localLevel);
        lastTarget = wanted;
        lastLevel = target;
        for (Entry entry : entries.values()) {
            // Give the next surface one selection to reuse a job before cancelling it.
            if (entry.used >= use - 1 || floor.contains(entry.key)
                    || local.contains(entry.key) || wanted.contains(entry.key)
                    || ahead.contains(entry.key))
                continue;
            if (entry.work != null) entry.work.cancel(false);
            entry.discardPending();
        }
        if (opening) {
            for (Key key : sorted(wanted, x0, z0, x1, z1)) request(key, MAX_STAGING);
        } else {
            for (Key key : requestedFloor) if (!complete(key)) request(key, MAX_STAGING);
            if (!ahead.isEmpty()) {
                boolean requested = false;
                for (Key key : sorted(ahead, destination[0], destination[1], destination[2], destination[3])) {
                    Entry entry = entries.get(key);
                    if (entry != null) entry.used = use;
                    if (!requested && !complete(key) && (entry == null || entry.work == null && entry.pending == null)) {
                        request(key, MAX_STAGING);
                        requested = true;
                    }
                }
            }
            for (Key key : sorted(local, x0, z0, x1, z1)) request(key, MAX_STAGING);
            for (Key key : sorted(wanted, x0, z0, x1, z1)) request(key, MAX_STAGING);
            for (Key key : requestedFloor) request(key, MAX_STAGING);
        }
        boolean published = publish(target, MAX_UPLOADS);
        List<Slice> slices = published ? partitionVisible(x0, z0, x1, z1, target) : visible;
        trim();
        Selection result = new Selection(slices, target, wanted.stream().allMatch(this::complete));
        if (!refreshDeferred && stagingCount() == 0 && result.targetReady() && target == baseTarget) {
            cachedQuery = new SelectionQuery(x0, z0, x1, z1, desired, opening,
                    explored == null ? null : explored.clone(),
                    destination == null ? null : destination.clone(),
                    destinationLevel, revision);
            cachedSelection = result;
        } else {
            cachedQuery = null;
            cachedSelection = null;
        }
        return result;
    }

    void addWarmupKeys(Set<Key> out, long x0, long z0, long x1, long z1, int desired, int limit) {
        if (x0 >= x1 || z0 >= z1) return;
        int level = targetLevel(x0, z0, x1, z1, desired, OVERVIEW_TILES);
        addKeys(out, x0, z0, x1, z1, level, limit);
    }

    /** Configure on world join, before any tiles are published. */
    public void setMaxRows(int rows) { atlas.setMaxRows(rows); }

    void resetWarmup() { warmup = null; }

    boolean warmupDone() { return warmup != null && warmup.isEmpty(); }

    void warm(Supplier<Set<Key>> plan) {
        if (warmup == null) warmup = plan.get();
        if (warmup == null || warmup.isEmpty()) return;
        publish(0, 1);
        if (stagingCount() > 0) return;
        var remaining = warmup.iterator();
        while (remaining.hasNext()) {
            Key key = remaining.next();
            if (complete(key)) {
                remaining.remove();
                continue;
            }
            request(key, 1);
            if (stagingCount() == 0) warmup.clear();
            return;
        }
    }

    private List<Slice> partitionVisible(long x0, long z0, long x1, long z1, int target) {
        List<Slice> slices = new ArrayList<>();
        Set<Key> branches = new HashSet<>();
        for (Entry entry : entries.values()) {
            if (!entry.ready()) continue;
            Key key = entry.key;
            while (key.level() < TerrainTile.MAX_LEVEL) {
                key = key.parent();
                if (!branches.add(key)) break;
            }
        }
        var roots = new LinkedHashSet<Key>();
        addKeys(roots, x0, z0, x1, z1, TerrainTile.MAX_LEVEL);
        for (Key root : roots) partition(root, null, x0, z0, x1, z1, target, branches, slices);
        return slices;
    }

    private boolean complete(Key key) {
        Entry entry = entries.get(key);
        return entry != null && (entry.metadata != null || entry.empty);
    }

    private static int targetLevel(long x0, long z0, long x1, long z1, int desired, int budget) {
        int target = Math.max(0, Math.min(TerrainTile.MAX_LEVEL, desired));
        while (target < TerrainTile.MAX_LEVEL && tileCount(x0, z0, x1, z1, target) > budget) target++;
        return target;
    }

    private static long tileCount(long x0, long z0, long x1, long z1, int level) {
        long span = (long) TerrainTile.EDGE << level;
        return (Math.floorDiv(x1 - 1, span) - Math.floorDiv(x0, span) + 1)
                * (Math.floorDiv(z1 - 1, span) - Math.floorDiv(z0, span) + 1);
    }

    private static void addKeys(Set<Key> keys, long x0, long z0, long x1, long z1, int level) {
        addKeys(keys, x0, z0, x1, z1, level, Integer.MAX_VALUE);
    }

    private static void addKeys(Set<Key> keys, long x0, long z0, long x1, long z1, int level, int limit) {
        Key first = Key.at(x0, z0, level);
        Key last = Key.at(x1 - 1, z1 - 1, level);
        for (int z = first.z(); z <= last.z(); z++) {
            for (int x = first.x(); x <= last.x(); x++) {
                keys.add(new Key(x, z, level));
                if (keys.size() >= limit) return;
            }
        }
    }

    private static List<Key> sorted(Set<Key> keys, long x0, long z0, long x1, long z1) {
        List<Key> list = new ArrayList<>(keys);
        if (list.size() <= 1) return list;
        double cx = (x0 + x1) * .5;
        double cz = (z0 + z1) * .5;
        list.sort((a, b) -> {
            double adx = a.originX() + a.span() * .5 - cx;
            double adz = a.originZ() + a.span() * .5 - cz;
            double bdx = b.originX() + b.span() * .5 - cx;
            double bdz = b.originZ() + b.span() * .5 - cz;
            return Double.compare(adx * adx + adz * adz, bdx * bdx + bdz * bdz);
        });
        return list;
    }

    private void request(Key key, int maxStaging) {
        Entry entry = entries.get(key);
        if (entry == null) {
            if (entries.size() >= maxEntries && !trimOne()) return;
            entry = new Entry(key);
            entries.put(key, entry);
        }
        entry.used = use;
        if (!entry.dirty) return;
        if (entry.work != null || entry.pending != null || stagingCount() >= maxStaging
                || entry.ready() && System.nanoTime() - entry.started < 150_000_000L) {
            refreshDeferred = true;
            return;
        }
        entry.dirty = false;
        staging++;
        entry.started = System.nanoTime();
        var current = entry;
        var work = stage.apply(key);
        entry.work = work;
        work.whenComplete((pixels, error) -> {
            Pending pending = pixels == null ? null : new Pending(pixels, pixels.populated() ? pixels.metadata() : null);
            Minecraft.getInstance().execute(() -> {
                staging = Math.max(0, staging - 1);
                if (entries.get(key) != current || current.work != work) return;
                current.work = null;
                if (error != null || pending == null) {
                    current.dirty = true;
                    if (error != null && !work.isCancelled()) Cartography.LOGGER.warn("Could not stage map tile {}", key, error);
                } else {
                    if (current.pending == null) pendingCount++;
                    current.pending = pending;
                }
            });
        });
    }

    private boolean publish(int target, int maxUploads) {
        if (pendingCount == 0) return false;
        int uploaded = 0;
        boolean changed = false;
        List<Entry> pending = new ArrayList<>(pendingCount);
        for (Entry e : entries.values()) {
            if (e.pending != null) pending.add(e);
        }
        pending.sort(Comparator.<Entry>comparingInt(e -> floor.contains(e.key) ? 0 : 1)
                .thenComparingLong(e -> -e.used));
        for (Entry entry : pending) {
            if (uploaded >= maxUploads) break;
            if (entry.used < use - 1 && !floor.contains(entry.key)) {
                entry.discardPending();
                continue;
            }
            var pixels = entry.pending.pixels();
            var metadata = entry.pending.metadata();
            if (!pixels.populated()) {
                entry.pending = null;
                pendingCount--;
                if (entry.ready()) continue;
                entry.empty = true;
                changed = true;
                continue;
            }
            Entry victim = null;
            if (!entry.ready() && residentCount >= atlas.capacity()) {
                victim = evictionCandidate(entry, true);
                if (victim == null) victim = coveredCandidate(entry, target);
                if (victim == null) continue;
            }
            entry.pending = null;
            pendingCount--;
            int replacement = atlas.allocate();
            try {
                atlas.upload(replacement, pixels, metadata.observed());
            } catch (RuntimeException error) {
                atlas.free(replacement);
                entry.dirty = true;
                Cartography.LOGGER.warn("Could not publish terrain tile {}", entry.key, error);
                continue;
            }
            if (victim != null) remove(victim);
            if (!entry.ready()) residentCount++;
            atlas.free(entry.slot);
            entry.slot = replacement;
            entry.metadata = metadata;
            entry.empty = false;
            uploaded++;
            changed = true;
        }
        if (changed) revision++;
        return changed;
    }

    private void partition(Key key, Entry fallback, long x0, long z0, long x1, long z1, int target, Set<Key> branches, List<Slice> out) {
        if (!key.intersects(x0, z0, x1, z1)) return;
        Entry entry = entries.get(key);
        if (entry != null && entry.ready()) fallback = entry;
        if (key.level() > 0 && branches.contains(key)
                && (key.level() > target || fallback == null || fallback.key.level() > target && (entry == null || !entry.ready()))) {
            for (int i = 0; i < 4; i++) partition(key.child(i), fallback, x0, z0, x1, z1, target, branches, out);
        } else if (fallback != null) {
            fallback.used = use;
            out.add(new Slice(key, fallback.key, fallback.slot, fallback.metadata));
        }
    }

    public int residentTiles() { return residentCount; }
    int stagingCount() { return staging + pendingCount; }
    long revision() { return revision; }

    private Entry coveredCandidate(Entry incoming, int target) {
        if (incoming.dirty) return null;
        Entry victim = entries.values().stream()
                .filter(e -> evictable(e, incoming, true) && e.key.level() < incoming.key.level()
                        && contains(incoming.key, e.key))
                .min(evictionOrder()).orElse(null);
        if (victim == null) {
            victim = entries.values().stream()
                    .filter(e -> evictable(e, incoming, true) && e.key.level() != target
                            && hasReadyAncestor(e.key))
                    .min(evictionOrder()).orElse(null);
        }
        return victim;
    }

    private Comparator<Entry> evictionOrder() {
        return Comparator.<Entry>comparingInt(e -> recentOverview.contains(e.key) ? 1 : 0)
                .thenComparingLong(e -> e.used);
    }

    private boolean evictable(Entry candidate, Entry incoming, boolean residentOnly) {
        return candidate != incoming && !floor.contains(candidate.key) && candidate.work == null
                && (!residentOnly || candidate.ready() && candidate.pending == null);
    }

    private boolean hasReadyAncestor(Key key) {
        while (key.level() < TerrainTile.MAX_LEVEL) {
            key = key.parent();
            Entry entry = entries.get(key);
            if (entry != null && entry.ready() && !entry.dirty && entry.work == null) return true;
        }
        return false;
    }

    private static boolean contains(Key parent, Key child) {
        return parent.level() >= child.level()
                && child.originX() >= parent.originX() && child.originZ() >= parent.originZ()
                && child.originX() + child.span() <= parent.originX() + parent.span()
                && child.originZ() + child.span() <= parent.originZ() + parent.span();
    }

    private void trim() {
        while (entries.size() > maxEntries && evict(null, false)) {
        }
    }

    private boolean trimOne() {
        return evict(null, false);
    }

    private boolean evict(Entry except, boolean residentOnly) {
        Entry victim = evictionCandidate(except, residentOnly);
        if (victim == null) return false;
        remove(victim);
        return true;
    }

    private Entry evictionCandidate(Entry except, boolean residentOnly) {
        return entries.values().stream()
                .filter(e -> e.used < use - 1 && evictable(e, except, residentOnly))
                .min(evictionOrder()).orElse(null);
    }

    private void remove(Entry victim) {
        entries.remove(victim.key);
        release(victim);
    }

    private static boolean intersects(Entry entry, long x, long z, int span, int margin, int gutter) {
        long padding = margin + (long) gutter * entry.key.step();
        return entry.key.intersects(x - padding, z - padding, x + span + padding, z + span + padding);
    }

    public void invalidate(int x, int z) {
        invalidate(x, z, 0);
    }

    public void invalidate(int x, int z, int minLevel) {
        boolean dirty = false;
        for (Entry entry : entries.values()) {
            if (entry.key.level() >= minLevel && intersects(entry, x * 512L, z * 512L, 512, 64, TerrainTile.GUTTER)) {
                entry.dirty = true;
                dirty = true;
            }
        }
        if (dirty) revision++;
    }

    public void invalidateWorldGroup(int regionX, int regionZ, int group) {
        long x = regionX * 512L + (group & 7) * 64L;
        long z = regionZ * 512L + (group >>> 3) * 64L;
        boolean dirty = false;
        for (Entry entry : entries.values()) {
            if (entry.key.level() < 3 && intersects(entry, x, z, 64, 0, TerrainTile.GUTTER + 2)) {
                entry.dirty = true;
                dirty = true;
            }
        }
        if (dirty) revision++;
    }

    public boolean current(Slice slice) {
        Entry entry = entries.get(slice.representation());
        return entry != null && entry.metadata == slice.metadata() && entry.slot == slice.slot();
    }

    public void invalidateAll() {
        if (!entries.isEmpty()) {
            entries.values().forEach(e -> e.dirty = true);
            revision++;
        }
    }

    public void revoke(int x, int z) {
        boolean removed = false;
        var iterator = entries.values().iterator();
        while (iterator.hasNext()) {
            Entry entry = iterator.next();
            if (intersects(entry, x * 512L, z * 512L, 512, 64, TerrainTile.GUTTER)) {
                iterator.remove();
                release(entry);
                removed = true;
            }
        }
        if (removed) revision++;
    }

    private void release(Entry entry) {
        recentOverview.remove(entry.key);
        entry.discardPending();
        if (entry.ready()) residentCount--;
        atlas.free(entry.slot);
        entry.slot = -1;
        entry.metadata = null;
    }

    TerrainAtlas atlas() { return atlas; }

    public void reset(boolean releaseTextures) {
        resetWarmup();
        atlas.reset(releaseTextures);
        entries.clear();
        floor.clear();
        recentOverview.clear();
        lastTarget = Set.of();
        lastLevel = -1;
        pendingCount = 0;
        residentCount = 0;
        cachedQuery = null;
        cachedSelection = null;
        revision++;
    }
}
