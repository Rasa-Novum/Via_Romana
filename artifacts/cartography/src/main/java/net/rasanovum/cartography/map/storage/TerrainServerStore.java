package net.rasanovum.cartography.map.storage;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.locks.ReentrantLock;
import net.rasanovum.cartography.Cartography;
import org.h2.mvstore.DataUtils;
import org.h2.mvstore.MVStoreException;
import net.rasanovum.cartography.map.terrain.TerrainSection;
import net.rasanovum.cartography.map.terrain.TerrainSectionCodec;

public final class TerrainServerStore implements AutoCloseable {
    private final Path file;
    private TerrainSectionStore sections;
    private boolean requiresSync;
    private boolean quarantined;
    private final ReentrantLock sectionLock = new ReentrantLock();
    private volatile boolean closed;

    public TerrainServerStore(Path directory) {
        this.file = directory.resolve("source-v8.mv");
    }

    public UUID worldIdentity() throws IOException {
        return withSections(TerrainSectionStore::identity, true);
    }

    private TerrainSectionStore sections() throws IOException {
        if (closed) throw new IOException("Map store is closed");
        if (sections == null) {
            Files.createDirectories(file.getParent());
            sections = new TerrainSectionStore(file, null);
        }
        return sections;
    }

    private static boolean corrupt(Throwable error) {
        boolean confirmed = false;
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof FileSystemException || cause instanceof SecurityException) return false;
            if (cause instanceof MVStoreException storeError) {
                if (storeError.getErrorCode() != DataUtils.ERROR_FILE_CORRUPT) return false;
                confirmed = true;
            }
        }
        return confirmed;
    }

    private void quarantine(Throwable error) throws IOException {
        if (sections != null) {
            sections.abort(error);
            sections = null;
        }
        Path backup = file.resolveSibling(file.getFileName() + ".corrupt-" + System.currentTimeMillis());
        Files.move(file, backup);
        quarantined = true;
        Cartography.LOGGER.warn("Moved corrupt terrain cache to {}. Rebuilding the map.", backup, error);
    }

    private interface SectionTask<T> {
        T run(TerrainSectionStore store) throws IOException;
    }

    private <T> T withSections(SectionTask<T> task) throws IOException {
        return withSections(task, false);
    }

    /** Only startup may replace a corrupt store. Active manifests depend on its world ID. */
    private <T> T withSections(SectionTask<T> task, boolean opening) throws IOException {
        sectionLock.lock();
        try {
            return task.run(sections());
        } catch (IOException | MVStoreException error) {
            if (!opening || closed || requiresSync || quarantined || !corrupt(error)) throw error;
            quarantine(error);
            return task.run(sections());
        } finally {
            sectionLock.unlock();
            // Check after unlocking so close() cannot miss the last reader.
            if (closed) close();
        }
    }

    public Map<Long, MapRegion.Index> loadIndex(int limit) throws IOException {
        return withSections(target -> target.index(limit), true);
    }

    public MapRegion readOrCreate(int x, int z) throws IOException {
        return withSections(target -> target.contains(x, z) ? target.read(x, z) : new MapRegion(x, z));
    }

    /** A missing group can mean the requested revision has already been replaced. */
    public byte[] readSection(int x, int z, int section, long revision) throws IOException {
        if (!TerrainSection.valid(section) || revision <= 0) {
            throw new IllegalArgumentException("Invalid terrain section");
        }
        return withSections(target -> {
            byte[] header = section == TerrainSection.BIOME
                    ? target.biomeRegion(x, z)
                    : target.worldOverview(x, z);
            if (header == null || TerrainSectionCodec.revision(header) != revision) {
                return null;
            }
            return section < TerrainSection.FIRST_WORLD_GROUP ? header : target.worldGroup(x, z, TerrainSection.group(section));
        });
    }

    public record SaveTiming(long totalNanos, long commitNanos, long syncNanos, int commits) {}

    /** Publish the batch to readers only after commit and sync both succeed. */
    public SaveTiming saveSources(List<MapRegion> regions) throws IOException {
        long started = System.nanoTime();
        return withSections(target -> {
            if (closed) throw new IOException("Map store is closed");
            try {
                if (!target.saveAll(regions) && !requiresSync) {
                    return new SaveTiming(System.nanoTime() - started, 0, 0, 0);
                }
                try {
                    var timing = target.commit();
                    requiresSync = false;
                    return new SaveTiming(System.nanoTime() - started, timing.commitNanos(), timing.syncNanos(), 1);
                } catch (IOException | RuntimeException error) {
                    target.abort(error);
                    throw error;
                }
            } finally {
                if (target.closed()) {
                    // A failed sync may leave a readable commit. Wait for a durable write before publishing it.
                    requiresSync = true;
                    sections = null;
                }
            }
        });
    }

    /** The server thread must never wait on a worker's disk commit. */
    @Override
    public void close() {
        closed = true;
        if (sectionLock.tryLock()) {
            try {
                closeSections();
            } finally {
                sectionLock.unlock();
            }
        }
    }

    private void closeSections() {
        if (sections != null) {
            sections.close();
            sections = null;
        }
    }

    public void wipe() throws IOException {
        if (!closed) throw new IllegalStateException("Close the map store before wiping it");
        sectionLock.lock();
        try {
            closeSections();
            Files.deleteIfExists(file);
        } finally {
            sectionLock.unlock();
        }
    }

}
