package net.rasanovum.cartography.client.gui;

import com.mojang.blaze3d.vertex.*;
import com.mojang.blaze3d.pipeline.TextureTarget;
import java.util.function.Consumer;
import net.rasanovum.rosetta.client.render.GpuCompat;
//? if <26.1 {
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.GL11;
//?}
//? if >=26.3 {
/*import com.mojang.renderpearl.api.vertex.VertexFormat;
*///?}
//? if >=26.1 {
/*import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.rasanovum.rosetta.util.RegistryCompat;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTextureView;
import net.minecraft.client.renderer.MappableRingBuffer;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
*///?}

final class MapQuadDraw implements AutoCloseable {
    //? if >=26.2 {
    /*private final ByteBufferBuilder geometryBuffer = new ByteBufferBuilder(4096);
    *///?}
    static TextureTarget resizeTarget(TextureTarget target, String label, int width, int height,
            boolean depth, boolean linear) {
        if (target == null) {
            target = GpuCompat.createTextureTarget(label, width, height, depth);
        } else if (target.width != width || target.height != height) {
            GpuCompat.resizeTextureTarget(target, width, height);
        } else {
            return target;
        }
        //? if <26.1 {
        target.setFilterMode(linear ? GL11.GL_LINEAR : GL11.GL_NEAREST);
        //?}
        return target;
    }

    static void emitQuad(BufferBuilder buffer, float x0, float y0, float x1, float y1,
            float v0, float v1, int rotation) {
        // Rotate UVs in bottom-left, bottom-right, top-right, top-left order.
        for (int corner = 0; corner < 4; corner++) {
            int source = (corner + rotation) % 4;
            float x = corner == 0 || corner == 3 ? x0 : x1;
            float y = corner < 2 ? y1 : y0;
            float u = source == 0 || source == 3 ? 0 : 1;
            float v = source < 2 ? v1 : v0;
            //? if >1.20.1 {
            buffer.addVertex(x, y, 0).setUv(u, v);
            //?} else {
            /*buffer.vertex(x, y, 0).uv(u, v).endVertex();
            *///?}
        }
    }

    //? if <26.1 {
    static void enableAlphaBlend() {
        RenderSystem.enableBlend();
        RenderSystem.blendFuncSeparate(
                GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
    }

    static void drawLegacy(float x0, float y0, float x1, float y1) {
        drawLegacy(buffer -> emitQuad(buffer, x0, y0, x1, y1, 0, 1, 0));
    }

    static void drawLegacy(Consumer<BufferBuilder> geometry) {
        drawLegacy(DefaultVertexFormat.POSITION_TEX, geometry);
    }

    static void drawLegacy(VertexFormat format, Consumer<BufferBuilder> geometry) {
        Tesselator tesselator = Tesselator.getInstance();
        //? if >1.20.1 {
        BufferBuilder buffer = tesselator.begin(VertexFormat.Mode.QUADS, format);
        geometry.accept(buffer);
        BufferUploader.drawWithShader(buffer.buildOrThrow());
        //?} else {
        /*BufferBuilder buffer = tesselator.getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, format);
        geometry.accept(buffer);
        tesselator.end();
        *///?}
    }

    static VertexBuffer uploadLegacyStatic(VertexBuffer existing, Consumer<BufferBuilder> geometry) {
        VertexBuffer target = existing;
        if (target == null) {
            //? if <1.20 {
            /*target = new VertexBuffer();
            *///?} else {
            target = new VertexBuffer(VertexBuffer.Usage.STATIC);
            //?}
        }
        Tesselator tesselator = Tesselator.getInstance();
        //? if >1.20.1 {
        BufferBuilder buffer = tesselator.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        geometry.accept(buffer);
        target.bind();
        target.upload(buffer.buildOrThrow());
        VertexBuffer.unbind();
        //?} else if <1.19 {
        /*BufferBuilder buffer = tesselator.getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        geometry.accept(buffer);
        buffer.end();
        target.upload(buffer);
        *///?} else {
        /*BufferBuilder buffer = tesselator.getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        geometry.accept(buffer);
        target.bind();
        target.upload(buffer.end());
        VertexBuffer.unbind();
        *///?}
        return target;
    }
    //?} else {
    /*private MappableRingBuffer vertices;
    private MappableRingBuffer uniforms;
    private static final Vector3f MODEL_OFFSET = new Vector3f();
    private static final Matrix4f TEXTURE_MATRIX = new Matrix4f();
    private static final Matrix4f IDENTITY_MODEL_VIEW = new Matrix4f();

    GpuBufferSlice uploadUniforms(int bytes, Consumer<ByteBuffer> write) {
        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        GpuBufferSlice slice = uploadUniforms(encoder, bytes, write);
        GpuCompat.submit(encoder);
        return slice;
    }

    GpuBufferSlice uploadUniforms(CommandEncoder encoder, int bytes, Consumer<ByteBuffer> write) {
        if (uniforms == null) {
            uniforms = new MappableRingBuffer(() -> "Cartography map uniforms",
                    GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, Math.max(256, bytes));
        }
        var slice = uniforms.currentBuffer().slice(0, bytes);
        GpuCompat.writeBuffer(encoder, slice, data -> {
            ByteBuffer buffer = data.order(ByteOrder.nativeOrder());
            write.accept(buffer);
        });
        return slice;
    }

    void drawModern(GpuTextureView colorTarget, GpuTextureView depthTarget, RenderPipeline pipeline,
            float x, float y, float width, float height, Vector4f colorModulator,
            GpuBufferSlice customUniforms, Consumer<RenderPass> bindTextures) {
        drawModern(colorTarget, depthTarget, pipeline, colorModulator, customUniforms, bindTextures,
                buffer -> emitQuad(buffer, x, y, x + width, y + height, 0, 1, 0));
    }

    void drawModern(GpuTextureView colorTarget, GpuTextureView depthTarget, RenderPipeline pipeline,
            Vector4f colorModulator, GpuBufferSlice customUniforms, Consumer<RenderPass> bindTextures,
            Consumer<BufferBuilder> geometry) {
        BufferBuilder buffer = beginGeometry(pipeline.getVertexFormat());
        geometry.accept(buffer);

        try (MeshData mesh = buffer.buildOrThrow()) {
            drawMesh(RenderSystem.getDevice().createCommandEncoder(), colorTarget, depthTarget, pipeline,
                    mesh, colorModulator, "MapUniforms", customUniforms, bindTextures);
        }
    }

    static RenderPipeline.Builder pipeline(String name, String vertex, String fragment,
            VertexFormat format, String[] samplers, String... uniforms) {
        return GpuCompat.bindings(GpuCompat.quads(RenderPipeline.builder(), format), samplers, uniforms)
                .withLocation(RegistryCompat.getLocation("cartography:pipeline/" + name))
                .withVertexShader(RegistryCompat.getLocation("cartography:core/" + vertex + "_pipeline"))
                .withFragmentShader(RegistryCompat.getLocation("cartography:core/" + fragment + "_pipeline"))
                .withCull(false);
    }

    BufferBuilder beginGeometry(VertexFormat vertexFormat) {
        //? if >=26.2 {
        return new BufferBuilder(geometryBuffer, com.mojang.blaze3d.PrimitiveTopology.QUADS, vertexFormat);
        //?} else {
        return Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, vertexFormat);
        //?}
    }

    void drawMesh(CommandEncoder encoder, GpuTextureView colorTarget, GpuTextureView depthTarget, RenderPipeline pipeline,
            MeshData mesh, Vector4f colorModulator, String uniformName, GpuBufferSlice customUniforms,
            Consumer<RenderPass> bindTextures) {
        int vertexBufferSize = mesh.vertexBuffer().remaining();
        if (vertices == null || vertices.size() < vertexBufferSize) {
            int capacity = vertexBufferSize;
            if (vertices != null) {
                capacity = (int) Math.max(vertexBufferSize, Math.min(Integer.MAX_VALUE, 2L * vertices.size()));
                vertices.close();
            }
            vertices = new MappableRingBuffer(() -> "Cartography map vertices",
                    GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_MAP_WRITE, capacity);
        }
        GpuCompat.writeBuffer(encoder, vertices.currentBuffer().slice(0, vertexBufferSize),
                data -> MemoryUtil.memCopy(mesh.vertexBuffer(), data));
        int indexCount = mesh.drawState().indexCount();
        RenderSystem.AutoStorageIndexBuffer indexBuffer = RenderSystem.getSequentialBuffer(VertexFormat.Mode.QUADS);
        GpuBuffer indices = indexBuffer.getBuffer(indexCount);
        GpuBufferSlice dynamicTransforms = colorModulator == null ? null
                : RenderSystem.getDynamicUniforms().writeTransform(IDENTITY_MODEL_VIEW, colorModulator, MODEL_OFFSET, TEXTURE_MATRIX);
        try (RenderPass pass = GpuCompat.renderPass(encoder, () -> "Cartography map geometry", colorTarget, depthTarget)) {
            GpuCompat.setPipeline(pass, pipeline);
            if (dynamicTransforms != null) {
                RenderSystem.bindDefaultUniforms(pass);
                pass.setUniform("DynamicTransforms", dynamicTransforms);
            }
            if (customUniforms != null) {
                pass.setUniform(uniformName, customUniforms);
            }
            if (bindTextures != null) {
                bindTextures.accept(pass);
            }
            GpuCompat.vertexBuffer(pass, vertices.currentBuffer());
            pass.setIndexBuffer(indices, indexBuffer.type());
            GpuCompat.drawIndexed(pass, indexCount);
        }
        GpuCompat.submit(encoder);
        vertices.rotate();
        if (customUniforms != null) {
            uniforms.rotate();
        }
    }

    *///?}

    @Override
    public void close() {
        //? if >=26.2 {
        /*geometryBuffer.close();
        *///?}
        //? if >=26.1 {
        /*if (vertices != null) {
            vertices.close();
        }
        if (uniforms != null) {
            uniforms.close();
        }
        *///?}
    }
}
