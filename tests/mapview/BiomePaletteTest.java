import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.zip.DeflaterOutputStream;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.cartography.map.BiomePalette;
import net.rasanovum.cartography.map.MapRegionVersion;
import net.rasanovum.cartography.map.TerrainSampleCodec;
import net.rasanovum.cartography.map.terrain.TerrainSectionCodec;
import net.rasanovum.cartography.map.storage.MapRegion;
import net.rasanovum.cartography.map.storage.TerrainServerStore;

public final class BiomePaletteTest {
    private static final BiomePalette.Entry WATER = new BiomePalette.Entry(ResourceLocation.tryParse("fixture:red_water"), (byte) 18, true);
    private static final BiomePalette.Entry LAND = new BiomePalette.Entry(ResourceLocation.tryParse("fixture:blue_land"), (byte) 48, false,
            swatch());

    public static void main(String[] args) throws Exception {
        sourceCodec();
        swatchCodec();
        palettePersistence();
        producerSampling();
        System.out
                .println("BiomePaletteTest passed: bounded codecs, stable biome IDs, packed raster producer and submerged coast sampling");
    }

    private static void sourceCodec() throws Exception {
        byte[] pixels = new byte[TerrainSampleCodec.MAX_SOURCE_BYTES];
        new java.util.Random(42).nextBytes(pixels);
        byte[] compressed = compress(pixels);
        assert Arrays.equals(pixels, TerrainSectionCodec.inflate(compressed, 0, TerrainSampleCodec.MAX_SOURCE_BYTES));
        for (byte[] invalid : List.of(Arrays.copyOf(compressed, compressed.length - 1),
                Arrays.copyOf(compressed, compressed.length + 1), new byte[TerrainSampleCodec.MAX_SOURCE_BYTES + 1025])) {
            try {
                TerrainSectionCodec.inflate(invalid, 0, TerrainSampleCodec.MAX_SOURCE_BYTES);
                throw new AssertionError("Malformed compressed raster accepted");
            } catch (IOException expected) {
            }
        }
    }

    private static byte[] swatch() {
        byte[] pixels = new byte[BiomePalette.SWATCH_PIXELS];
        Arrays.fill(pixels, (byte) 48);
        Arrays.fill(pixels, 128, 256, (byte) 201);
        return pixels;
    }

    private static void swatchCodec() throws Exception {
        byte[] original = swatch();
        var entry = new BiomePalette.Entry(LAND.biome(), LAND.fallbackMapColor(), false, original);
        original[0] = 0;
        assert !WATER.hasSwatch();
        assert entry.equals(LAND) && entry.hashCode() == LAND.hashCode();
        assert entry.hasSwatch() && entry.swatchColor(0, 0) == 48 && (entry.swatchColor(0, 4) & 255) == 201;
        var encoded = new ByteArrayOutputStream();
        entry.write(new DataOutputStream(encoded));
        assert encoded.size() < BiomePalette.SWATCH_PIXELS / 4;
        rejectSwatch(new byte[]{ 1, 2, 3 });
        rejectSwatch(new byte[BiomePalette.SWATCH_PIXELS + 17]);
        rejectSwatch(compress(new byte[BiomePalette.SWATCH_PIXELS + 1]));
        rejectSwatch(compress(new byte[BiomePalette.SWATCH_PIXELS - 1]));
        byte[] valid = compress(swatch());
        rejectSwatch(Arrays.copyOf(valid, valid.length + 1));
    }

    private static void rejectSwatch(byte[] payload) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(bytes)) {
            output.writeUTF(LAND.biome().toString());
            output.writeByte(LAND.fallbackMapColor());
            output.writeBoolean(LAND.aquatic());
            output.writeShort(payload.length);
            output.write(payload);
        }
        try (var input = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            BiomePalette.Entry.read(input);
            throw new AssertionError("Accepted invalid compressed swatch");
        } catch (IOException expected) {
        }
    }

    private static void palettePersistence() throws Exception {
        Path dir = Files.createTempDirectory(Path.of("."), "biome-palette-");
        Path file = dir.resolve("palette.dat");
        BiomePalette server = BiomePalette.load(file);
        assert server.entry(0) == null && server.id(LAND.biome()) == 0;
        int water = server.put(WATER);
        assert water == 1;
        var region = new MapRegion(0, 0);
        region.setBiomeChunk(0, 0, new byte[256]);
        server.save();
        byte[] initialHeader = Arrays.copyOf(Files.readAllBytes(file), 20);
        var store = new TerrainServerStore(dir.resolve("regions"));
        store.saveSources(List.of(region)); // Packed colors no longer depend on the persisted biome IDs.
        BiomePalette reloaded = BiomePalette.load(file);
        assert reloaded.entry(water).equals(WATER);
        assert reloaded.put(WATER) == water && reloaded.put(LAND) == 2;
        // A reprofile replaces material metadata but never changes the key's stable ID.
        var replacement = new BiomePalette.Entry(WATER.biome(), (byte) 25, false);
        long metadata = reloaded.revision();
        assert reloaded.put(replacement) == water && reloaded.revision() != metadata;
        assert reloaded.put(replacement) == water && reloaded.entry(water).equals(replacement);
        assert reloaded.entry(2).equals(LAND);
        reloaded.save();
        var afterRestart = BiomePalette.load(file);
        assert afterRestart.entry(water).equals(replacement) && afterRestart.entry(2).equals(LAND);
        try (var files = Files.list(dir)) {
            assert files.noneMatch(path -> path.toString().endsWith(".tmp"));
        }

        byte[] saved = Files.readAllBytes(file);
        assert Arrays.equals(initialHeader, Arrays.copyOf(saved, initialHeader.length));
        byte[] old = saved.clone();
        ByteBuffer.wrap(old).putInt(0x56524234);
        Files.write(file, old);
        rejectPalette(file, "Accepted flat-canvas biome palette");

        Files.write(file, Arrays.copyOf(saved, saved.length - 1));
        rejectPalette(file, "Accepted truncated biome palette");
    }

    private static void rejectPalette(Path file, String message) throws IOException {
        try {
            BiomePalette.load(file);
            throw new AssertionError(message);
        } catch (IOException expected) {
        }
    }

    private static void producerSampling() {
        BiomePalette palette = new BiomePalette();
        int land = palette.put(new BiomePalette.Entry(ResourceLocation.tryParse("fixture:land"), (byte) 40, false));
        var producer = new net.rasanovum.cartography.map.BiomeRaster(palette);
        var dry = producer.prepare(-16, -16, 16, (x, z) -> land);
        var wet = producer.prepare(-16, -16, 16, (x, z) -> land | BiomePalette.SUBMERGED_BIT);
        byte[] dryPixels = producer.cpuChunk(dry, -1, -1), wetPixels = producer.cpuChunk(wet, -1, -1);
        assert dryPixels.length == 256 && wetPixels.length == 256;
        for (byte pixel : dryPixels) assert (pixel & 255) >> 2 == 10;
        for (byte pixel : wetPixels) assert (pixel & 255) == 48;
    }
    private static byte[] compress(byte[] bytes) throws IOException {
        var compressed = new ByteArrayOutputStream();
        try (var output = new DeflaterOutputStream(compressed)) {
            output.write(bytes);
        }
        return compressed.toByteArray();
    }
}
