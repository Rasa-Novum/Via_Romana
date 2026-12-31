package net.rasanovum.cartography.map;

import java.util.ArrayList;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Reproduce the server's calling-worker-plus-seven-helpers scheduling for the offscreen benchmark. */
final class ServerMaps {
    private static final ExecutorService helpers = Executors.newFixedThreadPool(7, r -> {
        var thread = new Thread(r, "raster-bench");
        thread.setDaemon(true);
        return thread;
    });

    static void runParallel(int tasks, Runnable work) {
        var futures = new ArrayList<Future<?>>();
        for (int i = 1; i < Math.min(8, tasks); i++) futures.add(helpers.submit(work));
        work.run();
        for (var future : futures) try {
            future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        } catch (ExecutionException e) {
            throw new RuntimeException(e.getCause());
        }
    }
}

public final class RasterCpuFixture {
    public static byte[] render(BiomeRaster raster, int x, int z, int edge, BiomeRaster.Sampler sampler) {
        var input = raster.prepare(x, z, edge, sampler);
        byte[] packed = new byte[edge * edge];
        var next = new AtomicInteger();
        ServerMaps.runParallel(edge / 16, () -> {
            int row;
            while ((row = next.getAndIncrement()) < edge / 16) {
                for (int col = 0; col < edge / 16; col++) {
                    byte[] chunk = raster.cpuChunk(input, (x >> 4) + col, (z >> 4) + row);
                    for (int dz = 0; dz < 16; dz++)
                        System.arraycopy(chunk, dz * 16, packed, (row * 16 + dz) * edge + col * 16, 16);
                }
            }
        });
        return packed;
    }
}
