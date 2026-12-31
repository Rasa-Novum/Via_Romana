package net.rasanovum.cartography.map.biome;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.MapCodec;
import java.util.List;
import java.util.stream.Stream;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.levelgen.DensityFunction;

public final class BiomeCompilerFixture {
    public static BiomeModel compile(Climate.Sampler sampler, int sampleY, long zoomSeed, int[] tree, DensityFunction depth, int seaLevel) {
        return BiomeModelCompiler.compileClimate(sampler, sampleY, zoomSeed, tree, depth, seaLevel);
    }

    public static void verifyPositionalLookup(Climate.Sampler sampler, Holder<Biome> land, Holder<Biome> replacement) {
        var parameters = new Climate.ParameterList<>(List.of(Pair.of(Climate.parameters(0, 0, 0, 0, 0, 0, 0), land)));
        int sampleY = 320;
        int lowY = (sampleY - 2) >> 2;
        for (int overrideY : new int[]{ Integer.MIN_VALUE, lowY, lowY + 1 }) {
            var source = new BiomeSource() {
                @Override
                protected MapCodec<? extends BiomeSource> codec() { throw new UnsupportedOperationException(); }
                @Override
                protected Stream<Holder<Biome>> collectPossibleBiomes() { return Stream.of(land, replacement); }
                @Override
                public Holder<Biome> getNoiseBiome(int x, int y, int z, Climate.Sampler climate) {
                    return x == -2_000_000 && z == 1_900_000 && y == overrideY ? replacement : land;
                }
            };
            try {
                BiomeModelCompiler.verifyPositionalLookup(sampler, source, parameters, sampleY);
                assert overrideY == Integer.MIN_VALUE : "Missed positional override at quart Y " + overrideY;
            } catch (UnsupportedOperationException rejected) {
                assert overrideY != Integer.MIN_VALUE : rejected;
            }
        }
    }
}
