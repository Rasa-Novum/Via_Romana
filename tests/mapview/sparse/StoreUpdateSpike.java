package net.rasanovum.cartography.map.storage;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import org.h2.mvstore.MVStore;

final class StoreUpdateSpike {
    static long submittedBytes(TerrainSectionStore sections) {
        try {
            var owner = TerrainSectionStore.class.getDeclaredField("store");
            owner.setAccessible(true);
            var store = (MVStore) owner.get(sections);
            var field = org.h2.mvstore.FileStore.class.getDeclaredField("writeBytes");
            field.setAccessible(true);
            return ((AtomicLong) field.get(store.getFileStore())).get();
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    static byte[] chunk(Random random, int color) {
        byte[] data = new byte[384];
        for (int i = 0; i < 256; i++) data[i] = (byte) (color + random.nextInt(4));
        return data;
    }

    public static void main(String[] args) throws IOException {
        var target = Path.of(args[0]);
        if (Files.exists(target)) throw new IOException("Existing benchmark store");
        UUID identity = UUID.randomUUID();
        var random = new Random(824);
        MapRegion[] active = new MapRegion[32];
        try (var store = new TerrainSectionStore(target, identity)) {
            for (int r = 0; r < active.length; r++) {
                var region = new MapRegion(r, 0);
                for (int z = 0; z < 32; z++) for (int x = 0; x < 32; x++) {
                    region.setWorldChunk(r * 32 + x, z, chunk(random, 40));
                }
                active[r] = region;
                store.saveAll(List.of(region));
            }
            store.commit();
            long initial = submittedBytes(store);
            long logical = 0;
            long[] times = new long[1024], flush = new long[8];
            for (int i = 0; i < times.length; i++) {
                int r = random.nextInt(active.length), x = random.nextInt(32), z = random.nextInt(32);
                var region = active[r];
                byte[] data = chunk(random, 60);
                long t = System.nanoTime();
                region.setWorldChunk(r * 32 + x, z, data);
                if (!store.saveAll(List.of(region))) throw new AssertionError("Expected update");
                times[i] = System.nanoTime() - t;
                logical += store.worldOverview(r, 0).length
                        + store.worldGroup(r, 0, WorldRegion.groupIndex(MapRegion.index(x, z))).length;
                if (region.setWorldChunk(r * 32 + x, z, data) || store.saveAll(List.of(region))) throw new AssertionError("No-op write");
                if (i % 128 == 127) {
                    t = System.nanoTime();
                    store.commit();
                    flush[i / 128] = System.nanoTime() - t;
                }
            }
            long written = submittedBytes(store) - initial;
            Arrays.sort(times);
            Arrays.sort(flush);
            System.out.printf(Locale.ROOT,
                    "updates=1024 localUpdateP50Ms=%.3f p99Ms=%.3f batchFlushP50Ms=%.3f maxMs=%.3f logicalMiB=%.2f fileMiB=%.2f ratio=%.2f%n",
                    times[512] / 1e6, times[1013] / 1e6, flush[4] / 1e6, flush[7] / 1e6, logical / 1048576.0,
                    written / 1048576.0, (double) written / logical);
        }
        try (var store = new TerrainSectionStore(target, identity)) {
            for (MapRegion expected : active) {
                var actual = store.read(expected.x, expected.z);
                if (!actual.index().equals(expected.index())) throw new AssertionError("Reopen index");
                for (int z = 0; z < 32; z++) for (int x = 0; x < 32; x++) {
                    int worldX = expected.x * 32 + x;
                    if (!Arrays.equals(actual.getWorldChunk(worldX, z), expected.getWorldChunk(worldX, z))) {
                        throw new AssertionError("Reopen observed pixels");
                    }
                }
            }
        }
        System.out.println("All 32768 active observed chunks verified after reopen.");
    }
}
