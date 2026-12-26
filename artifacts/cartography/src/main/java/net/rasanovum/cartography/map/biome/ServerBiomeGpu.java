package net.rasanovum.cartography.map.biome;

import java.lang.ref.WeakReference;
import java.util.concurrent.*;
import net.minecraft.server.MinecraftServer;
import net.rasanovum.cartography.map.BiomeRaster;

/** The GPU returns biome IDs. Workers still shade the terrain on the CPU. */
public final class ServerBiomeGpu {
    @FunctionalInterface
    public interface Backend {
        CompletableFuture<short[]> generate(MinecraftServer server, BiomeModel model, BiomeRaster.Input input);
    }

    private static volatile Backend backend;
    private static final Semaphore slot = new Semaphore(1);
    private static volatile WeakReference<MinecraftServer> stopping = new WeakReference<>(null);
    private static volatile Active running;
    private static long retryAfter = System.nanoTime();
    private record Active(MinecraftServer server, CompletableFuture<short[]> result) {}

    private ServerBiomeGpu() {}

    public static void install(Backend value) { backend = value; }

    public static void resume(MinecraftServer server) {
        if (stopping.get() == server) stopping = new WeakReference<>(null);
    }

    public static void stop(MinecraftServer server) {
        stopping = new WeakReference<>(server);
        Active active = running;
        if (active != null && active.server() == server) active.result().cancel(false);
    }

    public static byte[] generate(MinecraftServer server, BiomeModel model, BiomeRaster.Input input) {
        Backend active = backend;
        if (active == null || model == null || !slot.tryAcquire()) return null;
        try {
            if (server == stopping.get() || System.nanoTime() - retryAfter < 0) return null;
            CompletableFuture<short[]> result = active.generate(server, model, input);
            running = new Active(server, result);
            if (server == stopping.get()) result.cancel(false);
            try {
                short[] samples = result.get(10, TimeUnit.SECONDS);
                if (server == stopping.get() || samples == null) return null;
                byte[] pixels = BiomeRaster.renderExact(input, samples);
                return server == stopping.get() ? null : pixels;
            } catch (TimeoutException timeout) {
                retryAfter = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                result.cancel(false);
                return null;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        } catch (ExecutionException | RuntimeException failure) {
            return null;
        } finally {
            running = null;
            slot.release();
        }
    }
}
