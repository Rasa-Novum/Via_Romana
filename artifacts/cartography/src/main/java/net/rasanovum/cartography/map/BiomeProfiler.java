package net.rasanovum.cartography.map;

import net.rasanovum.rosetta.util.WorldCompat;

import net.minecraft.core.*;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
//? if >=1.19
import net.minecraft.util.RandomSource;
import net.minecraft.world.DifficultyInstance;
//? if >=26.1
/*import net.minecraft.world.attribute.EnvironmentAttributeSystem;*/
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
//? if >=1.19.3
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
//? if >=26.4 {
/*import net.minecraft.util.context.ContextMap;
*///?} else {
import net.minecraft.world.level.biome.BiomeManager;
//?}
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.ProtoChunk;
//? if >1.20.1 {
import net.minecraft.world.level.chunk.status.ChunkStatus;
//?} else {
/*import net.minecraft.world.level.chunk.ChunkStatus;
*///?}
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.blending.Blender;
//? if >=26.3 {
/*import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunctions;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.DfRewriteRule;
*///?}
import net.minecraft.world.level.levelgen.placement.BiomeFilter;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.placement.PlacementModifier;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.ticks.LevelTickAccess;
import net.rasanovum.cartography.Cartography;
import net.rasanovum.cartography.mixins.MultiNoiseBiomeSourceAccessor;
import net.rasanovum.cartography.util.PerformanceEvent;
import net.rasanovum.rosetta.util.BiomeCompat;
import net.rasanovum.rosetta.util.RegistryCompat;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.DoubleFunction;
import java.util.function.Predicate;

public final class BiomeProfiler {
    //? if <26.3 {
    private static final DensityFunctions.BeardifierOrMarker NO_STRUCTURES = new DensityFunctions.BeardifierOrMarker() {
        @Override
        public double compute(DensityFunction.FunctionContext context) {
            return 0;
        }

        @Override
        public double minValue() {
            return 0;
        }

        @Override
        public double maxValue() {
            return 0;
        }
    };
    //?}
    private static final int SWATCH_CHUNKS = BiomePalette.SWATCH_EDGE / 16;
    private static final int SWATCH_MASK = BiomePalette.SWATCH_EDGE - 1;
    // Vary macro noise without moving the sample within its chunk.
    private static final int NOISE_ORIGIN_STRIDE = 8 * BiomePalette.SWATCH_EDGE + 16;
    private static volatile BiomePalette palette;
    private static final Queue<Holder<Biome>> newProfiles = new ConcurrentLinkedQueue<>();

    private enum ProfileStatus { PROFILED, CACHED, FAILED }

    record ClimateTerrain(int surfaceY, boolean aquatic, boolean surfaceBiome) {}

    public static void loadPalette(MinecraftServer server) {
        Path path = server.getWorldPath(LevelResource.ROOT)
                .resolve(Cartography.settings().storageNamespace()).resolve("biome-palette.dat");
        BiomePalette loaded = CompletableFuture.supplyAsync(() -> {
            try {
                return BiomePalette.load(path);
            } catch (IOException error) {
                Cartography.LOGGER.warn("Could not read {}; starting a new map palette", path, error);
                return BiomePalette.create(path);
            }
        }, ServerMaps::executeFinalWork).join();
        palette = loaded;
        if (loaded.size() > 0) {
            Cartography.LOGGER.info("Loaded {} biomes from map palette.", loaded.size());
        }
    }

    public static BiomePalette palette() {
        return palette;
    }

    public static void clearCache() {
        newProfiles.clear();
        palette = null;
    }

    public static void profileAllBiomes(MinecraftServer server) {
        profileAllBiomes(server, false);
    }

    public static CompletableFuture<Void> reprofileAllBiomes(MinecraftServer server) {
        return profileAllBiomes(server, true).thenComposeAsync(unused -> {
            var pending = new ArrayList<CompletableFuture<Void>>();
            for (ServerLevel level : server.getAllLevels()) {
                pending.add(ServerMaps.getManager(level).regenerateBiomeChunks());
            }
            return CompletableFuture.allOf(pending.toArray(new CompletableFuture<?>[0]));
        }, server);
    }

    private static CompletableFuture<Void> profileAllBiomes(MinecraftServer server, boolean refresh) {
        Cartography.LOGGER.info("Starting biome profiling...");
        long started = System.nanoTime();
        int profiled = 0;
        int cached = 0;
        int failed = 0;
        Map<ServerLevel, Map<TerrainPoint, TerrainProbe>> probes = new IdentityHashMap<>();
        try (PerformanceEvent event = PerformanceEvent.start("map.biome profiling")) {
            for (Holder<Biome> holder : BiomeCompat.holders(BiomeCompat.registry(server))) {
                var key = holder.unwrapKey();
                if (key.isEmpty()) {
                    continue;
                }
                switch (profile(server, holder, RegistryCompat.keyLocation(key.get()), refresh, probes)) {
                    case PROFILED -> profiled++;
                    case CACHED -> cached++;
                    case FAILED -> failed++;
                }
            }
        }
        Cartography.LOGGER.info("Biome profiling complete: {} profiled, {} cached, {} failed in {} ms.",
                profiled, cached, failed, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));

        return flushPalette();
    }

    public static CompletableFuture<Void> flushPalette() {
        return savePalette().whenComplete((unused, error) -> {
            if (error != null) Cartography.LOGGER.error("Could not save world biome palette", error);
        });
    }

    static CompletableFuture<Void> savePalette() {
        BiomePalette current = palette;
        if (current == null) {
            return CompletableFuture.completedFuture(null);
        }
        return CompletableFuture.runAsync(() -> {
            try {
                current.save();
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        }, ServerMaps::executeFinalWork);
    }

    /** A worker may discover a biome ID without access to the live level. */
    public static int biomeId(Holder<Biome> holder) {
        BiomePalette current = palette;
        var key = holder.unwrapKey();
        if (current == null || key.isEmpty()) {
            return 0;
        }
        ResourceLocation name = RegistryCompat.keyLocation(key.get());
        int id = current.id(name);
        if (id != 0) {
            return id;
        }
        synchronized (current) {
            id = current.id(name);
            if (id == 0) {
                id = current.put(new BiomePalette.Entry(name, (byte) 0, isAquaticTag(holder)));
                newProfiles.add(holder);
            }
        }
        return id;
    }

    public static void profileNewBiome(MinecraftServer server) {
        Holder<Biome> holder = newProfiles.poll();
        if (holder != null) {
            holder.unwrapKey().ifPresent(key -> profile(server, holder, RegistryCompat.keyLocation(key), false, new IdentityHashMap<>()));
            if (newProfiles.isEmpty()) {
                flushPalette();
            }
        }
    }

    private static ProfileStatus profile(MinecraftServer server, Holder<Biome> holder, ResourceLocation name,
            boolean refresh, Map<ServerLevel, Map<TerrainPoint, TerrainProbe>> probes) {
        BiomePalette current = palette;
        if (current == null) {
            return ProfileStatus.FAILED;
        }
        BiomePalette.Entry known = current.entry(current.id(name));
        if (known != null && known.fallbackMapColor() != 0 && !refresh) {
            return ProfileStatus.CACHED;
        }
        BiomePalette.Entry result = simulateProfile(server, holder, name, probes);
        if (result.fallbackMapColor() != 0 || known == null || known.fallbackMapColor() == 0) {
            current.put(result);
        }
        return result.fallbackMapColor() == 0 ? ProfileStatus.FAILED : ProfileStatus.PROFILED;
    }

    private static byte packBiomeColor(int colorId) {
        return colorId == MapColor.NONE.id ? 0 : (byte) (colorId * 4 + (colorId == MapColor.WATER.id ? 0 : 1));
    }

    private static boolean isAquaticTag(Holder<Biome> holder) {
        return (holder.is(BiomeTags.IS_OCEAN)
                || holder.is(BiomeTags.IS_DEEP_OCEAN)
                || holder.is(BiomeTags.IS_RIVER)
                //? if >=1.19 && <26.1
                || holder.is(BiomeTags.PLAYS_UNDERWATER_MUSIC)
                //? if >=1.19
                || holder.is(BiomeTags.WATER_ON_MAP_OUTLINES)
                );
    }

    private static BiomePalette.Entry simulateProfile(MinecraftServer server, Holder<Biome> holder, ResourceLocation name,
            Map<ServerLevel, Map<TerrainPoint, TerrainProbe>> probes) {
        ServerLevel level = getLevelForBiome(server, holder);
        ChunkGenerator generator = level.getChunkSource().getGenerator();
        boolean allBlocks = Cartography.settings().allBlocks();
        if (generator instanceof FlatLevelSource flat) return flatProfile(level, flat, holder, name, allBlocks);
        if (!(generator instanceof NoiseBasedChunkGenerator noiseGen)) {
            return new BiomePalette.Entry(name, (byte) 0, isAquaticTag(holder));
        }

        boolean isAquatic = isAquaticTag(holder);
        try {
            ClimateTerrain terrain = inferNoiseTerrain(level, noiseGen, holder, probes.computeIfAbsent(level, ignored -> new HashMap<>()));
            isAquatic = terrain.aquatic();
            int seaLevel = noiseGen.getSeaLevel();
            int minY = WorldCompat.minBuildHeight(level);
            int maxY = WorldCompat.maxBuildHeight(level);
            int platformHeight = profilePlatformHeight(level.dimensionType(), minY, maxY, terrain.surfaceY(), seaLevel, isAquatic);

            ProtoChunk[] chunks = new ProtoChunk[SWATCH_CHUNKS * SWATCH_CHUNKS];
            for (int cz = 0; cz < SWATCH_CHUNKS; cz++) {
                for (int cx = 0; cx < SWATCH_CHUNKS; cx++) {
                    ProtoChunk chunk = createTerrainCanvas(level, noiseGen, new ChunkPos(cx, cz), holder, platformHeight,
                            seaLevel, isAquatic);
                    Heightmap.primeHeightmaps(chunk, Set.of(Heightmap.Types.WORLD_SURFACE_WG,
                            Heightmap.Types.MOTION_BLOCKING, Heightmap.Types.OCEAN_FLOOR_WG));
                    chunks[cz * SWATCH_CHUNKS + cx] = chunk;
                }
            }

            GhostGenLevel canvas = new GhostGenLevel(chunks, level, holder);
            simulateVegetation(canvas, generator, holder);
            // A cave biome's stand-in canvas cannot predict its surface.
            isAquatic = isAquatic || (terrain.surfaceBiome() && isSurfaceMostlyWater(canvas));

            for (ProtoChunk chunk : chunks) {
                simulateWeathering(chunk, holder, seaLevel);
            }
            return captureSwatch(canvas, name, isAquatic, allBlocks);
        } catch (Exception e) {
            Cartography.LOGGER.error("Profiling Error for {}", name, e);
            return new BiomePalette.Entry(name, (byte) 0, isAquatic);
        }
    }

    private static BiomePalette.Entry flatProfile(ServerLevel level, FlatLevelSource flat, Holder<Biome> holder,
                                                   ResourceLocation name, boolean allBlocks) {
        if (!flat.getBiomeSource().possibleBiomes().contains(holder)) {
            return new BiomePalette.Entry(name, (byte) 0, isAquaticTag(holder));
        }
        List<BlockState> layers = flat.settings().getLayers();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int index = layers.size() - 1; index >= 0; index--) {
            BlockState state = layers.get(index);
            if (state == null || state.isAir()) {
                continue;
            }
            pos.set(0, WorldCompat.minBuildHeight(level) + index, 0);
            if (state.getFluidState().isEmpty() && !visibleSolid(state, level, pos, allBlocks)) {
                continue;
            }
            MapColor color = state.getMapColor(level, pos);
            if (color != MapColor.NONE) {
                return new BiomePalette.Entry(name, packBiomeColor(color.id), state.getFluidState().is(FluidTags.WATER));
            }
        }
        return new BiomePalette.Entry(name, (byte) 0, false);
    }

    static int profilePlatformHeight(DimensionType dimension, int minY, int maxY, int height, int seaLevel, boolean aquatic) {
        int ceilingMaxY = dimension.hasCeiling() ? Math.min(maxY, minY + dimension.logicalHeight()) : maxY;
        if (!aquatic && !dimension.hasCeiling()) {
            height = Math.max(height, seaLevel + 4);
        }
        int clamped = Math.min(ceilingMaxY - 1, Math.max(minY + 16, Math.min(ceilingMaxY - 32, height)));
        return aquatic ? Math.min(seaLevel - 4, clamped) : clamped;
    }

    static boolean hasVerticalDepth(double bottom, double top) {
        return bottom > top + 1e-3;
    }

    private static ClimateTerrain inferNoiseTerrain(ServerLevel level, NoiseBasedChunkGenerator generator,
            Holder<Biome> holder, Map<TerrainPoint, TerrainProbe> probes) {
        int seaLevel = generator.getSeaLevel();
        if (level.dimensionType().hasCeiling()) {
            return new ClimateTerrain(seaLevel + 15, false, true);
        }
        NoiseGeneratorSettings settings = BiomeCompat.generatorSettings(generator);
        int minY = WorldCompat.minBuildHeight(level);
        int maxY = WorldCompat.maxBuildHeight(level) - 1;
        boolean water = settings.defaultFluid().getFluidState().is(FluidTags.WATER);
        if (generator.getBiomeSource() instanceof MultiNoiseBiomeSource multiNoise) {
            Climate.ParameterList<Holder<Biome>> parameters = ((MultiNoiseBiomeSourceAccessor) multiNoise).cartography$parameters();
            //? if <1.19 {
            /*ClimateTerrain simulated = inferClimateTerrain(generator.router(), parameters, holder, seaLevel, minY, maxY, probes);
            *///?} else if >=26.3 {
            /*ClimateTerrain simulated = inferClimateTerrain(
                    settings.noiseRouter(), level.getChunkSource().randomState(), parameters, holder, seaLevel, minY, maxY, probes);
            *///?} else {
            ClimateTerrain simulated = inferClimateTerrain(
                    level.getChunkSource().randomState().router(), parameters, holder, seaLevel, minY, maxY, probes);
            //?}
            if (simulated != null) {
                return new ClimateTerrain(simulated.surfaceY(), water && simulated.aquatic(), simulated.surfaceBiome());
            }
        }
        boolean aquatic = water && isAquaticTag(holder);
        return new ClimateTerrain(seaLevel + (aquatic ? -15 : 15), aquatic, true);
    }

    @FunctionalInterface
    private interface ClimateDepth {
        ColumnDepth at(double continents, double erosion, double ridges);
    }

    @FunctionalInterface
    private interface ColumnDepth {
        double at(int y);
    }

    record TerrainPoint(double continents, double erosion, double ridges) {}

    record TerrainProbe(int surfaceY, boolean underwater) {}

    private static final int SUBMERGED_DEPTH_BLOCKS = 3;

    static @Nullable ClimateTerrain inferClimateTerrain(
            NoiseRouter router,
            //? if >=26.3
            /*RandomState randomState,*/
            Climate.ParameterList<Holder<Biome>> parameters,
            Holder<Biome> holder,
            int seaLevel, int minY, int maxY, Map<TerrainPoint, TerrainProbe> probes) {
        DensityFunction[] targets = {router.continents(), router.erosion(), router.ridges()};
        DensityFunction[] normalizedTargets = new DensityFunction[targets.length];
        for (int index = 0; index < targets.length; index++) {
            normalizedTargets[index] = normalizeClimate(targets[index]);
        }
        ClimateDepth evaluator = (c, e, r) -> {
            DensityFunction rewritten = substituteClimate(router.depth(), targets, normalizedTargets, c, e, r);
            if (rewritten == null) {
                return null;
            }
            //? if >=26.3 {
            /*return y -> randomState.sampleBlockValueUncached(rewritten, 0, y, 0);
            *///?} else {
            return y -> rewritten.compute(new DensityFunction.SinglePointContext(0, y, 0));
            //?}
        };
        ColumnDepth probe = evaluator.at(0, 0, 0);
        if (probe == null || !hasVerticalDepth(probe.at(minY), probe.at(maxY))) {
            return null;
        }
        return inferClimateTerrain(parameters, holder, seaLevel, minY, maxY, probes, evaluator);
    }

    private static @Nullable DensityFunction substituteClimate(DensityFunction root, DensityFunction[] targets,
            DensityFunction[] normalizedTargets, double c, double e, double r) {
        //? if >=26.3 {
        /*DoubleFunction<DensityFunction> constant = value -> DensityFunctions.constant((float) value);
        *///?} else {
        DoubleFunction<DensityFunction> constant = DensityFunctions::constant;
        //?}
        DensityFunction[] replacements = {constant.apply(c), constant.apply(e), constant.apply(r)};
        boolean[] matched = {false};
        BiFunction<DensityFunction, DensityFunction, DensityFunction> replace = (fn, normalized) -> {
            for (int index = 0; index < targets.length; index++) {
                //? if >=26.3 {
                /*boolean same = fn.equals(targets[index]) || normalized.equals(normalizedTargets[index]);
                *///?} else {
                boolean same = normalized == normalizedTargets[index] || normalized.equals(normalizedTargets[index]);
                //?}
                if (same) {
                    matched[0] = true;
                    return replacements[index];
                }
            }
            return null;
        };
        //? if >=26.3 {
        /*var rule = new DfRewriteRule() {
            @Override
            public DensityFunction rewrite(DensityFunction fn) {
                DensityFunction normalized = normalizeClimate(fn);
                DensityFunction replacement = replace.apply(fn, normalized);
                return replacement != null ? replacement : normalized.rewriteChildren(this);
            }
        };
        DensityFunction rewritten = rule.rewrite(root);
        *///?} else {
        DensityFunction rewritten = root.mapAll(fn -> {
            DensityFunction replacement = replace.apply(fn, normalizeClimate(fn));
            return replacement != null ? replacement : fn;
        });
        //?}
        return matched[0] ? rewritten : null;
    }

    private static DensityFunction normalizeClimate(DensityFunction fn) {
        DensityFunction current = fn;
        //? if >=26.3 {
        /*while (true) {
            DensityFunction next = DfRewriteRule.INLINE_REFERENCE.rewrite(current);
            if (next == current) {
                break;
            }
            current = next;
        }
        *///?} else if >=1.19 {
        while (current instanceof DensityFunctions.HolderHolder holder) {
            current = holder.function().value();
        }
        //?}
        return current;
    }

    private static @Nullable ClimateTerrain inferClimateTerrain(
            Climate.ParameterList<Holder<Biome>> parameters,
            Holder<Biome> holder,
            int seaLevel, int minY, int maxY,
            Map<TerrainPoint, TerrainProbe> probes, ClimateDepth evaluator) {
        boolean matchedBiome = false;
        double[] surfaceWeights = new double[maxY - minY + 1];
        double waterWeight = 0.0;
        double totalWeight = 0.0;
        var targetKey = holder.unwrapKey();
        for (var entry : parameters.values()) {
            Holder<Biome> candidate = entry.getSecond();
            if (!candidate.equals(holder) && (targetKey.isEmpty() || !candidate.unwrapKey().equals(targetKey))) continue;
            matchedBiome = true;
            Climate.ParameterPoint point = entry.getFirst();
            if (point.depth().min() > 0L || point.depth().max() < 0L) continue;
            double cMin = Climate.unquantizeCoord(point.continentalness().min());
            double cMax = Climate.unquantizeCoord(point.continentalness().max());
            double eMin = Climate.unquantizeCoord(point.erosion().min());
            double eMax = Climate.unquantizeCoord(point.erosion().max());
            double rMin = Climate.unquantizeCoord(point.weirdness().min());
            double rMax = Climate.unquantizeCoord(point.weirdness().max());
            double weight = Math.max(1e-4, cMax - cMin) * Math.max(1e-4, eMax - eMin) * Math.max(1e-4, rMax - rMin);
            double cMid = 0.5 * (cMin + cMax);
            double eMid = 0.5 * (eMin + eMax);
            // Sample away from zero to avoid overrepresenting narrow valleys.
            double[] ridgesSamples = rMax > rMin
                    ? new double[] {rMin + 0.25 * (rMax - rMin), 0.5 * (rMin + rMax), rMin + 0.75 * (rMax - rMin)}
                    : new double[] {rMin};
            double sampleWeight = weight / ridgesSamples.length;
            for (double rSample : ridgesSamples) {
                var pointKey = new TerrainPoint(cMid, eMid, rSample);
                var probe = probes.get(pointKey);
                if (probe == null) {
                    ColumnDepth depth = evaluator.at(cMid, eMid, rSample);
                    probe = new TerrainProbe(findSurfaceY(depth, minY, maxY),
                            depth.at(seaLevel - SUBMERGED_DEPTH_BLOCKS) < 0.0);
                    probes.put(pointKey, probe);
                }
                surfaceWeights[probe.surfaceY() - minY] += sampleWeight;
                if (probe.underwater()) waterWeight += sampleWeight;
                totalWeight += sampleWeight;
            }
        }
        if (!matchedBiome) return null;
        if (totalWeight == 0.0) return new ClimateTerrain(seaLevel + 15, false, false);
        boolean aquatic = waterWeight * 2.0 > totalWeight;
        double cumulative = 0.0;
        for (int index = 0; index < surfaceWeights.length; index++) {
            cumulative += surfaceWeights[index];
            if (cumulative * 2.0 >= totalWeight) {
                return new ClimateTerrain(minY + index, aquatic, true);
            }
        }
        return new ClimateTerrain(maxY, aquatic, true);
    }

    private static int findSurfaceY(ColumnDepth depth, int minY, int maxY) {
        while (minY < maxY) {
            int middle = minY + (maxY - minY + 1) / 2;
            if (depth.at(middle) < 0.0) {
                maxY = middle - 1;
            } else {
                minY = middle;
            }
        }
        return minY;
    }

    private static ProtoChunk createTerrainCanvas(ServerLevel level, NoiseBasedChunkGenerator noiseGen,
            ChunkPos chunkPos, Holder<Biome> biome, int platformHeight, int seaLevel, boolean isAquatic) {
        ProtoChunk chunk = BiomeCompat.createProtoChunk(level, chunkPos);
        //? if >=26.4 {
        /*fillTerrainCanvas(chunk, biome, platformHeight, isAquatic, BiomeCompat.generatorSettings(noiseGen),
                level.getChunkSource().randomState());
        *///?} else {
        BlockState defaultBlock = BiomeCompat.generatorSettings(noiseGen).defaultBlock();
        BlockState defaultFluid = BiomeCompat.generatorSettings(noiseGen).defaultFluid();
        LevelChunkSection[] sections = chunk.getSections();
        int minY = WorldCompat.minBuildHeight(chunk);
        int topY = isAquatic ? seaLevel : platformHeight;
        for (int index = 0; index < sections.length; index++) {
            int bottom = minY + index * 16;
            if (bottom > topY) {
                break;
            }
            if (bottom + 15 <= platformHeight || (isAquatic && bottom > platformHeight && bottom + 15 <= topY)) {
                BlockState fill = bottom <= platformHeight ? defaultBlock : defaultFluid;
                //? if >=26.1 {
                /*var states = new PalettedContainer<>(fill, level.palettedContainerFactory().blockStatesStrategy());
                *///?} else {
                var states = new PalettedContainer<>(Block.BLOCK_STATE_REGISTRY, fill, PalettedContainer.Strategy.SECTION_STATES);
                //?}
                //? if <1.19.3 {
                /*sections[index] = new LevelChunkSection(bottom >> 4, states, sections[index].getBiomes());
                *///?} else {
                sections[index] = new LevelChunkSection(states, sections[index].getBiomes());
                //?}
                continue;
            }
            LevelChunkSection section = sections[index];
            for (int y = bottom; y < bottom + 16 && y <= topY; y++) {
                BlockState fill = y <= platformHeight ? defaultBlock : defaultFluid;
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        section.setBlockState(x, y & 15, z, fill, false);
                    }
                }
            }
        }

        applySurfaceRules(level, noiseGen, chunk, biome, seaLevel);
        //?}
        return chunk;
    }

    //? if >=26.4 {
    /*// Material rules now choose every solid block while filling the chunk.
    static void fillTerrainCanvas(ProtoChunk chunk, Holder<Biome> biome, int platformHeight, boolean isAquatic,
            NoiseGeneratorSettings settings, RandomState randomState) {
        ChunkPos chunkPos = chunk.getPos();
        chunk.fillBiomes((x, y, z) -> biome);
        chunk.setPersistedStatus(ChunkStatus.BIOMES);
        var volume = new DensityVolume(16, chunk.getHeight(), 16, chunkPos.getMinBlockX(), chunk.getMinY(), chunkPos.getMinBlockZ());
        var platform = DensityFunctions.yClampedGradient(platformHeight, platformHeight + 1, 1f, -1f);
        var fluid = new Aquifer.FluidStatus(isAquatic ? settings.seaLevel() + 1 : platformHeight, settings.defaultFluid());
        try (var noise = new NoiseChunk(randomState, volume, ContextMap.EMPTY, platform, null, (x, y, z) -> fluid)) {
            var terrain = new ChunkTerrainBuilder(randomState, noise.cachingSamplers(), noise.volumeWithBlocks(),
                    settings.materialRule().value(), chunk, Set.of(biome));
            terrain.fillChunk(chunk, noise, null);
        }
    }
    *///?} else {
    private static void applySurfaceRules(ServerLevel level, NoiseBasedChunkGenerator generator, ProtoChunk chunk,
            Holder<Biome> biome, int seaLevel) {
        var settings = BiomeCompat.generatorSettings(generator);
        BiomeManager biomeManager = new BiomeManager((x, y, z) -> biome, level.getSeed());
        //? if <1.19 {
        /*SurfaceSystem surfaceSystem = new SurfaceSystem(level.registryAccess().registryOrThrow(net.minecraft.core.Registry.NOISE_REGISTRY),
                settings.defaultBlock(), seaLevel, level.getSeed(), settings.getRandomSource());
        NoiseChunk noiseChunk = chunk.getOrCreateNoiseChunk(generator.router(),
                () -> NO_STRUCTURES, settings, (x, y, z) -> new Aquifer.FluidStatus(seaLevel, settings.defaultFluid()), Blender.empty());
        surfaceSystem.buildSurface(biomeManager,
                BiomeCompat.registry(level), settings.useLegacyRandomSource(), new WorldGenerationContext(generator, level),
                chunk, noiseChunk, settings.surfaceRule());
        *///?} else {
        RandomState randomState = level.getChunkSource().randomState();
        //? if >=26.3 {
        /*var surfaceSystem = new net.minecraft.world.level.levelgen.material.MaterialSystem(randomState,
                settings.defaultBlock(), seaLevel, randomState.surfaceSystem().preliminarySurfaceFunction(),
                randomState.getOrCreateRandomFactory(RegistryCompat.getLocation("surface")));
        var volume = new DensityVolume(
                16, chunk.getHeight(), 16, chunk.getPos().getMinBlockX(), WorldCompat.minBuildHeight(chunk), chunk.getPos().getMinBlockZ());
        try (var noiseChunk = new NoiseChunk(randomState, Beardifier.EMPTY, settings,
                (x, y, z) -> new Aquifer.FluidStatus(seaLevel, settings.defaultFluid()), Blender.empty(), volume)) {
            surfaceSystem.buildSurface(randomState, biomeManager,
                    new WorldGenerationContext(generator, level), chunk, noiseChunk,
                    settings.materialRule().value(), Set.of(biome));
        }
        *///?} else {
        SurfaceSystem surfaceSystem = new SurfaceSystem(randomState, settings.defaultBlock(), seaLevel,
                randomState.getOrCreateRandomFactory(RegistryCompat.getLocation("surface")));
        NoiseChunk noiseChunk = chunk.getOrCreateNoiseChunk(c -> NoiseChunk.forChunk(c, randomState,
                NO_STRUCTURES, settings, (x, y, z) -> new Aquifer.FluidStatus(seaLevel, settings.defaultFluid()), Blender.empty()));
        //? if >=26.2 {
        /*surfaceSystem.buildSurface(randomState, biomeManager,
                false, new WorldGenerationContext(generator, level), chunk, noiseChunk,
                settings.surfaceRule(), Set.of(biome));
        *///?} else {
        surfaceSystem.buildSurface(randomState, biomeManager,
                BiomeCompat.registry(level), false, new WorldGenerationContext(generator, level),
                chunk, noiseChunk, settings.surfaceRule());
        //?}
        //?}
        //?}
    }
    //?}

    private static void simulateVegetation(GhostGenLevel canvas, ChunkGenerator generator, Holder<Biome> biomeHolder) {
        //? if <1.19 {
        /*Random random = new Random(canvas.getSeed());
        *///?} else {
        RandomSource random = RandomSource.create(canvas.getSeed());
        //?}
        List<HolderSet<PlacedFeature>> featureSteps = biomeHolder.value().getGenerationSettings().features();
        int stepIndex = GenerationStep.Decoration.VEGETAL_DECORATION.ordinal();

        if (stepIndex < featureSteps.size()) {
            for (Holder<PlacedFeature> featureHolder : featureSteps.get(stepIndex)) {
                try {
                    PlacedFeature feature = featureHolder.value();
                    List<PlacementModifier> safeModifiers = feature.placement().stream().filter(m -> !(m instanceof BiomeFilter)).toList();
                    PlacedFeature safeFeature = new PlacedFeature(feature.feature(), safeModifiers);

                    for (int nx = 0; nx < SWATCH_CHUNKS; nx++) {
                        for (int nz = 0; nz < SWATCH_CHUNKS; nz++) {
                            BlockPos origin = new BlockPos(nx * NOISE_ORIGIN_STRIDE, 0, nz * NOISE_ORIGIN_STRIDE);
                            safeFeature.place(canvas, generator, random, origin);
                        }
                    }
                } catch (Exception e) {
                    Cartography.LOGGER.debug("Vegetation profiling failed for biome {} and feature {}",
                            biomeHolder.unwrapKey().map(RegistryCompat::keyLocation),
                            featureHolder.unwrapKey().map(RegistryCompat::keyLocation), e);
                }
            }
        }
    }

    private static void simulateWeathering(ProtoChunk chunk, Holder<Biome> biomeHolder, int seaLevel) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        Biome biome = biomeHolder.value();
        int maxY = WorldCompat.maxBuildHeight(chunk) - 1;
        int startX = chunk.getPos().getMinBlockX();
        int startZ = chunk.getPos().getMinBlockZ();
        for (int x = startX; x < startX + 16; x++) {
            for (int z = startZ; z < startZ + 16; z++) {
                int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x & 15, z & 15);
                pos.set(x, y, z);

                BlockState top = chunk.getBlockState(pos);

                if (BiomeCompat.coldEnoughToSnow(biome, pos, seaLevel)) {
                    if (top.getFluidState().is(Fluids.WATER)) {
                        BiomeCompat.setBlockState(chunk, pos, Blocks.ICE.defaultBlockState());
                    } else if (Block.isFaceFull(top.getCollisionShape(chunk, pos), Direction.UP) || top.is(BlockTags.LEAVES)) {
                        if (y < maxY) {
                            BiomeCompat.setBlockState(chunk, pos.above(), Blocks.SNOW.defaultBlockState());
                        }
                    }
                }
            }
        }
    }

    private static boolean visibleSolid(BlockState state, BlockGetter world, BlockPos pos, boolean allBlocks) {
        return allBlocks || state.is(Blocks.SNOW) || !state.getCollisionShape(world, pos).isEmpty();
    }

    private record SurfaceColumn(int color, int y, boolean fluid, boolean water) {}

    private static SurfaceColumn columnColor(ChunkAccess chunk, int x, int z, BlockPos.MutableBlockPos pos,
            boolean allBlocks) {
        int topY = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x & 15, z & 15);
        int minY = WorldCompat.minBuildHeight(chunk);
        for (int y = topY; y >= minY; y--) {
            pos.set(x, y, z);
            BlockState state = chunk.getBlockState(pos);
            if (state.isAir()) {
                continue;
            }
            FluidState fluid = state.getFluidState();
            boolean hasFluid = !fluid.isEmpty();
            if (!hasFluid && !visibleSolid(state, chunk, pos, allBlocks)) continue;
            BlockState visible = hasFluid && !allBlocks ? fluid.createLegacyBlock() : state;
            int color = visible.getMapColor(chunk, pos).id;
            if (color != MapColor.NONE.id) {
                return new SurfaceColumn(color, y, hasFluid, hasFluid && fluid.is(FluidTags.WATER));
            }
        }
        return new SurfaceColumn(MapColor.NONE.id, minY, false, false);
    }

    private static BiomePalette.Entry captureSwatch(GhostGenLevel canvas, ResourceLocation name, boolean aquatic,
            boolean allBlocks) {
        int edge = BiomePalette.SWATCH_EDGE;
        SurfaceColumn[] columns = new SurfaceColumn[BiomePalette.SWATCH_PIXELS];
        int[] frequency = new int[64];
        visitSurfaceColumns(canvas, allBlocks, (index, column) -> {
            columns[index] = column;
            if (column.color() != MapColor.NONE.id) {
                frequency[column.color()]++;
            }
        });

        int mode = MapColor.NONE.id;
        for (int color = 1; color < frequency.length; color++) {
            if (frequency[color] > frequency[mode]) {
                mode = color;
            }
        }
        byte fallback = packBiomeColor(mode);
        byte[] swatch = new byte[columns.length];
        boolean varied = false;
        for (int z = 0; z < edge; z++) {
            int north = ((z - 1) & (edge - 1)) * edge;
            for (int x = 0; x < edge; x++) {
                int index = z * edge + x;
                SurfaceColumn column = columns[index];
                if (column.color() == MapColor.NONE.id) {
                    continue;
                }
                int shade = column.fluid() ? 0 : Integer.compare(column.y(), columns[north + x].y()) + 1;
                byte packed = (byte) (column.color() * 4 + shade);
                swatch[index] = packed;
                varied |= packed != fallback;
            }
        }
        return varied ? new BiomePalette.Entry(name, fallback, aquatic, swatch) : new BiomePalette.Entry(name, fallback, aquatic);
    }

    private static boolean isSurfaceMostlyWater(GhostGenLevel canvas) {
        int[] waterColumns = {0};
        visitSurfaceColumns(canvas, false, (index, column) -> {
            if (column.water()) {
                waterColumns[0]++;
            }
        });
        return waterColumns[0] > BiomePalette.SWATCH_PIXELS / 2;
    }

    @FunctionalInterface
    private interface SurfaceColumnVisitor {
        void accept(int index, SurfaceColumn column);
    }

    private static void visitSurfaceColumns(GhostGenLevel canvas, boolean allBlocks, SurfaceColumnVisitor visitor) {
        int edge = BiomePalette.SWATCH_EDGE;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int z = 0; z < edge; z++) {
            for (int x = 0; x < edge; x++) {
                visitor.accept(z * edge + x, columnColor(canvas.chunkAt(x, z), x, z, pos, allBlocks));
            }
        }
    }

    private static ServerLevel getLevelForBiome(MinecraftServer server, Holder<Biome> holder) {
        for (ServerLevel level : server.getAllLevels()) {
            if (level.getChunkSource().getGenerator().getBiomeSource().possibleBiomes().contains(holder)) {
                return level;
            }
        }
        return server.overworld();
    }

    private record GhostGenLevel(ProtoChunk[] chunks, ServerLevel serverLevel, Holder<Biome> fixedBiome) implements WorldGenLevel {
        private ProtoChunk chunkAt(int x, int z) {
            return chunks[((z & SWATCH_MASK) >> 4) * SWATCH_CHUNKS + ((x & SWATCH_MASK) >> 4)];
        }

        private static BlockPos localPos(BlockPos pos) {
            return new BlockPos(pos.getX() & SWATCH_MASK, pos.getY(), pos.getZ() & SWATCH_MASK);
        }

        @Override
        public boolean setBlock(BlockPos pos, BlockState state, int flags, int recursionLeft) {
            BiomeCompat.setBlockState(chunkAt(pos.getX(), pos.getZ()), localPos(pos), state);
            return true;
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            return chunkAt(pos.getX(), pos.getZ()).getBlockState(localPos(pos));
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return getBlockState(pos).getFluidState();
        }

        @Override public boolean isStateAtPosition(BlockPos pos, Predicate<BlockState> p) { return p.test(getBlockState(pos)); }
        @Override public boolean isFluidAtPosition(BlockPos pos, Predicate<FluidState> p) { return p.test(getFluidState(pos)); }

        @Override
        public int getHeight(Heightmap.Types types, int x, int z) {
            return chunkAt(x, z).getHeight(types, x & 15, z & 15) + 1;
        }

        @Override public Holder<Biome> getBiome(BlockPos pos) { return fixedBiome; }
        //? if >=26.4 {
        /*@Override public Holder<Biome> getBiome(int x, int y, int z) { return fixedBiome; }
        @Override public Holder<Biome> getUncachedBiome(int x, int y, int z) { return fixedBiome; }
        *///?} else {
        @Override public Holder<Biome> getUncachedNoiseBiome(int i, int j, int k) { return fixedBiome; }
        //?}
        @Override public @Nullable BlockEntity getBlockEntity(BlockPos pos) { return null; }
        @Override public boolean isClientSide() { return false; }
        @Override public int getSeaLevel() { return serverLevel.getSeaLevel(); }
        @Override public long nextSubTickCount() { return serverLevel.nextSubTickCount(); }
        @Override public long getSeed() { return serverLevel.getSeed(); }
        @Override public ServerLevel getLevel() { return serverLevel; }
        @Override public RegistryAccess registryAccess() { return serverLevel.registryAccess(); }
        //? if >=26.1
        /*@Override public EnvironmentAttributeSystem environmentAttributes() { return serverLevel.environmentAttributes(); }*/
        @Override public LevelData getLevelData() { return serverLevel.getLevelData(); }
        @Override public DifficultyInstance getCurrentDifficultyAt(BlockPos pos) { return null; }
        @Override public @Nullable MinecraftServer getServer() { return serverLevel.getServer(); }
        @Override public int getSkyDarken() { return 0; }
        //? if <26.4
        @Override public BiomeManager getBiomeManager() { return null; }
        //? if >=26.1 {
        /*@Override public int getMinY() { return serverLevel.getMinY(); }
        *///?} else {
        @Override public int getMinBuildHeight() { return serverLevel.getMinBuildHeight(); }
        //?}
        @Override public int getHeight() { return serverLevel.getHeight(); }
        //? if <26.1
        @Override public int getMaxBuildHeight() { return serverLevel.getMaxBuildHeight(); }
        @Override public boolean removeBlock(BlockPos pos, boolean mov) { return setBlock(pos, Blocks.AIR.defaultBlockState(), 3); }
        @Override public boolean destroyBlock(BlockPos pos, boolean drop, @Nullable Entity e, int rec) { return setBlock(pos, Blocks.AIR.defaultBlockState(), 3); }
        @Override public boolean addFreshEntity(Entity entity) { return false; }
        @Override public ChunkSource getChunkSource() { return serverLevel.getChunkSource(); }
        //? if <1.19 {
        /*@Override public Random getRandom() { return serverLevel.getRandom(); }
        *///?} else {
        @Override public RandomSource getRandom() { return serverLevel.getRandom(); }
        //?}
        @Override public List<Entity> getEntities(@Nullable Entity e, AABB a, Predicate<? super Entity> p) { return Collections.emptyList(); }
        @Override public <T extends Entity> List<T> getEntities(EntityTypeTest<Entity, T> t, AABB a, Predicate<? super T> p) { return Collections.emptyList(); }
        @Override public List<? extends Player> players() { return List.of(); }
        //? if >=26.1 {
        /*@Override public void levelEvent(@Nullable Entity e, int t, BlockPos pos, int d) {}
        *///?} else {
        @Override public void levelEvent(@Nullable Player p, int t, BlockPos pos, int d) {}
        //?}
        //? if >1.20.1 {
        @Override public void gameEvent(Holder<GameEvent> g, Vec3 v, GameEvent.Context c) {}
        @Override public void gameEvent(@Nullable Entity e, Holder<GameEvent> g, BlockPos p) {}
        //?} else {
        /*//? if >=1.19
        @Override public void gameEvent(GameEvent g, Vec3 v, GameEvent.Context c) {}
        @Override public void gameEvent(@Nullable Entity e, GameEvent g, BlockPos p) {}
        *///?}
        //? if >=26.1 {
        /*@Override public void playSound(@Nullable Entity e, BlockPos pos, SoundEvent s, SoundSource c, float v, float pt) {}
        *///?} else {
        @Override public void playSound(@Nullable Player p, BlockPos pos, SoundEvent s, SoundSource c, float v, float pt) {}
        //?}
        @Override public void addParticle(ParticleOptions p, double d, double e, double f, double g, double h, double i) {}
        //? if <26.1
        @Override public float getShade(Direction d, boolean b) { return 1.0f; }
        @Override public LevelLightEngine getLightEngine() { return serverLevel.getLightEngine(); }
        @Override public WorldBorder getWorldBorder() { return serverLevel.getWorldBorder(); }
        @Override public DimensionType dimensionType() { return serverLevel.dimensionType(); }
        @Override public void scheduleTick(BlockPos p, Block b, int d) {}
        @Override public void scheduleTick(BlockPos p, Fluid f, int d) {}
        @Override public LevelTickAccess<Block> getBlockTicks() { return serverLevel.getBlockTicks(); }
        @Override public LevelTickAccess<Fluid> getFluidTicks() { return serverLevel.getFluidTicks(); }
        @Override public ChunkAccess getChunk(int x, int z, ChunkStatus s, boolean r) { return getChunk(x, z); }

        @Override
        public ChunkAccess getChunk(int x, int z) {
            return chunkAt(x << 4, z << 4);
        }

        //? if >=1.19.3
        @Override public FeatureFlagSet enabledFeatures() { return serverLevel.enabledFeatures(); }
    }
}
