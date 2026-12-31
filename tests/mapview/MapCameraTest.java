package net.rasanovum.cartography.client.gui;

import net.minecraft.core.BlockPos;

public final class MapCameraTest {
    private static final int WIDTH = 640;
    private static final int HEIGHT = 360;
    private static final int MARGIN = 40;
    private static final MapCoordinateSystem CAMERA = new MapCoordinateSystem(-2000, -1800, 4096, 4096, 1, 0, 0, 3, 12, -8);

    public static void main(String[] args) {
        unsnappedCoordinates();
        var world = MapCoordinateSystem.resolveWorld(0, 0, 640, 360, -25_000_000, 29_000_000, 0.001);
        near(world.worldX(320), -25_000_000, 1e-6);
        near(world.worldZ(180), 29_000_000, 1e-6);
        near(world.worldScale(), 0.001, 1e-9);
        near(MapCoordinateSystem.resolveWorld(0, 0, 640, 360, 0, 0, 1e-8).worldScale(), 1e-5, 1e-10);
        overscanGridAndReuse();
        easedCursorLock();
        easedFitClampsPan();
        fitInsideParchment();
        cutoutEdgeOpacity();
        System.out.println("Unsnapped camera, anchored overscan, UV transform and eased zoom passed");
    }

    private static void unsnappedCoordinates() {
        var first = viewport(CAMERA).info();
        var shifted = viewport(CAMERA.withPan(0.375f, -0.625f)).info();
        BlockPos marker = new BlockPos(42, 0, -19);
        near(shifted.screenX(marker) - first.screenX(marker), 0.375, 1e-5);
        near(shifted.screenY(marker) - first.screenY(marker), -0.625, 1e-5);
        near(shifted.worldX(shifted.screenX(42.5)), 42.5, 1e-10);
        near(shifted.worldZ(shifted.screenY(-18.5)), -18.5, 1e-10);
    }

    private static void overscanGridAndReuse() {
        var first = viewport(CAMERA);
        var smallPan = viewport(CAMERA.withPan(12.375f, -7.25f));
        var largePan = viewport(CAMERA.withPan(110.625f, -65.125f));
        var easedZoom = viewport(CAMERA.zoomAt(WIDTH / 2f, HEIGHT / 2f, WIDTH, HEIGHT, 3.45f, MARGIN));
        var largeZoom = viewport(CAMERA.zoomAt(WIDTH / 2f, HEIGHT / 2f, WIDTH, HEIGHT, 4, MARGIN));
        var zoomOut = viewport(CAMERA.zoomAt(0, HEIGHT / 2f, WIDTH, HEIGHT, 2.45f, MARGIN));
        for (int guiScale : new int[]{ 1, 2, 3, 4, 7 }) {
            MapSubplane plane = MapSubplane.anchor(first, guiScale);
            MapSubplane next = MapSubplane.anchor(largePan, guiScale);
            require(plane.textureWidth() <= 4096 && plane.textureHeight() <= 4096, "Subplane exceeds texture cap");
            if (guiScale >= 3) {
                require(plane.textureWidth() >= 1800, "Capped plane left too much physical resolution unused");
            }
            require(plane.covers(first, guiScale), "New subplane lacks its viewport");
            require(plane.covers(smallPan, guiScale), "Small drag rebuilt the plane");
            for (var changed : new MapViewport[]{ largePan, easedZoom, largeZoom, zoomOut }) {
                require(!plane.covers(changed, guiScale), "Changed camera must rebuild the plane");
                var rebuilt = MapSubplane.anchor(changed, guiScale);
                require(rebuilt.covers(changed, guiScale), "Rebuilt plane lacks its viewport");
                near(rebuilt.worldScale(), changed.info().worldScale(), 0);
                near(rebuilt.pathRadius(), Math.max(1.0f, changed.info().scale() * 0.5f), 0);
                require(rebuilt.width() == plane.width() && rebuilt.height() == plane.height(), "Plane dimensions changed");
                require(rebuilt.textureWidth() == plane.textureWidth() && rebuilt.textureHeight() == plane.textureHeight(),
                        "Camera change resized the texture");
                sameUvWorldPoint(rebuilt, changed);
            }
            double xShift = next.originX() - plane.originX();
            double yShift = next.originY() - plane.originY();
            near(xShift, Math.rint(xShift), 1e-10);
            near(yShift, Math.rint(yShift), 1e-10);
            double density = plane.pixelsPerStep() / (double) plane.gridStep();
            near(xShift * density, Math.rint(xShift * density), 1e-9);
            near(yShift * density, Math.rint(yShift * density), 1e-9);
            sameUvWorldPoint(plane, smallPan);
            sameUvWorldPoint(plane, easedZoom);
            sameUvWorldPoint(next, largePan);
        }
    }

    private static void sameUvWorldPoint(MapSubplane plane, MapViewport viewport) {
        var uv = plane.uv(viewport);
        double x = 0.125;
        double y = 0.75;
        near(plane.worldX((uv.x() + uv.width() * x) * plane.width()),
                viewport.info().worldX(viewport.clipX() + viewport.clipWidth() * x), 1e-9);
        near(plane.worldZ((uv.y() + uv.height() * y) * plane.height()),
                viewport.info().worldZ(viewport.clipY() + viewport.clipHeight() * y), 1e-9);
    }

    private static void easedCursorLock() {
        float x = 241.25f;
        float y = 147.75f;
        var target = CAMERA.zoomAt(x, y, WIDTH, HEIGHT, 4.2f, MARGIN);
        var ease = new MapCameraEase(CAMERA, target, 1L);
        var start = CAMERA.resolve(WIDTH, HEIGHT, MARGIN, true);
        double wx = start.worldX(x);
        double wz = start.worldZ(y);
        float previousZoom = CAMERA.zoom();
        for (long nanos : new long[]{ 20_000_001, 80_000_001, 159_000_001, 160_000_001 }) {
            var current = ease.sample(nanos, WIDTH, HEIGHT, MARGIN, false);
            var info = current.resolve(WIDTH, HEIGHT, MARGIN, true);
            require(current.zoom() >= previousZoom && current.zoom() <= target.zoom(), "Zoom did not converge");
            near(info.worldX(x), wx, 1e-4);
            near(info.worldZ(y), wz, 1e-4);
            previousZoom = current.zoom();
        }
        require(ease.complete(160_000_001), "Zoom did not settle");
        require(!ease.complete(159_000_001), "Zoom settled early");
        require(ease.sample(200_000_001, WIDTH, HEIGHT, MARGIN, false).equals(target), "Wrong final camera");
    }

    private static void easedFitClampsPan() {
        var target = CAMERA.zoomToFit(new BlockPos(2049, 0, 2200), new BlockPos(2095, 0, 2295), WIDTH, HEIGHT, MARGIN);
        var ease = new MapCameraEase(CAMERA, target, 0);
        for (int time = 0; time <= 160; time += 10) {
            var camera = ease.sample(time * 1_000_000L, WIDTH, HEIGHT, MARGIN, false);
            require(camera.equals(camera.clamped(WIDTH, HEIGHT, MARGIN, false)), "Fit exceeded pan bounds");
        }
        var reset = new MapCameraEase(target.clamped(WIDTH, HEIGHT, MARGIN, false), CAMERA.withZoom(1), 0);
        var settled = reset.sample(160_000_000L, WIDTH, HEIGHT, MARGIN, false);
        near(settled.zoom(), 1, 0);
        near(settled.panX(), 0, 0);
        near(settled.panY(), 0, 0);
    }

    private static void fitInsideParchment() {
        var camera = new MapCoordinateSystem(-50, -50, 640, 640, 1, 20, 20, 1, 0, 0);
        for (boolean horizontal : new boolean[]{ true, false }) {
            int width = horizontal ? 512 : 272;
            int height = horizontal ? 272 : 512;
            int clip = 217;
            var min = new BlockPos(horizontal ? -6 : 0, 0, horizontal ? 0 : -6);
            var max = new BlockPos(horizontal ? 46 : 0, 0, horizontal ? 0 : 46);
            var fit = camera.zoomToFit(min, max,
                    width, height, MARGIN, false, clip, clip).clamped(width, height, MARGIN);
            var viewport = new MapViewport(fit.resolve(width, height, MARGIN, true),
                    (width - clip) / 2, (height - clip) / 2, clip, clip, 12, 1);
            for (int pos : new int[]{ 0, 40 }) {
                var point = viewport.worldToScreen(new BlockPos(horizontal ? pos : 0, 0, horizontal ? 0 : pos));
                require(viewport.isMarkerVisibleAt(point.x, point.y), "Group zoom clipped a member");
            }
        }
    }

    private static void cutoutEdgeOpacity() {
        for (float alpha : new float[]{ 0.05f, Math.nextUp(0.05f) }) {
            var frame = new MapViewport(viewport(CAMERA).info(), 0, 0, 200, 200, 0, alpha);
            require(MapViewport.isMarkerVisible(alpha) == (alpha > 0.05f)
                    && frame.isMarkerVisibleAt(100, 100) == MapViewport.isMarkerVisible(alpha),
                    "marker drawing and hit testing disagree at the opacity cutoff");
        }
        var cutout = new MapViewport.EdgeCutout(100.0f, 50.0f, 30.0f, 6.0f);
        var vp = new MapViewport(CAMERA.resolve(0, 0, 200, 200, 0, true), 0, 20, 200, 180, 10.0f, 1.0f, cutout,
                new MapViewport.EdgeCutout(100.0f, 170.0f, 30.0f, 6.0f));
        near(vp.edgeOpacity(100.0, 45.0), 0.0, 1e-5);
        near(vp.edgeOpacity(100.0, 50.0), 0.0, 1e-5);
        near(vp.edgeOpacity(100.0, 55.0), 0.5, 1e-5);
        near(vp.edgeOpacity(100.0, 62.0), 1.0, 1e-5);
        near(vp.edgeOpacity(135.0, 35.0), 0.5, 1e-5);
        near(vp.edgeOpacity(170.0, 35.0), 1.0, 1e-5);
        // Both cutouts share the same rounded SDF and the viewport combines their masks.
        for (double x : new double[]{ 100.0, 124.0, 130.0, 135.0, 170.0 }) {
            for (double y : new double[]{ 35.0, 44.0, 50.0, 55.0, 62.0, 100.0 }) {
                near(vp.topCutout().signedDistance(x, y, false),
                        vp.bottomCutout().signedDistance(x, 220.0 - y, true), 1e-6);
                near(vp.edgeOpacity(x, y), vp.edgeOpacity(x, 220.0 - y), 1e-6);
            }
        }
        near(vp.edgeOpacity(100.0, 180.0), 0.0, 1e-5);
        near(vp.edgeOpacity(100.0, 170.0), 0.0, 1e-5);
        near(vp.edgeOpacity(100.0, 165.0), 0.5, 1e-5);
        near(vp.edgeOpacity(100.0, 158.0), 1.0, 1e-5);
        near(vp.markerOpacity(135.0, 185.0), 0.5, 1e-5);
        near(vp.edgeOpacity(100.0, 110.0), 1.0, 1e-5);
        if (vp.isMarkerVisibleAt(100, 45) || vp.isMarkerVisibleAt(100, 180)
                || vp.isMarkerVisibleAt(100, 51) || vp.isMarkerVisibleAt(200, 110)) {
            throw new AssertionError("Hidden parchment must reject marker hits");
        }
        if (!vp.isMarkerVisibleAt(100, 55) || !vp.isMarkerVisibleAt(100, 165)) {
            throw new AssertionError("Partially visible markers must accept hits inside the mask");
        }
    }

    private static MapViewport viewport(MapCoordinateSystem camera) {
        return new MapViewport(camera.resolve(12, 18, WIDTH, HEIGHT, MARGIN, true),
                12, 18, WIDTH, HEIGHT, 12, 1);
    }

    private static void near(double actual, double expected, double tolerance) {
        require(Math.abs(actual - expected) <= tolerance, "Expected " + expected + " but got " + actual);
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
