package net.rasanovum.cartography.client.gui;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.core.BlockPos;
import net.rasanovum.cartography.client.map.MapScene;
import net.rasanovum.cartography.client.map.MapScene.Line;
//? if <26.1 {
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
//?} else {
/*import net.rasanovum.rosetta.client.render.GpuCompat;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.DepthStencilState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.CompareOp;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTextureView;
import java.util.Optional;
*///?}

import java.util.List;

final class MapPathOverlay implements AutoCloseable {
    private static final int MAX_CLEARING_EDGE = 1024;
    //? if <26.1 {
    static ShaderInstance shader;
    //?} else {
    /*private static final RenderPipeline PIPELINE = pipeline(false);
    private static final RenderPipeline CLEARING_PIPELINE = pipeline(true);

    private static RenderPipeline pipeline(boolean clearing) {
        return MapQuadDraw.pipeline(clearing ? "map_clearing" : "map_path", "map_path", "map_path",
                DefaultVertexFormat.POSITION_TEX_COLOR, new String[] {}, "PathUniforms")
            // Depth keeps the strongest clearing where circles overlap.
            .withColorTargetState(ColorTargetState.DEFAULT)
            .withDepthStencilState(clearing ? Optional.of(new DepthStencilState(CompareOp.LESS_THAN, true)) : Optional.empty())
            .build();
    }
    private final MapQuadDraw quad = new MapQuadDraw();
    *///?}
    private TextureTarget target;
    private final boolean clearing;
    private List<Line> edges = List.of();
    private List<BlockPos> pathChunks = List.of();
    private View lastView;

    MapPathOverlay(boolean clearing) {
        this.clearing = clearing;
    }

    private record View(
            double worldOriginX,
            double worldOriginY,
            double worldScale,
            int width,
            int height,
            float progress,
            int maxWaves,
            float fogDistance,
            int defaultLineColor,
            Object shader) {}

    void setScene(MapScene scene) {
        lastView = null;
        if (clearing) pathChunks = scene == null ? List.of() : scene.clearings();
        else edges = scene == null ? List.of() : scene.lines();
    }

    //? if <26.1 {
    int textureId() { return target == null ? -1 : target.getColorTextureId(); }
    //?} else {
    /*GpuTextureView textureView() { return target == null ? null : target.getColorTextureView(); }
    GpuSampler sampler() {
        return MapRgbaTexture.sampler(clearing);
    }
    *///?}

    void render(MapSubplane plane, float progress, int maxWaves, float clearingDistance, int defaultLineColor) {
        //? if <26.1 {
        if (shader == null) return;
        Object shaderKey = shader;
        //?} else {
        /*Object shaderKey = clearing ? CLEARING_PIPELINE : PIPELINE;
        *///?}
        double worldScale = plane.worldScale();
        View view = new View(
                plane.originX(), plane.originY(), worldScale, plane.width(), plane.height(),
                clearing ? 1 : progress,
                clearing ? 1 : maxWaves,
                clearing ? Math.max(MapScene.MIN_CLEARING_DISTANCE, clearingDistance) : 0,
                clearing ? 0 : (defaultLineColor & 0xFFFFFF),
                shaderKey);
        if (view.equals(lastView)) return;
        // Keep lines pixel-aligned while filtering the lower-resolution clearing mask.
        float clearance = clearing ? MapScene.CLEARING_INNER_RADIUS * (float) worldScale : -1.0f;
        float radius = clearing ? MapScene.clearingRadius(view.fogDistance()) * (float) worldScale : plane.pathRadius();
        //? if <26.1 {
        renderLegacyPass(view, radius, clearance);
        //?} else {
        /*if (!renderModern(view, radius, clearance)) return;
        *///?}
        lastView = view;
    }

    private BufferBuilder buildGeometry(View view, float radius) {
        //? if >1.20.1 {
        //? if >=26.1 {
        /*BufferBuilder buffer = quad.beginGeometry(DefaultVertexFormat.POSITION_TEX_COLOR);
        *///?} else {
        BufferBuilder buffer = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        //?}
        //?} else {
        /*BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        *///?}
        if (clearing) {
            float extent = radius + 1;
            double invScale = 1.0 / view.worldScale();
            double minWorldX = (-extent - view.worldOriginX()) * invScale;
            double maxWorldX = (view.width() + extent - view.worldOriginX()) * invScale;
            double minWorldZ = (-extent - view.worldOriginY()) * invScale;
            double maxWorldZ = (view.height() + extent - view.worldOriginY()) * invScale;
            for (BlockPos centre : pathChunks) {
                int x = centre.getX();
                int z = centre.getZ();
                if (x < minWorldX || x > maxWorldX || z < minWorldZ || z > maxWorldZ) continue;
                emitClearing(buffer, x, z, view, extent);
            }
            return buffer;
        }
        float wave = Math.max(0, Math.min(1, view.progress())) * view.maxWaves();
        boolean fullReveal = view.progress() >= 1;
        float extent = radius + 1;
        int width = view.width();
        int height = view.height();
        double scale = view.worldScale();
        double originX = view.worldOriginX();
        double originY = view.worldOriginY();
        int defaultColor = view.defaultLineColor();
        for (Line edge : edges) {
            if (fullReveal) {
                emit(buffer, edge, width, height, scale, originX, originY, defaultColor, radius, extent, 0, 1);
            } else {
                float fromA = Math.max(0, Math.min(1, wave - edge.waveA()));
                float fromB = Math.max(0, Math.min(1, wave - edge.waveB()));
                if (fromA + fromB >= 1) {
                    emit(buffer, edge, width, height, scale, originX, originY, defaultColor, radius, extent, 0, 1);
                } else {
                    if (fromA > 0) emit(buffer, edge, width, height, scale, originX, originY, defaultColor, radius, extent, 0, fromA);
                    if (fromB > 0) emit(buffer, edge, width, height, scale, originX, originY, defaultColor, radius, extent, 1 - fromB, 1);
                }
            }
        }
        return buffer;
    }

    //? if <26.1 {
    private void renderLegacyPass(View view, float radius, float clearance) {
        int targetWidth = targetSize(view.width(), view);
        int targetHeight = targetSize(view.height(), view);
        target = MapQuadDraw.resizeTarget(target, "Cartography path coverage", targetWidth, targetHeight, false, clearing);
        target.bindWrite(true);
        RenderSystem.clearColor(clearing && pathChunks.isEmpty() ? 1 : 0, 0, 0, 0);
        RenderSystem.clear(GL11.GL_COLOR_BUFFER_BIT, Minecraft.ON_OSX);
        shader.safeGetUniform("ViewSize").set((float) view.width(), (float) view.height());
        shader.safeGetUniform("Radius").set(radius);
        shader.safeGetUniform("Clearance").set(clearance);
        //? if >1.20.1 {
        MeshData mesh = buildGeometry(view, radius).build();
        //?} else if <1.19 {
        /*BufferBuilder mesh = buildGeometry(view, radius);
        mesh.end();
        *///?} else {
        /*BufferBuilder.RenderedBuffer mesh = buildGeometry(view, radius).endOrDiscardIfEmpty();
        *///?}
        if (mesh != null) drawCoverage(mesh, clearing);
    }

    //? if >1.20.1 {
    private static void drawCoverage(MeshData mesh, boolean clearing) {
    //?} else if <1.19 {
    /*private static void drawCoverage(BufferBuilder mesh, boolean clearing) {
    *///?} else {
    /*private static void drawCoverage(BufferBuilder.RenderedBuffer mesh, boolean clearing) {
    *///?}
        shader.apply();
        try {
            // Set blending after apply() because 1.20.1 restores the JSON blend state.
            // MAX keeps overlapping clearings as soft as a single circle.
            if (clearing) {
                RenderSystem.enableBlend();
                RenderSystem.blendEquation(GL14.GL_MAX);
                RenderSystem.blendFunc(GL11.GL_ONE, GL11.GL_ONE);
            } else {
                RenderSystem.disableBlend();
            }
            //? if <1.19 {
            /*BufferUploader._endInternal(mesh);
            *///?} else {
            BufferUploader.draw(mesh);
            //?}
        } finally {
            if (clearing) RenderSystem.blendEquation(GL14.GL_FUNC_ADD);
            shader.clear();
        }
    }
    //?} else {
    /*private boolean renderModern(View view, float radius, float clearance) {
        int targetWidth = targetSize(view.width(), view);
        int targetHeight = targetSize(view.height(), view);
        target = MapQuadDraw.resizeTarget(target, "Cartography " + (clearing ? "cloud clearing" : "path coverage"),
                targetWidth, targetHeight, clearing, clearing);
        GpuTextureView color = target.getColorTextureView();
        GpuTextureView depth = clearing ? target.getDepthTextureView() : null;
        if (color == null || clearing && depth == null) return false;
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        if (clearing) {
            GpuCompat.clearColorAndDepth(encoder, target.getColorTexture(), pathChunks.isEmpty() ? 0xffffffff : 0,
                    target.getDepthTexture(), 1.0);
        } else {
            GpuCompat.clearColor(encoder, target.getColorTexture(), 0);
        }
        MeshData mesh = buildGeometry(view, radius).build();
        if (mesh == null) {
            GpuCompat.submit(encoder);
            return true;
        }
        try (mesh) {
            var uniforms = quad.uploadUniforms(encoder, 16,
                    data -> data.putFloat(view.width()).putFloat(view.height()).putFloat(radius).putFloat(clearance));
            quad.drawMesh(encoder, color, depth, clearing ? CLEARING_PIPELINE : PIPELINE,
                    mesh, null, "PathUniforms", uniforms, null);
        }
        return true;
    }
    *///?}

    private int targetSize(int size, View view) {
        float scale = clearing ? Math.min(1.0f, MAX_CLEARING_EDGE / (float) Math.max(view.width(), view.height())) : 1.0f;
        return Math.max(1, Math.round(size * scale));
    }

    private static void emitClearing(BufferBuilder buffer, int x, int z, View view, float extent) {
        float cx = (float) (view.worldOriginX() + x * view.worldScale());
        float cy = (float) (view.worldOriginY() + z * view.worldScale());
        vertex(buffer, cx, cy, 1, 0, 0, -extent, -extent);
        vertex(buffer, cx, cy, 1, 0, 0, -extent, extent);
        vertex(buffer, cx, cy, 1, 0, 0, extent, extent);
        vertex(buffer, cx, cy, 1, 0, 0, extent, -extent);
    }

    private static void emit(BufferBuilder buffer, Line edge, int width, int height, double scale,
                             double originX, double originY, int defaultColor, float radius, float extent,
                             float start, float end) {
        double ax = originX + (edge.a().getX() + 0.5) * scale;
        double ay = originY + (edge.a().getZ() + 0.5) * scale;
        double dx = ((double) edge.b().getX() - edge.a().getX()) * scale;
        double dy = ((double) edge.b().getZ() - edge.a().getZ()) * scale;
        double x0 = ax + dx * start;
        double y0 = ay + dy * start;
        double x1 = ax + dx * end;
        double y1 = ay + dy * end;
        if (Math.max(x0, x1) < -extent || Math.min(x0, x1) > width + extent
                || Math.max(y0, y1) < -extent || Math.min(y0, y1) > height + extent) return;
        double segDx = x1 - x0;
        double segDy = y1 - y0;
        float length = (float) Math.sqrt(segDx * segDx + segDy * segDy);
        float tx = length > 0.0001f ? (float) (segDx / length) : 1;
        float ty = length > 0.0001f ? (float) (segDy / length) : 0;
        float half = length * 0.5f;
        float cx = (float) ((x0 + x1) * 0.5);
        float cy = (float) ((y0 + y1) * 0.5);
        int phase = edge.dashed() ? edge.dashPhase(scale, radius, start) : 0;
        int color = edge.color() >= 0 ? edge.color() : defaultColor;
        vertex(buffer, cx, cy, tx, ty, half, -half - extent, -extent, color, phase, edge.dashed());
        vertex(buffer, cx, cy, tx, ty, half, -half - extent, extent, color, phase, edge.dashed());
        vertex(buffer, cx, cy, tx, ty, half, half + extent, extent, color, phase, edge.dashed());
        vertex(buffer, cx, cy, tx, ty, half, half + extent, -extent, color, phase, edge.dashed());
    }

    private static void vertex(BufferBuilder buffer, float cx, float cy, float tx, float ty,
                               float half, float along, float across) {
        vertex(buffer, cx, cy, tx, ty, half, along, across, 0xFFFFFF, 0, false);
    }

    private static void vertex(BufferBuilder buffer, float cx, float cy, float tx, float ty,
                               float half, float along, float across, int rgb, int phase, boolean dashed) {
        // Fixed clip depth frees Z to carry the line's half-length.
        // Alpha encodes solid (0) or dash phase plus one. RGB holds the line colour.
        float x = cx + tx * along - ty * across;
        float y = cy + ty * along + tx * across;
        int red = (rgb >> 16) & 0xFF;
        int green = (rgb >> 8) & 0xFF;
        int blue = rgb & 0xFF;
        int dashByte = dashed ? 1 + Math.max(0, Math.min(254, phase)) : 0;
        //? if >1.20.1 {
        buffer.addVertex(x, y, half).setUv(along, across)
                .setColor(red, green, blue, dashByte);
        //?} else {
        /*buffer.vertex(x, y, half).uv(along, across)
                .color(red, green, blue, dashByte).endVertex();
        *///?}
    }

    @Override public void close() {
        if (target != null) target.destroyBuffers();
        target = null;
        //? if >=26.1 {
        /*quad.close();
        *///?}
        setScene(null);
    }
}
