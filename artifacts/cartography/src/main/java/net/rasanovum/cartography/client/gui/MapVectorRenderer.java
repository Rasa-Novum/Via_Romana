package net.rasanovum.cartography.client.gui;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.rasanovum.cartography.client.map.MapVectorLayer;
import net.rasanovum.cartography.client.map.MapVectorPath;
import net.rasanovum.cartography.client.map.MapVectorPath.Point;
import net.rasanovum.cartography.client.map.MapVectorStyle;
import net.rasanovum.rosetta.client.gui.GuiCompat;
//? if <1.19.3 {
/*import com.mojang.math.Matrix4f;
*///?} else {
import org.joml.Matrix4f;
//?}
//? if <26.1 {
import net.rasanovum.rosetta.client.render.LegacyRenderState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import org.lwjgl.opengl.GL11;
//?} else {
/*import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.textures.GpuTextureView;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.rasanovum.rosetta.client.render.CompatGuiElementRenderState;
import net.rasanovum.cartography.mixins.client.GuiGraphicsAccessor;
import net.rasanovum.rosetta.client.render.GpuCompat;
import net.rasanovum.rosetta.util.RegistryCompat;
import org.joml.Matrix3x2fc;
import org.joml.Vector4f;
*///?}

final class MapVectorRenderer {
    private static final double TOLERANCE_PX = 0.5;
    private static final double PIXELATED_RAIL_MIN_WIDTH = 3.5;
    private static final int PIXELATED_CODE_OFFSET = 256;
    //? if <26.1 {
    static ShaderInstance shader;
    static ShaderInstance offscreenShader;
    static ShaderInstance blitShader;
    //?} else {
    /*private static final Vector4f WHITE_MODULATOR = new Vector4f(1.0F, 1.0F, 1.0F, 1.0F);
    static final RenderPipeline PIPELINE = GpuCompat.bindings(
            GpuCompat.quads(RenderPipeline.builder(), DefaultVertexFormat.POSITION_TEX_COLOR),
            new String[] {}, "DynamicTransforms", "Projection")
            .withLocation(RegistryCompat.getLocation("cartography:pipeline/map_vector"))
            .withVertexShader(RegistryCompat.getLocation("minecraft:core/position_tex_color"))
            .withFragmentShader(RegistryCompat.getLocation("cartography:core/map_vector_pipeline"))
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
            .withCull(false)
            .build();
    static final RenderPipeline OFFSCREEN_PIPELINE = MapQuadDraw.pipeline(
            "map_vector_offscreen", "map_vector_offscreen", "map_vector",
            DefaultVertexFormat.POSITION_TEX_COLOR, new String[] {}, "DynamicTransforms")
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
            .build();
    static final RenderPipeline BLIT_PIPELINE = GpuCompat.bindings(
            GpuCompat.quads(RenderPipeline.builder(), DefaultVertexFormat.POSITION_TEX_COLOR),
            new String[] {"Sampler0"}, "DynamicTransforms", "Projection")
            .withLocation(RegistryCompat.getLocation("cartography:pipeline/map_vector_blit"))
            .withVertexShader(RegistryCompat.getLocation("minecraft:core/position_tex_color"))
            .withFragmentShader(RegistryCompat.getLocation("cartography:core/map_vector_blit_pipeline"))
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
            .withCull(false)
            .build();
    *///?}

    private MapVectorRenderer() {}

    static final class TargetPool implements AutoCloseable {
        private static final int MAX_TARGETS = 8;
        private final List<TextureTarget> targets = new ArrayList<>();
        private int nextSlot;
        //? if >=26.1 {
        /*final MapQuadDraw quad = new MapQuadDraw();
        *///?}

        void beginFrame() {
            nextSlot = 0;
        }

        TextureTarget acquire(int width, int height) {
            //? if <26.1 {
            int slot = 0;
            //?} else {
            /*int slot = nextSlot++;
            *///?}
            while (targets.size() <= slot) targets.add(null);
            TextureTarget resized = MapQuadDraw.resizeTarget(
                    targets.get(slot), "Cartography vector overlay " + slot, width, height, false, false);
            targets.set(slot, resized);
            return resized;
        }

        @Override
        public void close() {
            for (TextureTarget target : targets) {
                if (target != null) {
                    //? if <26.1 {
                    LegacyRenderState.drawOffscreen(target::destroyBuffers);
                    //?} else {
                    /*target.destroyBuffers();
                    *///?}
                }
            }
            targets.clear();
            nextSlot = 0;
            //? if >=26.1 {
            /*quad.close();
            *///?}
        }
    }

    static void drawWorld(GuiGraphics graphics, MapViewport viewport, List<MapVectorLayer> layers, TargetPool targets) {
        draw(graphics, viewport, layers, true, targets);
    }

    static void drawScreen(GuiGraphics graphics, MapViewport viewport, List<MapVectorLayer> layers, TargetPool targets) {
        draw(graphics, viewport, layers, false, targets);
    }

    private static void draw(GuiGraphics graphics, MapViewport viewport, List<MapVectorLayer> layers,
                             boolean worldSpace, TargetPool targets) {
        if (layers.isEmpty() || !viewport.hasClip() || viewport.opacity() <= 0) return;
        int start = 0;
        while (start < layers.size()) {
            boolean pixelated = layers.get(start).style().pixelated();
            int end = start + 1;
            while (end < layers.size() && layers.get(end).style().pixelated() == pixelated) end++;
            drawRun(graphics, viewport, layers.subList(start, end), worldSpace, pixelated, targets);
            start = end;
        }
    }

    record PixelGrid(double shiftX, double shiftY, int width, int height,
                     float u0, float vBottom, float u1, float vTop) {
        static PixelGrid of(MapViewport viewport, boolean worldSpace) {
            return of(viewport.clipX(), viewport.clipY(), viewport.clipWidth(), viewport.clipHeight(),
                    viewport.info().worldOriginX(), viewport.info().worldOriginY(), worldSpace);
        }

        static PixelGrid of(int clipX, int clipY, int clipWidth, int clipHeight,
                            double worldOriginX, double worldOriginY, boolean worldSpace) {
            if (!worldSpace) {
                return new PixelGrid(-clipX, -clipY, clipWidth, clipHeight, 0.0f, 0.0f, 1.0f, 1.0f);
            }
            double floorX = Math.floor(clipX - worldOriginX);
            double floorY = Math.floor(clipY - worldOriginY);
            double fracX = Math.max(0.0, Math.min(1.0, (clipX - worldOriginX) - floorX));
            double fracY = Math.max(0.0, Math.min(1.0, (clipY - worldOriginY) - floorY));
            int width = clipWidth + 1;
            int height = clipHeight + 1;
            return new PixelGrid(-floorX, -floorY, width, height,
                    (float) (fracX / width), (float) (1.0 - (fracY + clipHeight) / height),
                    (float) ((fracX + clipWidth) / width), (float) (1.0 - fracY / height));
        }
    }

    private static void drawRun(GuiGraphics graphics, MapViewport viewport, List<MapVectorLayer> layers,
                                boolean worldSpace, boolean pixelated, TargetPool targets) {
        //? if <26.1 {
        if (pixelated ? offscreenShader == null || blitShader == null : shader == null) return;
        //?} else {
        /*// Deferred blits still reference every target used earlier in this frame.
        if (targets.nextSlot >= TargetPool.MAX_TARGETS) pixelated = false;
        *///?}
        List<Vertex> fills = new ArrayList<>();
        List<Vertex> strokes = new ArrayList<>();
        PixelGrid grid = pixelated ? PixelGrid.of(viewport, worldSpace) : null;
        double scale = worldSpace ? viewport.info().worldScale() : 1;
        double originX = worldSpace ? viewport.info().worldOriginX() : 0;
        double originY = worldSpace ? viewport.info().worldOriginY() : 0;
        double emitX = pixelated ? grid.shiftX() : originX;
        double emitY = pixelated ? grid.shiftY() : originY;
        double overscan = pixelated && worldSpace ? 1 : 0;
        for (MapVectorLayer layer : layers) {
            var stroke = layer.style().stroke();
            double margin = (stroke == null ? 0 : 3 * (stroke.width().resolve(viewport.info().worldScale()) / 2 + 1)) + overscan;
            if (!layer.path().intersects((viewport.clipX() - originX - margin) / scale,
                    (viewport.clipY() - originY - margin) / scale,
                    (viewport.clipX() + viewport.clipWidth() - originX + margin) / scale,
                    (viewport.clipY() + viewport.clipHeight() - originY + margin) / scale)) continue;
            var path = layer.path().flatten(scale, TOLERANCE_PX);
            emitFill(fills, path, layer.style().fillArgb(), viewport.opacity(), emitX, emitY);
            if (stroke != null) {
                emitStroke(strokes, path, stroke, viewport, originX, originY, emitX, emitY, pixelated, overscan);
            }
        }
        if (fills.isEmpty() && strokes.isEmpty()) return;
        fills.addAll(strokes);
        submit(graphics, viewport, fills, grid, targets);
    }

    private record Vertex(float x, float y, float phase, float across, int argb) {}

    private static void vertex(List<Vertex> out, Point point, double x, double y, double phase, double across, int argb) {
        out.add(new Vertex((float) (point.x() + x), (float) (point.y() + y), (float) phase, (float) across, argb));
    }

    private static int opacity(int argb, float opacity) {
        return (argb & 0xffffff) | (Math.round((argb >>> 24) * opacity) << 24);
    }

    private static void emitFill(List<Vertex> out, MapVectorPath.Flattened path, int argb, float opacity,
                                 double x, double y) {
        argb = opacity(argb, opacity);
        if (!path.closed() || argb >>> 24 == 0 || path.samples().size() < 3) return;
        for (var triangle : path.triangles()) {
            // Duplicate the last vertex to submit one triangle through the quad pipeline.
            vertex(out, triangle.a(), x, y, 0, 0, argb);
            vertex(out, triangle.b(), x, y, 0, 0, argb);
            vertex(out, triangle.c(), x, y, 0, 0, argb);
            vertex(out, triangle.c(), x, y, 0, 0, argb);
        }
    }

    private static void emitStroke(List<Vertex> out, MapVectorPath.Flattened path, MapVectorStyle.Stroke stroke,
                                   MapViewport viewport, double screenX, double screenY,
                                   double emitX, double emitY, boolean pixelated, double overscan) {
        int argb = opacity(stroke.argb(), viewport.opacity());
        var samples = path.samples();
        int n = samples.size();
        if (argb >>> 24 == 0 || n < 2) return;
        boolean closed = path.closed() && n > 2;
        double resolvedWidth = stroke.width().resolve(viewport.info().worldScale());
        double half = resolvedWidth / 2;
        double extent = half + Math.min(1, half);
        double across = extent / half;
        double period = stroke.pattern().period(path.length(), closed);
        // UV.y packs the pattern in multiples of eight plus signed coverage, leaving RGBA free.
        MapVectorStyle.Mode patternMode = stroke.pattern().mode();
        double rawDuty = stroke.pattern().duty();
        if (pixelated && patternMode == MapVectorStyle.Mode.RAIL && resolvedWidth < PIXELATED_RAIL_MIN_WIDTH) {
            patternMode = MapVectorStyle.Mode.DASHED;
            rawDuty = Math.max(0.35, rawDuty);
        }
        int duty = Math.max(1, Math.min(100, (int) Math.round(rawDuty * 100)));
        int mode = switch (patternMode) {
            case SOLID -> 1;
            case DASHED -> 1 + duty;
            case RAIL -> 101 + duty;
        };
        double code = (mode + (pixelated ? PIXELATED_CODE_OFFSET : 0)) * 8;
        Point offset = join(samples, 0, closed, extent);
        for (int i = 0; i < (closed ? n : n - 1); i++) {
            int next = (i + 1) % n;
            Point a = samples.get(i).point();
            Point b = samples.get(next).point();
            Point endOffset = join(samples, next, closed, extent);
            double margin = extent * 3 + overscan;
            if (Math.max(a.x(), b.x()) + screenX + margin >= viewport.clipX()
                    && Math.min(a.x(), b.x()) + screenX - margin <= viewport.clipX() + viewport.clipWidth()
                    && Math.max(a.y(), b.y()) + screenY + margin >= viewport.clipY()
                    && Math.min(a.y(), b.y()) + screenY - margin <= viewport.clipY() + viewport.clipHeight()) {
                double start = samples.get(i).distance() / period;
                // Reduce phase locally to keep long paths precise across joins.
                start -= Math.floor(start);
                double end = start + Math.hypot(b.x() - a.x(), b.y() - a.y()) / period;
                vertex(out, a, emitX + offset.x(), emitY + offset.y(), start, code + across, argb);
                vertex(out, a, emitX - offset.x(), emitY - offset.y(), start, code - across, argb);
                vertex(out, b, emitX - endOffset.x(), emitY - endOffset.y(), end, code - across, argb);
                vertex(out, b, emitX + endOffset.x(), emitY + endOffset.y(), end, code + across, argb);
            }
            offset = endOffset;
        }
    }

    /** Share the bisector so neighbouring caps never blend twice. */
    private static Point join(List<MapVectorPath.Sample> points, int i, boolean closed, double extent) {
        int n = points.size();
        Point current = points.get(i).point();
        Point previous = points.get((i + n - 1) % n).point();
        Point next = points.get((i + 1) % n).point();
        if (!closed && i == 0) previous = current;
        if (!closed && i == n - 1) next = current;
        double inLength = Math.hypot(current.x() - previous.x(), current.y() - previous.y());
        double outLength = Math.hypot(next.x() - current.x(), next.y() - current.y());
        double inX = inLength > 0 ? (previous.y() - current.y()) / inLength : 0;
        double inY = inLength > 0 ? (current.x() - previous.x()) / inLength : 0;
        double outX = outLength > 0 ? (current.y() - next.y()) / outLength : inX;
        double outY = outLength > 0 ? (next.x() - current.x()) / outLength : inY;
        if (inLength == 0) {
            inX = outX;
            inY = outY;
        }
        double divisor = 1 + inX * outX + inY * outY;
        if (divisor < 1e-6) return new Point(outX * extent, outY * extent);
        double mx = (inX + outX) / divisor;
        double my = (inY + outY) / divisor;
        double factor = extent * Math.min(1, 3 / Math.hypot(mx, my));
        // Keep the shared edge inside its neighbouring segments at very short, sharp bends.
        if (inLength > 0) {
            double along = Math.abs(mx * inY - my * inX);
            if (along > 0) factor = Math.min(factor, inLength * 0.49 / along);
        }
        if (outLength > 0) {
            double along = Math.abs(mx * outY - my * outX);
            if (along > 0) factor = Math.min(factor, outLength * 0.49 / along);
        }
        return new Point(mx * factor, my * factor);
    }

    private static void submit(GuiGraphics guiGraphics, MapViewport viewport, List<Vertex> vertices,
                               PixelGrid grid, TargetPool targets) {
        int clipX = viewport.clipX();
        int clipY = viewport.clipY();
        int clipWidth = viewport.clipWidth();
        int clipHeight = viewport.clipHeight();
        //? if <26.1 {
        GuiCompat.flush(guiGraphics);
        try (var bindings = LegacyRenderState.saveShaderBindings(grid == null ? 0 : 1)) {
            if (grid != null) {
                MapOverlayTarget.drawIntermediate(() -> {
                    TextureTarget target = targets.acquire(grid.width(), grid.height());
                    target.setClearColor(0, 0, 0, 0);
                    target.clear(Minecraft.ON_OSX);
                    target.bindWrite(true);
                    MapQuadDraw.enableAlphaBlend();
                    RenderSystem.setShader(() -> offscreenShader);
                    MapQuadDraw.drawLegacy(DefaultVertexFormat.POSITION_TEX_COLOR,
                            buffer -> emitNdcVertices(buffer, vertices, grid.width(), grid.height()));
                });
            }
            boolean depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
            boolean cull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
            try {
                viewport.renderClipped(guiGraphics, () -> {
                    MapQuadDraw.enableAlphaBlend();
                    RenderSystem.disableDepthTest();
                    RenderSystem.disableCull();
                    Matrix4f matrix = guiPose(guiGraphics);
                    if (grid == null) {
                        RenderSystem.setShader(() -> shader);
                        MapQuadDraw.drawLegacy(DefaultVertexFormat.POSITION_TEX_COLOR, buffer -> {
                            for (Vertex v : vertices) addColorVertex(buffer, matrix, v.x, v.y, v.phase, v.across, v.argb);
                        });
                        return;
                    }
                    RenderSystem.setShader(() -> blitShader);
                    RenderSystem.setShaderTexture(0, targets.targets.get(0).getColorTextureId());
                    MapQuadDraw.drawLegacy(DefaultVertexFormat.POSITION_TEX, buffer -> {
                        addTexVertex(buffer, matrix, clipX, clipY, grid.u0(), grid.vTop());
                        addTexVertex(buffer, matrix, clipX, clipY + clipHeight, grid.u0(), grid.vBottom());
                        addTexVertex(buffer, matrix, clipX + clipWidth, clipY + clipHeight, grid.u1(), grid.vBottom());
                        addTexVertex(buffer, matrix, clipX + clipWidth, clipY, grid.u1(), grid.vTop());
                    });
                });
            } finally {
                RenderSystem.defaultBlendFunc();
                if (depth) RenderSystem.enableDepthTest();
                else RenderSystem.disableDepthTest();
                if (cull) RenderSystem.enableCull();
                else RenderSystem.disableCull();
            }
        }
        //?} else {
        /*// The default GUI text parameters snapshot both the pose and the active scissor.
        var parameters = guiGraphics.textRenderer().defaultParameters();
        Matrix3x2fc pose = parameters.pose();
        ScreenRectangle scissor = new ScreenRectangle(clipX, clipY, clipWidth, clipHeight).transformMaxBounds(pose);
        if (parameters.scissor() != null) scissor = scissor.intersection(parameters.scissor());
        if (scissor == null) return;
        var state = ((GuiGraphicsAccessor) (Object) guiGraphics).cartography$getGuiRenderState();
        if (grid == null) {
            state.addGuiElement(new VectorRenderState(pose, vertices, scissor));
            return;
        }
        TextureTarget target = targets.acquire(grid.width(), grid.height());
        GpuTextureView colorView = target.getColorTextureView();
        if (colorView == null) return;
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        GpuCompat.clearColor(encoder, target.getColorTexture(), 0);
        BufferBuilder buffer = targets.quad.beginGeometry(DefaultVertexFormat.POSITION_TEX_COLOR);
        emitNdcVertices(buffer, vertices, grid.width(), grid.height());
        MeshData mesh = buffer.build();
        if (mesh == null) {
            GpuCompat.submit(encoder);
            return;
        }
        try (mesh) {
            targets.quad.drawMesh(encoder, colorView, null, OFFSCREEN_PIPELINE, mesh, WHITE_MODULATOR, null, null, null);
        }
        state.addGuiElement(new BlitRenderState(pose, colorView, clipX, clipY, clipX + clipWidth, clipY + clipHeight,
                grid.u0(), grid.vBottom(), grid.u1(), grid.vTop(), scissor));
        *///?}
    }

    private static void emitNdcVertices(BufferBuilder buffer, List<Vertex> vertices, int width, int height) {
        for (Vertex v : vertices) {
            float ndcX = v.x / width * 2.0f - 1.0f;
            float ndcY = 1.0f - v.y / height * 2.0f;
            //? if >1.20.1 {
            buffer.addVertex(ndcX, ndcY, 0).setUv(v.phase, v.across).setColor(v.argb);
            //?} else {
            /*buffer.vertex(ndcX, ndcY, 0).uv(v.phase, v.across)
                    .color(v.argb >> 16 & 255, v.argb >> 8 & 255, v.argb & 255, v.argb >>> 24).endVertex();
            *///?}
        }
    }

    //? if <26.1 {
    private static Matrix4f guiPose(GuiGraphics guiGraphics) {
        //? if <1.19.3 {
        /*return guiGraphics.last().pose();
        *///?} else {
        return guiGraphics.pose().last().pose();
        //?}
    }

    private static void addColorVertex(BufferBuilder buffer, Matrix4f matrix,
                                       float x, float y, float u, float v, int argb) {
        //? if >1.20.1 {
        buffer.addVertex(matrix, x, y, 0).setUv(u, v).setColor(argb);
        //?} else {
        /*buffer.vertex(matrix, x, y, 0).uv(u, v)
                .color(argb >> 16 & 255, argb >> 8 & 255, argb & 255, argb >>> 24).endVertex();
        *///?}
    }

    private static void addTexVertex(BufferBuilder buffer, Matrix4f matrix, float x, float y, float u, float v) {
        //? if >1.20.1 {
        buffer.addVertex(matrix, x, y, 0).setUv(u, v);
        //?} else {
        /*buffer.vertex(matrix, x, y, 0).uv(u, v).endVertex();
        *///?}
    }
    //?} else {
    /*private record VectorRenderState(Matrix3x2fc pose, List<Vertex> vertices,
                                     ScreenRectangle scissorArea) implements CompatGuiElementRenderState {
        private static final Pipeline GUI_PIPELINE = new Pipeline(PIPELINE);

        @Override public Pipeline guiPipeline() { return GUI_PIPELINE; }
        @Override public TextureSetup textureSetup() { return TextureSetup.noTexture(); }
        @Override public ScreenRectangle bounds() { return scissorArea; }

        @Override
        public void buildVertices(VertexConsumer consumer) {
            for (Vertex v : vertices) {
                consumer.addVertexWith2DPose(pose, v.x, v.y).setUv(v.phase, v.across).setColor(v.argb);
            }
        }
    }

    private record BlitRenderState(Matrix3x2fc pose, GpuTextureView textureView,
                                   float x0, float y0, float x1, float y1,
                                   float u0, float vBottom, float u1, float vTop,
                                   ScreenRectangle scissorArea) implements CompatGuiElementRenderState {
        private static final Pipeline GUI_PIPELINE = new Pipeline(BLIT_PIPELINE);

        @Override public Pipeline guiPipeline() { return GUI_PIPELINE; }
        @Override public TextureSetup textureSetup() {
            return TextureSetup.singleTexture(textureView, MapRgbaTexture.sampler(false));
        }
        @Override public ScreenRectangle bounds() { return scissorArea; }

        @Override
        public void buildVertices(VertexConsumer consumer) {
            consumer.addVertexWith2DPose(pose, x0, y0).setUv(u0, vTop).setColor(0xFFFFFFFF);
            consumer.addVertexWith2DPose(pose, x0, y1).setUv(u0, vBottom).setColor(0xFFFFFFFF);
            consumer.addVertexWith2DPose(pose, x1, y1).setUv(u1, vBottom).setColor(0xFFFFFFFF);
            consumer.addVertexWith2DPose(pose, x1, y0).setUv(u1, vTop).setColor(0xFFFFFFFF);
        }
    }
    *///?}
}
