"""Test generated MapRgbaTexture upload and pixel conversion with native/GL boundaries replaced.
Run after the Stonecutter compile build: python tests/mapview/layers.py.
"""
from pathlib import Path
import subprocess
import re

ROOT = Path(__file__).resolve().parents[2]
PACKAGE = "net/rasanovum/cartography/client/gui"
ACTIVE = re.search(r'stonecutter.active\("([^"\n]+)"\)', (ROOT / "artifacts/cartography/stonecutter.gradle.kts").read_text()).group(1)

COMMON_STUBS = {
    "net/rasanovum/cartography/mixins/client/NativeImageAccessor.java": "package net.rasanovum.cartography.mixins.client; public interface NativeImageAccessor { long cartography$getPixels(); }",
    "org/lwjgl/system/MemoryUtil.java": """package org.lwjgl.system;
public class MemoryUtil {
    public static java.nio.IntBuffer data;
    public static java.nio.IntBuffer memIntBuffer(long address, int size) { return data.duplicate().clear(); }
    public static java.nio.ByteBuffer memAlloc(int n) { return java.nio.ByteBuffer.allocate(n); }
    public static void memFree(java.nio.Buffer b) {}
}""",
    "com/mojang/blaze3d/pipeline/TextureTarget.java": """package com.mojang.blaze3d.pipeline;
public class TextureTarget {
    public TextureTarget(int w, int h, boolean d, boolean o) {}
    public void setFilterMode(int f) {}
    public int getColorTextureId() { return 1; }
    public void bindWrite(boolean v) {}
    public void destroyBuffers() {}
    public com.mojang.blaze3d.textures.GpuTexture getColorTexture() { return null; }
    public com.mojang.blaze3d.textures.GpuTextureView getColorTextureView() { return null; }
}""",
    "com/mojang/blaze3d/platform/NativeImage.java": """package com.mojang.blaze3d.platform;
public class NativeImage implements AutoCloseable, net.rasanovum.cartography.mixins.client.NativeImageAccessor {
    public static int[] lastUploaded;
    public long cartography$getPixels() { return 1; }
    public void close() {}
    public enum Format { RGBA }
    public final int[] data;
    private final int w, h;
    public NativeImage(Format f, int w, int h, boolean clear) {
        this.w = w; this.h = h; data = new int[w * h];
        org.lwjgl.system.MemoryUtil.data = java.nio.IntBuffer.wrap(data);
    }
    public int getWidth() { return w; }
    public int getHeight() { return h; }
    public void setPixel(int x, int y, int argb) {
        data[y * w + x] = (argb & 0xff00ff00) | ((argb & 255) << 16) | ((argb >>> 16) & 255);
    }
    public void upload(int a, int b, int c, int d, int e, int f, int g, boolean h, boolean i) {
        lastUploaded = data.clone();
    }
}""",
}

LEGACY_STUBS = {
    "net/rasanovum/rosetta/client/render/LegacyRenderState.java": """package net.rasanovum.rosetta.client.render;
public class LegacyRenderState {
    public static void drawOffscreen(Runnable action) { action.run(); }
}""",
    "net/rasanovum/rosetta/client/render/GpuCompat.java": """package net.rasanovum.rosetta.client.render;
import com.mojang.blaze3d.pipeline.TextureTarget;
public class GpuCompat {
    public static TextureTarget createTextureTarget(String l, int w, int h, boolean d) { return new TextureTarget(w, h, d, false); }
}""",
    "net/minecraft/client/Minecraft.java": "package net.minecraft.client; public class Minecraft { public static final boolean ON_OSX = false; }",
    "com/mojang/blaze3d/platform/GlStateManager.java": "package com.mojang.blaze3d.platform; public class GlStateManager { public static void _deleteTexture(int id) {} }",
    "com/mojang/blaze3d/systems/RenderSystem.java": "package com.mojang.blaze3d.systems; public class RenderSystem { public static void assertOnRenderThread() {} public static void bindTexture(int id) {} public static void activeTexture(int u) {} }",
    "org/lwjgl/opengl/GL.java": """package org.lwjgl.opengl;
        public class GL {
            public boolean GL_ARB_copy_image;
            public static GL getCapabilities() { return new GL(); }
        }""",
    "org/lwjgl/opengl/ARBCopyImage.java": """package org.lwjgl.opengl;
        public class ARBCopyImage { public static void glCopyImageSubData(int... args) {} }""",
    "org/lwjgl/opengl/GL30.java": """package org.lwjgl.opengl;
        public class GL30 {
            public static final int GL_READ_FRAMEBUFFER_BINDING=10, GL_READ_FRAMEBUFFER=11, GL_COLOR_ATTACHMENT0=12, GL_FRAMEBUFFER_COMPLETE=13;
            public static int glGenFramebuffers() { return 1; }
            public static void glBindFramebuffer(int a,int b) {}
            public static void glFramebufferTexture2D(int a,int b,int c,int d,int e) {}
            public static int glCheckFramebufferStatus(int a) { return GL_FRAMEBUFFER_COMPLETE; }
            public static void glDeleteFramebuffers(int a) {}
        }""",
    "org/lwjgl/opengl/GL11.java": "package org.lwjgl.opengl; public class GL11 { public static final int GL_LINEAR=1, GL_NEAREST=2, GL_TEXTURE_2D=3, GL_TEXTURE_MIN_FILTER=4, GL_TEXTURE_MAG_FILTER=5, GL_TEXTURE_WRAP_S=6, GL_TEXTURE_WRAP_T=7, GL_TEXTURE_BINDING_2D=8, GL_RGBA8=9, GL_RGBA=10, GL_UNSIGNED_BYTE=11; public static int nextId=10; public static int glGetInteger(int p) { return 0; } public static int glGenTextures() { return nextId++; } public static void glTexParameteri(int a,int b,int c) {} public static void glTexImage2D(int a,int b,int c,int d,int e,int f,int g,int h,java.nio.ByteBuffer i) {} public static void glCopyTexSubImage2D(int a,int b,int c,int d,int e,int f,int g,int h) {} public static void glReadPixels(int a,int b,int c,int d,int e,int f,java.nio.ByteBuffer g) {} }",
    "org/lwjgl/opengl/GL12.java": "package org.lwjgl.opengl; public class GL12 { public static final int GL_CLAMP_TO_EDGE=1; }",
    "org/lwjgl/opengl/GL13.java": "package org.lwjgl.opengl; public class GL13 { public static final int GL_ACTIVE_TEXTURE=1; }",
    "com/mojang/blaze3d/textures/GpuTexture.java": "package com.mojang.blaze3d.textures; public interface GpuTexture {}",
    "com/mojang/blaze3d/textures/GpuTextureView.java": "package com.mojang.blaze3d.textures; public interface GpuTextureView {}",
}

MODERN_STUBS = {
    "com/mojang/blaze3d/textures/GpuTexture.java": "package com.mojang.blaze3d.textures; public class GpuTexture implements AutoCloseable { public static final int USAGE_COPY_DST=1, USAGE_TEXTURE_BINDING=2, USAGE_COPY_SRC=4; public void close() {} }",
    "com/mojang/blaze3d/textures/GpuTextureView.java": "package com.mojang.blaze3d.textures; public class GpuTextureView implements AutoCloseable { public void close() {} }",
    "com/mojang/blaze3d/textures/GpuSampler.java": "package com.mojang.blaze3d.textures; public class GpuSampler {}",
    "com/mojang/blaze3d/textures/FilterMode.java": "package com.mojang.blaze3d.textures; public enum FilterMode { LINEAR, NEAREST }",
    "com/mojang/blaze3d/buffers/GpuBuffer.java": """package com.mojang.blaze3d.buffers;
public class GpuBuffer implements AutoCloseable {
    public static final int USAGE_COPY_DST = 1, USAGE_MAP_READ = 2;
    public interface MappedView extends AutoCloseable { java.nio.ByteBuffer data(); void close(); }
    public void close() {}
}""",
    "com/mojang/blaze3d/systems/CommandEncoder.java": """package com.mojang.blaze3d.systems;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.buffers.GpuBuffer;
public class CommandEncoder {
    public void copyTextureToTexture(GpuTexture a,GpuTexture b,int c,int d,int e,int f,int g,int h,int i) {}
    public void copyTextureToBuffer(GpuTexture t, GpuBuffer b, int o, Runnable r, int f) {}
    public GpuBuffer.MappedView mapBuffer(GpuBuffer b, boolean r, boolean w) { return null; }
}""",
    "com/mojang/blaze3d/systems/RenderSystem.java": """package com.mojang.blaze3d.systems;
import com.mojang.blaze3d.textures.*;
import com.mojang.blaze3d.buffers.GpuBuffer;
public class RenderSystem {
    public static void assertOnRenderThread() {}
    public static class Device {
        public GpuTextureView createTextureView(GpuTexture t) { return new GpuTextureView(); }
        public CommandEncoder createCommandEncoder() { return new CommandEncoder(); }
        public GpuBuffer createBuffer(java.util.function.Supplier<String> l, int u, long s) { return new GpuBuffer(); }
    }
    public static class SamplerCache {
        public GpuSampler getClampToEdge(FilterMode m) { return new GpuSampler(); }
    }
    public static Device getDevice() { return new Device(); }
    public static SamplerCache getSamplerCache() { return new SamplerCache(); }
}""",
    "net/rasanovum/rosetta/client/render/GpuCompat.java": """package net.rasanovum.rosetta.client.render;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.textures.GpuTexture;
public class GpuCompat {
    public static GpuTexture createRgbaTexture(String label, int width, int height, int usage) { return new GpuTexture(); }
    public static void writeTexture(CommandEncoder encoder, GpuTexture texture, NativeImage image, int x, int y) {
        NativeImage.lastUploaded = image.data.clone();
    }
    public static TextureTarget createTextureTarget(String l, int w, int h, boolean d) { return new TextureTarget(w, h, d, false); }
    public static void submit(CommandEncoder e) {}
}""",
}

TEST = """package net.rasanovum.cartography.client.gui;
import com.mojang.blaze3d.platform.NativeImage;
public class LayerTest {
    public static void main(String[] args) {
        int[] colours = {0xff332211, 0x80443322, 0, 0xffffffff};
        MapRgbaTexture tex = MapRgbaTexture.update(null, "test", 2, 2, colours);
        assert java.util.Arrays.equals(colours, NativeImage.lastUploaded) : "ABGR conversion";
        try {
            MapRgbaTexture.update(tex, "test", 2, 2, new int[5]);
            throw new AssertionError("An oversized upload reached native storage");
        } catch (IllegalArgumentException expected) {}
        MapRgbaTexture reused = MapRgbaTexture.update(tex, "test", 2, 2, colours);
        assert reused == tex : "Same-size texture reuse";
        assert java.util.Arrays.equals(colours, NativeImage.lastUploaded) : "Array upload";
        MapRgbaTexture resized = MapRgbaTexture.update(reused, "test", 1, 1, new int[]{0xff0000ff});
        assert resized != reused && NativeImage.lastUploaded[0] == 0xff0000ff : "Resize";
        MapRgbaTexture background = MapRgbaTexture.update(null, "bg", 1, 1, new int[]{0x80443322}, false);
        assert NativeImage.lastUploaded[0] == 0x80443322 : "Background channel order";
        resized.close();
        background.close();
    }
}
"""

for version in ["1.20.1-fabric", "1.21.1-fabric", "26.1-fabric"]:
    build = ROOT / "build/map-layer-tests" / version
    build.mkdir(parents=True, exist_ok=True)
    sources = dict(COMMON_STUBS)
    sources.update(MODERN_STUBS if version.startswith("26") else LEGACY_STUBS)
    sources[PACKAGE + "/LayerTest.java"] = TEST
    generated = ROOT / "artifacts/cartography/versions" / version / "build/generated/stonecutter/main/java" / PACKAGE / "MapRgbaTexture.java"
    if version == ACTIVE:
        generated = ROOT / "artifacts/cartography/src/main/java" / PACKAGE / "MapRgbaTexture.java"
    assert generated.exists(), f"Compile {version} before testing its generated source"
    sources[PACKAGE + "/MapRgbaTexture.java"] = generated.read_text()
    paths = []
    for name, source in sources.items():
        path = build / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(source)
        paths.append(str(path))
    subprocess.run(["javac", "--release", "17", "-d", str(build), *paths], check=True)
    subprocess.run(["java", "-ea", "-cp", str(build), "net.rasanovum.cartography.client.gui.LayerTest"], check=True)
    print(f"MapRgbaTexture passed: {version}", flush=True)
