package net.rasanovum.cartography.map.storage;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import net.rasanovum.cartography.map.MapRegionVersion;
import net.rasanovum.cartography.map.terrain.TerrainPyramid;
import net.rasanovum.cartography.map.terrain.TerrainPyramid.*;
import net.rasanovum.cartography.map.terrain.TerrainSectionCodec;
import net.rasanovum.cartography.map.terrain.TerrainSection;

/** Only the worker may update this projection. Cached bytes alone grant no visibility. */
public final class TerrainProjection implements AutoCloseable {
    private final TerrainSectionStore store;
    private final Pyramid global = new Pyramid(TerrainPyramid.REGION_LEVEL, TerrainPyramid.MAX_LEVEL);
    private final LinkedHashMap<Long, RegionMip> mips = new LinkedHashMap<>(16, .75f, true);
    private final long decodedBudget;
    private final Map<Long, TerrainSectionStore.ProjectionRevision> projected = new HashMap<>();
    private Map<Long, MapRegionVersion> authorized;
    private final LinkedHashMap<Long, NativeRegion> nativeRegions = new LinkedHashMap<>(16, .75f, true);
    private static final class NativeRegion {
        final MapRegion region;
        long attemptedWorldGroups;

        NativeRegion(MapRegion region) { this.region = region; }
    }
    private static final int NATIVE_REGIONS = 128;
    private long epoch;
    private boolean ready;
    private boolean failed;
    private boolean cacheLimited;
    Consumer<MapRegionVersion> invalidated = region -> {};

    public TerrainProjection(Path file, UUID identity, long paletteRevision,
                             long decodedBudget) throws IOException {
        if (paletteRevision <= 0 || decodedBudget < RegionMip.DECODED_BYTES) {
            throw new IllegalArgumentException("Mip budget or palette revision");
        }
        this.decodedBudget = decodedBudget;
        Files.createDirectories(file.getParent());
        store = new TerrainSectionStore(file, identity);
        try {
            store.loadDerived(paletteRevision, projected, global);
            store.enableClientCache();
        } catch (IOException | RuntimeException error) {
            store.close();
            throw error;
        }
    }

    /** A new epoch requires matching revisions. Deltas may keep older valid data visible. */
    public void authorize(long nextEpoch, Map<Long, MapRegionVersion> manifest, boolean reset) throws IOException {
        if (failed) throw new IOException("Projection must be reopened after a failed update");
        ready = false;
        boolean newEpoch = reset || epoch != nextEpoch;
        epoch = nextEpoch;
        authorized = manifest;
        nativeRegions.clear();
        try {
            for (long key : List.copyOf(projected.keySet())) {
                if (!authorized.containsKey(key)) remove((int) key, (int) (key >>> 32));
            }
            var ordered = new ArrayList<>(authorized.values());
            ordered.sort(Comparator.comparingLong(v -> TerrainSectionStore.address(v.x(), v.z())));
            for (MapRegionVersion version : ordered) reconcile(version, newEpoch);
            flush();
            ready = true;
        } catch (IOException | RuntimeException error) {
            if (!failed) fail(error);
            throw error;
        }
    }

    public void authorizeDelta(long deliveryEpoch, Collection<MapRegionVersion> updated, Collection<Long> removed)
            throws IOException {
        if (!ready || epoch != deliveryEpoch) return;
        try {
            for (long key : removed) {
                remove((int) key, (int) (key >>> 32));
            }
            for (MapRegionVersion version : updated) reconcile(version, false);
        } catch (IOException | RuntimeException error) {
            fail(error);
            throw error;
        }
    }

    private void reconcile(MapRegionVersion version, boolean exact) throws IOException {
        var previous = projected.get(version.key());
        if (previous != null && previous.biomeRevision() == version.source()
                && previous.worldRevision() == version.terrain()) return;
        if (previous == null && !store.contains(version.x(), version.z())) return;
        MapRegion region = matching(version, exact);
        if (revision(region).equals(previous) || previous == null && region.sourceRevision() == 0 && region.terrainRevision() == 0) return;
        if (exact && previous != null) remove(version.x(), version.z());
        updateRegion(version.x(), version.z(), region, exact ? null : projected(version.x(), version.z()));
    }

    public boolean current(MapRegionVersion version, int section) {
        var actual = projected.get(version.key());
        if (actual == null) return false;
        return section == TerrainSection.BIOME
                ? actual.biomeRevision() == version.source() : actual.worldRevision() == version.terrain();
    }

    public long missingWorldGroups(MapRegionVersion version, long wanted) throws IOException {
        if (!ready || version.terrain() == 0 || !current(version, TerrainSection.WORLD_OVERVIEW)) return 0;
        MapRegion region = nativeRegion(version.x(), version.z());
        if (region == null) return 0;
        long missing = 0;
        while (wanted != 0) {
            int group = Long.numberOfTrailingZeros(wanted);
            wanted &= wanted - 1;
            long expected = region.worldRegion().groupRevision(group);
            if (expected == 0) continue;
            byte[] bytes = store.worldGroup(version.x(), version.z(), group);
            try {
                if (bytes != null && TerrainSectionCodec.revision(bytes) == expected) continue;
            } catch (IOException corrupt) {
                store.evictWorldGroup(version.x(), version.z(), group);
            }
            missing |= 1L << group;
        }
        return missing;
    }

    private NativeRegion cachedRegion(int x, int z) throws IOException {
        long key = MapRegionVersion.key(x, z);
        if (!ready || !authorized.containsKey(key) || !projected.containsKey(key)) return null;
        NativeRegion region = nativeRegions.get(key);
        if (region == null) {
            MapRegion decoded = projected(x, z);
            if (decoded == null) return null;
            region = new NativeRegion(decoded);
            nativeRegions.put(key, region);
            if (nativeRegions.size() > NATIVE_REGIONS) nativeRegions.remove(nativeRegions.keySet().iterator().next());
        }
        return region;
    }

    private MapRegion nativeRegion(int x, int z) throws IOException {
        NativeRegion cached = cachedRegion(x, z);
        return cached == null ? null : cached.region;
    }

    private Cell nativeCell(MapRegion region, int x, int z) {
        int chunk = (x & 511) / 16 + (z & 511) / 16 * 32;
        int quadrant = ((x >> 3) & 1) + ((z >> 3) & 1) * 2;
        return Cell.resolveRaster(region.biomeCell(chunk, quadrant), region.worldRegion().cell(chunk, quadrant));
    }

    /** Leave unknown cells null so gaps stay visible to the caller. */
    public Cell[] cellGrid(int x, int z, int width, int height, int level,
                                java.util.function.BooleanSupplier current) throws IOException {
        Cell[] result = new Cell[width * height];
        if (!ready) return result;
        if (level >= TerrainPyramid.REGION_LEVEL) {
            var bounds = new Bounds((long) x << level, (long) z << level,
                    ((long) x + width) << level, ((long) z + height) << level);
            global.visit(bounds, level, (key, cell) -> {
                if (!current.getAsBoolean()) throw new java.util.concurrent.CancellationException();
                result[(key.z() - z) * width + key.x() - x] = cell;
            });
        } else {
            regionalGrid(x, z, width, height, level, result, current);
        }
        return result;
    }

    public byte[][] chunkGrid(int cx0, int cz0, int cw, int ch, boolean world,
                              java.util.function.BooleanSupplier current) throws IOException {
        byte[][] output = null;
        for (int rz = cz0 >> 5; rz <= (cz0 + ch - 1) >> 5; rz++) {
            for (int rx = cx0 >> 5; rx <= (cx0 + cw - 1) >> 5; rx++) {
                if (!current.getAsBoolean()) throw new java.util.concurrent.CancellationException();
                NativeRegion cached = cachedRegion(rx, rz);
                if (cached == null) continue;
                int x1 = Math.min(cx0 + cw, (rx + 1) * 32);
                int z1 = Math.min(cz0 + ch, (rz + 1) * 32);
                for (int cz = Math.max(cz0, rz * 32); cz < z1; cz++) {
                    int row = (cz - cz0) * cw - cx0;
                    for (int cx = Math.max(cx0, rx * 32); cx < x1; cx++) {
                        byte[] pixels = world
                                ? worldChunk(cached, cx, cz)
                                : cached.region.biomeChunk(MapRegion.index(cx, cz));
                        if (pixels == null) continue;
                        if (output == null) output = new byte[cw * ch][];
                        output[row + cx] = pixels;
                    }
                }
            }
        }
        return output;
    }

    private byte[] worldChunk(NativeRegion cached, int cx, int cz) throws IOException {
        MapRegion region = cached.region;
        int chunk = (cx & 31) + (cz & 31) * 32;
        var worldRegion = region.worldRegion();
        if (!worldRegion.has(chunk)) return null;
        int group = WorldRegion.groupIndex(chunk);
        byte[] pixels = worldRegion.chunk(chunk);
        if (pixels == null && (cached.attemptedWorldGroups & (1L << group)) == 0) {
            cached.attemptedWorldGroups |= 1L << group;
            byte[] section = store.worldGroup(region.x, region.z, group);
            try {
                if (section != null && worldRegion.acceptGroup(group, section)) pixels = worldRegion.chunk(chunk);
            } catch (IOException corrupt) {
                store.evictWorldGroup(region.x, region.z, group);
                invalidated.accept(authorized.get(MapRegionVersion.key(region.x, region.z)));
            }
        }
        return pixels;
    }

    public long decodedBytes() {
        return (long) mips.size() * RegionMip.DECODED_BYTES;
    }

    private MapRegion matching(MapRegionVersion version, boolean exact) throws IOException {
        var retained = exact ? null : projected.get(version.key());
        return matching(version.x(), version.z(), version.source(), version.terrain(), retained);
    }

    private MapRegion matching(int x, int z, long source, long terrain,
                               TerrainSectionStore.ProjectionRevision retained) throws IOException {
        byte[] biome = store.biomeRegion(x, z);
        byte[] worldOverview = store.worldOverview(x, z);
        if (!matches(biome, source, retained == null ? 0 : retained.biomeRevision())) biome = null;
        if (!matches(worldOverview, terrain, retained == null ? 0 : retained.worldRevision())) worldOverview = null;
        return MapRegion.fromSections(x, z, biome, WorldRegion.decodeOverview(worldOverview));
    }

    private static boolean matches(byte[] data, long expected, long retained) throws IOException {
        if (data == null || expected == 0) return false;
        long actual = TerrainSectionCodec.revision(data);
        return matches(actual, expected, retained);
    }

    private static boolean matches(long actual, long expected, long retained) {
        return expected != 0 && (actual == expected || actual == retained);
    }

    private MapRegion projected(int x, int z) throws IOException {
        var version = projected.get(MapRegionVersion.key(x, z));
        if (version == null || version.biomeRevision() == 0 && version.worldRevision() == 0) return null;
        try {
            return matching(x, z, version.biomeRevision(), version.worldRevision(), null);
        } catch (IOException corrupt) {
            // A matching derived revision must not suppress a replacement pull.
            remove(x, z);
            store.evictRegion(x, z);
            invalidated.accept(authorized.get(MapRegionVersion.key(x, z)));
            return null;
        }
    }

    private static TerrainSectionStore.ProjectionRevision revision(MapRegion region) {
        return new TerrainSectionStore.ProjectionRevision(region.sourceRevision(), region.terrainRevision());
    }

    long worldGroupMask(int x, int z) throws IOException {
        MapRegion region = nativeRegion(x, z);
        if (region == null) return 0L;
        long mask = 0L;
        for (int g = 0; g < WorldRegion.GROUPS; g++) if (region.worldRegion().groupRevision(g) != 0) mask |= 1L << g;
        return mask;
    }

    public boolean acceptRegionSection(long deliveryEpoch, int x, int z, byte[] encoded, boolean worldOverview)
            throws IOException {
        MapRegionVersion allowed = allowed(deliveryEpoch, x, z);
        if (allowed == null || (worldOverview ? allowed.terrain() : allowed.source()) == 0) return false;
        try {
            MapRegion before = projected(x, z);
            MapRegion region = store.acceptRegionSection(x, z, worldOverview ? allowed.terrain() : allowed.source(),
                    encoded, worldOverview);
            if (region == null) return false;
            var retained = projected.get(allowed.key());
            region.retainSections(matches(region.sourceRevision(), allowed.source(), retained == null ? 0 : retained.biomeRevision()),
                    matches(region.terrainRevision(), allowed.terrain(), retained == null ? 0 : retained.worldRevision()));
            updateRegion(x, z, region, before);
            return true;
        } catch (IOException | RuntimeException error) {
            fail(error);
            throw error;
        }
    }

    private void fail(Throwable error) {
        failed = true;
        ready = false;
        try {
            store.rollback();
        } catch (RuntimeException rollback) {
            error.addSuppressed(rollback);
            store.abort(error);
        }
    }

    public boolean acceptWorldGroup(long deliveryEpoch, int x, int z, int group, byte[] encoded) throws IOException {
        MapRegionVersion allowed = allowed(deliveryEpoch, x, z);
        if (allowed == null || allowed.terrain() == 0) return false;
        byte[] worldOverview = store.worldOverview(x, z);
        if (worldOverview == null || TerrainSectionCodec.revision(worldOverview) != allowed.terrain()) return false;
        boolean changed = store.acceptWorldGroup(x, z, group, encoded);
        if (changed) nativeRegions.remove(MapRegionVersion.key(x, z));
        return changed;
    }

    private MapRegionVersion allowed(long deliveryEpoch, int x, int z) {
        return ready && deliveryEpoch == epoch ? authorized.get(MapRegionVersion.key(x, z)) : null;
    }

    private RegionMip cacheMip(long key, MapRegion region) {
        while (decodedBytes() > decodedBudget - RegionMip.DECODED_BYTES) {
            mips.remove(mips.keySet().iterator().next());
        }
        RegionMip mip = new RegionMip(chunk -> chunkCell(region, chunk));
        mips.put(key, mip);
        return mip;
    }

    private RegionMip mip(int x, int z) throws IOException {
        long key = MapRegionVersion.key(x, z);
        RegionMip mip = mips.get(key);
        if (mip != null) return mip;
        NativeRegion cached = nativeRegions.get(key);
        MapRegion region = cached != null ? cached.region : projected(x, z);
        return region == null ? null : cacheMip(key, region);
    }

    private static Cell chunkCell(MapRegion region, int chunk) {
        Cell value = Cell.EMPTY;
        if (!region.hasBiomeChunk(chunk) && !region.hasWorldChunk(chunk)) return value;
        for (int q = 0; q < 4; q++) {
            value = value.plus(Cell.resolveRaster(region.biomeCell(chunk, q), region.worldRegion().cell(chunk, q)));
        }
        return value;
    }

    private void updateRegion(int x, int z, MapRegion region, MapRegion before) {
        long key = MapRegionVersion.key(x, z);
        nativeRegions.remove(key);
        var revision = region == null ? null : revision(region);
        RegionMip mip = null;
        Cell root = Cell.EMPTY;
        if (revision == null || revision.biomeRevision() == 0 && revision.worldRevision() == 0) {
            projected.remove(key);
            mips.remove(key);
            revision = null;
        } else {
            mip = mips.get(key);
            if (mip == null || before == null) {
                mips.remove(key);
                mip = cacheMip(key, region);
            } else {
                for (int chunk = 0; chunk < MapRegion.CHUNKS; chunk++) {
                    if (!unchanged(before, region, chunk)) mip.set(chunk, chunkCell(region, chunk));
                }
            }
            root = mip.get(0, 0, TerrainPyramid.REGION_LEVEL);
            projected.put(key, revision);
        }
        global.set(new Key(x, z, TerrainPyramid.REGION_LEVEL), root);
        store.projected(x, z, revision, mip);
    }

    private static boolean unchanged(MapRegion before, MapRegion after, int chunk) {
        if (before.sourceRevision() != after.sourceRevision()
                && !Arrays.equals(before.biomeChunk(chunk), after.biomeChunk(chunk))) return false;
        var previous = before.worldRegion();
        var next = after.worldRegion();
        int group = WorldRegion.groupIndex(chunk);
        if (previous.groupRevision(group) == next.groupRevision(group)) return true;
        for (int q = 0; q < 4; q++) {
            if (!previous.cell(chunk, q).equals(next.cell(chunk, q))) return false;
        }
        return true;
    }

    private void regionalGrid(int x0, int z0, int width, int height, int level, Cell[] result,
                              java.util.function.BooleanSupplier current) throws IOException {
        int edge = 1 << (TerrainPyramid.REGION_LEVEL - level);
        int x1 = x0 + width;
        int z1 = z0 + height;
        for (int rz = Math.floorDiv(z0, edge); rz <= Math.floorDiv(z1 - 1, edge); rz++) {
            for (int rx = Math.floorDiv(x0, edge); rx <= Math.floorDiv(x1 - 1, edge); rx++) {
                if (!current.getAsBoolean()) throw new java.util.concurrent.CancellationException();
                MapRegion region = null;
                RegionMip mip = null;
                ByteBuffer summary = null;
                if (level == TerrainPyramid.NATIVE_LEVEL) {
                    region = nativeRegion(rx, rz);
                } else {
                    long key = MapRegionVersion.key(rx, rz);
                    if (!projected.containsKey(key)) continue;
                    mip = level >= 7 ? mips.get(key) : mip(rx, rz);
                    if (mip == null && level >= 7) summary = store.summary(rx, rz);
                }
                if (region == null && mip == null && summary == null) continue;
                int left = Math.max(x0, rx * edge);
                int right = Math.min(x1, (rx + 1) * edge);
                for (int z = Math.max(z0, rz * edge); z < Math.min(z1, (rz + 1) * edge); z++) {
                    int index = (z - z0) * width + left - x0;
                    for (int x = left; x < right; x++) {
                        Cell cell = region != null ? nativeCell(region, x << 3, z << 3)
                                : mip != null ? mip.get(x, z, level) : RegionMip.summary(summary, x, z, level);
                        if (cell.resolved().known() != 0) result[index] = cell;
                        index++;
                    }
                }
            }
        }
    }

    private void remove(int x, int z) throws IOException {
        if (projected.containsKey(MapRegionVersion.key(x, z))) updateRegion(x, z, null, null);
    }

    public boolean failed() { return failed; }
    public long cacheBytes() { return store.cacheBytes(); }
    public long worldGroupBytes() { return store.worldGroupBytes(); }
    public boolean cacheLimited() { return cacheLimited; }

    public Set<Long> trimCache(long totalBudget, long worldGroupBudget, java.util.function.LongPredicate visible)
            throws IOException {
        long excess = Math.max(0, store.cacheBytes() - totalBudget);
        store.trimWorldGroups(Math.max(0, Math.min(worldGroupBudget, store.worldGroupBytes() - excess)));
        Set<Long> evicted = new HashSet<>();
        if (store.cacheBytes() > totalBudget) {
            cacheLimited = true;
            var order = store.evictionOrder();
            // Evict unauthorized regions first, then distant regions, then visible ones.
            // Within each distance tier, preserve detailed terrain until biome-only regions are gone.
            for (int pass = 0; pass < 5 && store.cacheBytes() > totalBudget; pass++) {
                for (long key : order) {
                    if (store.cacheBytes() <= totalBudget) break;
                    if (evicted.contains(key)) continue;
                    MapRegionVersion region = authorized.get(key);
                    boolean allowed = region != null;
                    boolean world = allowed && region.terrain() != 0;
                    if (pass == 0 && allowed) continue;
                    if (pass == 1 && (!allowed || world || visible.test(key))) continue;
                    if (pass == 2 && (!allowed || !world || visible.test(key))) continue;
                    if (pass == 3 && (!allowed || world)) continue;
                    int x = (int) key;
                    int z = (int) (key >>> 32);
                    remove(x, z);
                    store.evictRegion(x, z);
                    evicted.add(key);
                }
            }
        }
        if (store.cacheBytes() >= totalBudget - TerrainSection.MAX_BYTES * 128L) cacheLimited = true;
        flush();
        return evicted;
    }

    public void compactCache() {
        store.compactClient();
    }

    public void flush() throws IOException {
        if (failed) throw new IOException("Projection must be reopened after a failed update");
        try {
            store.commit();
        } catch (IOException | RuntimeException error) {
            fail(error);
            throw error;
        }
    }

    @Override
    public void close() throws IOException {
        ready = false;
        try {
            if (!failed) flush();
        } finally {
            store.close();
        }
    }
}
