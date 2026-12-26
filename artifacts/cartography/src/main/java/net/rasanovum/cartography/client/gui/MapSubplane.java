package net.rasanovum.cartography.client.gui;

import net.rasanovum.cartography.client.gui.MapCoordinateSystem.MapRenderInfo;

/** Each grid step must span whole pixels in both GUI and render target space. */
record MapSubplane(double originX, double originY, double worldScale, float pathRadius,
                   int width, int height, int guiScale, int gridStep,
                   int pixelsPerStep, int clipWidth, int clipHeight) {
    private static final int MAX_EDGE = 4096;
    private static final int GUARD = 1;

    static MapSubplane anchor(MapViewport viewport, int guiScale) {
        int edge = Math.max(viewport.clipWidth(), viewport.clipHeight());
        int pad = Math.max(16, Math.min(96, (edge + 5) / 6));
        int gridStep = 1;
        int pixelsPerStep = guiScale;
        if ((long) (edge + 2 * (pad + 1)) * guiScale > MAX_EDGE) {
            gridStep = Math.max(8, divideUp(edge + 2 * pad, MAX_EDGE - 2));
            pixelsPerStep = MAX_EDGE / (divideUp(edge + 2 * pad, gridStep) + 2);
        }
        int width = (divideUp(viewport.clipWidth() + 2 * pad, gridStep) + 2) * gridStep;
        int height = (divideUp(viewport.clipHeight() + 2 * pad, gridStep) + 2) * gridStep;
        MapRenderInfo display = viewport.info();
        double x = Math.floor((display.worldOriginX() - viewport.clipX() + pad) / gridStep) * gridStep + gridStep;
        double y = Math.floor((display.worldOriginY() - viewport.clipY() + pad) / gridStep) * gridStep + gridStep;
        return new MapSubplane(x, y, display.worldScale(), Math.max(1.0f, display.scale() * 0.5f),
                width, height, guiScale, gridStep, pixelsPerStep,
                viewport.clipWidth(), viewport.clipHeight());
    }

    private static int divideUp(int size, int divisor) {
        return (size + divisor - 1) / divisor;
    }

    int textureWidth() {
        return width / gridStep * pixelsPerStep;
    }

    int textureHeight() {
        return height / gridStep * pixelsPerStep;
    }

    double worldX(double x) {
        return (x - originX) / worldScale;
    }

    double worldZ(double y) {
        return (y - originY) / worldScale;
    }

    Uv uv(MapViewport viewport) {
        MapRenderInfo display = viewport.info();
        double ratio = worldScale / display.worldScale();
        double x = (viewport.clipX() - display.worldOriginX()) * ratio + originX;
        double y = (viewport.clipY() - display.worldOriginY()) * ratio + originY;
        return new Uv(x / width, y / height,
                viewport.clipWidth() * ratio / width, viewport.clipHeight() * ratio / height);
    }

    boolean covers(MapViewport viewport, int guiScale) {
        if (this.guiScale != guiScale || clipWidth != viewport.clipWidth() || clipHeight != viewport.clipHeight()) {
            return false;
        }
        double ratio = viewport.info().worldScale() / worldScale;
        if (ratio != 1.0) {
            return false;
        }
        Uv uv = uv(viewport);
        double guardX = GUARD / (double) textureWidth();
        double guardY = GUARD / (double) textureHeight();
        return uv.x() >= guardX && uv.y() >= guardY
                && uv.x() + uv.width() <= 1.0 - guardX && uv.y() + uv.height() <= 1.0 - guardY;
    }

    record Uv(double x, double y, double width, double height) {}
}
