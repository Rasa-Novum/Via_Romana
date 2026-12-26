package net.rasanovum.cartography.client.gui;

import java.awt.Point;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.rasanovum.rosetta.client.gui.GuiCompat;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public record MapViewport(
        MapCoordinateSystem.MapRenderInfo info,
        int clipX,
        int clipY,
        int clipWidth,
        int clipHeight,
        float edgeFadePixels,
        float opacity,
        EdgeCutout topCutout,
        EdgeCutout bottomCutout) {
    public record EdgeCutout(float centerX, float boundaryY, float halfWidth, float cornerRadius) {
        public static final EdgeCutout NONE = new EdgeCutout(0.0f, 0.0f, 0.0f, 0.0f);

        public boolean isActive() {
            return halfWidth > 0.0f;
        }

        public double signedDistance(double screenX, double screenY, boolean bottom) {
            double r = Math.max(0.0, Math.min(cornerRadius, halfWidth));
            double qx = Math.abs(screenX - centerX) - (halfWidth - r);
            double qy = (bottom ? boundaryY - screenY : screenY - boundaryY) + r;
            return Math.hypot(Math.max(qx, 0.0), Math.max(qy, 0.0)) + Math.min(Math.max(qx, qy), 0.0) - r;
        }
    }

    public MapViewport {
        topCutout = topCutout == null ? EdgeCutout.NONE : topCutout;
        bottomCutout = bottomCutout == null ? EdgeCutout.NONE : bottomCutout;
    }

    public MapViewport(
            MapCoordinateSystem.MapRenderInfo info,
            int clipX,
            int clipY,
            int clipWidth,
            int clipHeight,
            float edgeFadePixels,
            float opacity) {
        this(info, clipX, clipY, clipWidth, clipHeight, edgeFadePixels, opacity, EdgeCutout.NONE, EdgeCutout.NONE);
    }
    static int contentSize(int size, int padding) {
        return Math.max(1, size - padding * 2);
    }

    boolean hasClip() {
        return clipWidth > 0 && clipHeight > 0;
    }

    public Point worldToScreen(double worldX, double worldZ) {
        return info.worldToScreen(worldX, worldZ);
    }

    public Point worldToScreen(BlockPos pos) {
        return info.worldToScreen(pos);
    }

    public Point center() {
        return new Point(clipX + clipWidth / 2, clipY + clipHeight / 2);
    }

    public boolean contains(double screenX, double screenY) {
        return screenX >= clipX
                && screenX < clipX + clipWidth
                && screenY >= clipY
                && screenY < clipY + clipHeight;
    }

    public float edgeOpacity(int screenX, int screenY) {
        return edgeOpacity((double) screenX, screenY);
    }

    public float edgeOpacity(double screenX, double screenY) {
        if (edgeFadePixels <= 0.0f) {
            return 1.0f;
        }
        double dx = Math.min(screenX - clipX, clipX + clipWidth - screenX);
        double dy = Math.min(screenY - clipY, clipY + clipHeight - screenY);
        double distance = Math.min(dx, dy);
        if (topCutout.isActive()) {
            distance = Math.min(distance, topCutout.signedDistance(screenX, screenY, false));
        }
        if (bottomCutout.isActive()) {
            distance = Math.min(distance, bottomCutout.signedDistance(screenX, screenY, true));
        }
        return (float) Math.max(0.0, Math.min(1.0, distance / edgeFadePixels));
    }

    public float markerOpacity(int screenX, int screenY) {
        return markerOpacity((double) screenX, screenY);
    }

    public float markerOpacity(double screenX, double screenY) {
        return opacity * edgeOpacity(screenX, screenY);
    }

    /** Hit testing respects clipping but ignores grain. */
    public boolean isMarkerVisibleAt(double screenX, double screenY) {
        if (!contains(screenX, screenY)) return false;
        float fade = edgeOpacity(screenX, screenY);
        return opacity * fade * fade * (3.0f - 2.0f * fade) > 0.05f;
    }

    public void renderClipped(GuiGraphics graphics, Runnable draw) {
        if (!hasClip()) {
            return;
        }
        GuiCompat.enableScissor(graphics, clipX, clipY, clipX + clipWidth, clipY + clipHeight);
        try {
            draw.run();
        } finally {
            GuiCompat.disableScissor(graphics);
        }
    }
}
