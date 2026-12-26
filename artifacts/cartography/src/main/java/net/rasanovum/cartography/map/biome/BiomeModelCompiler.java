package net.rasanovum.cartography.map.biome;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.rasanovum.cartography.Cartography;
//? if >=1.19.2 && <26.3 {
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.rasanovum.cartography.map.BiomeProfiler;
import net.rasanovum.cartography.mixins.MultiNoiseBiomeSourceAccessor;
import net.rasanovum.rosetta.loaders.Platform;
//?}

public final class BiomeModelCompiler {
    private BiomeModelCompiler() {}

    public static BiomeModel compile(ServerLevel level, Climate.Sampler sampler, MultiNoiseBiomeSource source,
                                     int sampleY, boolean water) {
        if (level.getServer().isDedicatedServer()) return null;
        //? if >=1.19.2 && <26.3 {
        try {
            if (source == null || source.getClass() != MultiNoiseBiomeSource.class
                    || Platform.INSTANCE.isModLoaded("terrablender") || Platform.INSTANCE.isModLoaded("biolith")) {
                throw new UnsupportedOperationException("Positional biome source");
            }
            var parameters = ((MultiNoiseBiomeSourceAccessor) source).cartography$parameters();
            verifyPositionalLookup(sampler, source, parameters, sampleY);
            var chunks = level.getChunkSource();
            DensityFunction waterDepth = water ? chunks.randomState().router().depth() : null;
            int seaLevel = water ? ((NoiseBasedChunkGenerator) chunks.getGenerator()).getSeaLevel() : 0;
            int[] tree = ClimateTree.export(parameters, BiomeProfiler::biomeId);
            var model = compileClimate(sampler, sampleY, BiomeManager.obfuscateSeed(level.getSeed()), tree, waterDepth, seaLevel);
            Cartography.LOGGER.info("GPU biome model: {} climate tree entries", tree.length / ClimateTree.WORDS);
            return model;
        } catch (RuntimeException error) {
            Cartography.LOGGER.info("GPU biome model unavailable for {}; using CPU raster production: {}", level.dimension(), error.toString());
            return null;
        }
        //?} else {
        /*Cartography.LOGGER.info("GPU biome model unavailable for {}; this Minecraft density API uses CPU raster production", level.dimension());
        return null;
        *///?}
    }

    //? if >=1.19.2 && <26.3 {
    static void verifyPositionalLookup(Climate.Sampler sampler, BiomeSource source,
                                       Climate.ParameterList<?> parameters, int sampleY) {
        int lowY = (sampleY - 2) >> 2;
        for (int i = 0; i < 32; i++) {
            int qx = i * 173_311 - 2_000_000;
            int qz = 1_900_000 - i * 137_713;
            for (int qy = lowY; qy <= lowY + 1; qy++) {
                var target = sampler.sample(qx, qy, qz);
                if (!source.getNoiseBiome(qx, qy, qz, sampler).equals(parameters.findValue(target))) {
                    throw new UnsupportedOperationException("Positional biome selection differs from exported table");
                }
            }
        }
    }

    static BiomeModel compileClimate(Climate.Sampler sampler, int sampleY, long zoomSeed, int[] tree,
                                     DensityFunction waterDepth, int seaLevel) {
        var compiler = new ClimateCompiler();
        float lowShift = 0;
        float highShift = 0;
        String waterDepthGraph = null;
        if (waterDepth != null) {
            int lowY = ((sampleY - 2) >> 2) * 4;
            double low = ClimateCompiler.verticalShift(waterDepth, lowY, seaLevel);
            double high = ClimateCompiler.verticalShift(waterDepth, lowY + 4, seaLevel);
            if (Double.isFinite(low) && Double.isFinite(high) && ClimateCompiler.sameDepth(waterDepth, sampler.depth())) {
                lowShift = (float) low;
                highShift = (float) high;
            } else {
                waterDepthGraph = compiler.emitWaterDepth(waterDepth);
            }
        }
        String graph = compiler.emit(new DensityFunction[] {sampler.temperature(), sampler.humidity(), sampler.continentalness(),
                sampler.erosion(), sampler.depth(), sampler.weirdness()});
        return new BiomeModel(graph, compiler.noiseWords.stream().mapToInt(Integer::intValue).toArray(), tree,
                sampleY, zoomSeed, lowShift, highShift, waterDepth != null, waterDepthGraph, seaLevel);
    }
    //?}
}
