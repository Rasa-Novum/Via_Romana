package net.rasanovum.cartography.client.gui;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import net.rasanovum.cartography.mixins.client.NativeImageAccessor;
import net.rasanovum.rosetta.client.render.GpuCompat;
import org.lwjgl.system.MemoryUtil;
import java.nio.ByteBuffer;
import java.util.concurrent.CompletableFuture;
//? if <26.1 {
import net.rasanovum.rosetta.client.render.LegacyRenderState;
import com.mojang.blaze3d.platform.GlStateManager;
import org.lwjgl.opengl.ARBCopyImage;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
//?} else {
/*import com.mojang.blaze3d.systems.CommandEncoder;
//? if >=26.3 {
import com.mojang.renderpearl.api.textures.GpuTexture;
//?} else {
import com.mojang.blaze3d.textures.GpuTexture;
//?}
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.textures.GpuSampler;
//? if >=26.3 {
import com.mojang.renderpearl.api.textures.FilterMode;
//?} else {
import com.mojang.blaze3d.textures.FilterMode;
//?}
*///?}

/** Only the render thread owns the RGBA8 page. There is no CPU copy. */
public final class MapRgbaTexture implements AutoCloseable {
    private TextureTarget target;
    private boolean closed;
    private final boolean linear;
    //? if <26.1 {
    private int stagingId;
    //?} else {
    /*private GpuTexture stagingTexture;
    private GpuTextureView stagingView;
    *///?}
    public final int width;
    public final int height;

    public MapRgbaTexture(String label, int width, int height) {
        this(label, width, height, true);
    }

    MapRgbaTexture(String label, int width, int height, boolean renderTarget) {
        this(label, width, height, renderTarget, false);
    }

    private MapRgbaTexture(String label, int width, int height, boolean renderTarget, boolean linear) {
        RenderSystem.assertOnRenderThread();
        this.linear = linear;
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Invalid RGBA texture dimensions");
        }
        this.width = width;
        this.height = height;
        //? if <26.1 {
        preserveBinding(() -> {
            if (renderTarget) {
                LegacyRenderState.drawOffscreen(() -> {
                    target = GpuCompat.createTextureTarget(label, width, height, false);
                    target.setFilterMode(GL11.GL_NEAREST);
                });
            } else {
                stagingId = GL11.glGenTextures();
                RenderSystem.bindTexture(stagingId);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, width, height, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            }
        });
        //?} else {
        /*if (renderTarget) {
            target = GpuCompat.createTextureTarget(label, width, height, false);
        } else {
            stagingTexture = GpuCompat.createRgbaTexture(label, width, height,
                    GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING);
            stagingView = RenderSystem.getDevice().createTextureView(stagingTexture);
        }
        *///?}
    }

    static MapRgbaTexture update(MapRgbaTexture texture, String label, int width, int height, int[] data) {
        return update(texture, label, width, height, data, false);
    }

    static MapRgbaTexture update(MapRgbaTexture texture, String label, int width, int height, int[] data,
            boolean linear) {
        if (width <= 0 || height <= 0 || data.length != (long) width * height) {
            throw new IllegalArgumentException("Map pixels do not match texture dimensions");
        }
        boolean reuse = texture != null && !texture.closed && texture.width == width && texture.height == height
                && texture.linear == linear;
        MapRgbaTexture next = reuse ? texture : new MapRgbaTexture(label, width, height, false, linear);
        try {
            //? if <26.1 {
            next.upload(0, 0, width, height, data);
            //?} else {
            /*var encoder = RenderSystem.getDevice().createCommandEncoder();
            next.upload(0, 0, width, height, data, encoder);
            GpuCompat.submit(encoder);
            *///?}
        } catch (RuntimeException | Error error) {
            if (!reuse) {
                next.close();
            }
            throw error;
        }
        if (!reuse && texture != null) {
            texture.close();
        }
        return next;
    }

    /** Copy the whole staging texture to the same coordinates in the destination. */
    void copyTo(MapRgbaTexture destination) {
        RenderSystem.assertOnRenderThread();
        destination.checkRectangle(0, 0, width, height);
        //? if <26.1 {
        if (GL.getCapabilities().GL_ARB_copy_image) {
            ARBCopyImage.glCopyImageSubData(stagingId, GL11.GL_TEXTURE_2D, 0, 0, 0, 0,
                    destination.stagingId, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, width, height, 1);
            return;
        }
        preserveBinding(() -> {
            int previous = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
            int framebuffer = GL30.glGenFramebuffers();
            try {
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, framebuffer);
                GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                        GL11.GL_TEXTURE_2D, stagingId, 0);
                if (GL30.glCheckFramebufferStatus(GL30.GL_READ_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
                    throw new IllegalStateException("Incomplete terrain atlas read framebuffer");
                }
                RenderSystem.bindTexture(destination.stagingId);
                GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, width, height);
            } finally {
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, previous);
                GL30.glDeleteFramebuffers(framebuffer);
            }
        });
        //?} else {
        /*var encoder = RenderSystem.getDevice().createCommandEncoder();
        encoder.copyTextureToTexture(stagingTexture, destination.stagingTexture, 0, 0, 0, 0, 0, width, height);
        GpuCompat.submit(encoder);
        *///?}
    }

    void checkRectangle(int x, int y, int w, int h) {
        if (closed) {
            throw new IllegalStateException("RGBA texture is closed");
        }
        if (x < 0 || y < 0 || w <= 0 || h <= 0 || w > width - x || h > height - y) {
            throw new IllegalArgumentException("RGBA rectangle exceeds texture");
        }
    }

    public void upload(int x, int y, int width, int height, int[] pixels
            //? if >=26.1 {
            /*, CommandEncoder encoder
            *///?}
            ) {
        RenderSystem.assertOnRenderThread();
        checkRectangle(x, y, width, height);
        if (pixels.length != (long) width * height) {
            throw new IllegalArgumentException("Invalid upload size");
        }
        try (NativeImage image = new NativeImage(NativeImage.Format.RGBA, width, height, false)) {
            long pointer = ((NativeImageAccessor) (Object) image).cartography$getPixels();
            if (pointer == 0L) {
                throw new IllegalStateException("RGBA staging image has no native pixel storage");
            }
            MemoryUtil.memIntBuffer(pointer, pixels.length).put(pixels);
            //? if <26.1 {
            preserveBinding(() -> {
                RenderSystem.bindTexture(textureId());
                image.upload(0, x, y, 0, 0, width, height, false, false);
                if (linear) {
                    GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
                    GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
                }
            });
            //?} else {
            /*var texture = target == null ? stagingTexture : target.getColorTexture();
            GpuCompat.writeTexture(encoder, texture, image, x, y);
            *///?}
        }
    }

    //? if <26.1 {
    private static void preserveBinding(Runnable action) {
        int unit = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        int previous = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try {
            action.run();
        } finally {
            RenderSystem.activeTexture(unit);
            RenderSystem.bindTexture(previous);
        }
    }

    public int textureId() { return target == null ? stagingId : target.getColorTextureId(); }

    void bindTarget() { target.bindWrite(true); }
    //?} else {
    /*public GpuTextureView textureView() { return target == null ? stagingView : target.getColorTextureView(); }

    GpuSampler sampler() {
        return sampler(linear);
    }

    static GpuSampler sampler(boolean linear) {
        return RenderSystem.getSamplerCache().getClampToEdge(linear ? FilterMode.LINEAR : FilterMode.NEAREST);
    }
    *///?}

    /** The red and green channels hold one 16-bit biome sample. */
    CompletableFuture<short[]> readBiomeIds() {
        RenderSystem.assertOnRenderThread();
        var result = new CompletableFuture<short[]>();
        //? if <26.1 {
        var bytes = MemoryUtil.memAlloc(width * height * 4);
        try {
            LegacyRenderState.drawOffscreen(() -> {
                target.bindWrite(true);
                GL11.glReadPixels(0, 0, width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, bytes);
            });
            result.complete(decodeBiomeIds(bytes));
        } finally {
            MemoryUtil.memFree(bytes);
        }
        //?} else if <26.3 {
        /*var device = RenderSystem.getDevice();
        var buffer = device.createBuffer(() -> "Biome raster readback",
                com.mojang.blaze3d.buffers.GpuBuffer.USAGE_COPY_DST | com.mojang.blaze3d.buffers.GpuBuffer.USAGE_MAP_READ,
                (long) width * height * 4);
        CommandEncoder encoder;
        try {
            encoder = device.createCommandEncoder();
            encoder.copyTextureToBuffer(target.getColorTexture(), buffer, 0, () -> {
                try (buffer) {
                    //? if >=26.2 {
                    try (var mapped = buffer.map(true, false)) {
                    //?} else {
                    try (var mapped = device.createCommandEncoder().mapBuffer(buffer, true, false)) {
                    //?}
                        result.complete(decodeBiomeIds(mapped.data()));
                    }
                } catch (RuntimeException error) {
                    result.completeExceptionally(error);
                }
            }, 0);
        } catch (RuntimeException | Error error) {
            buffer.close();
            throw error;
        }
        GpuCompat.submit(encoder);
        *///?} else {
        /*result.complete(null);
        *///?}
        return result;
    }

    private short[] decodeBiomeIds(ByteBuffer bytes) {
        short[] pixels = new short[width * height];
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = (short) ((bytes.get(i * 4) & 255) | (bytes.get(i * 4 + 1) & 255) << 8);
        }
        return pixels;
    }

    @Override
    public void close() {
        RenderSystem.assertOnRenderThread();
        if (closed) {
            return;
        }
        closed = true;
        if (target != null) {
            //? if <26.1 {
            LegacyRenderState.drawOffscreen(target::destroyBuffers);
            //?} else {
            /*target.destroyBuffers();
            *///?}
            target = null;
        }
        //? if <26.1 {
        if (stagingId != 0) {
            GlStateManager._deleteTexture(stagingId);
            stagingId = 0;
        }
        //?} else {
        /*if (stagingView != null) {
            stagingView.close();
            stagingTexture.close();
            stagingView = null;
            stagingTexture = null;
        }
        *///?}
    }
}
