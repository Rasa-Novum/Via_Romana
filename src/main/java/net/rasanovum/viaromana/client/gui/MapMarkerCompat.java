package net.rasanovum.viaromana.client.gui;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.client.render.RenderUtil;
import net.rasanovum.rosetta.client.render.TexturedQuadEmitter;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.ResourceLocation;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
//? if >=26.1 {
/*import net.rasanovum.rosetta.client.render.GpuCompat;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.rasanovum.cartography.mixins.client.GuiGraphicsAccessor;
import org.joml.Matrix3x2f;
*///?} elif >=1.19 {
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.vertex.VertexBuffer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.TextureManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
//?}
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
//? if <26.2
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import org.joml.Matrix4f;

import java.util.List;
import java.util.Map;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
final class MapMarkerCompat {
    private MapMarkerCompat() {}

    //? if >=1.19 && <26.1 {
    private static VertexBuffer markerBuffer;
    //?}

    //? if >=26.1 {
    /*private static final RenderPipeline MARKER_PIPELINE = GpuCompat.bindings(GpuCompat.quads(RenderPipeline.builder(), DefaultVertexFormat.POSITION_TEX_COLOR),
            new String[] {"Sampler0"}, "DynamicTransforms", "Projection")
            .withLocation(RegistryCompat.getLocation("via_romana:pipeline/map_marker"))
            .withVertexShader(RegistryCompat.getLocation("minecraft:core/position_tex_color"))
            .withFragmentShader(RegistryCompat.getLocation("via_romana:core/map_marker"))
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
            .withCull(false)
            .build();
    *///?}

    static void clearBuffers() {
        //? if >=1.19 && <26.1 {
        if (markerBuffer != null) {
            markerBuffer.close();
            markerBuffer = null;
        }
        //?}
    }

    static void flushMarkerBatches(GuiGraphics guiGraphics, Map<ResourceLocation, List<MapDestinationOverlay.MarkerDrawCall>> batches,
                                   int clipX, int clipY, int clipWidth, int clipHeight) {
        if (batches.isEmpty()) return;

        //? if >=26.1 {
        /*Matrix3x2f pose = new Matrix3x2f(guiGraphics.pose());
        ScreenRectangle scissor = clipWidth > 0 && clipHeight > 0
                ? new ScreenRectangle(clipX, clipY, clipWidth, clipHeight).transformMaxBounds(pose)
                : null;
        var renderState = ((GuiGraphicsAccessor) (Object) guiGraphics).cartography$getGuiRenderState();
        var textureManager = Minecraft.getInstance().getTextureManager();
        for (Map.Entry<ResourceLocation, List<MapDestinationOverlay.MarkerDrawCall>> entry : batches.entrySet()) {
            AbstractTexture texture = textureManager.getTexture(entry.getKey());
            renderState.addGuiElement(new MapMarkerBatchRenderState(
                    MARKER_PIPELINE,
                    TextureSetup.singleTexture(texture.getTextureView(), texture.getSampler()),
                    pose,
                    entry.getValue(),
                    scissor
            ));
        }
        *///?} elif >=1.19 {
        ShaderInstance shader = GameRenderer.getPositionTexColorShader();
        if (shader == null) return;
        int batchCap = batches.size();
        int[] texIds = new int[batchCap];
        int[] indexOffsets = new int[batchCap];
        int[] indexCounts = new int[batchCap];
        int runCount = 0;
        int totalIndices = 0;

        TextureManager textures = Minecraft.getInstance().getTextureManager();
        Matrix4f matrix = guiGraphics.pose().last().pose();
        Tesselator tesselator = Tesselator.getInstance();
        //? if >1.20.1 {
        BufferBuilder buffer = tesselator.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        //?} else {
        /*BufferBuilder buffer = tesselator.getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        *///?}
        for (Map.Entry<ResourceLocation, List<MapDestinationOverlay.MarkerDrawCall>> entry : batches.entrySet()) {
            List<MapDestinationOverlay.MarkerDrawCall> calls = entry.getValue();
            if (calls.isEmpty()) continue;
            texIds[runCount] = textures.getTexture(entry.getKey()).getId();
            indexOffsets[runCount] = totalIndices;
            int indices = calls.size() * 6;
            indexCounts[runCount] = indices;
            totalIndices += indices;
            runCount++;
            for (MapDestinationOverlay.MarkerDrawCall call : calls) {
                emitCall(buffer, matrix, call);
            }
        }
        //? if >1.20.1 {
        var mesh = buffer.build();
        //?} else {
        /*var mesh = buffer.endOrDiscardIfEmpty();
        *///?}
        if (mesh == null || runCount == 0) return;

        if (markerBuffer == null) {
            //? if <1.20 {
            /*markerBuffer = new VertexBuffer();
            *///?} else {
            markerBuffer = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
            //?}
        }
        try (var blend = RenderUtil.captureBlend()) {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(() -> shader);
            markerBuffer.bind();
            try {
                markerBuffer.upload(mesh);
                var sequential = RenderSystem.getSequentialBuffer(VertexFormat.Mode.QUADS);
                sequential.bind(totalIndices);
                VertexFormat.IndexType indexType = sequential.type();
                if (shader.MODEL_VIEW_MATRIX != null) shader.MODEL_VIEW_MATRIX.set(RenderSystem.getModelViewMatrix());
                if (shader.PROJECTION_MATRIX != null) shader.PROJECTION_MATRIX.set(RenderSystem.getProjectionMatrix());
                if (shader.COLOR_MODULATOR != null) shader.COLOR_MODULATOR.set(1.25f, 1.25f, 1.25f, 1.0f);
                RenderSystem.setShaderTexture(0, texIds[0]);
                shader.setSampler("Sampler0", texIds[0]);
                shader.apply();
                GlStateManager._activeTexture(GL13.GL_TEXTURE0);
                for (int i = 0; i < runCount; i++) {
                    if (i > 0) GlStateManager._bindTexture(texIds[i]);
                    GL11.glDrawElements(GL11.GL_TRIANGLES, indexCounts[i], indexType.asGLType,
                            (long) indexOffsets[i] * indexType.bytes);
                }
            } finally {
                shader.clear();
                VertexBuffer.unbind();
            }
        }
        //?} else {
        /*try (var blend = RenderUtil.captureBlend()) {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
            RenderSystem.setShaderColor(1.25f, 1.25f, 1.25f, 1.0f);

            Matrix4f matrix = guiGraphics.pose().last().pose();
            Tesselator tesselator = Tesselator.getInstance();
            for (Map.Entry<ResourceLocation, List<MapDestinationOverlay.MarkerDrawCall>> entry : batches.entrySet()) {
                RenderSystem.setShaderTexture(0, entry.getKey());
                BufferBuilder buffer = tesselator.getBuilder();
                buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
                for (MapDestinationOverlay.MarkerDrawCall call : entry.getValue()) {
                    emitCall(buffer, matrix, call);
                }
                tesselator.end();
            }
        } finally {
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        }
        *///?}
    }

    //? if <26.1 {
    private static void emitCall(BufferBuilder buffer, Matrix4f matrix, MapDestinationOverlay.MarkerDrawCall call) {
        if (!call.pivoted()) {
            TexturedQuadEmitter.emit(buffer, matrix, call.x(), call.y(), call.x() + call.width(), call.y() + call.height(), 0,
                    call.u0(), call.v0(), call.u1(), call.v1(), call.r(), call.g(), call.b(), call.a());
            return;
        }
        call.emitPivoted((x, y, u, v) -> emitVertex(buffer, matrix, x, y, u, v, call));
    }

    private static void emitVertex(BufferBuilder buffer, Matrix4f matrix, float x, float y, float u, float v,
                                   MapDestinationOverlay.MarkerDrawCall call) {
        //? if >1.20.1 {
        buffer.addVertex(matrix, x, y, 0.0f).setUv(u, v).setColor(call.r(), call.g(), call.b(), call.a());
        //?} else {
        /*buffer.vertex(matrix, x, y, 0.0f).uv(u, v).color(call.r(), call.g(), call.b(), call.a()).endVertex();
        *///?}
    }
    //?}
}
