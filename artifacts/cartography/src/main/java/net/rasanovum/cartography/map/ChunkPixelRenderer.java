package net.rasanovum.cartography.map;

import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;
import net.rasanovum.rosetta.util.WorldCompat;

public class ChunkPixelRenderer {

    public static final int SURFACE_SCAN_DEPTH = 8;
    private static final MapColor.Brightness[] RELIEF_BRIGHTNESS = {
        MapColor.Brightness.LOWEST, MapColor.Brightness.LOW, MapColor.Brightness.NORMAL, MapColor.Brightness.HIGH
    };

    @FunctionalInterface
    public interface BlockProvider {
        BlockState get(int x, int y, int z);

        /** Return true only if one sample classifies the whole section as air or non-air. */
        default boolean canSkipSection(int sectionY) {
            return false;
        }
    }

    @FunctionalInterface
    public interface LightProvider {
        LightProvider NONE = (x, y, z) -> 0;

        int get(int x, int y, int z);
    }

    @FunctionalInterface
    interface ColorResolver {
        MapColor get(BlockState state, BlockPos.MutableBlockPos pos);
    }

    record RasterContext(int minY, boolean hasCeiling, int logicalHeight, boolean useWaterColor) {
        static RasterContext of(ServerLevel level) {
            var dimension = level.dimensionType();
            return new RasterContext(WorldCompat.minBuildHeight(level), dimension.hasCeiling(),
                    dimension.logicalHeight(), level.dimension() == ServerLevel.OVERWORLD && !dimension.hasCeiling());
        }
    }

    private static final ThreadLocal<byte[]> WORLD_PIXEL_SCRATCH = ThreadLocal.withInitial(() -> new byte[TerrainSampleCodec.CHUNK_BYTES]);
    private static final ThreadLocal<BlockPos.MutableBlockPos> MUTABLE_POS =
            ThreadLocal.withInitial(BlockPos.MutableBlockPos::new);

    public static byte[] renderWorldChunk(ServerLevel level, LevelChunk chunk, Heightmap.Types surfaceType) {
        ChunkPos pos = chunk.getPos();
        LevelChunkSection[] sections = chunk.getSections();
        int minSectionY = WorldCompat.minBuildHeight(chunk) >> 4;
        var dimension = level.dimensionType();
        byte[] uniformSections = dimension.hasCeiling() ? new byte[sections.length] : null;
        BlockProvider provider = new BlockProvider() {
            private LevelChunkSection section(int sectionY) {
                int index = sectionY - minSectionY;
                return index >= 0 && index < sections.length ? sections[index] : null;
            }

            @Override
            public BlockState get(int x, int y, int z) {
                LevelChunkSection section = section(y >> 4);
                return section == null || section.hasOnlyAir() ? null : section.getBlockState(x, y & 15, z);
            }

            @Override
            public boolean canSkipSection(int sectionY) {
                LevelChunkSection section = section(sectionY);
                if (section == null || section.hasOnlyAir()) return true;
                int index = sectionY - minSectionY;
                if (uniformSections[index] == 0) {
                    uniformSections[index] = (byte) (section.maybeHas(BlockState::isAir) ? 1 : 2);
                }
                return uniformSections[index] == 2;
            }
        };

        var blockLight = level.getLightEngine().getLayerListener(LightLayer.BLOCK);
        BlockPos.MutableBlockPos lightPos = new BlockPos.MutableBlockPos();
        int minX = pos.getMinBlockX();
        int minZ = pos.getMinBlockZ();
        int minY = WorldCompat.minBuildHeight(level);
        int maxY = WorldCompat.maxBuildHeight(level);
        LightProvider lightProvider = (x, y, z) -> y < minY || y >= maxY
                ? 0 : blockLight.getLightValue(lightPos.set(minX + x, y, minZ + z));

        if (dimension.hasCeiling()) {
            var heights = CeilingColumnScanner.scan(provider, minY, maxY, dimension.logicalHeight());
            return renderFromProvider(level, pos, provider, heights.surface(), heights.fluid(), heights.floor(), lightProvider)
                    .clone();
        }

        int[] surfaceHeights = new int[256];
        int[] fluidHeights = new int[256];
        int[] floorHeights = new int[256];

        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                int idx = x + z * 16;
                surfaceHeights[idx] = chunk.getHeight(surfaceType, x, z);
                fluidHeights[idx] = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
                floorHeights[idx] = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR, x, z);
            }
        }

        return renderFromProvider(level, pos, provider, surfaceHeights, fluidHeights, floorHeights, lightProvider).clone();
    }

    public static byte[] renderFromProvider(
            ServerLevel level,
            ChunkPos pos,
            BlockProvider provider,
            int[] surfaceHeights,
            int[] fluidHeights,
            int[] floorHeights,
            LightProvider lightProvider) {
        return renderFromProvider(RasterContext.of(level), pos, provider, surfaceHeights, fluidHeights,
                floorHeights, lightProvider, (state, blockPos) -> state.getMapColor(level, blockPos));
    }

    static byte[] renderFromProvider(RasterContext context, ChunkPos pos, BlockProvider provider,
            int[] surfaceHeights, int[] fluidHeights, int[] floorHeights, LightProvider lightProvider,
            ColorResolver colors) {
        byte[] pixels = WORLD_PIXEL_SCRATCH.get();
        Arrays.fill(pixels, TerrainSampleCodec.CHUNK_COLOR_BYTES, TerrainSampleCodec.CHUNK_BYTES, (byte) 0);
        int minY = context.minY();
        BlockPos.MutableBlockPos mutablePos = MUTABLE_POS.get();
        boolean hasCeiling = context.hasCeiling();
        int logicalHeight = Math.max(1, context.logicalHeight());
        boolean useWaterColor = context.useWaterColor();

        for (int i = 0; i < TerrainSampleCodec.CHUNK_COLOR_BYTES; i++) {
            int x = i % 16;
            int z = i / 16;
            int surfaceY = surfaceHeights[i];
            int oceanFloorY = (floorHeights != null) ? floorHeights[i] : surfaceY;
            int fluidY = (fluidHeights != null) ? fluidHeights[i] : surfaceY;
            int waterDepth = Math.max(0, fluidY - oceanFloorY);

            MapColor color = MapColor.NONE;
            MapColor.Brightness brightness = MapColor.Brightness.NORMAL;

            int light;
            if (surfaceY == CeilingColumnScanner.SOLID_WALL_Y) {
                BlockState wall = provider.get(x, fluidY, z);
                if (wall != null && !wall.isAir()) {
                    color = colors.get(wall, mutablePos.set(pos.getMinBlockX() + x, fluidY, pos.getMinBlockZ() + z));
                }
                brightness = MapColor.Brightness.LOWEST;
                light = 0;
            } else if (waterDepth > 0) {
                BlockState fluidState = provider.get(x, fluidY, z);
                if (useWaterColor || fluidState == null) {
                    color = MapColor.WATER;
                } else {
                    color = colors.get(fluidState, mutablePos.set(pos.getMinBlockX() + x, fluidY, pos.getMinBlockZ() + z));
                }
                light = sampleLight(lightProvider, fluidState, x, fluidY, z);

                double shade = Math.min(waterDepth / 8.0, 1.0) + ((x + z) & 1) * 0.15;
                if (shade < 0.3) brightness = MapColor.Brightness.HIGH;
                else if (shade > 0.7) brightness = MapColor.Brightness.LOW;
            } else {
                int resolvedY = surfaceY;
                BlockState resolvedState = null;
                int scanLimit = Math.max(surfaceY - SURFACE_SCAN_DEPTH, minY);
                for (int curY = surfaceY; curY >= scanLimit; curY--) {
                    BlockState state = provider.get(x, curY, z);
                    if (state == null || state.isAir()) continue;

                    color = colors.get(state, mutablePos.set(pos.getMinBlockX() + x, curY, pos.getMinBlockZ() + z));
                    if (color != MapColor.NONE) {
                        resolvedY = curY;
                        resolvedState = state;
                        break;
                    }
                }
                light = sampleLight(lightProvider, resolvedState, x, resolvedY, z);
                if (surfaceY > resolvedY) {
                    light = Math.max(light, lightProvider.get(x, surfaceY, z));
                }

                int northY = z > 0 ? surfaceHeights[i - 16] : CeilingColumnScanner.SOLID_WALL_Y;
                int slope = northY == CeilingColumnScanner.SOLID_WALL_Y ? 0 : Integer.compare(surfaceY, northY);
                int band = 2;
                if (hasCeiling) {
                    double heightRatio = (double) (surfaceY - minY) / logicalHeight;
                    if (heightRatio < 0.35) band = 1;
                    else if (heightRatio >= 0.65) band = 3;
                }
                brightness = RELIEF_BRIGHTNESS[Math.max(1, Math.min(3, band + slope))];
            }

            pixels[i] = (color == MapColor.NONE ? MapColor.STONE : color).getPackedId(brightness);
            TerrainSampleCodec.setNibble(pixels, TerrainSampleCodec.CHUNK_COLOR_BYTES, i, Math.max(0, Math.min(15, light)));
        }

        return pixels;
    }

    private static int sampleLight(LightProvider provider, BlockState state, int x, int y, int z) {
        int emission = state != null ? state.getLightEmission() : 0;
        return Math.max(emission, Math.max(provider.get(x, y, z), provider.get(x, y + 1, z)));
    }

}
