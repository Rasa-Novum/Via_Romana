package net.rasanovum.cartography.map;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.StandardOpenOption;
import java.util.zip.DataFormatException;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPOutputStream;
import net.jpountz.lz4.LZ4BlockOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.MapColor;
import net.rasanovum.cartography.map.storage.TerrainServerStore;
import net.rasanovum.rosetta.nbt.RegionFileCompat;

/** Exercises the streaming parser with status both before and after terrain data. */
public final class ChunkGenerationStatusTest {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        selectedSections();
        compactSurfacePalette();
        ceilingRegion(false);
        ceilingRegion(true);
        blockLightRegion();
        String refresh = System.getProperty("diskRefreshDir");
        if (refresh != null) checkRefresh(Path.of(refresh));
        var statusContext = new AnvilChunkReader.Context(Level.OVERWORLD, -64, 384, true, false, 384);
        for (String status : new String[]{
                "minecraft:full", "full", "minecraft:features", "minecraft:carvers", "minecraft:noise", "", "mod:full"
        }) {
            for (boolean statusFirst : new boolean[]{ true, false }) {
                var bytes = new ByteArrayOutputStream();
                try (var output = new DataOutputStream(bytes)) {
                    output.writeByte(10);
                    output.writeUTF("");
                    output.writeByte(3);
                    output.writeUTF("xPos");
                    output.writeInt(0);
                    output.writeByte(3);
                    output.writeUTF("zPos");
                    output.writeInt(0);
                    if (statusFirst) writeStatus(output, status);
                    output.writeByte(10);
                    output.writeUTF("Heightmaps");
                    output.writeByte(12);
                    output.writeUTF("WORLD_SURFACE");
                    output.writeInt(37);
                    for (int i = 0; i < 37; i++) output.writeLong(0);
                    output.writeByte(0);
                    if (!statusFirst) writeStatus(output, status);
                    output.writeByte(0);
                }
                byte[] nbt = bytes.toByteArray();
                if (statusFirst && status.equals("minecraft:full")) readOnlyRegions(statusContext, nbt);
                var raw = AnvilChunkReader.parseChunk(
                        statusContext, new ChunkPos(0, 0), nbt, 0, nbt.length, new AnvilChunkReader.DetachedColors());
                boolean expected = status.equals("minecraft:full") || status.equals("full");
                if ((raw != null) != expected) {
                    throw new AssertionError("Incorrect generation gate: " + status + ", statusFirst=" + statusFirst);
                }
            }
        }
        System.out.println(
                "Chunk generation status: 14 byte-NBT fixtures, detached rasters, ceiling, block light and deferred color parity passed");
        if (args.length == 1) {
            ServerMaps.init();
            Path folder = Path.of(args[0]);
            benchmark(folder.resolve("overworld"), 0, 0, new AnvilChunkReader.Context(Level.OVERWORLD, -64, 384, true, false, 384));
            benchmark(folder.resolve("nether"), -1, 0, new AnvilChunkReader.Context(Level.NETHER, 0, 256, true, true, 128));
        }
    }

    private static void checkRefresh(Path folder) throws IOException {
        try (var paths = Files.list(folder)) {
            var targets = paths.toList();
            if (targets.isEmpty()) throw new AssertionError("No archived maps");
            for (Path target : targets) {
                try (var store = new TerrainServerStore(target)) {
                    byte[] pixels = store.readOrCreate(0, 0).getWorldChunk(0, 0);
                    if (pixels == null) throw new AssertionError(target + " missing world chunk");
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            boolean gold = (pixels[z * 16 + x] & 255) >> 2 == MapColor.GOLD.id;
                            if (gold != (x >= 4 && x <= 10 && z >= 6 && z <= 14)) {
                                throw new AssertionError(target + " unexpected map color at " + x + ", " + z);
                            }
                        }
                    }
                    System.out.println(target.getFileName() + " unloaded refresh verified");
                }
            }
        }
    }

    private static void readOnlyRegions(AnvilChunkReader.Context context, byte[] nbt) throws IOException {
        Path folder = Files.createTempDirectory("readonly-region");
        Path region = folder.resolve("r.0.0.mca");
        Path external = folder.resolve("c.0.0.mcc");
        try {
            for (int scheme = 1; scheme <= 4; scheme++) {
                var compressed = new ByteArrayOutputStream();
                try (OutputStream output = switch (scheme) {
                    case 1 -> new GZIPOutputStream(compressed);
                    case 2 -> new DeflaterOutputStream(compressed);
                    case 3 -> compressed;
                    default -> new LZ4BlockOutputStream(compressed);
                }) {
                    output.write(nbt);
                }
                for (boolean separate : List.of(false, true)) {
                    byte[] payload = compressed.toByteArray();
                    // Live regions can end exactly after the payload until Minecraft closes the file.
                    var bytes = ByteBuffer.allocate(8192 + 5 + (separate ? 0 : payload.length));
                    bytes.putInt(0x201);
                    bytes.position(8192);
                    bytes.putInt(separate ? 1 : payload.length + 1);
                    bytes.put((byte) (scheme | (separate ? 128 : 0)));
                    if (separate) Files.write(external, payload);
                    else bytes.put(payload);
                    Files.write(region, bytes.array());
                    var result = AnvilChunkReader.readBatchFromDisk(context, folder, List.of(new ChunkPos(0, 0)));
                    if (result.size() != 1 || !Arrays.equals(bytes.array(), Files.readAllBytes(region))
                            || separate && !Arrays.equals(payload, Files.readAllBytes(external))) {
                        throw new AssertionError("Anvil input changed or skipped: " + scheme + ", external=" + separate);
                    }
                    if (!separate) {
                        // Force positional reads while keeping the fixture sparse.
                        try (var file = FileChannel.open(region, StandardOpenOption.WRITE)) {
                            file.write(ByteBuffer.wrap(new byte[]{ 1 }), 16L * 1024 * 1024);
                        }
                        long size = Files.size(region);
                        var large = AnvilChunkReader.readBatchFromDisk(context, folder, List.of(new ChunkPos(0, 0)));
                        if (large.size() != 1 || !Arrays.equals(raster(result.getFirst()), raster(large.getFirst()))
                                || Files.size(region) != size)
                            throw new AssertionError("Large region mismatch: " + scheme);
                        try (var file = FileChannel.open(region, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
                            file.truncate(bytes.capacity() - 1L);
                            try (var decoder = new AnvilRegion(file).new Decoder()) {
                                decoder.read(folder, 0, 0);
                                throw new AssertionError("Accepted a truncated chunk payload: " + scheme);
                            } catch (IOException expected) {
                                if (!"Invalid chunk length".equals(expected.getMessage())) throw expected;
                            } catch (DataFormatException error) {
                                throw new AssertionError("Truncated payload reached decompression", error);
                            }
                        }
                    }
                    Files.deleteIfExists(external);
                }
            }
        } finally {
            Files.deleteIfExists(external);
            Files.deleteIfExists(region);
            Files.deleteIfExists(folder);
        }
    }

    private static void selectedSections() throws IOException {
        int minY = -64;
        int worldHeight = 384;
        var context = new AnvilChunkReader.Context(Level.OVERWORLD, minY, worldHeight, true, false, worldHeight);
        for (int surfaceY : new int[]{ -16, 80 }) {
            int section = surfaceY >> 4;
            byte[] fluidLight = new byte[2048];
            fluidLight[0] = (byte) 0xc0;
            fluidLight[128] = (byte) 0xe0;
            var waterSection = section(section + 1, null, paletteEntry("minecraft:water"));
            waterSection.putByteArray("BlockLight", fluidLight);

            var sections = new ListTag();
            sections.add(section(section, null, paletteEntry("minecraft:stone")));
            sections.add(section(section - 1, null, paletteEntry("minecraft:dirt")));
            sections.add(waterSection);
            sections.add(section(section - 4, null, paletteEntry("invalid unused palette!")));

            var heightmaps = new CompoundTag();
            heightmaps.putLongArray("WORLD_SURFACE", packUniformHeightmap(surfaceY - minY + 1, worldHeight));
            heightmaps.putLongArray("MOTION_BLOCKING", packUniformHeightmap((surfaceY + 16) - minY + 1, worldHeight));

            var root = new CompoundTag();
            root.putInt("xPos", 0);
            root.putInt("zPos", 0);
            root.putString("Status", "minecraft:full");
            root.put("Heightmaps", heightmaps);
            root.put("sections", sections);

            var out = new ByteArrayOutputStream();
            try (var data = new DataOutputStream(out)) {
                NbtIo.write(root, data);
            }
            byte[] nbt = out.toByteArray();
            var raw = AnvilChunkReader.parseChunk(context, new ChunkPos(0, 0), nbt, 0, nbt.length, new AnvilChunkReader.DetachedColors());
            System.setProperty("cartography.world.serverColors", "true");
            AnvilChunkReader.DiskRaster deferred;
            try {
                deferred = AnvilChunkReader.parseChunk(context, new ChunkPos(0, 0), nbt, 0, nbt.length,
                        new AnvilChunkReader.DetachedColors());
            } finally {
                System.clearProperty("cartography.world.serverColors");
            }
            Arrays.fill(nbt, (byte) 0);
            byte[] pixels = raster(raw).clone();
            if (raw.deferred() || TerrainSampleCodec.getNibble(pixels, 256, 1) != 14) {
                throw new AssertionError("Detached fluid raster or light changed at " + surfaceY);
            }
            if (!deferred.deferred() || !Arrays.equals(pixels, raster(deferred))) {
                throw new AssertionError("Detached and reference raster disagree at " + surfaceY);
            }
        }
    }

    private static long[] packUniformHeightmap(int value, int worldHeight) {
        int bits = Math.max(1, 32 - Integer.numberOfLeadingZeros(worldHeight));
        int valuesPerLong = 64 / bits;
        long[] packed = new long[(256 + valuesPerLong - 1) / valuesPerLong];
        for (int i = 0; i < 256; i++) {
            packed[i / valuesPerLong] |= (long) value << ((i % valuesPerLong) * bits);
        }
        return packed;
    }

    private static void compactSurfacePalette() throws IOException {
        var root = new CompoundTag();
        root.putInt("xPos", 0);
        root.putInt("zPos", 0);
        root.putString("Status", "minecraft:full");
        var heightmaps = new CompoundTag();
        heightmaps.putLongArray("WORLD_SURFACE", packUniformHeightmap(1, 384));
        root.put("Heightmaps", heightmaps);
        long[] cells = new long[256];
        cells[0] = 0x10;
        var sections = new ListTag();
        sections.add(section(0, cells, StringTag.valueOf("minecraft:grass_block"), StringTag.valueOf("minecraft:dirt")));
        root.put("sections", sections);
        var out = new ByteArrayOutputStream();
        NbtIo.write(root, new DataOutputStream(out));
        var context = new AnvilChunkReader.Context(Level.OVERWORLD, 0, 384, true, false, 384);
        byte[] pixels = raster(AnvilChunkReader.parseChunk(context, new ChunkPos(0, 0), out.toByteArray(), 0, out.size(),
                new AnvilChunkReader.DetachedColors()));
        if (pixels[0] == pixels[1] || pixels[0] != pixels[2]) throw new AssertionError("Compact palette indices lost");
    }

    private static void ceilingRegion(boolean modern) throws IOException {
        var folder = Files.createTempDirectory("ceiling-region");
        var path = folder.resolve("r.0.0.mca");
        var full = new ChunkPos(0, 0);
        var proto = new ChunkPos(1, 0);
        String statusKey = modern ? "status" : "Status";
        String propertiesKey = modern ? "properties" : "Properties";
        String idKey = modern ? "id" : "Name";
        String plainKey = modern ? "" : "Name";
        var stairs = paletteEntry(idKey, "minecraft:oak_stairs");
        var properties = new CompoundTag();
        properties.putString("waterlogged", "true");
        stairs.put(propertiesKey, properties);
        var air = paletteEntry(plainKey, "minecraft:air");
        var stone = paletteEntry(plainKey, "minecraft:stone");
        var lava = paletteEntry(plainKey, "minecraft:lava");
        var log = paletteEntry(idKey, "minecraft:oak_log");
        var axis = new CompoundTag();
        axis.putString("axis", "x");
        log.put(propertiesKey, axis);
        long[] cells = new long[256];
        for (int i = 0; i < 4096; i++) {
            int y = i >> 8;
            int state = y <= 5 || (i & 255) == 3 ? 1 : 0;
            if (i == (7 << 8) + 1) state = 2;
            if (i == (7 << 8) + 2 || i == (8 << 8) + 2) state = 3;
            if (i == (7 << 8) + 4) state = 4;
            cells[i >> 4] |= (long) state << ((i & 15) * 4);
        }
        var sections = new ListTag();
        Tag solid = modern ? StringTag.valueOf("minecraft:stone") : stone;
        sections.add(section(-1, null, solid));
        sections.add(section(0, cells, air, stone, stairs, lava, log));
        sections.add(section(1, null, solid));
        var root = new CompoundTag();
        root.put("sections", sections);
        try {
            try (var region = RegionFileCompat.open("ceiling-test", Level.OVERWORLD, path, folder)) {
                root.putInt("xPos", full.x);
                root.putInt("zPos", full.z);
                root.putString(statusKey, "minecraft:full");
                try (var output = region.getChunkDataOutputStream(full)) {
                    NbtIo.write(root, output);
                }
                root.putInt("xPos", proto.x);
                root.putInt("zPos", proto.z);
                root.putString(statusKey, "minecraft:features");
                try (var output = region.getChunkDataOutputStream(proto)) {
                    NbtIo.write(root, output);
                }
            }
            var context = new AnvilChunkReader.Context(Level.OVERWORLD, -16, 80, true, true, 45);
            var chunks = AnvilChunkReader.readBatchFromDisk(context, folder, List.of(full, proto));
            if (chunks.size() != 1 || !chunks.getFirst().pos().equals(full)) {
                throw new AssertionError("Cavern disk capture required heightmaps or admitted a protochunk");
            }
            var raw = chunks.getFirst();
            var horizontalLog = Blocks.OAK_LOG.defaultBlockState().setValue(BlockStateProperties.AXIS, Direction.Axis.X);
            ChunkPixelRenderer.BlockProvider blocks = (x, y, z) -> {
                if (z == 0 && x == 1 && y == 7) {
                    return Blocks.OAK_STAIRS.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true);
                }
                if (z == 0 && x == 2 && (y == 7 || y == 8)) return Blocks.LAVA.defaultBlockState();
                if (z == 0 && x == 4 && y == 7) return horizontalLog;
                return y <= 5 || y >= 16 || z == 0 && x == 3
                        ? Blocks.STONE.defaultBlockState()
                        : Blocks.AIR.defaultBlockState();
            };
            var expected = CeilingColumnScanner.scan(blocks, -16, 64, 45);
            byte[] reference = ChunkPixelRenderer.renderFromProvider(
                    new ChunkPixelRenderer.RasterContext(-16, true, 45, false), full, blocks,
                    expected.surface(), expected.fluid(), expected.floor(), ChunkPixelRenderer.LightProvider.NONE,
                    ChunkGenerationStatusTest::color).clone();
            if (raw.deferred() || !Arrays.equals(raster(raw), reference)) {
                throw new AssertionError("Cavern detached raster differs from the equivalent live block states");
            }
        } finally {
            Files.deleteIfExists(path);
            Files.delete(folder);
        }
    }

    private static void blockLightRegion() throws IOException {
        var folder = Files.createTempDirectory("block-light-region");
        var path = folder.resolve("r.0.0.mca");
        var pos = new ChunkPos(0, 0);
        var furnace = paletteEntry("minecraft:furnace");
        var properties = new CompoundTag();
        properties.putString("lit", "true");
        furnace.put("Properties", properties);
        var surface = section(0, null, furnace);
        byte[] surfaceLight = new byte[2048];
        surfaceLight[15 * 128 + 3 * 8 + 2] = (byte) 0x75;
        surface.putByteArray("BlockLight", surfaceLight);

        var air = new CompoundTag();
        air.putByte("Y", (byte) 1);
        byte[] airLight = new byte[2048];
        airLight[3 * 8 + 2] = (byte) 0xe9;
        air.putByteArray("BlockLight", airLight);
        var sections = new ListTag();
        sections.add(surface);
        sections.add(air);
        long[] packed = new long[26];
        long tenColumns = 0;
        for (int i = 0; i < 10; i++) {
            tenColumns |= 16L << (i * 6);
        }
        Arrays.fill(packed, tenColumns);
        var heightmaps = new CompoundTag();
        heightmaps.putLongArray("WORLD_SURFACE", packed);
        var root = new CompoundTag();
        root.putInt("xPos", pos.x);
        root.putInt("zPos", pos.z);
        root.putString("Status", "minecraft:full");
        root.put("Heightmaps", heightmaps);
        root.put("sections", sections);
        try {
            try (var region = RegionFileCompat.open("light-test", Level.OVERWORLD, path, folder);
                    var output = region.getChunkDataOutputStream(pos)) {
                NbtIo.write(root, output);
            }
            var context = new AnvilChunkReader.Context(Level.OVERWORLD, 0, 32, true, false, 32);
            var chunks = AnvilChunkReader.readBatchFromDisk(context, folder, List.of(pos));
            if (chunks.size() != 1) {
                throw new AssertionError("Surface disk capture failed");
            }
            var raw = chunks.getFirst();
            byte[] pixels = raster(raw).clone();
            if (raw.deferred() || TerrainSampleCodec.getNibble(pixels, 256, 3 * 16 + 4) != 13
                    || TerrainSampleCodec.getNibble(pixels, 256, 3 * 16 + 5) != 14) {
                throw new AssertionError("Anvil emission or light nibbles across the air-only section boundary were lost");
            }
            // Run the same real region through the compatibility route, including a reused inflate buffer.
            System.setProperty("cartography.world.serverColors", "true");
            try {
                var deferred = AnvilChunkReader.readBatchFromDisk(context, folder, List.of(pos)).getFirst();
                if (!deferred.deferred() || !Arrays.equals(pixels, raster(deferred))) {
                    throw new AssertionError("Direct raster differs from deferred server-color compatibility route");
                }
            } finally {
                System.clearProperty("cartography.world.serverColors");
            }
        } finally {
            Files.deleteIfExists(path);
            Files.delete(folder);
        }
    }

    private static void benchmark(Path folder, int regionX, int regionZ, AnvilChunkReader.Context context) throws IOException {
        var positions = new ArrayList<ChunkPos>(1024);
        for (int i = 0; i < 1024; i++) {
            positions.add(new ChunkPos(regionX * 32 + (i & 31), regionZ * 32 + (i >> 5)));
        }
        double[][] times = new double[2][12];
        int count = 0;
        int deferred = 0;
        for (int trial = -4; trial < times[0].length; trial++) {
            byte[][][] outputs = new byte[2][][];
            for (int pass = 0; pass < 2; pass++) {
                int mode = (trial + pass) & 1;
                System.setProperty("cartography.world.serverColors", Boolean.toString(mode == 0));
                long started = System.nanoTime();
                var chunks = AnvilChunkReader.readBatchFromDisk(context, folder, positions);
                byte[][] output = new byte[chunks.size()][];
                for (int i = 0; i < output.length; i++) output[i] = raster(chunks.get(i)).clone();
                double elapsed = (System.nanoTime() - started) / 1e6;
                if (trial >= 0) times[mode][trial] = elapsed;
                outputs[mode] = output;
                if (mode == 1) {
                    count = chunks.size();
                    deferred = (int) chunks.stream().filter(AnvilChunkReader.DiskRaster::deferred).count();
                }
            }
            if (!Arrays.deepEquals(outputs[0], outputs[1])) throw new AssertionError("Real region raster mismatch");
        }
        System.clearProperty("cartography.world.serverColors");
        Arrays.sort(times[0]);
        Arrays.sort(times[1]);
        double oldMedian = (times[0][5] + times[0][6]) / 2;
        double directMedian = (times[1][5] + times[1][6]) / 2;
        System.out.printf("%s: %d chunks, %d deferred, full read+render median old %.3f ms, direct %.3f ms, %.2fx, identical bytes%n",
                folder.getFileName(), count, deferred, oldMedian, directMedian, oldMedian / directMedian);
    }

    private static byte[] raster(AnvilChunkReader.DiskRaster chunk) {
        return chunk.capture().apply(ChunkGenerationStatusTest::color);
    }

    private static net.minecraft.world.level.material.MapColor color(net.minecraft.world.level.block.state.BlockState state, BlockPos.MutableBlockPos pos) {
        return state.getMapColor(EmptyBlockGetter.INSTANCE, pos);
    }

    private static CompoundTag paletteEntry(String name) {
        return paletteEntry("Name", name);
    }

    private static CompoundTag paletteEntry(String key, String name) {
        var entry = new CompoundTag();
        entry.putString(key, name);
        return entry;
    }

    private static CompoundTag section(int y, long[] cells, Tag... entries) {
        var palette = new ListTag();
        palette.addAll(List.of(entries));
        var states = new CompoundTag();
        states.put("palette", palette);
        if (cells != null) states.putLongArray("data", cells);
        var section = new CompoundTag();
        section.putByte("Y", (byte) y);
        section.put("block_states", states);
        return section;
    }

    private static void writeStatus(DataOutputStream output, String status) throws IOException {
        if (!status.isEmpty()) {
            output.writeByte(8);
            output.writeUTF("Status");
            output.writeUTF(status);
        }
    }
}
