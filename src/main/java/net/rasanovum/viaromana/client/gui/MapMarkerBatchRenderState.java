package net.rasanovum.viaromana.client.gui;

//? if >=26.1 {
/*import com.mojang.blaze3d.vertex.VertexConsumer;
import net.rasanovum.rosetta.client.render.TexturedQuadEmitter;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.rasanovum.rosetta.client.render.CompatGuiElementRenderState;
import org.joml.Matrix3x2f;

import java.util.List;

record MapMarkerBatchRenderState(
        TextureSetup textureSetup,
        Matrix3x2f pose,
        List<MapDestinationOverlay.MarkerDrawCall> calls,
        ScreenRectangle scissorArea,
        ScreenRectangle bounds
) implements CompatGuiElementRenderState {
    MapMarkerBatchRenderState(
            TextureSetup textureSetup,
            Matrix3x2f pose,
            List<MapDestinationOverlay.MarkerDrawCall> calls,
            ScreenRectangle scissorArea
    ) {
        this(textureSetup, pose, calls, scissorArea, calculateBounds(pose, calls, scissorArea));
    }

    private static final Pipeline GUI_PIPELINE = new Pipeline(MapMarkerCompat.MARKER_PIPELINE);

    @Override public Pipeline guiPipeline() { return GUI_PIPELINE; }

    @Override
    public void buildVertices(VertexConsumer vertices) {
        for (MapDestinationOverlay.MarkerDrawCall call : calls) {
            float x0 = call.x();
            float y0 = call.y();
            float x1 = x0 + call.width();
            float y1 = y0 + call.height();
            if (!call.pivoted()) {
                TexturedQuadEmitter.emit(vertices, pose, x0, y0, x1, y1,
                        call.u0(), call.v0(), call.u1(), call.v1(), call.r(), call.g(), call.b(), call.a());
                continue;
            }
            call.emitPivoted((x, y, u, v) -> vertices.addVertexWith2DPose(pose, x, y)
                    .setUv(u, v).setColor(call.r(), call.g(), call.b(), call.a()));
        }
    }

    private static ScreenRectangle calculateBounds(Matrix3x2f pose, List<MapDestinationOverlay.MarkerDrawCall> calls, ScreenRectangle scissorArea) {
        if (calls.isEmpty()) return ScreenRectangle.empty();

        float minX = Float.POSITIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY;
        float maxY = Float.NEGATIVE_INFINITY;
        for (MapDestinationOverlay.MarkerDrawCall call : calls) {
            if (!call.pivoted()) {
                minX = Math.min(minX, call.x());
                minY = Math.min(minY, call.y());
                maxX = Math.max(maxX, call.x() + call.width());
                maxY = Math.max(maxY, call.y() + call.height());
            } else {
                float r = (float) Math.hypot(Math.max(Math.abs(call.x()), Math.abs(call.x() + call.width())),
                        Math.max(Math.abs(call.y()), Math.abs(call.y() + call.height())));
                minX = Math.min(minX, call.pivotX() - r);
                minY = Math.min(minY, call.pivotY() - r);
                maxX = Math.max(maxX, call.pivotX() + r);
                maxY = Math.max(maxY, call.pivotY() + r);
            }
        }

        int x = (int) Math.floor(minX);
        int y = (int) Math.floor(minY);
        int width = Math.max(1, (int) Math.ceil(maxX) - x);
        int height = Math.max(1, (int) Math.ceil(maxY) - y);
        ScreenRectangle bounds = new ScreenRectangle(x, y, width, height).transformMaxBounds(pose);
        return scissorArea != null ? scissorArea.intersection(bounds) : bounds;
    }
}
*///?}
