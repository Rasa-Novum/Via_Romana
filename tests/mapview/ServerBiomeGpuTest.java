package net.rasanovum.cartography.map;

import java.util.Arrays;
import java.util.concurrent.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.rasanovum.cartography.map.biome.*;

/** The common server bridge is callable without a client or graphics classes. */
public final class ServerBiomeGpuTest {
    public static void main(String[] args) throws Exception {
        positionalCpuSampling();
        var server = new MinecraftServer();
        var model = new BiomeModel("", new int[0], new int[0], 0, 0, 0, 0, false, null, 0);
        var palette = new BiomePalette();
        byte[] swatch = new byte[BiomePalette.SWATCH_PIXELS];
        Arrays.fill(swatch, (byte) 41);
        Arrays.fill(swatch, 128, 256, (byte) 84);
        int land = palette.put(new BiomePalette.Entry(ResourceLocation.tryParse("fixture:land"), (byte) 41, false, swatch));
        int water = palette.put(new BiomePalette.Entry(ResourceLocation.tryParse("fixture:water"), (byte) 48, true));
        for (int i = 0; i < 256; i++) {
            palette.put(new BiomePalette.Entry(ResourceLocation.tryParse("fixture:other_" + i), (byte) 76, false));
        }
        int other = palette.size();
        var raster = new BiomeRaster(palette);
        var input = raster.gpuInput(-16, -16, 16);
        int edge = input.sampleEdge() * 8;
        short[] ids = new short[edge * edge];
        Arrays.fill(ids, (short) land);
        byte[] expected = raster.cpuChunk(raster.prepare(-16, -16, 16, (x, z) -> land), -1, -1);
        ServerBiomeGpu.install((owner, m, i) -> CompletableFuture.completedFuture(ids));
        assert Arrays.equals(ServerBiomeGpu.generate(server, model, input), expected);

        // A single-block submerged pixel and a distinct aquatic biome survive GPU ID resolution.
        int offset = -16 - input.sampleX() * 8;
        ids[offset * edge + offset] = (short) (land | BiomePalette.SUBMERGED_BIT);
        ids[offset * edge + offset + 1] = (short) water;
        ids[offset * edge + offset + 2] = (short) other;
        byte[] exact = ServerBiomeGpu.generate(server, model, input);
        assert (exact[0] & 255) >> 2 == 12 && (exact[1] & 255) >> 2 == 12;
        assert (exact[2] & 255) == 76;
        for (int i = 3; i < exact.length; i++) assert exact[i] == expected[i];

        // In uniform submerged and aquatic fields, CPU fallback and exact material bytes agree.
        for (int id : new int[]{ land | BiomePalette.SUBMERGED_BIT, water }) {
            Arrays.fill(ids, (short) id);
            expected = raster.cpuChunk(raster.prepare(-16, -16, 16, (x, z) -> id), -1, -1);
            assert Arrays.equals(ServerBiomeGpu.generate(server, model, input), expected);
        }
        var started = new CountDownLatch(1);
        var pending = new CompletableFuture<short[]>();
        ServerBiomeGpu.install((owner, m, i) -> {
            started.countDown();
            return pending;
        });
        var task = CompletableFuture.supplyAsync(() -> ServerBiomeGpu.generate(server, model, input));
        assert started.await(2, TimeUnit.SECONDS);
        ServerBiomeGpu.stop(server);
        assert task.get(2, TimeUnit.SECONDS) == null && pending.isCancelled();
        assert ServerBiomeGpu.generate(server, model, input) == null;
        ServerBiomeGpu.resume(server);
        ServerBiomeGpu.install((owner, m, i) -> CompletableFuture.completedFuture(ids));
        assert Arrays.equals(ServerBiomeGpu.generate(server, model, input), expected);
        ServerBiomeGpu.install((owner, m, i) -> CompletableFuture.completedFuture(new short[1]));
        assert ServerBiomeGpu.generate(server, model, input) == null;
        ServerBiomeGpu.install(null);
        assert ServerBiomeGpu.generate(server, model, input) == null;
        System.out.println("ServerBiomeGpuTest passed: exact block IDs, packed material parity, extent, cancellation, shutdown and resume");
    }

    private static void positionalCpuSampling() {
        var source = new BiomeSource();
        var sampler = ServerMaps.coarseBiomeSampler(source, new Climate.Sampler(), 79, (x, z) -> x == -5 && z == 9);
        assert sampler.sample(-5, 9) == (2 | BiomePalette.SUBMERGED_BIT) : "Positional replacement was skipped";
        assert sampler.sample(-6, 9) == 2 : "Water was sampled at quart rather than block coordinates";
        assert sampler.sample(-1, 9) == 1 : "Positional replacement leaked to another quart";
        System.out.println("CPU biome sampling preserves a positional replacement and tests water at block X/Z");
    }
}
