"""Compile the production overlay coalescer against small client and tile stubs."""
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[2]
BAKER = ROOT / "src/main/java/net/rasanovum/viaromana/client/integration/ExternalMapOverlayBaker.java"
TEST = Path(__file__).with_name("OverlayBakerTest.java")
STUBS = {
    "net/minecraft/core/BlockPos.java": """
        package net.minecraft.core;
        public record BlockPos(int x, int y, int z) {}
    """,
    "net/rasanovum/viaromana/client/map/MapNodeInfo.java": """
        package net.rasanovum.viaromana.client.map;
        public record MapNodeInfo(String value) {}
    """,
    "net/fabricmc/api/EnvType.java": "package net.fabricmc.api; public enum EnvType { CLIENT }",
    "net/fabricmc/api/Environment.java": "package net.fabricmc.api; public @interface Environment { EnvType value(); }",
    "net/rasanovum/viaromana/ViaRomana.java": """
        package net.rasanovum.viaromana;
        public final class ViaRomana {
            public static final Logger LOGGER = new Logger();
            public static final class Logger {
                public void warn(String message, Object... values) {}
            }
        }
    """,
    "net/minecraft/client/Minecraft.java": """
        package net.minecraft.client;
        import java.util.concurrent.BlockingQueue;
        import java.util.concurrent.LinkedBlockingQueue;
        import java.util.concurrent.TimeUnit;
        public final class Minecraft {
            private static final Minecraft INSTANCE = new Minecraft();
            private final BlockingQueue<Runnable> callbacks = new LinkedBlockingQueue<>();
            public static Minecraft getInstance() { return INSTANCE; }
            public void execute(Runnable callback) { callbacks.add(callback); }
            public void awaitCallback() throws Exception {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (callbacks.isEmpty() && System.nanoTime() < deadline) Thread.sleep(5);
                if (callbacks.isEmpty()) throw new AssertionError("Timed out waiting for client callback");
            }
            public void drain() {
                Runnable callback;
                while ((callback = callbacks.poll()) != null) callback.run();
            }
        }
    """,
    "net/rasanovum/cartography/map/storage/ClientMapManager.java": """
        package net.rasanovum.cartography.map.storage;
        import java.util.concurrent.CompletableFuture;
        import java.util.concurrent.ExecutorService;
        import java.util.concurrent.Executors;
        import java.util.function.Supplier;
        public final class ClientMapManager {
            private static final ClientMapManager INSTANCE = new ClientMapManager();
            private final ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
                Thread thread = new Thread(task, "overlay-test-worker");
                thread.setDaemon(true);
                return thread;
            });
            public static ClientMapManager getInstance() { return INSTANCE; }
            public <T> CompletableFuture<T> prepareOverlay(Supplier<T> task) {
                return CompletableFuture.supplyAsync(task, worker);
            }
        }
    """,
    "net/rasanovum/viaromana/client/integration/ExternalMapOverlayData.java": """
        package net.rasanovum.viaromana.client.integration;
        import java.util.List;
        import java.util.UUID;
        import java.util.Map;
        import net.minecraft.core.BlockPos;
        import net.rasanovum.viaromana.client.map.MapNodeInfo;
        public record ExternalMapOverlayData(List<NetworkOverlay> networks,
                List<UUID> deletedScopeIds, boolean fullClear) {
            public record NetworkOverlay(UUID id, Map<BlockPos, MapNodeInfo> nodes, String destinations) {}
        }
    """,
    "net/rasanovum/viaromana/map/PathRasterizer.java": """
        package net.rasanovum.viaromana.map;
        import java.util.List;
        import java.util.Map;
        import net.minecraft.core.BlockPos;
        import net.rasanovum.viaromana.client.map.MapNodeInfo;
        public final class PathRasterizer {
            public record Segment(String value) {}
            public static List<Segment> buildStableSegments(Map<BlockPos, MapNodeInfo> nodes) {
                if (!Thread.currentThread().getName().equals("overlay-test-worker")) {
                    throw new AssertionError("Segments must be built on the worker");
                }
                return List.of(new Segment(nodes.values().iterator().next().value()));
            }
        }
    """,
    "net/rasanovum/viaromana/client/integration/ExternalMapPathTiles.java": """
        package net.rasanovum.viaromana.client.integration;
        import java.util.List;
        import java.util.Set;
        import net.rasanovum.viaromana.map.PathRasterizer;
        import java.util.concurrent.CountDownLatch;
        import java.util.concurrent.TimeUnit;
        public final class ExternalMapPathTiles {
            public static volatile int bakeCalls;
            public static volatile int closedImages;
            private static volatile CountDownLatch blocked;
            private static volatile CountDownLatch release;
            private static volatile int failAt;
            public static void blockNext() {
                blocked = new CountDownLatch(1);
                release = new CountDownLatch(1);
            }
            public static void awaitBlocked() throws Exception {
                if (!blocked.await(5, TimeUnit.SECONDS)) throw new AssertionError("Bake did not block");
            }
            public static void release() { release.countDown(); }
            public static void failOnSecondNextBake() { failAt = bakeCalls + 2; }
            public static void forEachOccupiedTile(PathRasterizer.Segment segment, java.util.function.Consumer<PathTile> accept) {
                if (segment.value().equals("huge")) {
                    for (int x = 0; x < 2048; x++) accept.accept(new PathTile(x, 0));
                } else if (segment.value().startsWith("tile-")) {
                    accept.accept(new PathTile(Integer.parseInt(segment.value().substring(5)), 0));
                } else {
                    accept.accept(new PathTile(0, 0));
                }
            }
            public static Set<PathTile> changedTiles(
                    List<PathRasterizer.Segment> previous, List<PathRasterizer.Segment> current) {
                return !previous.equals(current) ? Set.of(new PathTile(0, 0)) : Set.of();
            }
            public static List<BakedPathTile> bakeTiles(
                    List<PathRasterizer.Segment> segments, Set<PathTile> tiles) {
                bakeCalls++;
                CountDownLatch wait = release;
                if (wait != null) {
                    blocked.countDown();
                    try {
                        if (!wait.await(5, TimeUnit.SECONDS)) throw new AssertionError("Bake not released");
                    } catch (InterruptedException exception) {
                        throw new AssertionError(exception);
                    }
                    release = null;
                }
                if (bakeCalls == failAt) throw new IllegalStateException("synthetic partial failure");
                return tiles.stream().map(tile -> new BakedPathTile(new Image())).toList();
            }
            public record PathTile(int x, int z) {
                public long distanceSquared(PathTile other) { return (long) (x - other.x) * (x - other.x); }
            }
            public static final class Image {
                private boolean closed;
                public void close() {
                    if (closed) throw new AssertionError("Image closed twice");
                    closed = true;
                    closedImages++;
                }
            }
            public static final class BakedPathTile {
                private final Image image;
                private boolean claimed;
                public BakedPathTile(Image image) { this.image = image; }
                public void claim() { claimed = true; }
                public void closeUnclaimed() { if (!claimed) image.close(); }
            }
        }
    """,
}

with tempfile.TemporaryDirectory(prefix="via-romana-overlay-test-") as directory:
    directory = Path(directory)
    sources = [BAKER, TEST]
    for name, content in STUBS.items():
        path = directory / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8")
        sources.append(path)
    subprocess.run(["javac", "-d", str(directory), *(str(source) for source in sources)], check=True)
    subprocess.run(["java", "-cp", str(directory), "OverlayBakerTest"], check=True)
