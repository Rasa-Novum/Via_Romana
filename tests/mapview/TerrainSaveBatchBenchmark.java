package net.rasanovum.cartography.map.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Opt-in benchmark of the production store, both variants with MVStore page compression disabled. */
public final class TerrainSaveBatchBenchmark {
    private static final int BIOME_REGIONS = 84;
    private static final int WORLD_REGIONS = 24;
    private static final int BIOME_CHUNKS = 61863;
    private static final int WORLD_CHUNKS = 4129;

    public static void main(String[] args) throws IOException {
        var random = new Random(741);
        var coarse = new ArrayList<MapRegion>();
        var detail = new ArrayList<MapRegion>();
        for (int i = 0; i < BIOME_REGIONS; i++) {
            var region = new MapRegion(i % 12, i / 12);
            int count = BIOME_CHUNKS / BIOME_REGIONS + (i < BIOME_CHUNKS % BIOME_REGIONS ? 1 : 0);
            for (int chunk = 0; chunk < count; chunk++) {
                byte[] pixels = new byte[256];
                int base = 4 * (4 + random.nextInt(40));
                for (int j = 0; j < pixels.length; j++) {
                    pixels[j] = (byte) (random.nextInt(5) == 0 ? base + 4 * random.nextInt(6) : base + random.nextInt(4));
                }
                region.setBiomeChunk(region.x * 32 + (chunk & 31), region.z * 32 + (chunk >> 5), pixels);
            }
            coarse.add(region);
            if (i >= WORLD_REGIONS) continue;
            var worldRegion = MapRegion.fromSections(region.x, region.z, region.encodeBiomeRegion(), new WorldRegion());
            int worldChunkCount = WORLD_CHUNKS / WORLD_REGIONS + (i < WORLD_CHUNKS % WORLD_REGIONS ? 1 : 0);
            for (int chunk = 0; chunk < worldChunkCount; chunk++) {
                byte[] pixels = new byte[384];
                int base = 4 * (4 + random.nextInt(40));
                for (int j = 0; j < 256; j++) pixels[j] = (byte) (base + random.nextInt(8));
                worldRegion.setWorldChunk(region.x * 32 + (chunk & 31), region.z * 32 + (chunk >> 5), pixels);
            }
            detail.add(worldRegion);
        }
        double[][] results = new double[2][5];
        for (int trial = -2; trial < 5; trial++) {
            for (int pass = 0; pass < 2; pass++) {
                int mode = (trial + pass) & 1;
                int step = mode == 0 ? 1 : 8;
                Path folder = Files.createTempDirectory("terrain-durable-batch-");
                long total = 0;
                long commit = 0;
                long sync = 0;
                int commits = 0;
                try (var store = new TerrainServerStore(folder)) {
                    store.loadIndex(100);
                    for (var phase : List.of(coarse, detail)) {
                        for (int i = 0; i < phase.size(); i += step) {
                            var timing = store.saveSources(phase.subList(i, Math.min(i + step, phase.size())));
                            total += timing.totalNanos();
                            commit += timing.commitNanos();
                            sync += timing.syncNanos();
                            commits += timing.commits();
                        }
                    }
                }
                try (var reopened = new TerrainServerStore(folder)) {
                    assert reopened.loadIndex(100).size() == BIOME_REGIONS;
                    for (var region : detail) {
                        assert reopened.readOrCreate(region.x, region.z).index().equals(region.index());
                    }
                }
                if (trial >= 0) {
                    results[mode][trial] = total / 1e6;
                    System.out.printf("batch %d: %d commits, total %.2f, encode/write %.2f, commit %.2f, sync %.2f ms, %.2f MiB%n",
                            step, commits, total / 1e6, (total - commit - sync) / 1e6, commit / 1e6, sync / 1e6,
                            Files.size(folder.resolve("source-v8.mv")) / 1048576.0);
                }
                Files.delete(folder.resolve("source-v8.mv"));
                Files.delete(folder);
            }
        }
        Arrays.sort(results[0]);
        Arrays.sort(results[1]);
        System.out.printf("Production store save medians: batch1 %.2f ms, batch8 %.2f ms, %.2fx%n",
                results[0][2], results[1][2], results[0][2] / results[1][2]);
    }
}
