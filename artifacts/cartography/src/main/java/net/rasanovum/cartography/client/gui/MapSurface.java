package net.rasanovum.cartography.client.gui;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.rasanovum.cartography.client.map.MapScene;
import net.rasanovum.cartography.client.map.MapStyle;
import net.rasanovum.cartography.client.map.MapViewportConfig;
import net.rasanovum.cartography.map.MapArea;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public final class MapSurface implements AutoCloseable {
    public static final float DEFAULT_FADE_SECONDS = 0.75f;
    private static final float MAX_FRAME_DELTA_SECONDS = 0.1f;
    private static final float INITIAL_FADE_STEP_SECONDS = 1.0f / 60.0f;
    private static final float ZOOM_STEP = 1.2f;

    private static MapSurface screen;
    private final Supplier<MapStyle> style;
    private MapRenderer renderer;
    private final List<MapOverlay> overlays = new ArrayList<>();
    private MapViewportConfig config;
    private final float fadeDurationSeconds;
    private int x;
    private int y;
    private int width;
    private int height;
    private float alpha;
    private long lastFrameNanos;
    private MapArea cameraArea;
    private MapCoordinateSystem camera;
    private MapCameraEase cameraEase;
    private boolean cameraEaseLocked;
    private MapViewport.EdgeCutout topCutout = MapViewport.EdgeCutout.NONE;
    private MapViewport.EdgeCutout bottomCutout = MapViewport.EdgeCutout.NONE;

    public MapSurface(MapViewportConfig config) {
        this(() -> MapStyle.DEFAULT, config, DEFAULT_FADE_SECONDS);
    }

    public MapSurface(Supplier<MapStyle> style, MapViewportConfig config, float fadeDurationSeconds) {
        this.style = style;
        this.renderer = new MapRenderer(style);
        this.config = Objects.requireNonNull(config, "config");
        this.fadeDurationSeconds = Math.max(0.0f, fadeDurationSeconds);
    }

    /** Acquire after the previous screen releases its surface. */
    public static MapSurface acquireScreen(Supplier<MapStyle> style, MapViewportConfig config, MapOverlay overlay) {
        if (screen == null || screen.style != style || !screen.overlays.isEmpty()) {
            if (screen != null && screen.overlays.isEmpty()) screen.close();
            screen = new MapSurface(style, config, DEFAULT_FADE_SECONDS);
        }
        screen.setConfig(config);
        screen.addOverlay(overlay);
        return screen;
    }

    public void releaseScreen() {
        overlays.clear();
        if (renderer.isClosed()) {
            if (this == screen) screen = null;
            return;
        }
        if (this != screen) {
            close();
            return;
        }
        cameraArea = null;
        camera = null;
        setCutouts(null, null);
        suspend();
        renderer.resetScreen();
    }

    public static void clearScreenCache() {
        if (screen == null) return;
        screen.close();
        if (screen.overlays.isEmpty()) screen = null;
    }

    public void setBounds(int x, int y, int width, int height) {
        if (this.x != x || this.y != y || this.width != width || this.height != height) {
            cancelCameraEase();
        }
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
    }

    public void setConfig(MapViewportConfig config) {
        Objects.requireNonNull(config, "config");
        if (this.config.margin() != config.margin() || this.config.contentPadding() != config.contentPadding()
                || this.config.coverViewport() != config.coverViewport() || config.camera() instanceof MapViewportConfig.Camera.Follow) {
            cancelCameraEase();
        }
        this.config = config;
    }

    public MapViewportConfig config() {
        return config;
    }

    public MapRenderer renderer() {
        return renderer;
    }

    public float alpha() {
        return alpha;
    }

    public boolean isReady() {
        return (camera != null || config.camera() instanceof MapViewportConfig.Camera.World) && renderer.isReady();
    }

    public boolean contains(double screenX, double screenY) {
        return screenX >= x && screenX < x + width && screenY >= y && screenY < y + height;
    }

    public boolean acceptsInput(double screenX, double screenY) {
        return isReady() && contains(screenX, screenY);
    }

    public void addOverlay(MapOverlay overlay) {
        overlays.add(Objects.requireNonNull(overlay, "overlay"));
    }

    public MapViewport render(
            GuiGraphics graphics, MapScene scene, MapViewportConfig frameConfig, float progress, float targetAlpha) {
        return render(graphics, scene, frameConfig, progress, targetAlpha, -1, -1, 0.0f, null);
    }

    public MapViewport render(
            GuiGraphics graphics,
            MapScene scene,
            MapViewportConfig frameConfig,
            float progress,
            float targetAlpha,
            int mouseX,
            int mouseY,
            float deltaSeconds) {
        return render(graphics, scene, frameConfig, progress, targetAlpha, mouseX, mouseY, deltaSeconds, null);
    }

    /** The callback runs only when the scene is ready to draw. */
    public MapViewport render(
            GuiGraphics graphics,
            MapScene scene,
            MapViewportConfig frameConfig,
            float progress,
            float targetAlpha,
            int mouseX,
            int mouseY,
            float deltaSeconds,
            Runnable beforeDraw) {
        if (renderer.isClosed()) {
            if (this != screen) return null;
            renderer = new MapRenderer(style);
        }
        setConfig(frameConfig);
        if (scene == null || width <= 0 || height <= 0) {
            return null;
        }
        float clampedTarget = Math.max(0.0f, Math.min(1.0f, targetAlpha));
        if (clampedTarget > 0.0f) {
            syncCamera(scene.area());
            if (!renderer.ensureReady(graphics, scene, config, viewState(), x, y, width, height)) {
                return null;
            }
            stepFade(clampedTarget);
            if (beforeDraw != null) beforeDraw.run();
        } else {
            if (!isReady()) {
                resetFade();
                return null;
            }
            stepFade(clampedTarget);
            if (alpha <= 0.001f) {
                resetFade();
                return null;
            }
        }
        return drawFrame(graphics, clampedTarget > 0.0f ? null : scene, progress, mouseX, mouseY, deltaSeconds);
    }

    private MapViewport drawFrame(GuiGraphics graphics, MapScene unpreparedScene, float progress,
                                  int mouseX, int mouseY, float deltaSeconds) {
        stepCamera();
        MapViewportConfig drawConfig = config.withOpacity(alpha);
        MapViewport frame = renderer.renderFrame(graphics, unpreparedScene, viewState(), x, y, width, height, progress, drawConfig,
                overlays.isEmpty() ? null : (overlayGraphics, view) -> {
                    MapOverlayContext context = new MapOverlayContext(overlayGraphics, this, view, progress, mouseX, mouseY, deltaSeconds);
                    for (MapOverlay overlay : overlays) {
                        overlay.render(context);
                    }
                });
        if (frame != null && !overlays.isEmpty()) {
            MapOverlayContext context = new MapOverlayContext(graphics, this, frame, progress, mouseX, mouseY, deltaSeconds);
            for (MapOverlay overlay : overlays) {
                overlay.renderUnclipped(context);
            }
        }
        return frame;
    }

    public boolean click(double screenX, double screenY, int button, int modifiers) {
        if (isCameraEaseLocked()) {
            return acceptsInput(screenX, screenY);
        }
        if (overlays.isEmpty() || !acceptsInput(screenX, screenY)) {
            return false;
        }
        MapViewport view = viewport();
        if (view == null) {
            return false;
        }
        for (int i = overlays.size() - 1; i >= 0; i--) {
            if (overlays.get(i).onClick(view, screenX, screenY, button, modifiers)) {
                return true;
            }
        }
        return false;
    }

    public MapViewport viewport() {
        return renderer.viewport();
    }

    public void setCutouts(MapViewport.EdgeCutout topCutout, MapViewport.EdgeCutout bottomCutout) {
        this.topCutout = topCutout == null ? MapViewport.EdgeCutout.NONE : topCutout;
        this.bottomCutout = bottomCutout == null ? MapViewport.EdgeCutout.NONE : bottomCutout;
    }

    /** Chain zoom operations from the target camera, even during a transition. */
    public MapViewport targetViewport() {
        return renderer.resolveViewport(x, y, width, height, config.withOpacity(alpha),
                new MapRenderer.ViewState(cameraTarget(), null, topCutout, bottomCutout));
    }

    public boolean pan(double screenX, double screenY, double dx, double dy) {
        if (isCameraEaseLocked()) {
            return acceptsInput(screenX, screenY);
        }
        if (!acceptsInput(screenX, screenY) || camera == null || (!config.coverViewport() && camera.zoom() <= 1.0f)) {
            return false;
        }
        cancelCameraEase();
        camera = clamp(camera.withPan((float) dx, (float) dy));
        return true;
    }

    public boolean scroll(double screenX, double screenY, double scrollY) {
        if (isCameraEaseLocked()) {
            return acceptsInput(screenX, screenY);
        }
        if (!acceptsInput(screenX, screenY) || camera == null || !Double.isFinite(scrollY)) {
            return false;
        }
        float nextZoom = cameraTarget().zoom() * (float) Math.pow(ZOOM_STEP, scrollY);
        easeTo(zoomAt(camera, screenX, screenY, nextZoom));
        return true;
    }

    public void zoomAt(double screenX, double screenY, float newZoom) {
        MapCoordinateSystem target = cameraTarget();
        if (target != null) {
            easeTo(zoomAt(target, screenX, screenY, newZoom));
        }
    }

    public void zoomToFit(BlockPos min, BlockPos max) {
        if (camera != null) {
            easeTo(fittedCamera(min, max));
        }
    }

    public void zoomToFitImmediately(BlockPos min, BlockPos max) {
        cancelCameraEase();
        if (camera != null) {
            camera = clamp(fittedCamera(min, max));
        }
    }

    static MapCoordinateSystem defaultCamera(MapArea area, MapViewportConfig config) {
        int bakedW = area.worldWidth();
        int bakedH = area.worldHeight();
        if (config != null && config.background() instanceof MapViewportConfig.Background.Tiled tiled) {
            var layout = MapParchment.BackgroundLayout.forMap(area, tiled.tiles());
            bakedW = layout.tilesWide() * layout.tileSize();
            bakedH = layout.tilesHigh() * layout.tileSize();
        }
        return new MapCoordinateSystem(area.worldMinX(), area.worldMinZ(), bakedW, bakedH, 1,
                (bakedW - area.worldWidth()) / 2, (bakedH - area.worldHeight()) / 2, 1, 0, 0);
    }

    private void syncCamera(MapArea area) {
        if (area == null || config.camera() instanceof MapViewportConfig.Camera.World) {
            if (area == null) {
                cameraArea = null;
                camera = null;
            }
            return;
        }
        MapCoordinateSystem fresh = defaultCamera(area, config);
        if (!Objects.equals(cameraArea, area) || camera == null
                || camera.bakedW() != fresh.bakedW() || camera.bakedH() != fresh.bakedH()) {
            cameraArea = area;
            cancelCameraEase();
            camera = fresh;
        }
    }

    private MapRenderer.ViewState viewState() {
        return new MapRenderer.ViewState(camera, cameraEase != null ? cameraEase.target() : null, topCutout, bottomCutout);
    }

    private MapCoordinateSystem fittedCamera(BlockPos min, BlockPos max) {
        return camera.zoomToFit(min, max, contentWidth(), contentHeight(), config.margin(), config.coverViewport());
    }

    private MapCoordinateSystem zoomAt(MapCoordinateSystem source, double screenX, double screenY, float zoom) {
        int padding = config.contentPadding();
        return clamp(source).zoomAt((float) (screenX - x - padding), (float) (screenY - y - padding),
                contentWidth(), contentHeight(), zoom, config.margin(), config.coverViewport());
    }

    private int contentWidth() {
        return MapViewport.contentSize(width, config.contentPadding());
    }

    private int contentHeight() {
        return MapViewport.contentSize(height, config.contentPadding());
    }

    private MapCoordinateSystem clamp(MapCoordinateSystem source) {
        return source.clamped(contentWidth(), contentHeight(), config.margin(), config.coverViewport());
    }

    private MapCoordinateSystem cameraTarget() {
        return cameraEase != null ? cameraEase.target() : camera;
    }

    public void lockCameraEase() {
        if (cameraEase != null) {
            cameraEaseLocked = true;
        }
    }

    private boolean isCameraEaseLocked() {
        return cameraEaseLocked && cameraEase != null;
    }

    private void easeTo(MapCoordinateSystem target) {
        MapCoordinateSystem start = clamp(camera);
        cancelCameraEase();
        if (!clamp(target).equals(start)) {
            cameraEase = new MapCameraEase(start, target, System.nanoTime());
        }
    }

    private void stepCamera() {
        if (config.camera() instanceof MapViewportConfig.Camera.Follow follow && camera != null) {
            camera = camera.centeredOn(follow.x(), follow.z(), contentWidth(), contentHeight(),
                    config.margin(), follow.zoom(), config.coverViewport());
        }
        if (cameraEase == null) {
            return;
        }
        long now = System.nanoTime();
        camera = cameraEase.sample(now, contentWidth(), contentHeight(), config.margin(), config.coverViewport());
        if (cameraEase.complete(now)) {
            cancelCameraEase();
        }
    }

    private void cancelCameraEase() {
        cameraEase = null;
        cameraEaseLocked = false;
    }

    public void suspend() {
        reset();
        renderer.suspend();
    }

    @Override
    public void close() {
        cameraArea = null;
        camera = null;
        setCutouts(null, null);
        reset();
        renderer.close();
    }

    private void reset() {
        cancelCameraEase();
        resetFade();
    }

    private void resetFade() {
        alpha = 0.0f;
        lastFrameNanos = 0L;
    }

    private void stepFade(float targetAlpha) {
        long now = System.nanoTime();
        if (fadeDurationSeconds <= 0.0f) {
            alpha = targetAlpha;
            lastFrameNanos = now;
            return;
        }
        float deltaSeconds = lastFrameNanos == 0L
                ? (targetAlpha > alpha ? INITIAL_FADE_STEP_SECONDS : 0.0f)
                : Math.min(MAX_FRAME_DELTA_SECONDS, Math.max(0.0f, (now - lastFrameNanos) / 1_000_000_000.0f));
        lastFrameNanos = now;
        float maxDelta = deltaSeconds / fadeDurationSeconds;
        if (alpha < targetAlpha) {
            alpha = Math.min(targetAlpha, alpha + maxDelta);
        } else if (alpha > targetAlpha) {
            alpha = Math.max(targetAlpha, alpha - maxDelta);
        }
    }
}
