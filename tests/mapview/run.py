"""Headless tests of production sampling, shader bindings and view ownership.

Only Minecraft, upload and manager boundaries are replaced. The compositor, persistent
cache, metadata and MapView are compiled from the working source, not copied implementations.
The compositor suite uses packed color IDs directly to check dry and submerged biome samples.
Run with Python 3 and JDK 17+ on PATH: python tests/mapview/run.py
"""
import json
import math
from pathlib import Path
import re
import subprocess
import sys
import os
from dependencies import mvstore_jar

ROOT = Path(__file__).resolve().parents[2]
BUILD = ROOT / "build/map-view-tests"
SOURCES = ROOT / "artifacts/cartography/src/main/java/net/rasanovum/cartography"
STUBS = {
    "net/rasanovum/cartography/MapSettings.java": """package net.rasanovum.cartography; public record MapSettings(String storageNamespace) { public static final MapSettings DEFAULT = new MapSettings("via_romana"); }""",
    "net/fabricmc/api/EnvType.java": "package net.fabricmc.api; public enum EnvType { CLIENT }",
    "net/fabricmc/api/Environment.java": "package net.fabricmc.api; public @interface Environment { EnvType value(); }",
    "net/minecraft/world/level/Level.java": "package net.minecraft.world.level; public class Level {}",
    "net/minecraft/core/BlockPos.java": "package net.minecraft.core; public record BlockPos(int x, int y, int z) { public int getX() { return x; } public int getZ() { return z; } }",
    "net/minecraft/resources/ResourceKey.java": "package net.minecraft.resources; public record ResourceKey<T>(String name) {}",
    "net/minecraft/resources/ResourceLocation.java": """package net.minecraft.resources; public record ResourceLocation(String name) {
        public static ResourceLocation tryParse(String value) { return value.matches("[a-z0-9_.-]+:[a-z0-9_./-]+") ? new ResourceLocation(value) : null; }
        public String toString() { return name; }
    }""",
    "net/minecraft/world/level/material/MapColor.java": """package net.minecraft.world.level.material;
        public class MapColor {
            public final int id, col;
            public static final MapColor WATER = new MapColor(12);
            private MapColor(int id) { this.id = id; this.col = (id * 0x8273b1) & 0xffffff; }
            public static MapColor byId(int id) { return new MapColor(id); }
        }""",
    "net/minecraft/network/FriendlyByteBuf.java": """package net.minecraft.network;
        public class FriendlyByteBuf {
            public boolean readBoolean() { throw new UnsupportedOperationException(); }
            public void writeBoolean(boolean value) { throw new UnsupportedOperationException(); }
            public int readInt() { throw new UnsupportedOperationException(); }
            public int readVarInt() { throw new UnsupportedOperationException(); }
            public long readLong() { throw new UnsupportedOperationException(); }
            public void writeInt(int value) { throw new UnsupportedOperationException(); }
            public void writeVarInt(int value) { throw new UnsupportedOperationException(); }
            public void writeLong(long value) { throw new UnsupportedOperationException(); }
        }""",
    "net/minecraft/client/Minecraft.java": """package net.minecraft.client;
        public class Minecraft implements java.util.concurrent.Executor {
            private static final Minecraft INSTANCE = new Minecraft();
            public static Minecraft getInstance() { return INSTANCE; }
            public Object getSingleplayerServer() { return null; }
            public Object getTextureManager() { return this; }
            public void execute(Runnable task) { task.run(); }
        }""",
    "net/rasanovum/cartography/Cartography.java": """package net.rasanovum.cartography;
        public class Cartography {
            public static final Cartography LOGGER = new Cartography();
            public static MapSettings settings() { return MapSettings.DEFAULT; }
            public static void log(int level, String message, Object... values) {}
            public static final java.util.List<Object[]> debugLogs = new java.util.ArrayList<>();
            public void info(String message, Object... values) {}
            public void debug(String message, Object... values) {
                debugLogs.add(values);
            }
            public void warn(String message, Object... values) {}
            public void error(String message, Throwable error) { throw new AssertionError(message, error); }
        }""",
    "net/rasanovum/cartography/client/map/MapViewportConfig.java": """package net.rasanovum.cartography.client.map;
        import java.util.List;
        import net.minecraft.resources.ResourceLocation;
        public final class MapViewportConfig {
            public record TileSet(List<ResourceLocation> corners, List<ResourceLocation> edges, List<ResourceLocation> centers, int tilePixels) {}
        }""",
}

def run_suite(stubs, tests, suffix, real_region=False, real_stream=False, extra_sources=()):
    if real_region and "net/rasanovum/cartography/map/ServerMaps.java" not in stubs:
        stubs = stubs | {"net/rasanovum/cartography/map/ServerMaps.java":
            "package net.rasanovum.cartography.map; public final class ServerMaps { static void runParallel(int n,Runnable job){job.run();} }"}
    if real_region and "net/minecraft/server/MinecraftServer.java" not in stubs:
        stubs = stubs | {"net/minecraft/server/MinecraftServer.java":
            "package net.minecraft.server; public class MinecraftServer {}"}
    sources = []
    for name, content in stubs.items():
        path = BUILD / suffix / "stubs" / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8")
        sources.append(path)
    sources += [SOURCES / name for name in [
        "util/PerformanceEvent.java", "client/gui/MapCoordinateSystem.java",
        "map/MapArea.java", "map/MapCoverage.java", "map/MapRegionVersion.java", "map/TerrainSampleCodec.java",
        "map/terrain/TerrainSectionCodec.java", "map/terrain/TerrainSection.java", "map/terrain/TerrainTile.java", "map/biome/BiomeModel.java",
        "map/TerrainScale.java", "map/TerrainClearing.java",
        "map/TerrainStreamQueue.java", "map/BiomePalette.java",
    ]]
    if real_stream:
        sources += [SOURCES / name for name in ["map/MapSource.java", "map/TerrainStreamService.java", "client/map/MapScene.java", "client/map/MapVectorPath.java", "client/map/MapVectorStyle.java", "client/map/MapVectorLayer.java", "client/map/MapVectorTriangulation.java"]]
    if real_region:
        sources += [SOURCES / "map/storage/MapRegion.java", SOURCES / "map/storage/TerrainServerStore.java", SOURCES / "map/storage/ServerMapManager.java", SOURCES / "map/storage/WorldRegion.java", SOURCES / "map/storage/TerrainSectionStore.java", SOURCES / "map/storage/TerrainProjection.java", *[p for p in (SOURCES / "map/terrain").glob("*.java") if p.name not in ("TerrainSectionCodec.java", "TerrainSection.java", "TerrainTile.java")]]
    if real_region:
        sources += [SOURCES / name for name in ["map/TerrainTileStage.java", "map/LandDistanceField.java", "map/BiomeRaster.java", "map/biome/ServerBiomeGpu.java"]]
    sources += [SOURCES / name for name in extra_sources]
    sources += [Path(__file__).parent / (name.rsplit(".", 1)[-1] + ".java") for name in tests]
    classes = BUILD / suffix / "classes"
    classes.mkdir(parents=True, exist_ok=True)
    classpath = os.pathsep.join([str(classes), str(mvstore_jar())]) if real_region else str(classes)
    subprocess.run(["javac", "--release", "17", "-cp", classpath, "-d", str(classes), *map(str, sources)], check=True)
    for test in tests:
        subprocess.run(["java", "-ea", "-cp", classpath, test], cwd=BUILD, check=True)


run_suite(STUBS, ["PerformanceEventTest"], "view")

camera_stubs = STUBS | {
    "net/minecraft/client/gui/GuiGraphics.java": "package net.minecraft.client.gui; public class GuiGraphics {}",
    "net/rasanovum/rosetta/client/gui/GuiCompat.java": """package net.rasanovum.rosetta.client.gui;
        import net.minecraft.client.gui.GuiGraphics;
        public class GuiCompat {
            public static void enableScissor(GuiGraphics graphics, int x0, int y0, int x1, int y1) {}
            public static void disableScissor(GuiGraphics graphics) {}
        }""",
}
run_suite(camera_stubs, ["net.rasanovum.cartography.client.gui.MapCameraTest"], "camera",
          extra_sources=["client/gui/MapViewport.java", "client/gui/MapCameraEase.java", "client/gui/MapSubplane.java"])

atmosphere_stubs = STUBS | {
    "net/minecraft/client/multiplayer/ClientLevel.java": """package net.minecraft.client.multiplayer;
        import net.minecraft.client.renderer.DimensionSpecialEffects;
        import net.minecraft.world.level.dimension.DimensionType;
        import net.minecraft.world.phys.Vec3;
        public record ClientLevel(DimensionSpecialEffects effects, Vec3 cloudColor, DimensionType dimensionType,
                                  float skyDarken, int skyFlashTime, float timeOfDay, float rainLevel) {
            public Vec3 getCloudColor(float partialTick) {
                checkPartialTick(partialTick);
                if (effects == null || Float.isNaN(effects.getCloudHeight())) throw new AssertionError("No clouds");
                return cloudColor;
            }
            public float getSkyDarken(float partialTick) {
                checkPartialTick(partialTick);
                if (!dimensionType.hasSkyLight() || skyFlashTime > 0) throw new AssertionError("No sky-darken lookup needed");
                return skyDarken;
            }
            public int getSkyFlashTime() { return skyFlashTime; }
            public float getTimeOfDay(float partialTick) {
                checkPartialTick(partialTick);
                if (!dimensionType.hasSkyLight()) throw new AssertionError("No sky");
                return timeOfDay;
            }
            public float getRainLevel(float partialTick) {
                checkPartialTick(partialTick);
                if (!dimensionType.hasSkyLight()) throw new AssertionError("No sky");
                return rainLevel;
            }
            private static void checkPartialTick(float partialTick) {
                if (partialTick != 1.0f) throw new AssertionError(partialTick);
            }
        }""",
    "net/minecraft/client/renderer/DimensionSpecialEffects.java": """package net.minecraft.client.renderer;
        public record DimensionSpecialEffects(float cloudHeight, float[] sunriseColor) {
            public float getCloudHeight() { return cloudHeight; }
            public float[] getSunriseColor(float timeOfDay, float partialTick) {
                if (timeOfDay != 0.9f || partialTick != 1.0f) throw new AssertionError("Incorrect sunrise time");
                return sunriseColor;
            }
        }""",
    "net/minecraft/world/level/dimension/DimensionType.java": """package net.minecraft.world.level.dimension;
        public record DimensionType(boolean hasSkyLight) {}""",
    "net/minecraft/world/phys/Vec3.java": """package net.minecraft.world.phys;
        public final class Vec3 {
            public final double x, y, z;
            public Vec3(double x, double y, double z) { this.x = x; this.y = y; this.z = z; }
        }""",
}
renderer = (SOURCES / "client/gui/MapRenderer.java").read_text(encoding="utf-8")
# Exercise the real surface and renderer state transitions without a GL context.
def renderer_section(start, end):
    first = renderer.index(start)
    return renderer[first:renderer.index(end, first)]

screen_stubs = camera_stubs | {
    "net/rasanovum/rosetta/util/RegistryCompat.java": """package net.rasanovum.rosetta.util;
        import net.minecraft.resources.ResourceLocation;
        public class RegistryCompat { public static ResourceLocation getLocation(String s) { return new ResourceLocation(s); } }""",
    "net/rasanovum/cartography/client/map/MapScene.java": """package net.rasanovum.cartography.client.map;
        import net.rasanovum.cartography.map.MapArea;
        import net.minecraft.resources.ResourceKey;
        public class MapScene {
            private final MapArea area = new MapArea(new ResourceKey<>("overworld"), 0, 0, 199, 199);
            public MapArea area() { return area; }
        }""",
    "net/rasanovum/cartography/client/gui/MapOverlayContext.java": """package net.rasanovum.cartography.client.gui;
        public record MapOverlayContext(Object graphics, MapSurface surface, MapViewport viewport,
                                        float progress, int mouseX, int mouseY, float deltaSeconds) {}""",
    "net/rasanovum/cartography/client/gui/MapParchment.java": """package net.rasanovum.cartography.client.gui;
        import net.rasanovum.cartography.client.map.MapViewportConfig;
        import net.rasanovum.cartography.map.MapArea;
        final class MapParchment {
            record BackgroundLayout(int tilesWide, int tilesHigh, int tileSize) {
                static BackgroundLayout forMap(MapArea area, MapViewportConfig.TileSet tiles) {
                    return new BackgroundLayout(3, 3, 64);
                }
            }
            static void clearCache() {}
        }""",
    "net/rasanovum/cartography/client/gui/MapRenderer.java": """package net.rasanovum.cartography.client.gui;
        import java.util.*;
        import java.util.function.*;
        import net.minecraft.client.gui.GuiGraphics;
        import net.minecraft.core.BlockPos;
        import net.rasanovum.cartography.client.map.*;
        import net.rasanovum.cartography.map.MapArea;
        import net.rasanovum.cartography.map.TerrainScale;
        import net.rasanovum.cartography.map.terrain.TerrainTile;
        import net.minecraft.resources.ResourceKey;
        import net.minecraft.world.level.Level;
        public class MapRenderer {
            record ViewState(MapCoordinateSystem camera, MapCoordinateSystem targetCamera,
                             MapViewport.EdgeCutout topCutout, MapViewport.EdgeCutout bottomCutout) {}
            static int gpuWarmups;
            static int atlasEnsures;
            static boolean shaderLoaded = true;
            static boolean inWorld = true;
            static boolean warmGpu(Minecraft minecraft) {
                if (!shaderLoaded) return false;
                ClientMapManager.getInstance().tiles().atlas().ensurePlanes();
                gpuWarmups++;
                return true;
            }
            static class Minecraft {
                Object level = inWorld ? new Object() : null;
                Object player = level;
                static Minecraft getInstance() { return new Minecraft(); }
                Minecraft getWindow() { return this; }
                int getGuiScaledWidth() { return 800; }
                int getScreenWidth() { return 1600; }
                int getGuiScaledHeight() { return 600; }
            }
            static class ClientMapManager {
                static final ClientMapManager INSTANCE = new ClientMapManager();
                static ClientMapManager getInstance() { return INSTANCE; }
                final Tiles tiles = new Tiles();
                boolean ready;
                int checks;
                boolean isWarmupReady() { checks++; return ready; }
                ResourceKey<Level> dimension() { return new ResourceKey<>("overworld"); }
                Tiles tiles() { return tiles; }
            }
            static class Tiles {
                boolean done;
                int areas;
                Tiles atlas() { return this; }
                void ensurePlanes() { atlasEnsures++; }
                int warmupLimit() { return 2; }
                void resetWarmup() { done = false; }
                boolean warmupDone() { return done; }
                void warm(Supplier<Set<TerrainTile.Key>> plan) { done = plan.get() != null; }
                void addWarmupKeys(Set<TerrainTile.Key> keys, long x, long z, long x1, long z1, int level, int limit) {
                    areas++;
                    keys.add(TerrainTile.Key.at(x, z, level));
                }
            }
            """ + renderer_section("    private static List<MapArea> warmupAreas", "    private static MapScene warmupScene()") + """
            """ + renderer_section("    public static void clearCache()", "    public LightTint overlayTint") + """
            boolean isClosed;
            int suspends;
            Object metadata, scene, composedPlane, uploadedSelection;
            MapRenderer pathOverlay = this, clearingMask = this;
            RunnableAudit audit = new RunnableAudit();
            static class RunnableAudit { void suspend() {} }
            class View { void suspend() { suspends++; } }
            View view = new View();
            void clearOverlayTints() {}
            void clearLightCache() {}
            void setScene(Object value) {}
            MapViewport lastViewport;
            MapRenderer(Supplier<MapStyle> style) {}
            void close() { isClosed = true; }
            boolean isReady() { return metadata != null; }
            boolean ensureReady(GuiGraphics graphics, MapScene value, MapViewportConfig config, ViewState viewState, int x, int y, int w, int h) {
                if (isClosed) throw new AssertionError("closed renderer");
                metadata = value.area();
                return true;
            }
            MapViewport renderFrame(GuiGraphics graphics, MapScene value, ViewState viewState, int x, int y, int w, int h,
                    float progress, MapViewportConfig config, BiConsumer<GuiGraphics, MapViewport> overlays) {
                lastViewport = new MapViewport(null, x, y, w, h, 0, config.opacity(), viewState.topCutout(), viewState.bottomCutout());
                if (overlays != null) overlays.accept(graphics, lastViewport);
                return lastViewport;
            }
            MapViewport resolveViewport(int x, int y, int w, int h, MapViewportConfig config, ViewState viewState) {
                return lastViewport;
            }
            """ + renderer_section("    boolean isClosed()", "    MapViewport renderFrame(") + """
            """ + renderer_section("    public MapViewport viewport()", "    MapViewport resolveViewport(") + """
        }""",
}
del screen_stubs["net/rasanovum/cartography/client/map/MapViewportConfig.java"]
run_suite(screen_stubs, ["net.rasanovum.cartography.client.gui.MapScreenTest"], "screen",
          extra_sources=["client/gui/MapSurface.java", "client/gui/MapViewport.java", "client/gui/MapCameraEase.java",
                         "client/gui/MapOverlay.java", "client/map/MapViewportConfig.java", "client/map/MapStyle.java"])

# Compile the production tint record without loading MapRenderer's GPU dependencies.
light_tint = re.search(r"public record LightTint[^\n]*\n.*?\n    \}", renderer, re.S).group(0)
atmosphere_stubs.update({
    "net/rasanovum/cartography/client/gui/MapRenderer.java": f"""package net.rasanovum.cartography.client.gui;
        public class MapRenderer {{ {light_tint} }}""",
    "net/minecraft/client/Minecraft.java": STUBS["net/minecraft/client/Minecraft.java"].replace(
        "private static final Minecraft INSTANCE", """public net.minecraft.client.multiplayer.ClientLevel level;
            public net.minecraft.client.renderer.GameRenderer gameRenderer;
            private static final Minecraft INSTANCE"""),
    "net/minecraft/client/renderer/GameRenderer.java": """package net.minecraft.client.renderer;
        public record GameRenderer(LightTexture lightTexture) {}""",
    "net/minecraft/client/renderer/LightTexture.java": """package net.minecraft.client.renderer;
        public record LightTexture(com.mojang.blaze3d.platform.NativeImage cartography$getLightPixels)
                implements net.rasanovum.cartography.mixins.client.LightTextureAccessor {}""",
    "net/rasanovum/cartography/mixins/client/LightTextureAccessor.java": """package net.rasanovum.cartography.mixins.client;
        public interface LightTextureAccessor {
            com.mojang.blaze3d.platform.NativeImage cartography$getLightPixels();
        }""",
    "com/mojang/blaze3d/platform/NativeImage.java": """package com.mojang.blaze3d.platform;
        public record NativeImage(int getWidth, int getHeight, int... pixels) {
            public int getPixelRGBA(int x, int y) {
                if (x < 0 || x >= getWidth || y < 0 || y >= getHeight) {
                    throw new AssertionError("Incorrect lightmap coordinates");
                }
                return pixels[y * getWidth + x];
            }
        }""",
})
run_suite(atmosphere_stubs, ["net.rasanovum.cartography.client.gui.MapAtmosphereSampleTest",
                            "net.rasanovum.cartography.client.gui.MapOverlayTintTest"], "atmosphere",
          extra_sources=["client/gui/MapAtmosphereSample.java", "client/gui/MapOverlayTint.java", "client/gui/CandlelitCompat.java"])

shaders = ROOT / "artifacts/cartography/src/main/resources/assets/cartography/shaders/core"
def assert_shader_bindings(name, samplers, uniforms, writer, buffer_size, legacy_extra_uniforms=()):
    legacy_json = json.loads((shaders / (name + ".json")).read_text(encoding="utf-8"))
    legacy_uniforms = [uniform for uniform in legacy_json["uniforms"] if uniform["type"] == "float"]
    assert [uniform["name"] for uniform in legacy_uniforms] == list(legacy_extra_uniforms) + uniforms
    assert all(uniform["count"] == len(uniform["values"]) == 4 for uniform in legacy_uniforms)
    assert [sampler["name"] for sampler in legacy_json["samplers"]] == samplers
    legacy_fragment = (shaders / (name + ".fsh")).read_text(encoding="utf-8")
    assert re.findall(r"uniform sampler2D (\w+);", legacy_fragment) == samplers
    assert re.findall(r"uniform vec4 (\w+);", legacy_fragment) == list(legacy_extra_uniforms) + uniforms
    pipeline = (shaders / (name + "_pipeline.fsh")).read_text(encoding="utf-8")
    assert re.findall(r"uniform sampler2D (\w+);", pipeline) == samplers
    uniform_block = re.search(r"layout\(std140\) uniform MapUniforms\s*\{([^}]+)\}", pipeline).group(1)
    assert re.findall(r"vec4 (\w+);", uniform_block) == uniforms
    pipeline_samplers = re.search(name.upper() + r'_PIPELINE = .*?new String\[\] \{([^}]+)\}', renderer, re.S).group(1)
    assert re.findall(r'"(Sampler\d+)"', pipeline_samplers) == samplers
    writer_body = renderer.split("private void " + writer, 1)[1].split("\n    }", 1)[0]
    assert list(dict.fromkeys(re.findall(r'(?:uniforms.set\(|writeCutoutUniform\(uniforms, )"(\w+)"', writer_body))) == uniforms
    assert int(re.search(buffer_size + r" = (\d+) \* 16;", renderer).group(1)) == len(uniforms)

assert_shader_bindings("map_composite", [f"Sampler{slot}" for slot in (0, 1, 2, 3, 4, 5, 6, 7, 8, 9)], [
    "TerrainParams", "PlaneGrid", "ScopeBounds", "PlaneUnits", "WeatherParams", "CloudColorParams", "SunsetColorParams", "CameraParams", "SunParams",
], "writeWorldUniforms", "MAP_UNIFORM_BYTES")
assert_shader_bindings("map_blit", ["Sampler0", "Sampler1", "Sampler2"],
                       ["SourceUV", "BackgroundGrid", "FadeBounds", "BlitParams", "CutoutBounds", "BottomCutoutBounds"],
                       "writeBlitUniforms", "BLIT_UNIFORM_BYTES", ["ColorModulator"])
composite_defaults = {u["name"]: u["values"] for u in json.loads(
    (shaders / "map_composite.json").read_text(encoding="utf-8"))["uniforms"]}
assert composite_defaults["CameraParams"] == [0, 0, 0, 0]
assert composite_defaults["SunParams"] == [0, 1, 0.8, 0.8]
body = (shaders / "map_composite_body.glsl").read_text(encoding="utf-8")
assert 'uniforms.set("CameraParams", cameraCenterX, cameraCenterZ, (float) pageTableRootLevel, cloudMode);' in renderer
assert 'uniforms.set("SunParams", sun.dirX(), sun.dirZ(), sun.elevation(), sun.strength());' in renderer
assert "info.worldX(viewport.clipX() + viewport.clipWidth() * 0.5)" in renderer
assert "info.worldZ(viewport.clipY() + viewport.clipHeight() * 0.5)" in renderer
assert "float cloudDensity = atmosphere.hasClouds() ? draw.style().cloudDensity() : 0.0f;" in renderer
assert not any(name in body for name in ("LdParams", "LdBlurRadiusBlocks", "blurredLdColour", "ldColour"))
removed_cloud_controls = ("CloudParams", "CloudVolumeParams", "CloudPixelated", "CloudPixelGrid",
                          "CloudOpacity", "CloudScale", "CloudHeight")
for source in (renderer, body, *( (shaders / f"map_composite{suffix}").read_text(encoding="utf-8")
                                 for suffix in (".json", ".fsh", "_pipeline.fsh"))):
    assert not any(name in source for name in removed_cloud_controls)
assert "#define CameraCenter CameraParams.xy" in body
assert "#define CloudPathClearing" not in body
organic_clearing = body.split("float organicClearing(", 1)[1].split("\n}", 1)[0]
assert "clamp(clearing + warp.x * 0.60 * clearing * (1.0 - clearing), 0.0, 1.0) * CloudPathClearing" in organic_clearing
cloud_layer = body.split("vec4 cloudLayer(", 1)[1].split("\n}", 1)[0]
cloud_shadow = body.split("float cloudGroundShadow(", 1)[1].split("\n}", 1)[0]
for cloud in (cloud_layer, cloud_shadow):
    assert "float pathReduction = organicClearing(clearing, warp);" in cloud
    assert "float densityPotential = seaPotential * (1.0 - pathReduction);" in cloud
    assert "cloudThreshold(densityPotential)" in cloud
    assert "float alphaPotential = seaPotential * (1.0 - pathReduction * 0.45);" in cloud
for name, value in (("CloudEdgeSoftness", "0.12"), ("CloudPathClearing", "0.35"), ("CloudShadowStrength", "0.8"),
                    ("CloudOpticalDepth", "1.125"), ("CloudShadowAltitude", "60.0"),
                    ("CloudSelfShadowStep", "38.0"), ("BaseParallaxShift", "32.0"),
                    ("BaseParallaxCap", "0.14"), ("TopParallaxShift", "72.0"), ("TopParallaxCap", "0.28")):
    assert f"const float {name} = {value};" in body
cloud_body = body.split("float cloudBodyAt(", 1)[1].split("\n}", 1)[0]
cloud_shape = body.split("float cloudShapeAt(", 1)[1].split("\n}", 1)[0]
slice_density = body.split("float sliceDensityFromShape(", 1)[1].split("\n}", 1)[0]
cloud_sun = body.split("float cloudSunTransmittance(", 1)[1].split("\n}", 1)[0]
assert cloud_body.count("texture(Sampler3,") == 1
assert "return texture(Sampler3, cloudUV(pos) + warp * 0.18).r;" in cloud_body
assert cloud_shape.count("texture(Sampler3,") == 2
assert "return mix(body, bank, 0.30);" in cloud_shape
assert "texture(" not in slice_density and "cloudShapeAt(" not in slice_density
assert cloud_sun.count("sliceDensityFromShape(cloudBodyAt(") == 2
assert "cloudShapeAt(" not in cloud_sun and "texture(" not in cloud_sun and "evolution" not in cloud_sun
assert "sliceDensityFromShape(cloudBodyAt(pos + sunStep, warp), z + 0.18, threshold)" in cloud_sun
assert "0.75 * sliceDensityFromShape(cloudBodyAt(pos + 2.0 * sunStep, warp), z + 0.36, threshold)" in cloud_sun
assert "sliceDensityFromShape(cloudShapeAt(slicePos, warp, evolution), z, threshold)" in body
assert "sliceDensityFromShape(cloudShapeAt(sunPos, warp, evolution), 0.15, cloudThreshold(densityPotential))" in body
for component, name in (("xy", "SunDir"), ("z", "SunElevation"), ("w", "SunStrength")):
    assert f"#define {name} SunParams.{component}" in body
assert "if (seaPotential <= 0.0 || CloudDensity <= 0.0) return vec4(0.0);" in body
assert "return (pos - Time * CloudWind) / CloudRepeatBlocks;" in body
assert "sliceThreshold + CloudEdgeSoftness" in body
assert "coverage * CloudAlphaScale * alphaPotential" in cloud_layer
assert "worldPos - (worldPos - CameraCenter) * heightFrac" in body
assert "if (shiftBlocks <= 0.0 || maxScreenFrac <= 0.0)" not in body
assert "return shiftBlocks / length(vec2(spanWorld, shiftBlocks / maxScreenFrac));" in body
assert "float parallaxSpanWorld = max(1.0, 0.42 * max(PlaneGrid.z, PlaneGrid.w) / max(PlaneUnits.x, 0.0001));" in body
assert "parallaxFraction(BaseParallaxShift, BaseParallaxCap, parallaxSpanWorld)" in body
assert "parallaxFraction(TopParallaxShift, TopParallaxCap, parallaxSpanWorld)" in body

def parallax_fraction(shift_blocks, ceiling, span):
    return shift_blocks / math.hypot(span, shift_blocks / ceiling)


for span in (2000, 1000, 500, 80):
    base = parallax_fraction(32.0, 0.14, span)
    top = parallax_fraction(72.0, 0.28, span)
    assert 0 < base < top < 0.28 and base < 0.14
    assert top * span < 72.0
# Edge shift must stay nearly zoom-invariant between zoomed-out (2000) and mid-zoom (500) at default height.
assert abs(parallax_fraction(72.0, 0.28, 2000) * 2000 - parallax_fraction(72.0, 0.28, 500) * 500) < 8.0

assert "ign(pixel)" not in body
assert "const int sliceCount = 6;" in body
assert "for (int i = 0; i < sliceCount; i++)" in body
assert "float z = 1.0 - (float(i) + 0.5) / float(sliceCount);" in body
assert "float sliceOpticalDepth = CloudOpticalDepth * (4.0 / float(sliceCount));" in body
assert "float sliceAlpha = 1.0 - exp(-d * sliceOpticalDepth);" in body
assert body.index("if (d <= 0.001) continue;") < body.index("float sunLight = cloudSunTransmittance(")
assert "if (transmittance < 0.02) break;" in body
assert "vec2 sunPos = worldPos + (SunDir / (SunElevation + 0.45)) * CloudShadowAltitude;" in body
assert "vec2 sunStep = (SunDir / (SunElevation + 0.50)) * CloudSelfShadowStep;" in body
assert "if (CloudDensity <= 0.0 || SunStrength <= 0.0 || seaPotential <= 0.0) return 0.0;" in body
assert "if (SunStrength <= 0.0) return 1.0;" in body
assert "max(SunElevation," not in body
assert "alphaPotential * (1.0 - blockLight * 0.85)" in cloud_shadow
assert "float coverage = mix(biome.a, world.a, reveal);" in body
assert "vec4 fields = mapTexel(Sampler2,at);" in body
assert "blockLight = fields.b * fields.a * feather;" in body
assert "lookupTerrain(worldTile)" in body
assert "float seaPotential = 1.0 - waterInfluence * (1.0 - SeaCloudPotential);" in body
assert "cloudGroundShadow(worldPos, seaPotential, clearing, blockLight)" in body
assert "cloudLayer(worldPos, seaPotential, clearing, skyLight, sunsetTint)" in body
parchment_json = json.loads((shaders / "map_parchment.json").read_text(encoding="utf-8"))
assert any(u["name"] == "Opacity" and u["count"] == 1 for u in parchment_json["uniforms"])
assert any(u["name"] == "GuiTint" and u["count"] == 3 for u in parchment_json["uniforms"])
assert [s["name"] for s in parchment_json["samplers"]] == ["Sampler0"]
legacy_parchment = (shaders / "map_parchment.fsh").read_text(encoding="utf-8")
modern_parchment = (shaders / "map_parchment_pipeline.fsh").read_text(encoding="utf-8")
assert "parchment.rgb * GuiTint, parchment.a * Opacity" in legacy_parchment
assert "parchment.rgb * ColorModulator.rgb, parchment.a * ColorModulator.a" in modern_parchment
assert "Sampler7" not in legacy_parchment and "Sampler7" not in modern_parchment
lightmap = (shaders / "map_lightmap.glsl").read_text(encoding="utf-8")
assert "vec3 sampleLightmap(float blockLight, float skyLight)" in lightmap
assert "(skyLight * 15.0 + 0.5) / 16.0" in lightmap
assert "return sampleLightmap(blockLight, 1.0);" in lightmap
assert 'mapParchmentShader.safeGetUniform("GuiTint")' in renderer and 'parchmentTintUniform.set(tint.red(), tint.green(), tint.blue())' in renderer
assert "new Vector4f(tint.red(), tint.green(), tint.blue(), frame.viewport().opacity())" in renderer
assert "vec3 skyLight = sampleLightmap(0.0);" in body
assert "blockLight > 0.0 ? sampleLightmap(blockLight) : skyLight" in body
assert body.index("texture(Sampler4, maskUV)") < body.index("if (terrain.a <= 0.0 && pathSample.a <= 0.0)") < body.index("vec3 skyLight = sampleLightmap(0.0);")
assert body.index("if (terrain.a > 0.0)") < body.index("terrain.rgb *= terrainLight;") < body.index("float groundShadow = cloudGroundShadow(") < body.index("vec4 fogLayer = cloudLayer(") < body.index("float strength = pathSample.a;")
assert "vec2 s = f * f * (3.0 - 2.0 * f);" in body
assert "vec4 pathSample = texture(Sampler4, maskUV);" in body
assert "float strength = pathSample.a;" in body
path_body = (shaders / "map_path_body.glsl").read_text(encoding="utf-8")
assert "const float CoverageTieBias = 0.00137;" in path_body
assert "float coverage = 1.0 - step(Radius - CoverageTieBias, distanceToLine);" in path_body
assert "fragColor = vec4(dashData.rgb, coverage);" in path_body
for shader in ("map_path.fsh", "map_path_pipeline.fsh"):
    assert '#moj_import "map_path_body.glsl"' in (shaders / shader).read_text(encoding="utf-8")
for sign in (-1, 1):
    for drift in (-1e-6, 0, 1e-6):
        assert abs(sign + drift) >= 1.0 - 0.00137
        assert abs(sign * 0.5 + drift) < 1.0 - 0.00137
blit = (shaders / "map_blit_body.glsl").read_text(encoding="utf-8")
assert "Sampler2" in body and "texelFetch(Sampler2, noisePixel, 0)" in blit
assert "vec4(finalColor * finalAlpha, finalAlpha)" in body
assert "sharpBilinear" in blit and "map.a * opacity" in blit
assert "vec4(world.rgb * ColorModulator.rgb, world.a) * BlitParams.w" in blit
assert "overlays + world * (1.0 - overlays.a)" in blit
blit_json = json.loads((shaders / "map_blit.json").read_text(encoding="utf-8"))
assert next(u["values"] for u in blit_json["uniforms"] if u["name"] == "ColorModulator") == [1, 1, 1, 1]
assert "#moj_import <minecraft:dynamictransforms.glsl>" in (shaders / "map_blit_pipeline.fsh").read_text(encoding="utf-8")
assert "RenderSystem.setShaderColor(dim, dim, dim, 1.0f)" in renderer
assert "new Vector4f(dim, dim, dim, 1.0f)" in renderer
path_block = body.split("if (strength > 0.0) {", 1)[1].split("}", 1)[0]
assert "vec3 pathLight = mapLighting(pathBlockLight, skyLight, sunsetTint);" in path_block
lit_path = "vec3 pathColour = pathSample.rgb * pathLight;"
assert path_block.index(lit_path) < path_block.index("pathColour * pathAlpha")
print("Map composite sampler bindings, packed terrain and lighting order passed")

# Exercise the real manager and worker too, replacing only game topology/network integration.
manager_stubs = dict(STUBS)
manager_stubs.update({
    "net/rasanovum/rosetta/client/render/GpuCompat.java": """package net.rasanovum.rosetta.client.render;
        public class GpuCompat { public static int maxTextureSize() { return 8192; } }""",
    "net/rasanovum/cartography/client/gui/MapRgbaTexture.java": """package net.rasanovum.cartography.client.gui;
        import java.util.*;
        final class MapRgbaTexture {
            static int failCopy;
            static int live;
            final int width, height;
            final Map<Integer, Integer> pixels = new HashMap<>();
            boolean closed;
            MapRgbaTexture(String name, int w, int h, boolean target) {
                width = w;
                height = h;
                live++;
            }
            void copyTo(MapRgbaTexture next) {
                assert !closed && width == next.width && height < next.height;
                if (failCopy > 0 && --failCopy == 0) throw new IllegalStateException("injected copy failure");
                next.pixels.putAll(pixels);
            }
            void upload(int x, int y, int w, int h, int[] data) {
                assert !closed && x + w <= width && y + h <= height;
                pixels.put(y * width + x, data[0]);
            }
            void close() { assert !closed; closed = true; live--; }
        }""",
    "net/rasanovum/cartography/Cartography.java": """package net.rasanovum.cartography;
        public class Cartography {
            public static final Cartography LOGGER = new Cartography();
            public static MapSettings settings() { return MapSettings.DEFAULT; }
            public static final java.util.concurrent.atomic.AtomicInteger compositions = new java.util.concurrent.atomic.AtomicInteger();
            public static volatile Runnable onComposition = () -> {};
            public static void compositionCompleted() {
                compositions.incrementAndGet();
                onComposition.run();
            }
            public void info(String message, Object... values) {}
            public void debug(String message, Object... values) {}
            public void warn(String message, Object... values) {}
            public void error(String message, Throwable error) { throw new AssertionError(message, error); }
        }""",
    "net/minecraft/world/level/levelgen/structure/BoundingBox.java": """package net.minecraft.world.level.levelgen.structure;
        public record BoundingBox(int minX, int minZ, int maxX, int maxZ) {}""",
    "net/minecraft/core/BlockPos.java": """package net.minecraft.core;
        public record BlockPos(int x, int y, int z) {
            public int getX() { return x; } public int getZ() { return z; }
        }""",
    "net/minecraft/world/level/Level.java": """package net.minecraft.world.level;
        import net.minecraft.resources.ResourceKey;
        public class Level { public String name = "overworld"; public ResourceKey<Level> dimension() { return new ResourceKey<>(name); } }""",
    "net/minecraft/client/Minecraft.java": """package net.minecraft.client;
        import java.util.concurrent.ConcurrentLinkedQueue;
        import net.minecraft.core.BlockPos;
        import net.minecraft.world.level.Level;
        public class Minecraft implements java.util.concurrent.Executor {
            private static final Minecraft INSTANCE = new Minecraft();
            private final ConcurrentLinkedQueue<Runnable> callbacks = new ConcurrentLinkedQueue<>();
            public java.io.File gameDirectory;
            public Level level = new Level();
            public Player player = new Player();
            public static class Player { public BlockPos position = new BlockPos(0, 0, 0); public BlockPos blockPosition() { return position; } }
            public static Minecraft getInstance() { return INSTANCE; }
            public Object getSingleplayerServer() { return null; }
            public Object getTextureManager() { return this; }
            public Object getConnection() { return this; }
            public void execute(Runnable task) { callbacks.add(task); }
            public void drain() { Runnable next; while ((next = callbacks.poll()) != null) next.run(); }
        }""",
    "net/rasanovum/rosetta/network/RosettaNetwork.java": """package net.rasanovum.rosetta.network;
        import java.util.*;
        public class RosettaNetwork {
            public static final List<Object> sent = new ArrayList<>();
            public static void sendToServer(Object packet) { sent.add(packet); }
        }""",
    "net/rasanovum/cartography/network/packets/MapManifestS2C.java": """package net.rasanovum.cartography.network.packets;
        import java.util.*;
        import net.minecraft.resources.ResourceKey;
        import net.minecraft.world.level.Level;
        import net.rasanovum.cartography.map.MapRegionVersion;
        public record MapManifestS2C(ResourceKey<Level> dimension, UUID world, long epoch, int part, int parts,
                boolean reset, List<MapRegionVersion> regions, List<Long> removed) { public static final int PAGE_SIZE = 1024; public boolean delta() { return parts == 0; } }""",
    "net/rasanovum/cartography/network/packets/MapSectionRequestC2S.java": """package net.rasanovum.cartography.network.packets;
        public record MapSectionRequestC2S(long epoch,long batch,java.util.List<Entry> entries) {
            public static final int MAX_ENTRIES=128;
            public record Entry(int x,int z,int section,long revision) {}
        }""",
    "net/rasanovum/cartography/network/packets/MapSectionS2C.java": """package net.rasanovum.cartography.network.packets;
        public record MapSectionS2C(long epoch,long batch,int x,int z,int section,long revision,int total,int offset,byte[] data) {
            public static final int FRAGMENT=24576;
            public static MapSectionS2C finished(long epoch,long batch) { return new MapSectionS2C(epoch,batch,0,0,-1,0,0,0,new byte[0]); }
        }""",

})

# Real client manager, projection, staging and registry. Fake only game/network/texture boundaries.
client_stubs = dict(manager_stubs)
client_stubs["net/rasanovum/rosetta/util/RegistryCompat.java"] = """package net.rasanovum.rosetta.util;
    public class RegistryCompat {
        public static net.minecraft.resources.ResourceLocation keyLocation(net.minecraft.resources.ResourceKey<?> key) {
            return new net.minecraft.resources.ResourceLocation(key.name());
        }
    }"""
client_stubs.update({k: v for k, v in camera_stubs.items() if "GuiGraphics" in k or "GuiCompat" in k})
run_suite(client_stubs, ["TerrainClientTest", "net.rasanovum.cartography.client.gui.TerrainCalibrationTest"], "client", real_region=True,
          extra_sources=["map/storage/ClientMapManager.java", "client/gui/TerrainAtlas.java", "client/gui/TerrainTileRegistry.java", "client/gui/TerrainPageTable.java",
                         "client/gui/MapView.java", "client/gui/MapSubplane.java", "client/gui/MapViewport.java",
                         "client/map/MapScene.java", "client/map/MapVectorPath.java", "client/map/MapVectorStyle.java", "client/map/MapVectorLayer.java", "client/map/MapVectorTriangulation.java"])

# Source and delivery persistence are plain Java; no NBT or Minecraft storage fake is needed.
region_tests = ["MapRegionTest", "TerrainStreamTest", "ServerPreparationTest", "BiomePaletteTest", "net.rasanovum.cartography.map.ServerBiomeGpuTest",
                "net.rasanovum.cartography.map.storage.TerrainSectionStoreTest", "net.rasanovum.cartography.map.storage.TerrainProjectionTest"]
if "--save-benchmark" in sys.argv:
    region_tests.append("net.rasanovum.cartography.map.storage.TerrainSaveBatchBenchmark")
server_maps = (SOURCES / "map/ServerMaps.java").read_text(encoding="utf-8")
coarse_biome_sampler = re.search(r"    static BiomeRaster.Sampler coarseBiomeSampler\(.*?\n    \}", server_maps, re.S).group(0)
region_stubs = STUBS | {
    "net/rasanovum/cartography/map/ServerMaps.java": """package net.rasanovum.cartography.map;
        import net.minecraft.world.level.biome.*;
        import net.rasanovum.rosetta.util.BiomeCompat;
        public class ServerMaps {
            static void runParallel(int tasks, Runnable work) { work.run(); }
            interface SubmergedColumns { boolean isColumnSubmerged(int x, int z); }
        """ + coarse_biome_sampler + "}",
    "net/rasanovum/cartography/map/BiomeProfiler.java": """package net.rasanovum.cartography.map;
        public class BiomeProfiler {
            static BiomePalette palette() { return null; }
            static int biomeId(int fixtureId) { return fixtureId; }
        }""",
    "net/minecraft/world/level/biome/Climate.java": """package net.minecraft.world.level.biome;
        public class Climate { public static class Sampler {} }""",
    "net/minecraft/world/level/biome/BiomeSource.java": """package net.minecraft.world.level.biome;
        public class BiomeSource {
            public int getNoiseBiome(Climate.Sampler sampler) { return 1; }
            public int getNoiseBiome(int x, int y, int z, Climate.Sampler sampler) {
                return x == -2 && y == 79 && z == 2 ? 2 : getNoiseBiome(sampler);
            }
        }""",
    "net/rasanovum/rosetta/util/BiomeCompat.java": """package net.rasanovum.rosetta.util;
        import net.minecraft.world.level.biome.*;
        public class BiomeCompat {
            public interface Resolver { int getNoiseBiome(int x, int y, int z); }
            public static Resolver resolver(BiomeSource source, Climate.Sampler sampler) {
                return (x, y, z) -> source.getNoiseBiome(x, y, z, sampler);
            }
        }""",
}
run_suite(region_stubs, region_tests, "region", real_region=True)

# Exercise source permissions and publication without Via Romana graph fixtures.
source_stubs = dict(manager_stubs)
source_stubs["net/rasanovum/cartography/network/packets/MapManifestS2C.java"] = source_stubs["net/rasanovum/cartography/network/packets/MapManifestS2C.java"].replace("PAGE_SIZE = 1024", "MAX_REGIONS = 65536, PAGE_SIZE = 1024")
source_stubs["net/rasanovum/rosetta/network/RosettaNetwork.java"] = source_stubs["net/rasanovum/rosetta/network/RosettaNetwork.java"].replace("public static void sendToServer", "public static void sendToPlayer(Object packet, Object player) { sent.add(packet); } public static void sendToServer")
# Keep the production reload path and stream state, replacing loader registration and worker lifetimes.
cartography = (SOURCES / "Cartography.java").read_text(encoding="utf-8")
reload_method = re.search(r"public static void reload\(.*?\n    \}", cartography, re.S).group(0)
del source_stubs["net/rasanovum/cartography/MapSettings.java"]
source_stubs.update({
    "net/rasanovum/cartography/Cartography.java": """package net.rasanovum.cartography;
        import java.util.Objects;
        import net.minecraft.server.MinecraftServer;
        import net.minecraft.server.level.ServerPlayer;
        import net.rasanovum.cartography.map.*;
        public class Cartography {
            public static final Cartography LOGGER = new Cartography();
            public static MapSettings settings = MapSettings.DEFAULT;
            public static MinecraftServer server;
            public void debug(String message, Object... values) {}
            public void error(String message, String value) {}
            public void error(String message, int value) { throw new AssertionError(message); }
            public void error(String message, Throwable error) { throw new AssertionError(message, error); }
            """ + reload_method + "}",
    "net/rasanovum/cartography/map/MapColorManager.java": """package net.rasanovum.cartography.map;
        public class MapColorManager { public static void refresh() {} }""",
    "net/minecraft/server/MinecraftServer.java": """package net.minecraft.server;
        public class MinecraftServer implements java.util.concurrent.Executor {
            public int tick = 1;
            public MinecraftServer getPlayerList() { return this; }
            public java.util.List<net.minecraft.server.level.ServerPlayer> getPlayers() { return java.util.List.of(); }
            public int getTickCount() { return tick; }
            public void execute(Runnable task) { task.run(); }
        }""",
    "net/minecraft/server/level/ServerLevel.java": """package net.minecraft.server.level;
        public class ServerLevel extends net.minecraft.world.level.Level {
            public final java.util.List<ServerPlayer> players = new java.util.ArrayList<>();
            public net.rasanovum.cartography.map.storage.ServerMapManager manager = new net.rasanovum.cartography.map.storage.ServerMapManager();
            public java.util.List<ServerPlayer> players() { return players; }
            private final net.minecraft.server.MinecraftServer server = new net.minecraft.server.MinecraftServer();
            public net.minecraft.server.MinecraftServer getServer() { return server; }
        }""",
    "net/minecraft/server/level/ServerPlayer.java": """package net.minecraft.server.level;
        public class ServerPlayer {
            private final ServerLevel level;
            private final java.util.UUID id;
            public ServerPlayer(ServerLevel level) { this(level, java.util.UUID.randomUUID()); }
            public ServerPlayer(ServerLevel level, java.util.UUID id) { this.level = level; this.id = id; }
            public ServerLevel level() { return level; }
            public java.util.UUID getUUID() { return id; }
        }""",
    "net/rasanovum/cartography/map/BiomeProfiler.java": """package net.rasanovum.cartography.map;
        public class BiomeProfiler {
            private static final BiomePalette PALETTE = new BiomePalette();
            public static BiomePalette palette() { return PALETTE; }
            public static void reprofileAllBiomes(net.minecraft.server.MinecraftServer server) {}
        }""",
    "net/rasanovum/cartography/map/ServerMaps.java": """package net.rasanovum.cartography.map;
        public class ServerMaps { public static void runParallel(int tasks, Runnable work) { work.run(); }
            public static final java.util.concurrent.CompletableFuture<Void> refresh = new java.util.concurrent.CompletableFuture<>();
            public static void shutdown() { refresh.cancel(false); }
            public static void init() {}
            public static net.rasanovum.cartography.map.storage.ServerMapManager getManager(net.minecraft.server.level.ServerLevel level) { return level.manager; }  public static void executeMapWork(Runnable task) { task.run(); } }""",
    "net/rasanovum/rosetta/util/EntityCompat.java": """package net.rasanovum.rosetta.util;
        public class EntityCompat {
            public static net.minecraft.server.level.ServerLevel getPlayerServerLevel(net.minecraft.server.level.ServerPlayer player) { return player.level(); }
        }""",

    "net/rasanovum/cartography/map/storage/ServerMapManager.java": """package net.rasanovum.cartography.map.storage;
        import java.util.*;
        import net.rasanovum.cartography.map.MapRegionVersion;
        public class ServerMapManager {
            public final Map<Long, MapRegionVersion> regions = new LinkedHashMap<>();
            public long revision;
            private final UUID world = UUID.randomUUID();
            public UUID world() { return world; }
            public long publicationRevision() { return revision; }
            public int pendingRegions() { return 0; }
            private final TerrainServerStore store = new TerrainServerStore();
            public TerrainServerStore terrainStore() { return store; }
            public Map<Long, MapRegionVersion> manifest(Set<Long> coverage) {
                Map<Long, MapRegionVersion> result = new LinkedHashMap<>(regions);
                result.keySet().retainAll(coverage);
                return result;
            }
            public Map<Long, MapRegionVersion> allManifest() {
                return new LinkedHashMap<>(regions);
            }
            public void repair(int x, int z, int level, long revision) {}
        }""",
    "net/rasanovum/cartography/map/storage/TerrainServerStore.java": """package net.rasanovum.cartography.map.storage;
        public class TerrainServerStore {
            public byte[] readSection(int x, int z, int section, long revision) throws java.io.IOException { return new byte[16384]; }
        }""",
})
run_suite(source_stubs, ["MapSourceTest"], "source", real_stream=True, extra_sources=["MapSettings.java"])

ceiling_stubs = dict(STUBS)
ceiling_stubs.update({
    "net/minecraft/core/BlockPos.java": """package net.minecraft.core;
        public record BlockPos(int x, int y, int z) {
            public int getX() { return x; } public int getZ() { return z; }
            public static class MutableBlockPos {
                public int x, y, z;
                public MutableBlockPos set(int x, int y, int z) {
                    this.x = x;
                    this.y = y;
                    this.z = z;
                    return this;
                }
            }
        }""",
    "net/minecraft/core/Holder.java": "package net.minecraft.core; public record Holder<T>(T value) {}",
    "net/minecraft/world/level/ChunkPos.java": """package net.minecraft.world.level;
        public record ChunkPos(int x, int z) {
            public int getMinBlockX() { return x * 16; } public int getMinBlockZ() { return z * 16; }
        }""",
    "net/minecraft/world/level/biome/Biome.java": "package net.minecraft.world.level.biome; public class Biome {}",
    "net/minecraft/world/level/biome/Climate.java": "package net.minecraft.world.level.biome; public class Climate { public static class Sampler {} }",
    "net/minecraft/world/level/biome/BiomeSource.java": """package net.minecraft.world.level.biome;
        public class BiomeSource { public net.minecraft.core.Holder<Biome> getNoiseBiome(int x, int y, int z) { return null; } }""",
    "net/minecraft/world/level/levelgen/Heightmap.java": """package net.minecraft.world.level.levelgen;
        public class Heightmap { public enum Types { WORLD_SURFACE, MOTION_BLOCKING, OCEAN_FLOOR } }""",
    "net/minecraft/world/level/dimension/DimensionType.java": """package net.minecraft.world.level.dimension;
        public record DimensionType(boolean hasCeiling, int logicalHeight) {}""",
    "net/minecraft/server/level/ServerLevel.java": """package net.minecraft.server.level;
        import net.minecraft.world.level.dimension.DimensionType;
        import net.minecraft.world.level.lighting.LightEngine;
        public record ServerLevel(int minY, int maxY, DimensionType dimensionType, LightEngine getLightEngine) {
            public ServerLevel(int minY, int maxY, DimensionType dimensionType) {
                this(minY, maxY, dimensionType, new LightEngine(pos -> 0));
            }
            public static final Object OVERWORLD = new Object();
            public Object dimension() { return OVERWORLD; }
        }""",
    "net/minecraft/world/level/LightLayer.java": "package net.minecraft.world.level; public enum LightLayer { BLOCK, SKY }",
    "net/minecraft/world/level/lighting/LightEngine.java": """package net.minecraft.world.level.lighting;
        import net.minecraft.world.level.LightLayer;
        import net.minecraft.core.BlockPos;
        public record LightEngine(LayerLightEventListener block) {
            public interface LayerLightEventListener { int getLightValue(BlockPos.MutableBlockPos pos); }
            public LayerLightEventListener getLayerListener(LightLayer layer) {
                if (layer != LightLayer.BLOCK) throw new AssertionError("Expected block light");
                return block;
            }
        }""",
    "net/minecraft/world/level/material/MapColor.java": """package net.minecraft.world.level.material;
        public record MapColor(int id) {
            public static final MapColor NONE = new MapColor(0), STONE = new MapColor(1), WATER = new MapColor(2);
            public enum Brightness { LOW, NORMAL, HIGH, LOWEST }
            public byte getPackedId(Brightness level) { return (byte) (4 * id + level.ordinal()); }
        }""",
    "net/minecraft/world/level/block/state/BlockState.java": """package net.minecraft.world.level.block.state;
        import net.minecraft.core.BlockPos;
        import net.minecraft.server.level.ServerLevel;
        import net.minecraft.world.level.material.MapColor;
        public record BlockState(boolean isAir, boolean isSolid, boolean fluid, MapColor color, int getLightEmission) {
            public BlockState(boolean isAir, boolean isSolid, boolean fluid, MapColor color) {
                this(isAir, isSolid, fluid, color, 0);
            }
            public record Fluid(boolean isEmpty) {}
            public Fluid getFluidState() { return new Fluid(!fluid); }
            public MapColor getMapColor(ServerLevel level, BlockPos.MutableBlockPos pos) { return color; }
        }""",
    "net/minecraft/world/level/chunk/LevelChunkSection.java": """package net.minecraft.world.level.chunk;
        import java.util.Arrays;
        import java.util.function.Predicate;
        import net.minecraft.world.level.block.state.BlockState;
        public record LevelChunkSection(BlockState[] states) {
            public BlockState getBlockState(int x, int y, int z) { return states[x + z * 16 + y * 256]; }
            public boolean hasOnlyAir() { return Arrays.stream(states).allMatch(BlockState::isAir); }
            public boolean maybeHas(Predicate<BlockState> test) { return Arrays.stream(states).anyMatch(test); }
        }""",
    "net/minecraft/world/level/chunk/LevelChunk.java": """package net.minecraft.world.level.chunk;
        import net.minecraft.world.level.ChunkPos;
        import net.minecraft.world.level.levelgen.Heightmap;
        public record LevelChunk(ChunkPos getPos, int minY, LevelChunkSection[] getSections) {
            public int getHeight(Heightmap.Types type, int x, int z) { throw new AssertionError("Ceiling scan read a heightmap"); }
        }""",
    "net/rasanovum/rosetta/util/WorldCompat.java": """package net.rasanovum.rosetta.util;
        import net.minecraft.server.level.ServerLevel;
        import net.minecraft.world.level.ChunkPos;
        import net.minecraft.world.level.chunk.LevelChunk;
        public class WorldCompat {
            public static int minBuildHeight(ServerLevel level) { return level.minY(); }
            public static int maxBuildHeight(ServerLevel level) { return level.maxY(); }
            public static int minBuildHeight(LevelChunk chunk) { return chunk.minY(); }
            public static int chunkX(ChunkPos pos) { return pos.x(); }
            public static int chunkZ(ChunkPos pos) { return pos.z(); }
        }""",
    "net/rasanovum/rosetta/util/BiomeCompat.java": """package net.rasanovum.rosetta.util;
        import net.minecraft.world.level.biome.*;
        public class BiomeCompat {
            public static BiomeSource resolver(BiomeSource source, Climate.Sampler sampler) { return source; }
        }""",
})
run_suite(ceiling_stubs, ["net.rasanovum.cartography.map.CeilingColumnTest"], "ceiling",
    extra_sources=("map/CeilingColumnScanner.java", "map/ChunkPixelRenderer.java"))
