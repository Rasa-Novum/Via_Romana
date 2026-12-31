package net.rasanovum.cartography.map;

import java.util.Arrays;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.lighting.LightEngine;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.MapColor.Brightness;

public final class CeilingColumnTest {
    private static final int MIN_Y = -32;
    private static final int MAX_Y = 80;
    private static final int LOGICAL_HEIGHT = 78;
    private static final MapColor LAVA_COLOR = new MapColor(3);
    private static final MapColor WALL_COLOR = new MapColor(4);
    private static final BlockState AIR = new BlockState(true, false, false, MapColor.NONE);
    private static final BlockState ROCK = new BlockState(false, true, false, MapColor.STONE);
    private static final BlockState WALL = new BlockState(false, true, false, WALL_COLOR);
    private static final BlockState LAVA = new BlockState(false, false, true, LAVA_COLOR);
    private static final BlockState PLANT = new BlockState(false, false, false, MapColor.NONE);

    public static void main(String[] args) {
        var heights = CeilingColumnScanner.scan(CeilingColumnTest::block, MIN_Y, MAX_Y, LOGICAL_HEIGHT);
        assert heights.surface()[0] == CeilingColumnScanner.SOLID_WALL_Y;
        assert heights.fluid()[0] == 6 && heights.floor()[0] == 6 : "Wrong interior wall sample";
        assert heights.surface()[16] == 9 : "Tiny roof pocket hid the lower cavern";
        assert heights.surface()[32] == 8 : "Incorrect second cavern floor";
        assert heights.surface()[1] == 42 : "Small-cavity fallback was lost";
        assert heights.surface()[2] == 11 && heights.fluid()[2] == 11 && heights.floor()[2] == 7
                : "Fluid probe stopped at air or a non-solid block";
        assert heights.fluid()[3] == 11 && heights.floor()[3] == 3 : "Deep fluid did not cap at eight blocks";
        assert heights.floor()[5] == MIN_Y : "Fluid probe went below build height";

        var engine = new LightEngine(pos -> pos.x == -28 && pos.y == 11 && pos.z == 48 ? 14 : 0);
        var level = new ServerLevel(MIN_Y, MAX_Y, new DimensionType(true, LOGICAL_HEIGHT), engine);
        var chunk = new LevelChunk(new ChunkPos(-2, 3), MIN_Y, sections());
        byte[] live = ChunkPixelRenderer.renderWorldChunk(level, chunk, Heightmap.Types.WORLD_SURFACE);
        byte[] scalar = ChunkPixelRenderer.renderFromProvider(level, chunk.getPos(), CeilingColumnTest::block,
                heights.surface(), heights.fluid(), heights.floor(), (x, y, z) -> x == 4 && y == 11 && z == 0 ? 14 : 0);
        assert light(live, 4) == 14 : "Live sampler did not translate local chunk coordinates";
        assert live.length == TerrainSampleCodec.CHUNK_BYTES && Arrays.equals(live, scalar) : "Live palette skipping changed the pixels";
        assert live[0] == WALL_COLOR.getPackedId(Brightness.LOWEST) : "Wall sampled the roof or used slope shading";
        assert live[16] == MapColor.STONE.getPackedId(Brightness.NORMAL) : "The north wall distorted the cavern slope";
        assert live[32] == MapColor.STONE.getPackedId(Brightness.LOW) : "Open cavern slope shading was lost";
        assert live[2] == LAVA_COLOR.getPackedId(Brightness.NORMAL) : "Shallow lava lost its color or brightness";
        assert live[3] == LAVA_COLOR.getPackedId(Brightness.LOW) : "Deep lava did not darken";
        assert live[4] == MapColor.STONE.getPackedId(Brightness.NORMAL) : "Transparent surface hid its colored backing";

        testBlockLight();
        testReliefShading();
        testSectionSkipping();
        assert CeilingColumnScanner.scan((x, y, z) -> { throw new AssertionError("Read outside build bounds"); },
                MIN_Y, MAX_Y, 0).surface()[0] == CeilingColumnScanner.SOLID_WALL_Y;
        var clamped = CeilingColumnScanner.scan((x, y, z) -> {
            assert y < 41 : "Scan exceeded the build top";
            return y == 40 ? ROCK : block(x, y, z);
        }, MIN_Y, 41, LOGICAL_HEIGHT);
        assert clamped.surface()[16] == 9;
        System.out.println("CeilingColumnTest passed: roof bounds, floors, fluids, wall pixels, relief shading and section skipping");
    }

    private static void testBlockLight() {
        var level = new ServerLevel(MIN_Y, MAX_Y, new DimensionType(false, LOGICAL_HEIGHT));
        int[] surfaces = new int[256];
        int[] fluids = new int[256];
        int[] floors = new int[256];
        Arrays.fill(surfaces, 16);
        Arrays.fill(fluids, 16);
        Arrays.fill(floors, 16);
        surfaces[0] = CeilingColumnScanner.SOLID_WALL_Y;
        floors[2] = floors[5] = 13;
        var lava = new BlockState(false, false, true, LAVA_COLOR, 15);
        var glowstone = new BlockState(false, true, false, MapColor.STONE, 12);
        var torch = new BlockState(false, false, false, MapColor.NONE, 14);
        ChunkPixelRenderer.BlockProvider blocks = (x, y, z) -> {
            if (z == 0 && x == 2 && y == 16) return lava;
            if (z == 0 && x == 3 && y > 14) return y == 16 ? torch : PLANT;
            if (z == 0 && x == 4) return glowstone;
            return ROCK;
        };
        ChunkPixelRenderer.LightProvider samples = (x, y, z) -> {
            if (z != 0) return 0;
            if (x == 0) throw new AssertionError("Solid wall queried block light");
            if (x == 1 && y == 17) return 9;
            if (x == 3 && y == 16) return 14;
            if (x == 5 && y == 16) return 7;
            if (x == 5 && y == 17) return 11;
            if (x == 6 && y == 16) return 18;
            return 0;
        };
        var pos = new ChunkPos(0, 0);
        byte[] lit = ChunkPixelRenderer.renderFromProvider(level, pos, blocks, surfaces, fluids, floors, samples);
        int[] expected = { 0, 9, 15, 14, 12, 11, 15 };
        for (int i = 0; i < expected.length; i++) {
            assert light(lit, i) == expected[i] : "Wrong block light for column " + i;
        }
        assert (lit[2] & 255) / 4 == MapColor.WATER.id() : "Overworld fluid color should retain the existing water shading";
        byte[] unlit = ChunkPixelRenderer.renderFromProvider(level, pos, (x, y, z) -> ROCK, surfaces, fluids, floors,
                ChunkPixelRenderer.LightProvider.NONE);
        for (int i = TerrainSampleCodec.CHUNK_COLOR_BYTES; i < unlit.length; i++) {
            assert unlit[i] == 0 : "Light from the previous render leaked into a new chunk";
        }
    }

    private static int light(byte[] chunk, int index) {
        return TerrainSampleCodec.getNibble(chunk, TerrainSampleCodec.CHUNK_COLOR_BYTES, index);
    }

    private static void testReliefShading() {
        int logicalHeight = 100;
        int[] surfaces = new int[256];
        int[] bandHeights = { 34, 35, 64, 65 };
        Brightness[][] ceiling = {
                { Brightness.LOW, Brightness.NORMAL, Brightness.LOW },
                { Brightness.NORMAL, Brightness.HIGH, Brightness.LOW },
                { Brightness.NORMAL, Brightness.HIGH, Brightness.LOW },
                { Brightness.HIGH, Brightness.HIGH, Brightness.NORMAL }
        };
        Brightness[] openSky = { Brightness.NORMAL, Brightness.HIGH, Brightness.LOW };
        int[] northOffsets = { 0, -1, 1 };
        Arrays.fill(surfaces, MIN_Y);
        for (int band = 0; band < bandHeights.length; band++) {
            for (int slope = 0; slope < openSky.length; slope++) {
                int x = band * openSky.length + slope;
                int y = MIN_Y + bandHeights[band];
                surfaces[x] = y + northOffsets[slope];
                surfaces[x + 16] = y;
            }
        }
        for (boolean hasCeiling : new boolean[]{ true, false }) {
            var level = new ServerLevel(MIN_Y, MAX_Y, new DimensionType(hasCeiling, logicalHeight));
            byte[] pixels = ChunkPixelRenderer.renderFromProvider(level, new ChunkPos(0, 0),
                    (x, y, z) -> ROCK, surfaces, null, null, ChunkPixelRenderer.LightProvider.NONE);
            for (int band = 0; band < bandHeights.length; band++) {
                for (int slope = 0; slope < openSky.length; slope++) {
                    Brightness expected = hasCeiling ? ceiling[band][slope] : openSky[slope];
                    int index = 16 + band * openSky.length + slope;
                    assert pixels[index] == MapColor.STONE.getPackedId(expected)
                            : "Wrong relief at height " + bandHeights[band] + ", slope " + slope + ", ceiling " + hasCeiling;
                }
            }
        }
    }

    private static BlockState block(int x, int y, int z) {
        if (y >= 46) return AIR;
        if (z == 0 && x == 0 && y == 6) return WALL;
        if (x <= 1 && (y == 43 || y == 44) && (z == 1 || x == 1)) return AIR;
        if (x == 0 && (z == 1 || z == 2) && y >= 11 - z && y <= 18) return AIR;
        if (z != 0) return ROCK;
        if (x >= 2 && x <= 4 && y >= 12 && y <= 18) return AIR;
        if (x == 2 && y == 10) return PLANT;
        if (x == 2 && (y == 8 || y == 9)) return AIR;
        if (x == 2 && y == 11 || x == 3 && y <= 11 || x == 5 && y <= -30) return LAVA;
        if (x == 4 && y == 11) return PLANT;
        if (x == 5 && y <= -27) return AIR;
        return ROCK;
    }

    private static LevelChunkSection[] sections() {
        var sections = new LevelChunkSection[(MAX_Y - MIN_Y) / 16];
        for (int s = 0; s < sections.length; s++) {
            BlockState[] states = new BlockState[4096];
            for (int i = 0; i < states.length; i++) {
                states[i] = block(i & 15, MIN_Y + s * 16 + (i >> 8), (i >> 4) & 15);
            }
            sections[s] = new LevelChunkSection(states);
        }
        return sections;
    }

    private static void testSectionSkipping() {
        int[] lookups = new int[1];
        var uniform = new ChunkPixelRenderer.BlockProvider() {
            public BlockState get(int x, int y, int z) {
                lookups[0]++;
                return y >= 0 && y < 16 ? null : ROCK;
            }

            public boolean canSkipSection(int sectionY) {
                return true;
            }
        };
        var fast = CeilingColumnScanner.scan(uniform, MIN_Y, MAX_Y, LOGICAL_HEIGHT);
        assert lookups[0] == 256 * 5 : "Uniform air or rock was read one block at a time";
        var scalar = CeilingColumnScanner.scan(uniform::get, MIN_Y, MAX_Y, LOGICAL_HEIGHT);
        assert Arrays.equals(fast.surface(), scalar.surface());
        assert Arrays.equals(fast.fluid(), scalar.fluid());
        assert Arrays.equals(fast.floor(), scalar.floor());
        assert fast.surface()[0] == -1 : "Did not carry the air gap across a section boundary";
    }
}
