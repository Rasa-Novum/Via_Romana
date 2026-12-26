"""Compile the real external path rasterizer against minimal image and DTO stubs."""
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[2]
TILES = ROOT / "src/main/java/net/rasanovum/viaromana/client/integration/ExternalMapPathTiles.java"
STYLE = ROOT / "src/main/java/net/rasanovum/viaromana/client/map/PathMapStyle.java"
MAP_STYLE = ROOT / "artifacts/cartography/src/main/java/net/rasanovum/cartography/client/map/MapStyle.java"
TEST = Path(__file__).with_name("ExternalMapPathTilesTest.java")
STUBS = {
    "net/rasanovum/viaromana/util/SyncedPngTextures.java": """
        package net.rasanovum.viaromana.util;
        public final class SyncedPngTextures {
            public static int nativeColor(int rgb, int alpha) {
                return (alpha << 24) | ((rgb & 0xFF) << 16) | (rgb & 0xFF00) | ((rgb >>> 16) & 0xFF);
            }
        }
    """,
    "net/minecraft/resources/ResourceLocation.java": """
        package net.minecraft.resources;
        public record ResourceLocation(String value) {}
    """,
    "net/rasanovum/rosetta/util/RegistryCompat.java": """
        package net.rasanovum.rosetta.util;
        import net.minecraft.resources.ResourceLocation;
        public final class RegistryCompat {
            public static ResourceLocation getLocation(String value) { return new ResourceLocation(value); }
        }
    """,
    "net/fabricmc/api/EnvType.java": "package net.fabricmc.api; public enum EnvType { CLIENT }",
    "net/fabricmc/api/Environment.java": "package net.fabricmc.api; public @interface Environment { EnvType value(); }",
    "net/minecraft/core/BlockPos.java": """
        package net.minecraft.core;
        public record BlockPos(int x, int y, int z) {
            public int getX() { return x; }
            public int getY() { return y; }
            public int getZ() { return z; }
        }
    """,
    "net/rasanovum/cartography/map/TerrainScale.java": """
        package net.rasanovum.cartography.map;
        public final class TerrainScale {
            public static final double DEFAULT_TRANSITION = 1.0;
            public static final double MIN_TRANSITION = 0.5;
            public static final double MAX_TRANSITION = 2.0;
        }
    """,
    "net/rasanovum/viaromana/ViaRomanaConfig.java": """
        package net.rasanovum.viaromana;
        public final class ViaRomanaConfig {
            public static int fog_of_war_distance = 1;
            public static float cloud_density = 0.85f;
            public static float cloud_render_scale = 1.0f;
            public static float map_lod_threshold = 1.0f;
        }
    """,
    "net/rasanovum/viaromana/map/PathRasterizer.java": """
        package net.rasanovum.viaromana.map;
        import net.minecraft.core.BlockPos;
        public final class PathRasterizer {
            public record Segment(BlockPos p1, BlockPos p2) {}
        }
    """,
    "com/mojang/blaze3d/platform/NativeImage.java": """
        package com.mojang.blaze3d.platform;
        import java.util.ArrayList;
        import java.util.List;
        public final class NativeImage {
            public enum Format { RGBA }
            private static final List<NativeImage> CREATED = new ArrayList<>();
            private final int id;
            private final int width;
            private final int height;
            private final int[] pixels;
            private boolean closed;
            public NativeImage(Format format, int width, int height, boolean clear) {
                this.id = CREATED.size();
                this.width = width;
                this.height = height;
                this.pixels = new int[width * height];
                CREATED.add(this);
            }
            public static List<NativeImage> created() { return CREATED; }
            public static int nextId() { return CREATED.size(); }
            public int id() { return id; }
            public void setPixel(int x, int y, int color) {
                if (closed) throw new AssertionError("Write after close");
                pixels[y * width + x] = color;
            }
            public int getPixel(int x, int y) {
                if (closed) throw new AssertionError("Read after close");
                return pixels[y * width + x];
            }
            public void close() {
                if (closed) throw new AssertionError("Image closed twice");
                closed = true;
            }
            public boolean isClosed() { return closed; }
        }
    """,
    "net/rasanovum/rosetta/util/ClientCompat.java": """
        package net.rasanovum.rosetta.util;
        import com.mojang.blaze3d.platform.NativeImage;
        public final class ClientCompat {
            private static int failImageId = -1;
            public static void failWritesToImage(int id) { failImageId = id; }
            public static void clearFailure() { failImageId = -1; }
            public static void nativeImageSetPixel(NativeImage image, int x, int y, int color) {
                if (image.id() == failImageId) {
                    throw new IllegalStateException("synthetic pixel write failure");
                }
                image.setPixel(x, y, color);
            }
        }
    """,
}

with tempfile.TemporaryDirectory(prefix="via-romana-path-tiles-test-") as directory:
    directory = Path(directory)
    sources = [TILES, STYLE, MAP_STYLE, MAP_STYLE.with_name("MapViewportConfig.java"), TEST]
    for name, content in STUBS.items():
        path = directory / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8")
        sources.append(path)
    subprocess.run(["javac", "-d", str(directory), *(str(source) for source in sources)], check=True)
    subprocess.run(["java", "-cp", str(directory), "ExternalMapPathTilesTest"], check=True)
