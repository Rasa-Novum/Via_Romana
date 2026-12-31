package net.rasanovum.cartography.map.storage;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.*;
import net.rasanovum.cartography.Cartography;
import net.rasanovum.cartography.map.MapCoverage;
import net.rasanovum.cartography.map.MapRegionVersion;
import net.rasanovum.cartography.map.terrain.TerrainSectionCodec;
import net.rasanovum.cartography.map.terrain.TerrainPyramid;
import net.rasanovum.cartography.map.terrain.TerrainPyramid.*;
import org.h2.mvstore.MVMap;
import org.h2.mvstore.MVStore;
import org.h2.mvstore.MVStoreException;

/** Commit the overview and changed groups together so their revisions agree. */
final class TerrainSectionStore implements AutoCloseable {
    private final MVStore store;
    private final MVMap<Long, byte[]> index;
    private final MVMap<Long, byte[]> biomeRegions;
    private final MVMap<Long, byte[]> worldOverviews;
    private final MVMap<Long, byte[]> worldGroups;
    private final MVMap<String, String> metadata;
    private final UUID identity;
    private boolean clientCache;
    private long cacheBytes;
    private long worldGroupBytes;
    private final LinkedHashSet<Long> recentWorldGroups = new LinkedHashSet<>();
    private final LinkedHashSet<Long> recentRegions = new LinkedHashSet<>();

    TerrainSectionStore(Path path, UUID expectedIdentity) throws IOException {
        try {
            store = new MVStore.Builder().fileName(path.toString()).cacheSize(32).autoCommitDisabled().open();
        } catch (MVStoreException error) {
            throw new IOException("Cannot open terrain section store " + path, error);
        }
        try {
            // A single writer and no snapshots across commits let MVStore discard old versions.
            store.setRetentionTime(0);
            store.setVersionsToKeep(0);
            index = store.openMap("region");
            // Keep the format 7 MVMap names so existing stores reopen.
            biomeRegions = store.openMap("approximation");
            worldOverviews = store.openMap("observation");
            worldGroups = store.openMap("fine");
            metadata = store.openMap("metadata");
            String existing = metadata.get("format");
            String storedIdentity = metadata.get("identity");
            if (existing != null && !"7".equals(existing)
                    || storedIdentity != null && expectedIdentity != null && !storedIdentity.equals(expectedIdentity.toString())) {
                throw new IOException("Terrain store format or world identity mismatch");
            }
            if (storedIdentity == null && !index.isEmpty()) throw new IOException("Terrain store has no identity");
            identity = storedIdentity != null
                    ? UUID.fromString(storedIdentity)
                    : expectedIdentity != null ? expectedIdentity : UUID.randomUUID();
            if (storedIdentity != null && !identity.toString().equalsIgnoreCase(storedIdentity)) {
                throw new IOException("Malformed terrain identity");
            }
            metadata.putIfAbsent("format", "7");
            metadata.putIfAbsent("identity", identity.toString());
            // Persist the world ID before advertising even an empty manifest.
            if (expectedIdentity == null && storedIdentity == null) commit();
        } catch (IOException | RuntimeException error) {
            abort(error);
            throw new IOException("Cannot initialize terrain section store " + path, error);
        }
    }

    UUID identity() { return identity; }

    static long address(int x, int z) {
        if (x < -65536 || x >= 65536 || z < -65536 || z >= 65536) throw new IllegalArgumentException("Region bounds");
        long a = x + 65536L;
        long b = z + 65536L;
        long packed = 0;
        for (int i = 0; i < 17; i++) {
            packed |= ((a >>> i) & 1) << (2 * i);
            packed |= ((b >>> i) & 1) << (2 * i + 1);
        }
        return packed;
    }

    private static long regionKey(long address) {
        int x = 0;
        int z = 0;
        for (int i = 0; i < 17; i++) {
            x |= (int) ((address >>> (2 * i)) & 1) << i;
            z |= (int) ((address >>> (2 * i + 1)) & 1) << i;
        }
        return MapRegionVersion.key(x - 65536, z - 65536);
    }

    boolean contains(int x, int z) {
        return index.containsKey(address(x, z));
    }

    Map<Long, MapRegion.Index> index(int limit) throws IOException {
        if (index.sizeAsLong() > limit) throw new IOException("Stored map sources exceed region budget");
        Map<Long, MapRegion.Index> result = new LinkedHashMap<>();
        for (var entry : index.entrySet()) {
            long address = entry.getKey();
            long key = regionKey(address);
            try {
                if (address >>> 34 != 0) throw new IOException("Invalid terrain index address");
                MapRegion.Index region = decodeIndex(entry.getValue());
                region.version((int) key, (int) (key >> 32));
                result.put(key, region);
            } catch (IOException | IllegalArgumentException error) {
                Cartography.LOGGER.warn("Skipping damaged terrain index record at {}", address, error);
            }
        }
        return result;
    }

    private static byte[] encodeIndex(MapRegion.Index value) {
        return ByteBuffer.allocate(16 + 2 * MapRegion.MASK_BYTES)
                .putLong(value.source()).putLong(value.terrain())
                .put(Arrays.copyOf(value.generated().toByteArray(), MapRegion.MASK_BYTES))
                .put(Arrays.copyOf(value.charted().toByteArray(), MapRegion.MASK_BYTES)).array();
    }

    private static MapRegion.Index decodeIndex(byte[] bytes) throws IOException {
        if (bytes.length != 16 + 2 * MapRegion.MASK_BYTES) throw new IOException("Invalid terrain index");
        var input = ByteBuffer.wrap(bytes);
        long source = input.getLong();
        long terrain = input.getLong();
        byte[] mask = new byte[MapRegion.MASK_BYTES];
        input.get(mask);
        var generated = BitSet.valueOf(mask);
        input.get(mask);
        var charted = BitSet.valueOf(mask);
        if (source < 0 || terrain < 0 || (source == 0) != generated.isEmpty()
                || (terrain == 0) != charted.isEmpty())
            throw new IOException("Incoherent terrain index");
        return new MapRegion.Index(source, terrain, generated, charted);
    }

    MapRegion read(int x, int z) throws IOException {
        long key = address(x, z);
        try {
            byte[] metadata = index.get(key);
            if (metadata == null) throw new IOException("Unknown terrain region");
            var worldRegion = WorldRegion.decodeOverview(worldOverviews.get(key));
            for (int group = 0; group < WorldRegion.GROUPS; group++) {
                if (worldRegion.groupRevision(group) == 0) continue;
                byte[] section = worldGroups.get(key * WorldRegion.GROUPS + group);
                if (section == null || !worldRegion.acceptGroup(group, section)) {
                    throw new IOException("Missing or stale world group");
                }
            }
            var region = MapRegion.fromSections(x, z, biomeRegions.get(key), worldRegion);
            if (!region.index().equals(decodeIndex(metadata))) throw new IOException("Terrain index mismatch");
            return region;
        } catch (MVStoreException error) {
            throw new IOException("Cannot read terrain region", error);
        }
    }

    byte[] biomeRegion(int x, int z) {
        long key = address(x, z);
        touchRegion(key);
        return biomeRegions.get(key);
    }

    byte[] worldOverview(int x, int z) {
        long key = address(x, z);
        touchRegion(key);
        return worldOverviews.get(key);
    }

    byte[] worldGroup(int x, int z, int group) {
        if (group < 0 || group >= WorldRegion.GROUPS) throw new IllegalArgumentException("Group");
        long key = address(x, z) * WorldRegion.GROUPS + group;
        byte[] result = worldGroups.get(key);
        if (clientCache && result != null) {
            touch(recentWorldGroups, key);
            if (recentWorldGroups.size() > 8192) recentWorldGroups.remove(recentWorldGroups.iterator().next());
        }
        return result;
    }

    MapRegion acceptRegionSection(int x, int z, long expectedRevision, byte[] encoded, boolean worldOverview) throws IOException {
        if (TerrainSectionCodec.revision(encoded) != expectedRevision) return null;
        long key = address(x, z);
        var sections = worldOverview ? worldOverviews : biomeRegions;
        byte[] previous = sections.get(key);
        if (previous != null && TerrainSectionCodec.revision(previous) == expectedRevision) return null;
        var next = WorldRegion.decodeOverview(worldOverview ? encoded : worldOverviews.get(key));
        var region = MapRegion.fromSections(x, z, worldOverview ? biomeRegions.get(key) : encoded, next);
        if (worldOverview) {
            for (int group : changedGroups(WorldRegion.decodeOverview(previous), next)) {
                put(worldGroups, key * WorldRegion.GROUPS + group, null);
            }
        }
        put(sections, key, encoded);
        put(index, key, encodeIndex(region.index()));
        touchRegion(key);
        return region;
    }

    boolean acceptWorldGroup(int x, int z, int group, byte[] encoded) throws IOException {
        if (group < 0 || group >= WorldRegion.GROUPS) throw new IllegalArgumentException("Group");
        long key = address(x, z);
        var worldRegion = WorldRegion.decodeOverview(worldOverviews.get(key));
        if (!worldRegion.acceptGroup(group, encoded)) return false;
        long worldGroupKey = key * WorldRegion.GROUPS + group;
        if (Arrays.equals(worldGroups.get(worldGroupKey), encoded)) return false;
        put(worldGroups, worldGroupKey, encoded);
        return true;
    }

    private record SectionMutation(MVMap<Long, byte[]> map, long key, byte[] payload) {}

    boolean saveAll(List<MapRegion> regions) throws IOException {
        // Validate the whole batch before mutating any MVMap.
        List<SectionMutation> writes = new ArrayList<>();
        Set<Long> keys = new HashSet<>();
        for (MapRegion region : regions) {
            long key = address(region.x, region.z);
            if (!keys.add(key)) throw new IllegalArgumentException("Duplicate region in terrain batch");
            prepareWrite(region, key, writes);
        }
        // Count damaged records too. They still occupy slots on disk.
        if (index.sizeAsLong() + keys.size() > MapCoverage.MAX_REGIONS) {
            keys.removeIf(index::containsKey);
            if (index.sizeAsLong() + keys.size() > MapCoverage.MAX_REGIONS) {
                throw new IOException("Stored map sources exceed region budget");
            }
        }
        try {
            for (var write : writes) put(write.map(), write.key(), write.payload());
            return !writes.isEmpty();
        } catch (RuntimeException error) {
            abort(error);
            throw new IOException("Cannot write terrain batch", error);
        }
    }

    private void prepareWrite(MapRegion region, long key, List<SectionMutation> writes) throws IOException {
        byte[] oldIndex = index.get(key);
        MapRegion.Index current = region.index();
        MapRegion.Index old = oldIndex == null ? null : decodeIndex(oldIndex);
        var worldRegion = region.worldRegion();
        byte[] oldWorldOverview = worldOverviews.get(key);
        long previousRevision = oldWorldOverview == null ? 0 : TerrainSectionCodec.revision(oldWorldOverview);
        boolean writeBiome = old == null || current.source() != old.source();
        boolean writeWorld = previousRevision != worldRegion.revision();
        if (!writeBiome && !writeWorld && current.equals(old)) return;
        if (writeBiome) writes.add(new SectionMutation(biomeRegions, key, region.encodeBiomeRegion()));
        if (writeWorld) {
            writes.add(new SectionMutation(worldOverviews, key, worldRegion.encodeOverview()));
            for (int group : changedGroups(WorldRegion.decodeOverview(oldWorldOverview), worldRegion)) {
                writes.add(new SectionMutation(worldGroups, key * WorldRegion.GROUPS + group, worldRegion.encodeGroup(group)));
            }
        }
        writes.add(new SectionMutation(index, key, encodeIndex(current)));
    }

    private static int[] changedGroups(WorldRegion previous, WorldRegion next) {
        return java.util.stream.IntStream.range(0, WorldRegion.GROUPS)
                .filter(group -> previous.groupRevision(group) != next.groupRevision(group)).toArray();
    }

    private void put(MVMap<Long, byte[]> map, long key, byte[] value) {
        byte[] previous = value == null ? map.remove(key) : map.put(key, value);
        if (clientCache) {
            long delta = cost(value) - cost(previous);
            cacheBytes += delta;
            if (map == worldGroups) {
                worldGroupBytes += delta;
                if (value == null) recentWorldGroups.remove(key);
            }
        }
    }

    private static long cost(byte[] value) {
        return value == null ? 0 : value.length + 64L;
    }

    /** Only the client cache can evict sections. The server store is authoritative. */
    void enableClientCache() {
        clientCache = true;
        cacheBytes = 0;
        for (var map : List.of(index, biomeRegions, worldOverviews, worldGroups,
                derivedRoots)) {
            long bytes = 0;
            for (byte[] value : map.values()) bytes += cost(value);
            cacheBytes += bytes;
            if (map == worldGroups) worldGroupBytes = bytes;
        }
        recentRegions.addAll(index.keySet());
    }

    long cacheBytes() { return cacheBytes; }
    long worldGroupBytes() { return worldGroupBytes; }

    private void touchRegion(long key) {
        if (clientCache && index.containsKey(key)) {
            touch(recentRegions, key);
        }
    }

    private static void touch(LinkedHashSet<Long> recent, long key) {
        recent.remove(key);
        recent.add(key);
    }

    void trimWorldGroups(long budget) {
        if (!clientCache || worldGroupBytes <= budget) return;
        for (Long key = worldGroups.firstKey(); key != null && worldGroupBytes > budget;) {
            Long next = worldGroups.higherKey(key);
            if (!recentWorldGroups.contains(key)) put(worldGroups, key, null);
            key = next;
        }
        while (worldGroupBytes > budget && !recentWorldGroups.isEmpty()) {
            put(worldGroups, recentWorldGroups.iterator().next(), null);
        }
    }

    List<Long> evictionOrder() {
        return recentRegions.stream().map(TerrainSectionStore::regionKey).toList();
    }

    void evictWorldGroup(int x, int z, int group) {
        put(worldGroups, address(x, z) * WorldRegion.GROUPS + group, null);
    }

    void evictRegion(int x, int z) {
        long key = address(x, z);
        put(index, key, null);
        put(biomeRegions, key, null);
        put(worldOverviews, key, null);
        for (int group = 0; group < WorldRegion.GROUPS; group++) {
            put(worldGroups, key * WorldRegion.GROUPS + group, null);
        }
        recentRegions.remove(key);
    }

    void compactClient() {
        if (clientCache) store.compactFile(500);
    }

    record ProjectionRevision(long biomeRevision, long worldRevision) {}

    private MVMap<Long, byte[]> derivedRoots;

    void loadDerived(long paletteRevision, Map<Long, ProjectionRevision> projected, Pyramid global) throws IOException {
        derivedRoots = store.openMap("pyramid-roots");
        String palette = Long.toString(paletteRevision);
        if (!palette.equals(metadata.get("derivedPalette")) || !"3".equals(metadata.get("derivedFormat"))) {
            derivedRoots.clear();
            if (store.hasMap("pyramid-blocks")) store.removeMap("pyramid-blocks");
            if (store.hasMap("pyramid-regions")) store.removeMap("pyramid-regions");
            metadata.put("derivedFormat", "3");
            metadata.put("derivedPalette", palette);
        }
        for (var entry : derivedRoots.entrySet()) {
            long region = regionKey(entry.getKey());
            ByteBuffer data = ByteBuffer.wrap(entry.getValue());
            if (data.remaining() != RegionMip.SUMMARY_BYTES + 2 * Long.BYTES) throw new IOException("Invalid derived root");
            try {
                global.set(new Key((int) region, (int) (region >>> 32), TerrainPyramid.REGION_LEVEL),
                        RegionMip.summary(data, 0, 0, TerrainPyramid.REGION_LEVEL));
                projected.put(region, new ProjectionRevision(data.getLong(RegionMip.SUMMARY_BYTES),
                        data.getLong(RegionMip.SUMMARY_BYTES + Long.BYTES)));
            } catch (IllegalArgumentException error) {
                throw new IOException("Invalid derived root", error);
            }
        }
    }

    ByteBuffer summary(int x, int z) {
        byte[] data = derivedRoots.get(address(x, z));
        return data == null ? null : ByteBuffer.wrap(data);
    }

    void projected(int x, int z, ProjectionRevision revision, RegionMip mip) {
        byte[] value = null;
        if (revision != null) {
            value = ByteBuffer.allocate(RegionMip.SUMMARY_BYTES + 2 * Long.BYTES)
                    .put(mip.summary()).putLong(revision.biomeRevision()).putLong(revision.worldRevision()).array();
        }
        put(derivedRoots, address(x, z), value);
    }

    void rollback() { store.rollback(); }

    boolean closed() { return store.isClosed(); }

    void abort(Throwable cause) {
        try {
            // A normal close would flush the incomplete transaction.
            store.closeImmediately();
        } catch (RuntimeException error) {
            cause.addSuppressed(error);
        }
    }

    record CommitTiming(long commitNanos, long syncNanos) {}

    CommitTiming commit() throws IOException {
        try {
            long started = System.nanoTime();
            store.commit();
            long written = System.nanoTime();
            store.sync();
            return new CommitTiming(written - started, System.nanoTime() - written);
        } catch (MVStoreException error) {
            throw new IOException("Cannot commit terrain sections", error);
        }
    }

    @Override
    public void close() {
        store.close();
    }
}
