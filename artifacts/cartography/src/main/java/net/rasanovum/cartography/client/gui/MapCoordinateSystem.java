package net.rasanovum.cartography.client.gui;

import java.awt.Point;
import net.minecraft.core.BlockPos;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public record MapCoordinateSystem(Layout layout, float zoom, float panX, float panY) {
    public static final float MAX_TOTAL_SCALE = 6.1917364f;

    public record Layout(int worldStartX, int worldStartZ, int bakedW, int bakedH, int bakeScale, int offX, int offY) {
        public Layout {
            bakedW = Math.max(1, bakedW);
            bakedH = Math.max(1, bakedH);
            bakeScale = Math.max(1, bakeScale);
        }
    }

    public MapCoordinateSystem {
        zoom = Float.isFinite(zoom) && zoom > 0 ? zoom : 1.0f;
        panX = finitePan(panX);
        panY = finitePan(panY);
    }

    public MapCoordinateSystem(int worldStartX, int worldStartZ, int bakedW, int bakedH, int bakeScale, int offX, int offY, float zoom, float panX, float panY) {
        this(new Layout(worldStartX, worldStartZ, bakedW, bakedH, bakeScale, offX, offY), zoom, panX, panY);
    }

    public int worldStartX() { return layout.worldStartX(); }
    public int worldStartZ() { return layout.worldStartZ(); }
    public int bakedW() { return layout.bakedW(); }
    public int bakedH() { return layout.bakedH(); }
    public int bakeScale() { return layout.bakeScale(); }
    public int offX() { return layout.offX(); }
    public int offY() { return layout.offY(); }

    public MapCoordinateSystem(BlockPos min, BlockPos max, int origW, int origH, int bakedW, int bakedH, int bakeScale) {
        this(min.getX(), min.getZ(), bakedW, bakedH, bakeScale,
                (bakedW - origW) / 2, (bakedH - origH) / 2, 1.0f, 0.0f, 0.0f);
    }

    public static MapRenderInfo resolveWorld(int viewportX, int viewportY, int viewportW, int viewportH, double centerX, double centerZ, double scale) {
        float clamped = (float) Math.max(1e-5, Math.min(MAX_TOTAL_SCALE, scale));
        return new MapRenderInfo(viewportX, viewportY, viewportW, viewportH, clamped, clamped, clamped, 0, 0,
                viewportX + viewportW * 0.5 - centerX * clamped,
                viewportY + viewportH * 0.5 - centerZ * clamped);
    }

    public MapRenderInfo resolve(int screenW, int screenH, int margin, boolean applyZoom) {
        return resolve(0, 0, screenW, screenH, margin, applyZoom);
    }

    public MapRenderInfo resolve(int viewportX, int viewportY, int viewportW, int viewportH, int margin, boolean applyZoom) {
        return resolve(viewportX, viewportY, viewportW, viewportH, margin, applyZoom, false);
    }

    public MapRenderInfo resolve(int viewportX, int viewportY, int viewportW, int viewportH, int margin, boolean applyZoom, boolean coverViewport) {
        float bScale = calculateBaseScale(viewportW, viewportH, margin, coverViewport);
        float rScale = applyZoom ? renderScale(bScale) : bScale;
        float px = applyZoom ? clampPan(panX, layout.bakedW, layout.offX, viewportW, margin, rScale, bScale, coverViewport) : 0;
        float py = applyZoom ? clampPan(panY, layout.bakedH, layout.offY, viewportH, margin, rScale, bScale, coverViewport) : 0;

        double exactW = layout.bakedW * (double) rScale;
        double exactH = layout.bakedH * (double) rScale;
        double exactX = viewportX + (viewportW - exactW) / 2.0 + px;
        double exactY = viewportY + (viewportH - exactH) / 2.0 + py;
        double worldOriginX = exactX + (layout.offX - layout.worldStartX / (double) layout.bakeScale) * rScale;
        double worldOriginY = exactY + (layout.offY - layout.worldStartZ / (double) layout.bakeScale) * rScale;
        int sW = (int) Math.round(exactW);
        int sH = (int) Math.round(exactH);
        return new MapRenderInfo(
                (int) Math.round(exactX),
                (int) Math.round(exactY),
                sW,
                sH,
                rScale,
                bScale,
                rScale / (double) layout.bakeScale, layout.offX * bScale, layout.offY * bScale,
                worldOriginX,
                worldOriginY);
    }

    private float calculateBaseScale(int screenW, int screenH, int margin, boolean coverViewport) {
        float horizontal = available(screenW, margin) / layout.bakedW;
        float vertical = available(screenH, margin) / layout.bakedH;
        return coverViewport ? Math.max(horizontal, vertical) : Math.min(horizontal, vertical);
    }

    private static float available(int size, int margin) {
        return Math.max(1, (long) size - margin);
    }

    private float renderScale(float baseScale) {
        return Math.min(Math.max(baseScale, MAX_TOTAL_SCALE), baseScale * zoom);
    }

    private static float finitePan(float pan) {
        return Float.isFinite(pan) ? pan : 0;
    }

    private static float clampPan(float pan, int baked, int offset, int viewport, int margin, float scale, float baseScale, boolean cover) {
        float extra = cover
                ? baked * scale - available(viewport, margin)
                : (baked - 2.0f * offset) * (scale - baseScale);
        float limit = Math.max(0, extra / 2);
        return Math.max(-limit, Math.min(limit, pan));
    }

    public MapCoordinateSystem clamped(int screenW, int screenH, int margin) {
        return clamped(screenW, screenH, margin, false);
    }

    public MapCoordinateSystem clamped(int screenW, int screenH, int margin, boolean coverViewport) {
        float bScale = calculateBaseScale(screenW, screenH, margin, coverViewport);
        float rScale = renderScale(bScale);
        return new MapCoordinateSystem(layout, zoom,
                clampPan(panX, layout.bakedW, layout.offX, screenW, margin, rScale, bScale, coverViewport),
                clampPan(panY, layout.bakedH, layout.offY, screenH, margin, rScale, bScale, coverViewport));
    }

    private float capZoom(float z, float bScale) {
        float clampedZ = Math.max(1.0f, Float.isNaN(z) ? zoom : z);
        if (bScale > 0) {
            float maxAllowedZ = Math.max(1.0f, MAX_TOTAL_SCALE / bScale);
            clampedZ = Math.min(clampedZ, maxAllowedZ);
        }
        return clampedZ;
    }

    public MapCoordinateSystem withZoom(float z) {
        return new MapCoordinateSystem(layout, Float.isFinite(z) ? Math.max(1.0f, z) : zoom, panX, panY);
    }

    public MapCoordinateSystem withPan(float dx, float dy) {
        return new MapCoordinateSystem(layout, zoom, panX + finitePan(dx), panY + finitePan(dy));
    }

    MapCoordinateSystem interpolate(MapCoordinateSystem target, float t) {
        if (t >= 1.0f) {
            return target;
        }
        return new MapCoordinateSystem(layout,
                zoom + (target.zoom - zoom) * t,
                panX + (target.panX - panX) * t,
                panY + (target.panY - panY) * t);
    }

    public MapCoordinateSystem zoomAt(float mx, float my, int screenW, int screenH, float newZoom) {
        return zoomAt(mx, my, screenW, screenH, newZoom, 40);
    }

    public MapCoordinateSystem zoomAt(float mx, float my, int screenW, int screenH, float newZoom, int margin) {
        return zoomAt(mx, my, screenW, screenH, newZoom, margin, false);
    }

    public MapCoordinateSystem zoomAt(float mx, float my, int screenW, int screenH, float newZoom, int margin, boolean coverViewport) {
        float bScale = calculateBaseScale(screenW, screenH, margin, coverViewport);
        float nextZoom = capZoom(newZoom, bScale);

        if (!Float.isFinite(mx) || !Float.isFinite(my)) {
            return withZoom(nextZoom);
        }
        float zRatio = nextZoom / (renderScale(bScale) / bScale);
        // Keep the world point under the cursor fixed as the scale changes.
        float nextPanX = mx - screenW / 2.0f - (mx - screenW / 2.0f - panX) * zRatio;
        float nextPanY = my - screenH / 2.0f - (my - screenH / 2.0f - panY) * zRatio;
        return new MapCoordinateSystem(layout, nextZoom, nextPanX, nextPanY);
    }

    public MapCoordinateSystem zoomToFit(BlockPos min, BlockPos max, int screenW, int screenH, int margin) {
        return zoomToFit(min, max, screenW, screenH, margin, false);
    }

    public MapCoordinateSystem zoomToFit(BlockPos min, BlockPos max, int screenW, int screenH, int margin, boolean coverViewport) {
        return zoomToFit(min, max, screenW, screenH, margin, coverViewport, screenW, screenH);
    }

    MapCoordinateSystem zoomToFit(BlockPos min, BlockPos max, int screenW, int screenH, int margin, boolean coverViewport, int clipW, int clipH) {
        float bScale = calculateBaseScale(screenW, screenH, margin, coverViewport);

        float areaW = (float) Math.max(1, (long) max.getX() - min.getX() + 1) / layout.bakeScale;
        float areaH = (float) Math.max(1, (long) max.getZ() - min.getZ() + 1) / layout.bakeScale;

        float targetW = Math.min(clipW, screenW - margin * 4.0f);
        float targetH = Math.min(clipH, screenH - margin * 4.0f);

        float nextZoom = coverViewport
                ? Math.max(targetW / (areaW * bScale), targetH / (areaH * bScale))
                : Math.min(targetW / (areaW * bScale), targetH / (areaH * bScale));
        nextZoom = capZoom(nextZoom, bScale);

        float rScale = bScale * nextZoom;

        float centerX = (float) ((long) min.getX() + max.getX()) / 2.0f;
        float centerZ = (float) ((long) min.getZ() + max.getZ()) / 2.0f;

        float bx = (centerX - layout.worldStartX) / (float) layout.bakeScale + layout.offX;
        float bz = (centerZ - layout.worldStartZ) / (float) layout.bakeScale + layout.offY;

        float nextPanX = (layout.bakedW * rScale / 2.0f) - (bx * rScale);
        float nextPanY = (layout.bakedH * rScale / 2.0f) - (bz * rScale);

        return new MapCoordinateSystem(layout, nextZoom, nextPanX, nextPanY);
    }

    public MapCoordinateSystem centeredOn(BlockPos center, int viewportW, int viewportH, int margin, float requestedZoom) {
        return centeredOn(center.getX(), center.getZ(), viewportW, viewportH, margin, requestedZoom);
    }

    public MapCoordinateSystem centeredOn(double centerX, double centerZ, int viewportW, int viewportH, int margin, float requestedScale) {
        return centeredOn(centerX, centerZ, viewportW, viewportH, margin, requestedScale, false);
    }

    MapCoordinateSystem centeredOn(double centerX, double centerZ, int viewportW, int viewportH, int margin, float requestedScale, boolean coverViewport) {
        if (!Double.isFinite(centerX) || !Double.isFinite(centerZ) || !Float.isFinite(requestedScale)) {
            return this;
        }
        float nextScale = Math.max(0.1f, Math.min(MAX_TOTAL_SCALE, requestedScale));

        double bx = (centerX - layout.worldStartX) / layout.bakeScale + layout.offX;
        double bz = (centerZ - layout.worldStartZ) / layout.bakeScale + layout.offY;

        float nextPanX = (float) (layout.bakedW * nextScale / 2.0 - bx * nextScale);
        float nextPanY = (float) (layout.bakedH * nextScale / 2.0 - bz * nextScale);

        float baseScale = calculateBaseScale(viewportW, viewportH, margin, coverViewport);
        float nextZoom = nextScale / baseScale;
        return new MapCoordinateSystem(layout, nextZoom, nextPanX, nextPanY);
    }

    public record MapRenderInfo(
            int x, int y, int width, int height, float scale, float baseScale, double worldScale, float padX, float padY,
            double worldOriginX, double worldOriginY) {
        public float zoomRatio() {
            return baseScale == 0 ? 1.0f : scale / baseScale;
        }

        public double screenX(double worldX) {
            return worldOriginX + worldX * worldScale();
        }

        public double screenY(double worldZ) {
            return worldOriginY + worldZ * worldScale();
        }

        public float screenX(BlockPos pos) {
            return (float) screenX(pos.getX() + 0.5);
        }

        public float screenY(BlockPos pos) {
            return (float) screenY(pos.getZ() + 0.5);
        }

        public double worldX(double screenX) {
            return (screenX - worldOriginX) / worldScale();
        }

        public double worldZ(double screenY) {
            return (screenY - worldOriginY) / worldScale();
        }

        public Point worldToScreen(double worldX, double worldZ) {
            return new Point((int) Math.round(screenX(worldX)), (int) Math.round(screenY(worldZ)));
        }

        public Point worldToScreen(BlockPos pos) {
            return worldToScreen(pos.getX() + 0.5, pos.getZ() + 0.5);
        }
    }
}
