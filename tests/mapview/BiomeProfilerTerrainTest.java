package net.rasanovum.cartography.map;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.material.MapColor;

public final class BiomeProfilerTerrainTest {
    public static void main(String[] args) throws IOException {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        vanillaTerrain();
        swatchTerrain();
        netherTerrain();
        submergedColumns();
        if (args.length > 0) {
            serverSwatches(Path.of(args[0]));
        }
    }

    private static void netherTerrain() {
        var registries = VanillaRegistries.createLookup();
        var preset = registries.lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST)
                .getOrThrow(MultiNoiseBiomeSourceParameterLists.NETHER);
        var settings = registries.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(NoiseGeneratorSettings.NETHER).value();
        var dimension = registries.lookupOrThrow(Registries.DIMENSION_TYPE).getOrThrow(BuiltinDimensionTypes.NETHER).value();
        var router = RandomState.create(settings, registries.lookupOrThrow(Registries.NOISE), 42).router();
        int seaLevel = settings.seaLevel();
        int minY = dimension.minY();
        int maxY = minY + dimension.height();
        var probes = new HashMap<BiomeProfiler.TerrainPoint, BiomeProfiler.TerrainProbe>();
        var source = MultiNoiseBiomeSource.createFromPreset(preset);
        assert source.possibleBiomes().size() == 5;
        for (var biome : source.possibleBiomes()) {
            assert BiomeProfiler.inferClimateTerrain(router, preset.value().parameters(), biome, seaLevel, minY, maxY - 1, probes) == null
                    : "Nether's constant depth must be rejected for " + biome;
            int platformY = BiomeProfiler.profilePlatformHeight(dimension, minY, maxY, seaLevel + 15, seaLevel, false);
            assert platformY == 47 : biome + " platform Y " + platformY;
        }
        int highest = BiomeProfiler.profilePlatformHeight(dimension, minY, maxY, maxY, seaLevel, false);
        assert highest == minY + dimension.logicalHeight() - 32 : "Nether max platform Y " + highest;
        assert !ServerMaps.submergedColumns(router, seaLevel, minY, maxY - 1).isColumnSubmerged(0, 0);
        System.out.println("Nether: all five biomes use terrain Y=47 below the logical ceiling at Y=128");
    }

    private static void swatchTerrain() {
        var dimension = VanillaRegistries.createLookup().lookupOrThrow(Registries.DIMENSION_TYPE)
                .getOrThrow(BuiltinDimensionTypes.OVERWORLD).value();
        int minY = dimension.minY();
        int maxY = minY + dimension.height();
        int seaLevel = 63;
        int dry = BiomeProfiler.profilePlatformHeight(dimension, minY, maxY, seaLevel, seaLevel, false);
        int wet = BiomeProfiler.profilePlatformHeight(dimension, minY, maxY, seaLevel, seaLevel, true);
        assert dry == 67 && wet == 59;
    }

    private static void submergedColumns() {
        var registries = VanillaRegistries.createLookup();
        var preset = registries.lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST)
                .getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD);
        var settings = registries.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(NoiseGeneratorSettings.OVERWORLD);
        var biomeSource = MultiNoiseBiomeSource.createFromPreset(preset);
        var generator = new NoiseBasedChunkGenerator(biomeSource, settings);
        var randomState = RandomState.create(settings.value(), registries.lookupOrThrow(Registries.NOISE), 42);
        var worldHeight = LevelHeightAccessor.create(generator.getMinY(), generator.getGenDepth());
        int seaLevel = generator.getSeaLevel();
        int sampleBlockY = (worldHeight.getMaxBuildHeight() >> 2) << 2;
        var submerged = ServerMaps.submergedColumns(randomState.router(), seaLevel,
                worldHeight.getMinBuildHeight(), worldHeight.getMaxBuildHeight() - 1);
        int matching = 0;
        int total = 0;
        int coastal = 0;
        int coastalMatching = 0;
        int wetBeach = 0;
        int dryInland = 0;
        for (int z = -2044; z <= 2048; z += 32) {
            for (int x = -2044; x <= 2048; x += 32) {
                int baseHeight = generator.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, worldHeight, randomState);
                boolean expected = baseHeight < seaLevel;
                var biome = biomeSource.getNoiseBiome(x >> 2, sampleBlockY >> 2, z >> 2, randomState.sampler());
                String name = biome.unwrapKey().orElseThrow().location().getPath();
                boolean aquatic = name.endsWith("ocean") || name.endsWith("river");
                boolean actual = aquatic || submerged.isColumnSubmerged(x, z);
                boolean matches = actual == expected;
                matching += matches ? 1 : 0;
                total++;
                if (Math.abs(baseHeight - seaLevel) <= 8) {
                    coastal++;
                    coastalMatching += matches ? 1 : 0;
                }
                if (expected && actual && biome.is(Biomes.BEACH)) {
                    wetBeach++;
                }
                if (baseHeight >= seaLevel + 24 && !actual) {
                    dryInland++;
                }
            }
        }
        assert wetBeach > 200 && dryInland > 0 : wetBeach + " wet beach samples, " + dryInland + " dry inland samples";
        assert matching >= 15100 && coastalMatching >= 6300
                : matching + "/" + total + " overall, " + coastalMatching + "/" + coastal + " near sea level";
        System.out.println("Seed-42 submerged columns match OCEAN_FLOOR_WG at " + matching + "/" + total
                + " samples, including " + coastalMatching + "/" + coastal + " near sea level, "
                + wetBeach + " wet beach and " + dryInland + " dry inland samples");
    }

    private static void vanillaTerrain() {
        var registries = VanillaRegistries.createLookup();
        var biomes = registries.lookupOrThrow(Registries.BIOME);
        var parameters = registries.lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST)
                .getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD).value().parameters();
        var settings = registries.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(NoiseGeneratorSettings.OVERWORLD).value();
        var router = RandomState.create(settings, registries.lookupOrThrow(Registries.NOISE), 42).router();
        int minY = settings.noiseSettings().minY();
        int maxY = minY + settings.noiseSettings().height() - 1;
        var peaks = Map.of("jagged_peaks", 184, "stony_peaks", 184, "snowy_slopes", 137, "frozen_peaks", 184);
        int aquatic = 0;
        int land = 0;
        int otherDimensions = 0;
        var probes = new HashMap<BiomeProfiler.TerrainPoint, BiomeProfiler.TerrainProbe>();
        for (var biome : biomes.listElements().toList()) {
            String name = biome.key().location().getPath();
            var terrain = BiomeProfiler.inferClimateTerrain(router, parameters, biome, settings.seaLevel(), minY, maxY, probes);
            if (terrain == null) {
                otherDimensions++;
                continue;
            }
            boolean expectedAquatic = name.endsWith("ocean") || name.endsWith("river");
            assert terrain.aquatic() == expectedAquatic : name + " classified as " + terrain;
            if (terrain.aquatic()) {
                aquatic++;
            } else {
                land++;
            }
            if (peaks.containsKey(name)) {
                assert terrain.surfaceY() == peaks.get(name) : name + " classified as " + terrain;
                System.out.println(name + " representative Y = " + terrain.surfaceY());
            }
        }
        assert aquatic == 11 && land == 42 && otherDimensions == 11
                : "Biome counts: " + aquatic + " aquatic, " + land + " land, " + otherDimensions + " outside the Overworld preset";
        System.out.println("Vanilla 1.21.1 terrain passed: 11 aquatic, 42 land, 11 outside the Overworld preset");
    }

    private static void serverSwatches(Path file) throws IOException {
        BiomePalette palette = BiomePalette.load(file);
        var plains = palette.entry(palette.id(ResourceLocation.tryParse("minecraft:plains")));
        var beach = palette.entry(palette.id(Biomes.BEACH.location()));
        var mushrooms = palette.entry(palette.id(ResourceLocation.tryParse("minecraft:mushroom_fields")));
        assert plains != null && plains.hasSwatch();
        assert beach != null;
        assert mushrooms != null && mushrooms.hasSwatch();
        // Vanilla short and tall grass use the same map colour.
        var pos = BlockPos.ZERO;
        var world = EmptyBlockGetter.INSTANCE;
        int grass = Blocks.SHORT_GRASS.defaultBlockState().getMapColor(world, pos).id;
        int grassPixels = colorCount(plains, grass);
        assert grassPixels > 0 && grassPixels < BiomePalette.SWATCH_PIXELS / 2 : "Plains grass coverage: " + grassPixels;
        int sand = Blocks.SAND.defaultBlockState().getMapColor(world, pos).id;
        assert (beach.fallbackMapColor() & 255) == sand * 4 + 1 : "Beach ground color " + (beach.fallbackMapColor() & 255);
        int tan = Blocks.BROWN_MUSHROOM_BLOCK.defaultBlockState().getMapColor(world, pos).id;
        int red = Blocks.RED_MUSHROOM_BLOCK.defaultBlockState().getMapColor(world, pos).id;
        int tanPixels = colorCount(mushrooms, tan);
        int redPixels = colorCount(mushrooms, red);
        assert tanPixels > 0 && redPixels > 0 : "Missing giant mushroom colors";
        var netherColors = Map.of(
                Biomes.NETHER_WASTES, Blocks.NETHERRACK,
                Biomes.CRIMSON_FOREST, Blocks.CRIMSON_NYLIUM,
                Biomes.WARPED_FOREST, Blocks.WARPED_NYLIUM,
                Biomes.SOUL_SAND_VALLEY, Blocks.SOUL_SAND,
                Biomes.BASALT_DELTAS, Blocks.BLACKSTONE);
        int bedrock = Blocks.BEDROCK.defaultBlockState().getMapColor(world, pos).id;
        for (var expected : netherColors.entrySet()) {
            var name = expected.getKey().location();
            var entry = palette.entry(palette.id(name));
            int color = expected.getValue().defaultBlockState().getMapColor(world, pos).id;
            assert entry != null && !entry.aquatic() && containsColor(entry, color)
                    : name + " is missing its ground color " + color;
            assert !containsColor(entry, bedrock) && !containsColor(entry, MapColor.NONE.id)
                    : name + " contains roof or empty colors";
            System.out.println(name + " ground pixels: " + colorCount(entry, color));
        }
        var crimson = palette.entry(palette.id(Biomes.CRIMSON_FOREST.location()));
        var warped = palette.entry(palette.id(Biomes.WARPED_FOREST.location()));
        assert containsColor(crimson, Blocks.NETHER_WART_BLOCK.defaultBlockState().getMapColor(world, pos).id);
        assert containsColor(warped, Blocks.WARPED_WART_BLOCK.defaultBlockState().getMapColor(world, pos).id);
        int aquatic = 0;
        for (int id = 1; id <= palette.size(); id++) {
            var entry = palette.entry(id);
            String name = entry.biome().getPath();
            assert entry.aquatic() == (name.endsWith("ocean") || name.endsWith("river")) : entry.biome();
            if (entry.aquatic()) {
                aquatic++;
            }
        }
        assert palette.size() == 64 && aquatic == 11 : palette.size() + " biomes, " + aquatic + " aquatic";
        System.out.println("Server palette passed: " + grassPixels + "/1024 Plains grass, Beach uniform="
                + !beach.hasSwatch() + ", mushroom caps " + tanPixels + " tan and " + redPixels
                + " red, all five Nether biomes, " + aquatic + " aquatic, " + Files.size(file)
                + " compressed bytes for " + palette.size() + " biomes");
    }

    private static boolean containsColor(BiomePalette.Entry entry, int color) {
        return colorCount(entry, color) > 0;
    }

    private static int colorCount(BiomePalette.Entry entry, int color) {
        if (!entry.hasSwatch()) {
            return (entry.fallbackMapColor() & 255) >>> 2 == color ? BiomePalette.SWATCH_PIXELS : 0;
        }
        int count = 0;
        for (int z = 0; z < BiomePalette.SWATCH_EDGE; z++) {
            for (int x = 0; x < BiomePalette.SWATCH_EDGE; x++) {
                if ((entry.swatchColor(x, z) & 255) >>> 2 == color) {
                    count++;
                }
            }
        }
        return count;
    }
}
