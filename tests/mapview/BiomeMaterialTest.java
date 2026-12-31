package net.rasanovum.cartography.map;

import com.mojang.serialization.Lifecycle;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;

public final class BiomeMaterialTest {
    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var lookup = VanillaRegistries.createWorldLookup();
        var biomes = lookup.lookupOrThrow(Registries.BIOME);
        var registry = new MappedRegistry<Biome>(Registries.BIOME, Lifecycle.stable());
        biomes.listElements().forEach(b -> Registry.register(registry, b.key(), b.value()));
        registry.freeze();
        var factory = PalettedContainerFactory.create(registry);
        for (var key : List.of(Biomes.PLAINS, Biomes.DESERT, Biomes.OCEAN, Biomes.FROZEN_OCEAN, Biomes.NETHER_WASTES, Biomes.THE_END)) {
            var biome = biomes.getOrThrow(key);
            var type = key == Biomes.NETHER_WASTES
                    ? NoiseGeneratorSettings.NETHER
                    : key == Biomes.THE_END ? NoiseGeneratorSettings.END : NoiseGeneratorSettings.OVERWORLD;
            var settings = lookup.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(type).value();
            var random = RandomState.createForTesting(lookup.lookupOrThrow(Registries.NOISE), 42, settings);
            var heights = LevelHeightAccessor.create(settings.noiseSettings().minY(), settings.noiseSettings().height());
            var chunk = new ProtoChunk(new ChunkPos(1, 1), UpgradeData.EMPTY, heights, factory, null);
            boolean aquatic = key == Biomes.OCEAN || key == Biomes.FROZEN_OCEAN;
            int platform = key == Biomes.THE_END ? 64 : settings.seaLevel() + (aquatic ? -8 : 15);
            BiomeProfiler.fillTerrainCanvas(chunk, biome, platform, aquatic, settings, random);

            var pos = new BlockPos(20, platform, 20);
            var surface = chunk.getBlockState(pos);
            assert chunk.getBiome(pos).is(key);
            assert !surface.isAir() && surface.getFluidState().isEmpty() : key;
            if (key == Biomes.PLAINS) assert surface.is(Blocks.GRASS_BLOCK);
            if (key == Biomes.DESERT) assert surface.is(Blocks.SAND);
            if (key == Biomes.NETHER_WASTES) assert surface.is(Blocks.NETHERRACK);
            if (key == Biomes.THE_END) assert surface.is(Blocks.END_STONE);
            if (aquatic) {
                assert chunk.getBlockState(pos.above()).is(Blocks.WATER);
            } else {
                assert chunk.getBlockState(pos.above()).isAir();
            }
        }
        System.out.println("BiomeMaterialTest passed for six vanilla biomes");
    }
}
