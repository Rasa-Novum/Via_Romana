package net.rasanovum.cartography.map.storage;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import net.rasanovum.cartography.map.terrain.TerrainSectionCodec;
import net.rasanovum.cartography.map.terrain.TerrainPyramid;
import org.h2.mvstore.MVStore;

final class TerrainSectionStoreTest {
    static byte[] chunk(int packed) {
        byte[] bytes = new byte[384];
        Arrays.fill(bytes, 0, 256, (byte) packed);
        return bytes;
    }

    public static void main(String[] args) throws IOException {
        Path dir = Files.createTempDirectory("terrain-sections-");
        recovery(dir.resolve("recovery"));
        Path file = dir.resolve("sections.mv");
        UUID identity = UUID.randomUUID();
        long previous;
        byte[] unchanged;
        try (var store = new TerrainSectionStore(file, identity)) {
            MapRegion source = new MapRegion(-1, 2);
            source.setBiomeChunk(-32, 64, raster(0, 1, 2, 3));
            source.setWorldChunk(-32, 64, chunk(0)); // valid black
            source.setWorldChunk(-28, 64, chunk(49));
            assert store.saveAll(List.of(source));
            store.commit();
            byte[] overview = store.worldOverview(-1, 2);
            previous = TerrainSectionCodec.revision(overview);
            unchanged = store.worldGroup(-1, 2, 1).clone();
            var decoded = WorldRegion.decodeOverview(overview);
            assert decoded.has(0) && decoded.has(4) && decoded.chunk(0) == null;
            assert decoded.acceptGroup(0, store.worldGroup(-1, 2, 0));
            assert decoded.chunk(0)[0] == 0;
            byte[] oldGroup = store.worldGroup(-1, 2, 0).clone();
            source.setWorldChunk(-32, 64, chunk(40));
            assert store.saveAll(List.of(source));
            store.commit();
            assert TerrainSectionCodec.revision(store.worldOverview(-1, 2)) > previous;
            decoded = WorldRegion.decodeOverview(store.worldOverview(-1, 2));
            assert !decoded.acceptGroup(0, oldGroup) : "Old world group data reappeared under a newer overview";
            assert decoded.acceptGroup(1, unchanged) : "Unchanged group invalidated";
            assert Arrays.equals(store.worldGroup(-1, 2, 1), unchanged) : "Unrelated group rewritten";
            assert !source.setWorldChunk(-32, 64, chunk(40));
            assert !store.saveAll(List.of(source)) : "Identical data changed durable state";
            source.setWorldChunk(-32, 64, null);
            assert store.saveAll(List.of(source));
            store.commit();
            assert store.worldGroup(-1, 2, 0) == null && store.worldGroup(-1, 2, 1) != null;
        }
        try (var store = new TerrainSectionStore(file, identity)) {
            assert !store.read(-1, 2).hasWorldChunk(0) && store.read(-1, 2).hasWorldChunk(4);
            assert Arrays.equals(store.worldGroup(-1, 2, 1), unchanged);
            byte[] corrupt = store.worldOverview(-1, 2).clone();
            corrupt[0] ^= 1;
            try {
                WorldRegion.decodeOverview(corrupt);
                throw new AssertionError("Corrupt revision accepted");
            } catch (IOException expected) {
            }
        }
        // Worst-case incompressible data still fits the bounded raster wire section.
        try (var store = new TerrainSectionStore(file, identity)) {
            var source = new MapRegion(1, -1);
            var random = new Random(73);
            byte[][] chunks = new byte[1024][];
            for (int i = 0; i < chunks.length; i++) {
                chunks[i] = new byte[256];
                random.nextBytes(chunks[i]);
                source.setBiomeChunk(32 + (i & 31), -32 + (i >> 5), chunks[i]);
            }
            assert store.saveAll(List.of(source));
            store.commit();
            byte[] encoded = store.biomeRegion(1, -1);
            assert encoded.length <= net.rasanovum.cartography.map.terrain.TerrainSection.MAX_BYTES;
            var loaded = store.read(1, -1);
            for (int i = 0; i < chunks.length; i++) assert Arrays.equals(chunks[i], loaded.biomeChunk(i));
            byte[] malformed = new byte[128 + 255];
            malformed[0] = 1;
            try {
                MapRegion.fromSections(0, 0, TerrainSectionCodec.encode(1, malformed), new WorldRegion());
                throw new AssertionError("Malformed raster accepted");
            } catch (IOException expected) {
            }
        }
        // MVStore page compression is a per-page property, not a terrain format change.
        Path compressed = dir.resolve("compressed.mv");
        try (var original = new MVStore.Builder().fileName(file.toString()).open();
                var old = new MVStore.Builder().fileName(compressed.toString()).compress().open()) {
            for (String name : List.of("region", "approximation", "observation", "fine")) {
                old.<Long, byte[]>openMap(name).putAll(original.<Long, byte[]>openMap(name));
            }
            old.<String, String>openMap("metadata").putAll(original.<String, String>openMap("metadata"));
            old.commit();
            old.sync();
        }
        try (var store = new TerrainSectionStore(compressed, identity)) {
            assert store.read(-1, 2).hasWorldChunk(4);
            MapRegion updated = store.read(-1, 2);
            updated.setWorldChunk(-28, 64, chunk(60));
            assert store.saveAll(List.of(updated));
            store.commit();
        }
        try (var store = new TerrainSectionStore(compressed, identity)) {
            assert store.read(-1, 2).getWorldChunk(-28, 64)[0] == 60;
            assert store.read(1, -1).hasBiomeChunk(1023);
        }
        // Old client-only derived records are disposable; canonical section format remains server-compatible.
        try (var old = new MVStore.Builder().fileName(compressed.toString()).open()) {
            var metadata = old.<String, String>openMap("metadata");
            metadata.put("derivedFormat", "2");
            metadata.put("derivedPalette", "1");
            old.<Long, byte[]>openMap("pyramid-blocks").put(0L, new byte[]{ 1 });
            old.<Long, byte[]>openMap("pyramid-roots").put(0L, new byte[]{ 2 });
            old.commit();
        }
        MapRegion canonical;
        try (var store = new TerrainSectionStore(compressed, identity)) {
            canonical = store.read(-1, 2);
        }
        try (var client = new TerrainProjection(compressed, identity, 1, TerrainPyramid.RegionMip.DECODED_BYTES)) {
            var version = canonical.index().version(canonical.x, canonical.z);
            client.authorize(1, Map.of(version.key(), version), true);
            assert client.cellGrid(-1, 2, 1, 1, 9, () -> true)[0].resolved().known() == 512;
        }
        try (var migrated = new MVStore.Builder().fileName(compressed.toString()).open()) {
            assert !migrated.hasMap("pyramid-blocks");
            assert "3".equals(migrated.<String, String>openMap("metadata").get("derivedFormat"));
            assert "7".equals(migrated.<String, String>openMap("metadata").get("format"));
        }
        try (var store = new TerrainSectionStore(compressed, identity)) {
            assert store.read(-1, 2).getWorldChunk(-28, 64)[0] == 60;
        }
        try {
            new TerrainSectionStore(file, UUID.randomUUID());
            throw new AssertionError("Different world opened a cached terrain store");
        } catch (IOException expected) {
        }
        System.out.println(
                "TerrainSectionStoreTest passed: independent overview, exact group revision, no-op capture, removal, checksum, identity, reopen");
    }
    private static void recovery(Path directory) throws IOException {
        Files.createDirectories(directory);
        Path file = directory.resolve("source-v8.mv");
        byte[] corrupt = new byte[16384];
        Arrays.fill(corrupt, (byte) 0x35);
        Files.write(file, corrupt);
        try (var store = new TerrainServerStore(directory)) {
            UUID identity = store.worldIdentity();
            try (var locked = new TerrainServerStore(directory)) {
                try {
                    locked.worldIdentity();
                    throw new AssertionError("Locked store was replaced");
                } catch (IOException expected) {
                    assert identity.equals(store.worldIdentity());
                }
            }
        }
        try (var files = Files.list(directory)) {
            var backups = files.filter(path -> path.getFileName().toString().contains(".corrupt-")).toList();
            assert backups.size() == 1 && Arrays.equals(corrupt, Files.readAllBytes(backups.get(0)));
        }
    }

    private static byte[] raster(int... quadrants) {
        byte[] pixels = new byte[256];
        for (int z = 0; z < 16; z++)
            for (int x = 0; x < 16; x++)
                pixels[z * 16 + x] = (byte) quadrants[(z / 8) * 2 + x / 8];
        return pixels;
    }
}
