import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.client.Minecraft;
import net.rasanovum.cartography.client.gui.MapView;
import net.rasanovum.cartography.map.*;
import net.rasanovum.cartography.map.storage.*;
import net.rasanovum.cartography.map.terrain.*;
import net.rasanovum.cartography.network.packets.*;
import net.rasanovum.rosetta.network.RosettaNetwork;

public final class TerrainClientTest {
    private static final Minecraft GAME = Minecraft.getInstance();
    private static final ClientMapManager CLIENT = ClientMapManager.getInstance();

    public static void main(String[] args) throws Exception {
        GAME.gameDirectory = Files.createTempDirectory("terrain-client-").toFile();
        UUID identity = UUID.randomUUID();
        var region = new MapRegion(0, 0);
        region.setBiomeChunk(0, 0, raster(40, 40, 40, 40));
        region.setWorldChunk(0, 0, worldRaster(84));
        var version = region.index().version(0, 0);
        var next = new MapRegionVersion(1, 0, 0, 1, true);
        try (var store = new TerrainServerStore(Files.createTempDirectory("terrain-server-"))) {
            store.saveSources(List.of(region));
            // Overlay composition must not stall the canonical terrain worker.
            var enteredOverlay = new CountDownLatch(1);
            var releaseOverlay = new CountDownLatch(1);
            var overlay = CLIENT.prepareOverlay(() -> {
                enteredOverlay.countDown();
                try {
                    if (!releaseOverlay.await(15, TimeUnit.SECONDS)) throw new AssertionError("Overlay timed out");
                } catch (InterruptedException error) {
                    throw new AssertionError(error);
                }
                return true;
            });
            try {
                assert enteredOverlay.await(5, TimeUnit.SECONDS);
                CLIENT.acceptManifest(new MapManifestS2C(GAME.level.dimension(), identity, 1, 0, 1, false, List.of(version), List.of()));
                CLIENT.acceptManifest(new MapManifestS2C(GAME.level.dimension(), identity, 1, 0, 0, false, List.of(next), List.of()));
                CLIENT.acceptSection(MapSectionS2C.finished(1, 1));
                until(CLIENT::isValidated);
                assert !overlay.isDone() : "Overlay must remain independent of manifest processing";
            } finally {
                releaseOverlay.countDown();
            }
            assert overlay.get(5, TimeUnit.SECONDS);
            assert CLIENT.isAuthorized(1, 0);
            until(() -> {
                CLIENT.tick();
                return RosettaNetwork.sent.stream().anyMatch(packet -> packet instanceof MapSectionRequestC2S r && !r.entries().isEmpty());
            });
            var request = (MapSectionRequestC2S) RosettaNetwork.sent.get(RosettaNetwork.sent.size() - 1);
            for (var entry : request.entries()) {
                if (entry.x() != 0 || entry.z() != 0) continue;
                byte[] encoded = store.readSection(0, 0, entry.section(), entry.revision());
                CLIENT.acceptSection(
                        new MapSectionS2C(1, request.batch(), 0, 0, entry.section(), entry.revision(), encoded.length, 0, encoded));
            }
            CLIENT.acceptSection(MapSectionS2C.finished(1, request.batch()));
            int beforeWorldBatch = RosettaNetwork.sent.size();
            until(() -> {
                CLIENT.tick();
                return RosettaNetwork.sent.size() > beforeWorldBatch;
            });
            var worldRequest = (MapSectionRequestC2S) RosettaNetwork.sent.get(RosettaNetwork.sent.size() - 1);
            assert worldRequest.entries().stream()
                    .anyMatch(e -> e.x() == 0 && e.z() == 0 && e.section() == TerrainSection.FIRST_WORLD_GROUP)
                    : "Background sync did not request missing world groups";
            for (var entry : worldRequest.entries()) {
                if (entry.x() != 0 || entry.z() != 0) continue;
                byte[] encoded = store.readSection(0, 0, entry.section(), entry.revision());
                CLIENT.acceptSection(
                        new MapSectionS2C(1, worldRequest.batch(), 0, 0, entry.section(), entry.revision(), encoded.length, 0, encoded));
            }
            CLIENT.acceptSection(MapSectionS2C.finished(1, worldRequest.batch()));
            // Staging is queued behind acceptance on the same terrain worker.
            var fineKey = TerrainTile.Key.at(0, 0, 0);
            var fine = CLIENT.stage(fineKey).get(5, TimeUnit.SECONDS);
            assert fine.populated() && (fine.fields()[fine.index(0, 0)] >>> 24) == 255
                    : "Background-synced world group did not render at L0";
            var key = TerrainTile.Key.at(0, 0, 4);
            var first = CLIENT.stage(key).get(5, TimeUnit.SECONDS);
            assert first.populated() && first.resolved()[first.index(0, 0)] >>> 24 == 255
                    : "Canonical biome coverage disappeared at aggregated LOD";
            // The real manager is reopened against persisted packed source.
            CLIENT.clear();
            CLIENT.acceptManifest(new MapManifestS2C(GAME.level.dimension(), identity, 2, 0, 1, false, List.of(version), List.of()));
            until(CLIENT::isValidated);
            var reopened = CLIENT.stage(key).get(5, TimeUnit.SECONDS);
            assert reopened.populated();
            assert Arrays.equals(first.resolved(), reopened.resolved()) : "Warm aggregate changed";
            CLIENT.acceptManifest(new MapManifestS2C(GAME.level.dimension(), identity, 2, 0, 0, false, List.of(), List.of(version.key())));
            until(() -> !CLIENT.isAuthorized(0, 0));
            var revoked = CLIENT.stage(key).get(5, TimeUnit.SECONDS);
            assert !revoked.populated() : "Revoked terrain was staged";
            until(() -> {
                CLIENT.tick();
                return CLIENT.isWarmupReady();
            });
            try (var view = new MapView(); var other = new MapView()) {
                var area = new MapArea(GAME.level.dimension(), 0, 0, 255, 255);
                for (int i = 0; i < 2; i++) {
                    view.show(area);
                    view.update();
                    CLIENT.tick();
                    assert !CLIENT.isWarmupReady() : "Visible map did not pause warmup";
                    view.suspend();
                    until(() -> {
                        CLIENT.tick();
                        return CLIENT.isWarmupReady();
                    });
                }
                view.show(area);
                view.update();
                other.show(area);
                other.update();
                CLIENT.clear();
                assert !view.isVisible() && !other.isVisible();
            }
        }
        System.out.println("TerrainClientTest passed: palette-independent manifest, pending delta, pull, warm aggregation, revocation");
    }

    private static void until(java.util.function.BooleanSupplier condition) throws Exception {
        long end = System.nanoTime() + 10_000_000_000L;
        while (System.nanoTime() < end) {
            GAME.drain();
            if (condition.getAsBoolean()) return;
            Thread.sleep(10);
        }
        throw new AssertionError("Client operation timed out");
    }
    private static byte[] worldRaster(int color) {
        byte[] pixels = new byte[TerrainSampleCodec.CHUNK_BYTES];
        Arrays.fill(pixels, 0, 256, (byte) color);
        return pixels;
    }

    private static byte[] raster(int... quadrants) {
        byte[] pixels = new byte[256];
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                pixels[z * 16 + x] = (byte) quadrants[(z / 8) * 2 + x / 8];
            }
        }
        return pixels;
    }
}
