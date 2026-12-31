package net.rasanovum.cartography.map;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.rasanovum.cartography.Cartography;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.rosetta.util.WorldCompat;

import java.nio.channels.FileChannel;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static net.rasanovum.cartography.map.ByteNbtCursor.*;

/** Workers decode detached chunks. Only the server thread may query the level for colours. */
public class AnvilChunkReader {

    private static final byte[] KEY_STATUS = ascii("status");
    private static final byte[] LEGACY_STATUS = ascii("Status");
    private static final byte[] KEY_X_POS = ascii("xPos");
    private static final byte[] KEY_Z_POS = ascii("zPos");
    private static final byte[] KEY_HEIGHTMAPS = ascii("Heightmaps");
    private static final byte[] KEY_SECTIONS = ascii("sections");
    private static final byte[] KEY_WORLD_SURFACE = ascii("WORLD_SURFACE");
    private static final byte[] KEY_MOTION_BLOCKING = ascii("MOTION_BLOCKING");
    private static final byte[] KEY_OCEAN_FLOOR = ascii("OCEAN_FLOOR");
    private static final byte[] KEY_Y = ascii("Y");
    private static final byte[] KEY_BLOCK_STATES = ascii("block_states");
    private static final byte[] KEY_BLOCK_LIGHT = ascii("BlockLight");
    private static final byte[] KEY_PALETTE = ascii("palette");
    private static final byte[] KEY_DATA = ascii("data");
    private static final byte[] KEY_ID = ascii("id");
    private static final byte[] LEGACY_NAME = ascii("Name");
    private static final byte[] KEY_PROPERTIES = ascii("properties");
    private static final byte[] LEGACY_PROPERTIES = ascii("Properties");
    private static final byte[] VAL_STATUS_MC_FULL = ascii("minecraft:full");
    private static final byte[] VAL_STATUS_FULL = ascii("full");
    private static final Map<String, BlockState> blockStateCache = new ConcurrentHashMap<>();

    public static void clearCache() {
        blockStateCache.clear();
    }

    public record Context(
            ResourceKey<Level> dimension, int minY, int worldHeight,
            boolean allBlocks, boolean hasCeiling, int logicalHeight) {}

    public static Context context(ServerLevel level, boolean allBlocks) {
        int minY = WorldCompat.minBuildHeight(level);
        var dimension = level.dimensionType();
        return new Context(level.dimension(),
                minY, WorldCompat.maxBuildHeight(level) - minY, allBlocks, dimension.hasCeiling(), dimension.logicalHeight());
    }

    record DiskRaster(ChunkPos pos, Function<ChunkPixelRenderer.ColorResolver, byte[]> capture, boolean deferred) {}

    // A modded colour lookup can need a live block entity, so defer the whole chunk.
    static final class NeedsWorld extends RuntimeException {
        NeedsWorld() {
            super(null, null, false, false);
        }
    }

    static final class DetachedColors implements ChunkPixelRenderer.ColorResolver {
        private final Map<Block, Boolean> vanillaBlocks = new IdentityHashMap<>();

        @Override
        public MapColor get(BlockState state, BlockPos.MutableBlockPos pos) {
            if (!vanillaBlocks.computeIfAbsent(state.getBlock(), block -> block.getClass().getName().startsWith("net.minecraft.")
                    && "minecraft".equals(BuiltInRegistries.BLOCK.getKey(block).getNamespace()))) {
                throw new NeedsWorld();
            }
            try {
                return state.getMapColor(EmptyBlockGetter.INSTANCE, pos);
            } catch (RuntimeException unsupported) {
                throw new NeedsWorld();
            }
        }
    }

    static List<DiskRaster> readBatchFromDisk(Context context, Path regionDir, List<ChunkPos> batch) throws IOException {
        if (batch.isEmpty()) return List.of();
        ChunkPos first = batch.get(0);
        Path path = regionDir.resolve(
                "r." + (WorldCompat.chunkX(first) >> 5) + "." + (WorldCompat.chunkZ(first) >> 5) + ".mca");
        if (!Files.exists(path) || Files.size(path) < 8192) return List.of();

        DiskRaster[] slots = new DiskRaster[batch.size()];
        AtomicInteger next = new AtomicInteger();
        try (FileChannel file = FileChannel.open(path)) {
            var region = new AnvilRegion(file);
            ServerMaps.runParallel(batch.size(), () -> {
                var colors = new DetachedColors();
                try (var decoder = region.new Decoder()) {
                    int index;
                    while ((index = next.getAndIncrement()) < slots.length) {
                        ChunkPos pos = batch.get(index);
                        int x = WorldCompat.chunkX(pos);
                        int z = WorldCompat.chunkZ(pos);
                        try {
                            var chunk = decoder.read(regionDir, x, z);
                            if (chunk != null) {
                                slots[index] = parseChunk(context, pos, chunk.bytes(), 0, chunk.length(), colors);
                            }
                        } catch (Exception error) {
                            Cartography.LOGGER.warn("Skipping corrupt map chunk {}, {} in {}", x, z, path.getFileName(), error);
                        }
                    }
                }
            });
        }
        return Arrays.stream(slots).filter(Objects::nonNull).toList();
    }

    private record SectionIndex(int baseY, int[] blockStates, int[] blockLight) {
        static final SectionIndex EMPTY = new SectionIndex(0, new int[0], null);
    }

    static DiskRaster parseChunk(Context context, ChunkPos pos, byte[] nbt, int start, int end, ChunkPixelRenderer.ColorResolver colors) throws IOException {
        ByteNbtCursor cursor = new ByteNbtCursor(nbt, start, end);
        cursor.readRootCompoundHeader();

        boolean cavern = context.hasCeiling();
        boolean fullChunk = false;
        boolean hasX = false;
        boolean hasZ = false;
        int worldSurfaceOff = -1;
        int motionBlockingOff = -1;
        int oceanFloorOff = -1;
        SectionIndex sections = SectionIndex.EMPTY;

        while (cursor.nextEntry()) {
            if (cursor.tagType == TAG_INT && cursor.matches(KEY_X_POS)) {
                if (cursor.readI32() != WorldCompat.chunkX(pos)) return null;
                hasX = true;
            } else if (cursor.tagType == TAG_INT && cursor.matches(KEY_Z_POS)) {
                if (cursor.readI32() != WorldCompat.chunkZ(pos)) return null;
                hasZ = true;
            } else if (cursor.tagType == TAG_STRING && (cursor.matches(KEY_STATUS) || cursor.matches(LEGACY_STATUS))) {
                fullChunk = cursor.readStringMatches(VAL_STATUS_MC_FULL, VAL_STATUS_FULL);
                if (!fullChunk) return null;
            } else if (!cavern && cursor.tagType == TAG_COMPOUND && cursor.matches(KEY_HEIGHTMAPS)) {
                while (cursor.nextEntry()) {
                    if (cursor.tagType == TAG_LONG_ARRAY) {
                        int off = cursor.pos;
                        cursor.skipArray(3);
                        if (cursor.matches(KEY_WORLD_SURFACE)) worldSurfaceOff = off;
                        else if (cursor.matches(KEY_MOTION_BLOCKING)) motionBlockingOff = off;
                        else if (cursor.matches(KEY_OCEAN_FLOOR)) oceanFloorOff = off;
                    } else {
                        cursor.skipValue(1);
                    }
                }
            } else if (cursor.tagType == TAG_LIST && cursor.matches(KEY_SECTIONS)) {
                sections = indexSections(cursor);
            } else {
                cursor.skipValue(0);
            }
        }

        // Generation-border protochunks can have heightmaps before decoration is complete.
        if (!fullChunk || !hasX || !hasZ || (!cavern && worldSurfaceOff < 0)) {
            return null;
        }

        var blocks = createSectionProvider(nbt, end, sections.baseY(), sections.blockStates());
        CeilingColumnScanner.Heights heights;
        if (cavern) {
            heights = CeilingColumnScanner.scan(blocks, context.minY(), context.minY() + context.worldHeight(), context.logicalHeight());
        } else {
            int[] surface = unpackHeightmap(nbt, worldSurfaceOff, context);
            int[] fluid = unpackHeightmap(nbt, motionBlockingOff, context);
            int[] floor = unpackHeightmap(nbt, oceanFloorOff, context);
            heights = new CeilingColumnScanner.Heights(!context.allBlocks() && fluid != null ? fluid : surface, fluid, floor);
        }
        return rasterize(context, pos, nbt, sections, blocks, heights, colors);
    }

    private static DiskRaster rasterize(Context context, ChunkPos pos, byte[] nbt, SectionIndex sections, ChunkPixelRenderer.BlockProvider blocks, CeilingColumnScanner.Heights heights, ChunkPixelRenderer.ColorResolver colors) {
        var rasterContext = new ChunkPixelRenderer.RasterContext(context.minY(), context.hasCeiling(), context.logicalHeight(),
                context.dimension() == Level.OVERWORLD && !context.hasCeiling());
        ChunkPixelRenderer.LightProvider light = sections.blockLight() == null
                ? ChunkPixelRenderer.LightProvider.NONE
                : (x, y, z) -> readLight(nbt, sections.blockLight(), sections.baseY(), x, y, z);
        try {
            if (Boolean.getBoolean("cartography.world.serverColors")) throw new NeedsWorld();
            byte[] pixels = ChunkPixelRenderer.renderFromProvider(rasterContext, pos, blocks,
                    heights.surface(), heights.fluid(), heights.floor(), light, colors).clone();
            return new DiskRaster(pos, ignored -> pixels, false);
        } catch (NeedsWorld deferred) {
            // Copy sampled columns before the next inflate reuses the buffer.
            var capturedBlocks = ColumnWindow.create(heights.surface(), heights.fluid(), 0).captureBlocks(blocks);
            var capturedLight = sections.blockLight() == null
                    ? light
                    : ColumnWindow.create(heights.surface(), heights.fluid(), 1).captureLight(light);
            return new DiskRaster(pos, resolver -> ChunkPixelRenderer.renderFromProvider(rasterContext, pos,
                    capturedBlocks, heights.surface(), heights.fluid(), heights.floor(), capturedLight, resolver), true);
        }
    }

    private static SectionIndex indexSections(ByteNbtCursor cursor) throws IOException {
        int count = cursor.startCompoundList(1);
        if (count == 0) return SectionIndex.EMPTY;
        if (count > 256) throw new IOException("Too many signed-byte chunk sections");
        int[] secY = new int[count];
        int[] secBs = new int[count];
        int[] secBl = new int[count];
        int secCount = 0;
        int minY = Integer.MAX_VALUE;
        int maxY = Integer.MIN_VALUE;
        boolean hasLight = false;
        for (int i = 0; i < count; i++) {
            boolean hasY = false;
            int y = 0;
            int bsOff = -1;
            int blOff = -1;
            while (cursor.nextEntry()) {
                if (cursor.tagType == TAG_BYTE && cursor.matches(KEY_Y)) {
                    y = cursor.readByte();
                    hasY = true;
                } else if (cursor.tagType == TAG_COMPOUND && cursor.matches(KEY_BLOCK_STATES)) {
                    bsOff = cursor.pos;
                    cursor.skip(TAG_COMPOUND, 2);
                } else if (cursor.tagType == TAG_BYTE_ARRAY && cursor.matches(KEY_BLOCK_LIGHT)) {
                    int payloadOff = cursor.pos + 4;
                    if (cursor.skipArray(0) == 2048) {
                        blOff = payloadOff;
                    }
                } else {
                    cursor.skipValue(2);
                }
            }
            if (hasY && (bsOff >= 0 || blOff >= 0)) {
                secY[secCount] = y;
                secBs[secCount] = bsOff;
                secBl[secCount] = blOff;
                secCount++;
                if (y < minY) minY = y;
                if (y > maxY) maxY = y;
                hasLight |= blOff >= 0;
            }
        }
        if (secCount == 0) return SectionIndex.EMPTY;
        int span = maxY - minY + 1;
        int[] bsOffsets = new int[span];
        int[] blOffsets = hasLight ? new int[span] : null;
        Arrays.fill(bsOffsets, -1);
        if (blOffsets != null) Arrays.fill(blOffsets, -1);
        for (int i = 0; i < secCount; i++) {
            int idx = secY[i] - minY;
            if (bsOffsets[idx] >= 0 || blOffsets != null && blOffsets[idx] >= 0) {
                throw new IOException("Duplicate chunk section");
            }
            bsOffsets[idx] = secBs[i];
            if (blOffsets != null) blOffsets[idx] = secBl[i];
        }
        return new SectionIndex(minY, bsOffsets, blOffsets);
    }

    private static ChunkPixelRenderer.BlockProvider createSectionProvider(byte[] nbt, int end, int baseSectionY, int[] bsOffsets) {
        AnvilSection[] sections = new AnvilSection[bsOffsets.length];
        boolean[] decoded = new boolean[bsOffsets.length];
        return new ChunkPixelRenderer.BlockProvider() {
            private AnvilSection section(int sectionY) {
                int index = sectionY - baseSectionY;
                if (index < 0 || index >= sections.length) {
                    return null;
                }
                if (!decoded[index]) {
                    decoded[index] = true;
                    if (bsOffsets[index] >= 0) {
                        try {
                            sections[index] = decodeSection(nbt, bsOffsets[index], end);
                        } catch (IOException error) {
                            throw new UncheckedIOException(error);
                        }
                    }
                }
                return sections[index];
            }

            @Override
            public BlockState get(int x, int y, int z) {
                AnvilSection section = section(y >> 4);
                return section != null ? section.get(x, y, z) : null;
            }

            @Override
            public boolean canSkipSection(int sectionY) {
                AnvilSection section = section(sectionY);
                return section == null || section.palette().length == 1;
            }
        };
    }

    private static AnvilSection decodeSection(byte[] nbt, int offset, int end) throws IOException {
        ByteNbtCursor cursor = new ByteNbtCursor(nbt, offset, end);
        BlockState[] palette = null;
        int dataOff = -1;
        while (cursor.nextEntry()) {
            if (cursor.tagType == TAG_LIST && cursor.matches(KEY_PALETTE)) {
                palette = readPalette(cursor);
            } else if (cursor.tagType == TAG_LONG_ARRAY && cursor.matches(KEY_DATA)) {
                dataOff = cursor.pos;
                cursor.skipArray(3);
            } else {
                cursor.skipValue(3);
            }
        }
        if (palette == null) throw new IOException("Missing block palette");
        int bits = Math.max(4, 32 - Integer.numberOfLeadingZeros(palette.length - 1));
        int valuesPerLong = 64 / bits;
        if (palette.length > 1 && (dataOff < 0 || readIntUnchecked(nbt, dataOff) != (4095 / valuesPerLong) + 1)) {
            throw new IOException("Invalid packed block states");
        }

        long[] data = palette.length > 1 ? readLongArrayUnchecked(nbt, dataOff) : null;
        return new AnvilSection(palette, data, bits, valuesPerLong);
    }

    private static BlockState[] readPalette(ByteNbtCursor cursor) throws IOException {
        int type = cursor.readByte();
        int count = cursor.readI32();
        if ((type != TAG_STRING && type != TAG_COMPOUND) || count < 1 || count > 4096) {
            throw new IOException("Invalid block palette");
        }
        BlockState[] palette = new BlockState[count];
        for (int i = 0; i < count; i++) {
            BlockState state = type == TAG_STRING ? lookupBlockState(cursor.readString()) : readBlockState(cursor);
            if (state != null && !state.isAir()) palette[i] = state;
        }
        return palette;
    }

    private static BlockState readBlockState(ByteNbtCursor cursor) throws IOException {
        String name = null;
        int propsOff = -1;
        while (cursor.nextEntry()) {
            // Mixed palettes wrap plain block IDs in a compound with an empty key.
            if (cursor.tagType == TAG_STRING && (cursor.nameLen == 0 || cursor.matches(KEY_ID) || cursor.matches(LEGACY_NAME))) {
                name = cursor.readString();
            } else if (cursor.tagType == TAG_COMPOUND && (cursor.matches(KEY_PROPERTIES) || cursor.matches(LEGACY_PROPERTIES))) {
                propsOff = cursor.pos;
                cursor.skip(TAG_COMPOUND, 4);
            } else {
                cursor.skipValue(4);
            }
        }
        if (name == null || name.isEmpty()) return null;
        BlockState state = lookupBlockState(name);
        // State properties such as log axis can change the map colour.
        if (propsOff >= 0) {
            int savedPos = cursor.pos;
            cursor.pos = propsOff;
            while (cursor.nextEntry()) {
                if (cursor.tagType == TAG_STRING) {
                    Property<?> property = state.getBlock().getStateDefinition().getProperty(cursor.entryName());
                    String value = cursor.readString();
                    if (property != null) {
                        state = withProperty(state, property, value);
                    }
                } else {
                    cursor.skipValue(5);
                }
            }
            cursor.pos = savedPos;
        }
        return state;
    }

    private static int[] unpackHeightmap(byte[] nbt, int arrayOff, Context context) throws IOException {
        if (arrayOff < 0) return null;
        int longCount = readIntUnchecked(nbt, arrayOff);
        int base = arrayOff + 4;
        int[] unpacked = new int[256];
        int bits = Math.max(1, 32 - Integer.numberOfLeadingZeros(context.worldHeight()));
        int valuesPerLong = 64 / bits;
        long mask = (1L << bits) - 1L;
        int yOffset = context.minY() - 1;
        for (int i = 0; i < unpacked.length; i++) {
            int dataIndex = i / valuesPerLong;
            if (dataIndex >= longCount) {
                throw new IOException("Incomplete chunk heightmap");
            }
            long packed = readLongUnchecked(nbt, base + dataIndex * 8);
            unpacked[i] = (int) ((packed >>> ((i % valuesPerLong) * bits)) & mask) + yOffset;
        }
        return unpacked;
    }

    /** Sample light above the surface and omit it for walls. */
    private record ColumnWindow(int[] surface, int[] fluid, int above, short[] offsets) {
        static ColumnWindow create(int[] surface, int[] fluid, int above) {
            short[] offsets = new short[surface.length + 1];
            var window = new ColumnWindow(surface, fluid, above, offsets);
            for (int column = 0; column < surface.length; column++) {
                int count = window.surfaceCount(column);
                if (count == 0) {
                    count = 1 - above;
                } else
                    if (fluid != null && (fluid[column] > surface[column]
                            || fluid[column] < surface[column] - ChunkPixelRenderer.SURFACE_SCAN_DEPTH)) {
                                count += 1 + above;
                            }
                offsets[column + 1] = (short) (offsets[column] + count);
            }
            return window;
        }

        private int surfaceCount(int column) {
            return surface[column] == CeilingColumnScanner.SOLID_WALL_Y
                    ? 0
                    : ChunkPixelRenderer.SURFACE_SCAN_DEPTH + 1 + above;
        }

        private int sampleIndex(int x, int y, int z) {
            int column = x + z * 16;
            int start = offsets[column];
            int count = surfaceCount(column);
            int depth = surface[column] + above - y;
            if (depth >= 0 && depth < count) return start + depth;
            int extraStart = start + count;
            if (extraStart == offsets[column + 1]) return -1;
            int extra = y - fluid[column];
            return extra >= 0 && extra < offsets[column + 1] - extraStart ? extraStart + extra : -1;
        }

        private void capture(ColumnSample consumer) {
            for (int column = 0; column < surface.length; column++) {
                int start = offsets[column];
                int extraStart = start + surfaceCount(column);
                int x = column & 15;
                int z = column >> 4;
                for (int sample = start; sample < extraStart; sample++) {
                    consumer.accept(sample, x, surface[column] + above - (sample - start), z);
                }
                for (int sample = extraStart; sample < offsets[column + 1]; sample++) {
                    consumer.accept(sample, x, fluid[column] + sample - extraStart, z);
                }
            }
        }

        ChunkPixelRenderer.BlockProvider captureBlocks(ChunkPixelRenderer.BlockProvider blocks) {
            BlockState[] samples = new BlockState[offsets[surface.length]];
            capture((sample, x, y, z) -> samples[sample] = blocks.get(x, y, z));
            return (x, y, z) -> {
                int sample = sampleIndex(x, y, z);
                return sample < 0 ? null : samples[sample];
            };
        }

        ChunkPixelRenderer.LightProvider captureLight(ChunkPixelRenderer.LightProvider light) {
            byte[] samples = new byte[(offsets[surface.length] + 1) >> 1];
            capture((sample, x, y, z) -> TerrainSampleCodec.setNibble(samples, 0, sample, light.get(x, y, z)));
            return (x, y, z) -> {
                int sample = sampleIndex(x, y, z);
                return sample < 0 ? 0 : TerrainSampleCodec.getNibble(samples, 0, sample);
            };
        }
    }

    @FunctionalInterface
    private interface ColumnSample {
        void accept(int sample, int x, int y, int z);
    }

    private static int readLight(byte[] nbt, int[] blOffsets, int minSectionY, int x, int y, int z) {
        int index = (y >> 4) - minSectionY;
        if (index < 0 || index >= blOffsets.length) {
            return 0;
        }
        int offset = blOffsets[index];
        return offset < 0 ? 0 : TerrainSampleCodec.getNibble(nbt, offset, sectionIndex(x, y, z));
    }

    private static int sectionIndex(int x, int y, int z) {
        return ((y & 15) << 8) | (z << 4) | x;
    }

    private static BlockState lookupBlockState(String name) {
        return blockStateCache.computeIfAbsent(name,
                k -> RegistryCompat.registryGet(BuiltInRegistries.BLOCK, RegistryCompat.getLocation(k)).defaultBlockState());
    }

    private static <T extends Comparable<T>> BlockState withProperty(BlockState state, Property<T> property, String value) {
        var parsed = property.getValue(value);
        return parsed.isPresent() ? state.setValue(property, parsed.get()) : state;
    }

    private record AnvilSection(BlockState[] palette, long[] data, int bits, int valuesPerLong) {
        BlockState get(int x, int y, int z) {
            int paletteIdx = 0;
            if (data != null) {
                int idx = sectionIndex(x, y, z);
                int dataIndex = idx / valuesPerLong;
                paletteIdx = (int) ((data[dataIndex] >>> ((idx % valuesPerLong) * bits)) & ((1L << bits) - 1L));
            }
            if (paletteIdx >= palette.length) throw new IllegalArgumentException("Invalid packed palette index");
            return palette[paletteIdx];
        }
    }
}
