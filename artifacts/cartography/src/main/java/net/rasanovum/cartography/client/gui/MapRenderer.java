package net.rasanovum.cartography.client.gui;

//? if >=26.1 {
/*import net.rasanovum.rosetta.client.render.PictureInPictureCompat;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import org.joml.Vector4f;
*///?}
import net.rasanovum.cartography.util.PerformanceEvent;

import net.rasanovum.rosetta.client.gui.GuiCompat;
import net.rasanovum.rosetta.client.render.TextureCompat;
import net.rasanovum.rosetta.util.RegistryCompat;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
//? if >=26.3 {
/*import com.mojang.renderpearl.api.vertex.VertexFormat;
*///?}
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
//? if >=26.1 {
/*import net.rasanovum.rosetta.client.render.GpuCompat;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.textures.GpuTextureView;

*///?}
//? if <26.1 {
import net.rasanovum.rosetta.client.render.LegacyRenderState;
import net.minecraft.client.renderer.ShaderInstance;
//?}
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.rasanovum.cartography.client.map.MapScene;
import net.rasanovum.cartography.client.map.MapVectorLayer;
import net.rasanovum.cartography.client.map.MapVectorPath;
import net.rasanovum.cartography.client.map.MapVectorStyle;
import net.rasanovum.cartography.client.map.MapViewportConfig;
import net.rasanovum.cartography.map.MapArea;
import net.rasanovum.cartography.map.TerrainScale;
import net.rasanovum.cartography.map.terrain.TerrainTile;
//? if >=26.1
/*import net.rasanovum.cartography.mixins.client.GuiGraphicsAccessor;*/

import java.io.IOException;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.rasanovum.cartography.client.map.MapStyle;
import net.rasanovum.cartography.map.storage.ClientMapManager;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public class MapRenderer implements AutoCloseable {

    private final MapQuadDraw quad = new MapQuadDraw();
    private final MapVectorRenderer.TargetPool vectorTargets = new MapVectorRenderer.TargetPool();
    private final MapOverlayTarget overlayTarget = new MapOverlayTarget();
    private final MapFrameAudit audit = new MapFrameAudit();

    private final Supplier<MapStyle> style;
    private final LightTint[] overlayTintCache = new LightTint[16];
    private final Map<Long, Integer> blockLightCache = new HashMap<>();
    private final Map<Object, Integer> groupLightCache = new HashMap<>();
    private long cachedLightRevision = Long.MIN_VALUE;
    private MapAtmosphereSample.Color overlaySunset;
    private LightTint playerGuiTint;
    private float mapDim = 1.0f;

    private static final int[] ATLAS_SAMPLERS = {0, 2, 5, 6};
    private static final ResourceLocation NOISE_TEXTURE = RegistryCompat.getLocation("cartography:textures/screens/shaders/noise_tex.png");
    private static final ResourceLocation FBM_TEXTURE = RegistryCompat.getLocation("cartography:textures/screens/shaders/fbm_baked.png");

    //? if >=26.1 {
    /*private static final RenderPipeline MAP_COMPOSITE_PIPELINE = MapQuadDraw.pipeline("map_composite", "map_composite", "map_composite", DefaultVertexFormat.POSITION_TEX,
            new String[] {"Sampler0", "Sampler1", "Sampler2", "Sampler3", "Sampler4", "Sampler5", "Sampler6", "Sampler7", "Sampler8", "Sampler9"}, "MapUniforms")
            .withColorTargetState(ColorTargetState.DEFAULT)
            .build();
    private static final RenderPipeline MAP_BLIT_PIPELINE = MapQuadDraw.pipeline("map_blit", "map_blit", "map_blit", DefaultVertexFormat.POSITION_TEX,
            new String[] {"Sampler0", "Sampler1", "Sampler2"}, "DynamicTransforms", "Projection", "MapUniforms")
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
            .build();
    private static final RenderPipeline MAP_PARCHMENT_PIPELINE = MapQuadDraw.pipeline("map_parchment", "map_blit", "map_parchment", DefaultVertexFormat.POSITION_TEX,
            new String[] {"Sampler0"}, "DynamicTransforms", "Projection")
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
            .build();
    private static final int MAP_UNIFORM_BYTES = 9 * 16;
    private static final int BLIT_UNIFORM_BYTES = 6 * 16;
    *///?}

    //? if <26.1 {
    public static ShaderInstance mapCompositeShader;
    private static ShaderInstance mapBlitShader;
    private static ShaderInstance mapParchmentShader;

    @FunctionalInterface
    public interface ShaderRegistrar {
        void register(ResourceLocation id, VertexFormat format, Consumer<ShaderInstance> onLoad) throws IOException;
    }

    public static void registerShader(ShaderRegistrar registrar) throws IOException {
        registrar.register(
                RegistryCompat.getLocation("cartography:map_composite"),
                DefaultVertexFormat.POSITION_TEX,
                shader -> mapCompositeShader = shader
        );
        registrar.register(RegistryCompat.getLocation("cartography:map_blit"),
                DefaultVertexFormat.POSITION_TEX, shader -> mapBlitShader = shader);
        registrar.register(RegistryCompat.getLocation("cartography:map_parchment"),
                DefaultVertexFormat.POSITION_TEX, shader -> mapParchmentShader = shader);
        registrar.register(RegistryCompat.getLocation("cartography:map_path"),
                DefaultVertexFormat.POSITION_TEX_COLOR, shader -> MapPathOverlay.shader = shader);
        registrar.register(RegistryCompat.getLocation("cartography:map_vector"),
                DefaultVertexFormat.POSITION_TEX_COLOR, shader -> MapVectorRenderer.shader = shader);
        registrar.register(RegistryCompat.getLocation("cartography:map_vector_offscreen"),
                DefaultVertexFormat.POSITION_TEX_COLOR, shader -> MapVectorRenderer.offscreenShader = shader);
        registrar.register(RegistryCompat.getLocation("cartography:map_vector_blit"),
                DefaultVertexFormat.POSITION_TEX, shader -> MapVectorRenderer.blitShader = shader);
    }
    //?} else {
    /*@FunctionalInterface
    public interface ShaderRegistrar {
        void register(ResourceLocation id, VertexFormat format, Consumer<Object> onLoad) throws IOException;
    }

    public static void registerShader(ShaderRegistrar registrar) {
    }
    *///?}

    private static List<MapArea> warmupAreas = List.of();
    private static MapViewportConfig warmupConfig;
    private static Supplier<MapStyle> warmupStyle;
    private static long warmupEpoch = -1;
    private static boolean warmupDone;
    private static boolean gpuWarmed;

    public static void setWarmup(Collection<MapArea> areas, MapViewportConfig config, Supplier<MapStyle> style) {
        warmupAreas = areas == null || areas.isEmpty() ? List.of() : List.copyOf(areas);
        warmupConfig = config;
        warmupStyle = style;
        warmupDone = false;
    }

    public static void tickWarmup() {
        Minecraft minecraft = Minecraft.getInstance();
        if (!gpuWarmed && warmGpu(minecraft)) gpuWarmed = true;
        if (warmupConfig == null || minecraft.level == null || warmupAreas.isEmpty()) return;
        ClientMapManager manager = ClientMapManager.getInstance();
        manager.tiles().atlas().ensurePlanes();
        if (!manager.isWarmupReady()) return;
        if (warmupEpoch != manager.epoch()) {
            warmupEpoch = manager.epoch();
            warmupDone = false;
        }
        if (warmupDone) return;
        ResourceKey<Level> dimension = manager.dimension();
        var window = minecraft.getWindow();
        int width = window.getGuiScaledWidth();
        int height = window.getGuiScaledHeight();
        if (dimension == null || width <= 0 || height <= 0) return;
        int scale = Math.max(1, (int) Math.round((double) window.getScreenWidth() / width));
        TerrainTileRegistry tiles = manager.tiles();
        Set<TerrainTile.Key> keys = new LinkedHashSet<>();
        var player = minecraft.player;
        if (player == null) return;
        double playerX = player.getX();
        double playerZ = player.getZ();
        List<MapArea> nearbyAreas = warmupAreas.stream().filter(area -> dimension.equals(area.dimension()))
                .sorted(Comparator.comparingDouble(area -> {
                    double dx = playerX - clampWorld(playerX, area.worldMinX(), area.worldMaxX());
                    double dz = playerZ - clampWorld(playerZ, area.worldMinZ(), area.worldMaxZ());
                    return dx * dx + dz * dz;
                })).toList();
        for (MapArea area : nearbyAreas) {
            if (keys.size() >= tiles.warmupLimit()) break;
            var camera = MapSurface.defaultCamera(area, warmupConfig);
            var info = camera.resolve(0, 0, width, height, warmupConfig.margin(), true, warmupConfig.coverViewport());
            double lodThreshold = warmupStyle != null ? warmupStyle.get().lodThreshold() : TerrainScale.DEFAULT_TRANSITION;
            int desired = TerrainScale.detailLevelForScale(info.worldScale() * scale, -1, lodThreshold);
            tiles.addWarmupKeys(keys, area.worldMinX(), area.worldMinZ(), area.worldMaxX() + 1L, area.worldMaxZ() + 1L, desired);
        }
        warmupDone = tiles.warm(keys);
    }

    private static MapScene warmupScene() {
        MapArea area = new MapArea(Level.OVERWORLD, 0, 0, 63, 63);
        MapVectorPath triangle = MapVectorPath.polygon(List.of(
                new MapVectorPath.Point(0, 0),
                new MapVectorPath.Point(64, 0),
                new MapVectorPath.Point(32, 64)));
        MapVectorStyle.Stroke stroke = new MapVectorStyle.Stroke(
                0xFFFFFFFF, MapVectorStyle.Width.fixed(1.5), MapVectorStyle.Pattern.solid());
        return new MapScene(
                area,
                List.of(new MapScene.Line(BlockPos.ZERO, new BlockPos(63, 0, 63), 0, 1, true, 0)),
                List.of(new BlockPos(32, 0, 32)),
                Map.of(BlockPos.ZERO, 0, new BlockPos(63, 0, 63), 1),
                List.of(
                        new MapVectorLayer(triangle, new MapVectorStyle(stroke, 0x80FFFFFF, false)),
                        new MapVectorLayer(triangle, new MapVectorStyle(stroke, 0x80FFFFFF, true))));
    }

    private static boolean warmGpu(Minecraft minecraft) {
        MapViewportConfig.Background background = warmupConfig != null
                ? warmupConfig.background() : MapViewportConfig.Background.none();
        MapViewportConfig config = new MapViewportConfig(
                0, MapViewportConfig.Camera.free(), false, background, 0.0f, false, 1.0f);
        Supplier<MapStyle> style = warmupStyle != null ? warmupStyle : () -> MapStyle.DEFAULT;
        MapScene scene = warmupScene();
        ViewState viewState = ViewState.of(MapSurface.defaultCamera(scene.area(), config));
        //? if <26.1 {
        if (minecraft.getOverlay() != null || minecraft.gameRenderer == null || minecraft.gameRenderer.lightTexture() == null
                || mapCompositeShader == null || mapBlitShader == null || mapParchmentShader == null
                || MapPathOverlay.shader == null || MapVectorRenderer.shader == null
                || MapVectorRenderer.offscreenShader == null || MapVectorRenderer.blitShader == null) {
            return false;
        }
        LegacyRenderState.drawOffscreen(() -> {
            TextureTarget scratch = MapQuadDraw.resizeTarget(null, "Map warmup", 16, 16, false, false);
            try (MapRenderer warmup = new MapRenderer(style)) {
                scratch.bindWrite(true);
                //? if <1.20 {
                /*GuiGraphics graphics = new GuiGraphics();
                *///?} else {
                GuiGraphics graphics = new GuiGraphics(minecraft, minecraft.renderBuffers().bufferSource());
                //?}
                warmup.renderFrame(graphics, scene, viewState, 0, 0, 16, 16, 1.0f, config, null);
            } finally {
                scratch.destroyBuffers();
            }
        });
        //?} else {
        /*int scale = guiScale();
        if (!minecraft.isGameLoadFinished() || scale <= 0 || RenderSystem.getProjectionMatrixBuffer() == null) {
            return false;
        }
        TextureTarget scratch = MapQuadDraw.resizeTarget(null, "Map warmup", 16 * scale, 16 * scale, true, false);
        try (MapRenderer warmup = new MapRenderer(style)) {
            warmup.setScene(scene);
            warmup.ensureRasterPlaceholder();
            warmup.vectorTargets.beginFrame();
            MapStyle appearance = warmup.updateView(config);
            Frame frame = warmup.planFrame(0, 0, 16, 16, 1.0f, config, viewState, appearance, true);
            if (frame != null) {
                warmup.lastViewport = frame.viewport();
                GuiRenderState layer = warmup.captureOverlayLayer(frame.viewport(), null);
                warmup.renderPictureInPicture(
                        new MapPictureInPictureState(warmup, frame, layer),
                        new PictureInPictureCompat.Targets(scratch.getColorTextureView(), scratch.getDepthTextureView()));
            }
        } finally {
            scratch.destroyBuffers();
        }
        *///?}
        return true;
    }

    public static void clearCache() {
        //? if >=26.1 {
        /*if (!RenderSystem.isOnRenderThread()) {
            Minecraft.getInstance().execute(MapRenderer::clearCache);
            return;
        }
        *///?}
        gpuWarmed = false;
        warmupDone = false;
        warmupEpoch = -1;
        MapSurface.clearScreenCache();
        MapParchment.clearCache();
    }

    public LightTint overlayTint(BlockPos worldPos) {
        return overlayTint(blockLight(worldPos));
    }

    private void syncLightCache() {
        long rev = view.lightingRevision();
        if (cachedLightRevision != rev) {
            clearLightCache();
            cachedLightRevision = rev;
        }
    }

    public int blockLight(BlockPos worldPos) {
        if (worldPos == null) return 0;
        syncLightCache();
        long key = worldPos.asLong();
        Integer cached = blockLightCache.get(key);
        if (cached != null) return cached;
        int value = view.blockLight(worldPos.getX(), worldPos.getZ());
        blockLightCache.put(key, value);
        return value;
    }

    public int cachedLight(Object key, java.util.function.IntSupplier compute) {
        syncLightCache();
        Integer cached = groupLightCache.get(key);
        if (cached != null) return cached;
        int value = compute.getAsInt();
        groupLightCache.put(key, value);
        return value;
    }

    public LightTint overlayTint(int blockLight) {
        int clampedLight = Math.max(0, Math.min(15, blockLight));
        LightTint tint = overlayTintCache[clampedLight];
        if (tint != null) {
            return tint;
        }
        Minecraft minecraft = Minecraft.getInstance();
        tint = MapOverlayTint.sample(minecraft, clampedLight, overlaySunset(minecraft));
        tint = new LightTint(tint.red() * mapDim, tint.green() * mapDim, tint.blue() * mapDim);
        overlayTintCache[clampedLight] = tint;
        return tint;
    }

    public LightTint guiTint() {
        if (playerGuiTint == null) {
            playerGuiTint = CandlelitCompat.samplePlayerTint();
        }
        return playerGuiTint;
    }

    private MapAtmosphereSample.Color overlaySunset(Minecraft minecraft) {
        if (overlaySunset == null) {
            overlaySunset = MapAtmosphereSample.sampleSunset(minecraft.level);
        }
        return overlaySunset;
    }

    private void clearOverlayTints() {
        Arrays.fill(overlayTintCache, null);
        overlaySunset = null;
        playerGuiTint = null;
        mapDim = 1.0f;
    }

    public record LightTint(float red, float green, float blue) {
        public static final LightTint WHITE = new LightTint(1.0f, 1.0f, 1.0f);
    }

    private MapArea metadata;
    private MapScene scene;
    private NavigableMap<Integer, List<BlockPos>> nodesByWave;
    private final Set<BlockPos> cachedRevealedNodes = new HashSet<>();
    private int lastWaveThreshold = -1;
    private int maxWaves = 1;

    private final String sessionSuffix;
    private final long startNanoTime;
    private long lastWorldGameTime = Long.MIN_VALUE;
    private long lastWorldTimeNanos;
    private MapRgbaTexture pageTableLayer;
    private int[] uploadedPageTable;
    private int pageTableRootLevel;
    private TerrainTileRegistry.Selection uploadedSelection;
    private long uploadedTilesRevision = Long.MIN_VALUE;
    private MapRgbaTexture placeholderLayer;
    private final MapPathOverlay pathOverlay = new MapPathOverlay(false);
    private final MapPathOverlay clearingMask = new MapPathOverlay(true);
    private final MapView view = new MapView();

    private TextureTarget subplaneTarget;
    private TextureTarget cloudTarget;
    //? if <26.1 {
    private VertexBuffer parchmentBuffer;
    private Backdrop cachedParchment;
    private VertexBuffer fullscreenQuadBuffer;
    private VertexBuffer blitQuadBuffer;
    private int blitClipX;
    private int blitClipY;
    private int blitClipW;
    private int blitClipH;
    private AbstractTexture configuredFbmTexture;
    private final CachedUniforms compositeUniforms = new CachedUniforms(9);
    private final CachedUniforms blitUniforms = new CachedUniforms(6);
    private ShaderInstance lastParchmentShader;
    private com.mojang.blaze3d.shaders.AbstractUniform parchmentTintUniform;
    private com.mojang.blaze3d.shaders.AbstractUniform parchmentOpacityUniform;
    //?}
    private MapSubplane composedPlane;
    private MapViewport lastViewport;

    private boolean isClosed = false;
    private boolean resourcesReleased = false;
    public MapRenderer(Supplier<MapStyle> style) {
        this.style = Objects.requireNonNull(style);
        this.sessionSuffix = "_" + Integer.toHexString(System.identityHashCode(this));
        this.startNanoTime = System.nanoTime();
    }

    private boolean setScene(MapScene scene) {
        MapArea area = scene.area();
        if (area == null) {
            return false;
        }
        if (!Objects.equals(metadata, area)) {
            metadata = area;
            composedPlane = null;
        }
        if (this.scene != scene) {
            composedPlane = null;
            this.scene = scene;
            updateAnimationData(scene.waves());
            pathOverlay.setScene(scene);
            clearingMask.setScene(scene);
        }
        return true;
    }

    public Set<BlockPos> revealedPositions(float normalizedProgress) {
        if (nodesByWave == null) {
            return Collections.emptySet();
        }
        int currentThreshold = normalizedProgress >= 1 ? maxWaves : Math.max(0, (int) (normalizedProgress * maxWaves));
        if (currentThreshold != lastWaveThreshold) {
            if (currentThreshold < lastWaveThreshold) {
                cachedRevealedNodes.clear();
                lastWaveThreshold = -1;
            }
            nodesByWave.subMap(lastWaveThreshold, false, currentThreshold, true)
                    .values().forEach(cachedRevealedNodes::addAll);
            lastWaveThreshold = currentThreshold;
        }
        return cachedRevealedNodes;
    }

    record ViewState(
            MapCoordinateSystem camera,
            MapCoordinateSystem targetCamera,
            MapViewport.EdgeCutout topCutout,
            MapViewport.EdgeCutout bottomCutout) {
        static ViewState of(MapCoordinateSystem camera) {
            return new ViewState(camera, null, MapViewport.EdgeCutout.NONE, MapViewport.EdgeCutout.NONE);
        }
    }

    private MapViewport render(GuiGraphics guiGraphics, ViewState viewState, int viewportX, int viewportY, int viewportWidth, int viewportHeight,
            float normalizedProgress, MapViewportConfig config, BiConsumer<GuiGraphics, MapViewport> overlays) {
        clearOverlayTints();
        audit.beginFrame();
        try (PerformanceEvent event = PerformanceEvent.start("map.draw")) {
            //? if <26.1 {
            GuiCompat.flush(guiGraphics);
            try (var bindings = LegacyRenderState.saveShaderBindings(10)) {
                audit.mark(MapFrameAudit.P_BINDINGS);
                try {
                    return drawContents(guiGraphics, viewState, viewportX, viewportY, viewportWidth, viewportHeight,
                            normalizedProgress, config, overlays);
                } finally {
                    GuiCompat.flush(guiGraphics);
                }
            } finally {
                audit.endFrame();
            }
            //?} else {
            /*try {
                return drawContents(guiGraphics, viewState, viewportX, viewportY, viewportWidth, viewportHeight, normalizedProgress, config, overlays);
            } finally {
                audit.endFrame();
            }
            *///?}
        }
    }

    private record Layout(MapViewport viewport, MapCoordinateSystem.MapRenderInfo baseInfo) {}

    record Frame(int x, int y, int width, int height, int guiScale, MapViewport viewport,
                 MapCoordinateSystem.MapRenderInfo baseInfo, MapViewportConfig.Background background,
                 MapSubplane plane, MapStyle style, float pathProgress, MapArea area,
                 boolean worldSpace, int targetLevel, long epoch, LightTint guiTint, float mapDim) {}

    private Layout resolveLayout(int viewportX, int viewportY, int viewportWidth, int viewportHeight,
            MapViewportConfig config, MapCoordinateSystem camera,
            MapViewport.EdgeCutout topCutout, MapViewport.EdgeCutout bottomCutout) {
        if (config == null || camera == null && !(config.camera() instanceof MapViewportConfig.Camera.World)) {
            return null;
        }
        MapViewportConfig.Background background = config.background();
        boolean fixedBackground = background instanceof MapViewportConfig.Background.FixedTiles;
        boolean tiledBackground = background instanceof MapViewportConfig.Background.Tiled;
        int padding = config.contentPadding();
        int contentX = viewportX + padding;
        int contentY = viewportY + padding;
        int contentWidth = fixedBackground ? MapViewport.contentSize(viewportWidth, padding) : viewportWidth;
        int contentHeight = fixedBackground ? MapViewport.contentSize(viewportHeight, padding) : viewportHeight;
        if (config.camera() instanceof MapViewportConfig.Camera.World world) {
            var info = MapCoordinateSystem.resolveWorld(contentX, contentY, contentWidth, contentHeight,
                    world.x(), world.z(), world.scale());
            float fade = Math.min(contentWidth, contentHeight) * config.edgeFadeRatio() * 0.4f;
            return new Layout(new MapViewport(info, contentX, contentY, contentWidth, contentHeight,
                    fade, config.opacity(), topCutout, bottomCutout), info);
        }
        MapCoordinateSystem.MapRenderInfo baseInfo = tiledBackground
                ? camera.resolve(contentX, contentY, contentWidth, contentHeight, config.margin(), false, config.coverViewport())
                : null;
        MapCoordinateSystem.MapRenderInfo activeInfo =
                camera.resolve(contentX, contentY, contentWidth, contentHeight, config.margin(), true, config.coverViewport());
        float padX = activeInfo.padX();
        float padY = activeInfo.padY();
        int sx = tiledBackground ? (int) (baseInfo.x() + padX) : contentX;
        int sy = tiledBackground ? (int) (baseInfo.y() + padY) : contentY;
        int sw = tiledBackground ? (int) (baseInfo.width() - 2 * padX) : contentWidth;
        int sh = tiledBackground ? (int) (baseInfo.height() - 2 * padY) : contentHeight;
        boolean fixedOrCover = fixedBackground || config.coverViewport();
        float borderFadePixels =
                gradientRadius(viewportWidth, viewportHeight, fixedOrCover, config.edgeFadeRatio(), activeInfo.baseScale())
                        * 0.4f
                        * activeInfo.baseScale();
        MapViewport viewport = new MapViewport(activeInfo, sx, sy, sw, sh, borderFadePixels, config.opacity(), topCutout, bottomCutout);
        return new Layout(viewport, baseInfo);
    }

    private MapViewport drawContents(GuiGraphics guiGraphics, ViewState viewState, int viewportX, int viewportY, int viewportWidth, int viewportHeight,
            float normalizedProgress, MapViewportConfig config, BiConsumer<GuiGraphics, MapViewport> overlays) {
        ensureRasterPlaceholder();
        if (metadata == null || viewState.camera() == null && !(config.camera() instanceof MapViewportConfig.Camera.World)) {
            return null;
        }
        vectorTargets.beginFrame();
        MapStyle appearance = updateView(config);

        Frame frame = planFrame(viewportX, viewportY, viewportWidth, viewportHeight,
                normalizedProgress, config, viewState, appearance, true);
        if (frame == null) {
            return null;
        }
        MapViewport viewport = frame.viewport();
        lastViewport = viewport;
        boolean hasOverlays = overlays != null || scene != null && !scene.vectors().isEmpty();

        //? if <26.1 {
        renderLegacy(guiGraphics, frame, hasOverlays ? () -> drawOverlays(guiGraphics, viewport, overlays) : null);
        //?} else {
        /*GuiRenderState layer = hasOverlays && viewport.opacity() > 0.0f ? captureOverlayLayer(viewport, overlays) : null;
        ((GuiGraphicsAccessor) (Object) guiGraphics).cartography$getGuiRenderState().addPicturesInPictureState(
                new MapPictureInPictureState(this, frame, layer));
        *///?}
        return viewport;
    }

    //? if >=26.1 {
    /*private GuiRenderState captureOverlayLayer(MapViewport viewport, BiConsumer<GuiGraphics, MapViewport> overlays) {
        GuiRenderState layer = new GuiRenderState();
        GuiGraphics overlayGraphics = new GuiGraphics(Minecraft.getInstance(), layer, -1, -1);
        GuiCompat.translate(overlayGraphics, -viewport.clipX(), -viewport.clipY());
        drawOverlays(overlayGraphics, viewport, overlays);
        return layer;
    }
    *///?}

    private void drawOverlays(GuiGraphics graphics, MapViewport viewport, BiConsumer<GuiGraphics, MapViewport> overlays) {
        //? if <26.1 {
        if (scene != null) MapVectorRenderer.drawWorld(graphics, viewport, scene.vectors(), vectorTargets);
        if (overlays != null) overlays.accept(graphics, viewport);
        //?} else {
        /*viewport.renderClipped(graphics, () -> {
            if (scene != null) MapVectorRenderer.drawWorld(graphics, viewport, scene.vectors(), vectorTargets);
            if (overlays != null) overlays.accept(graphics, viewport);
        });
        *///?}
    }

    MapVectorRenderer.TargetPool vectorTargets() {
        return vectorTargets;
    }

    private Frame planFrame(int x, int y, int width, int height, float progress,
            MapViewportConfig config, ViewState viewState, MapStyle appearance, boolean reusePlane) {
        Layout layout = resolveLayout(x, y, width, height, config, viewState.camera(), viewState.topCutout(), viewState.bottomCutout());
        if (layout == null || !layout.viewport().hasClip()) {
            return null;
        }
        MapViewport viewport = layout.viewport();
        int guiScale = guiScale();
        MapSubplane plane = reusePlane ? composedPlane : null;
        if (plane == null || !plane.covers(viewport, guiScale)) {
            plane = MapSubplane.anchor(viewport, guiScale);
        }
        updateInterest(x, y, width, height, config, viewState, viewport, guiScale, appearance.lodThreshold());
        boolean worldSpace = config.camera() instanceof MapViewportConfig.Camera.World;
        MapViewportConfig.Background background = config.background();
        if (worldSpace && background instanceof MapViewportConfig.Background.Tiled) {
            background = MapViewportConfig.Background.none();
        }
        LightTint guiTint = guiTint();
        Minecraft minecraft = Minecraft.getInstance();
        mapDim = background instanceof MapViewportConfig.Background.None ? 1.0f
                : MapOverlayTint.relativeDim(guiTint, MapOverlayTint.sample(minecraft, 0, overlaySunset(minecraft)));
        return new Frame(x, y, width, height, guiScale, viewport, layout.baseInfo(), background,
                plane, appearance, config.revealProgress(progress), metadata, worldSpace,
                view.requestedLod(), ClientMapManager.getInstance().epoch(), guiTint, mapDim);
    }

    private static int guiScale() {
        //? if >=26.1 {
        /*int guiScale = Minecraft.getInstance().gameRenderer.getGameRenderState().windowRenderState.guiScale;
        *///?} else {
        int guiScale = Math.max(1, (int) Minecraft.getInstance().getWindow().getGuiScale());
        //?}
        return guiScale;
    }

    private void updateInterest(int viewportX, int viewportY, int viewportWidth, int viewportHeight,
                                MapViewportConfig config, ViewState viewState, MapViewport viewport, int guiScale, double lodThreshold) {
        boolean worldSpace = config.camera() instanceof MapViewportConfig.Camera.World;
        var screenInfo = viewport.info();
        double minX = worldSpace ? -30_000_000 : metadata.worldMinX();
        double minZ = worldSpace ? -30_000_000 : metadata.worldMinZ();
        double maxX = worldSpace ? 30_000_000 : metadata.worldMaxX() + 1.0;
        double maxZ = worldSpace ? 30_000_000 : metadata.worldMaxZ() + 1.0;
        MapViewportConfig.Camera.World world = config.camera() instanceof MapViewportConfig.Camera.World w ? w : null;
        var targetInfo = world != null && world.easing()
                ? MapCoordinateSystem.resolveWorld(viewport.clipX(), viewport.clipY(), viewport.clipWidth(),
                        viewport.clipHeight(), world.targetX(), world.targetZ(), world.targetScale())
                : screenInfo;
        Layout targetLayout = !worldSpace && viewState.targetCamera() != null
                ? resolveLayout(viewportX, viewportY, viewportWidth, viewportHeight, config,
                        viewState.targetCamera(), viewState.topCutout(), viewState.bottomCutout())
                : null;
        MapViewport targetViewport = viewport;
        if (targetLayout != null && targetLayout.viewport().hasClip()) {
            targetViewport = targetLayout.viewport();
            targetInfo = targetViewport.info();
        }
        InterestBounds screen = interestBounds(viewport, screenInfo, minX, minZ, maxX, maxZ);
        InterestBounds target = targetViewport == viewport && targetInfo == screenInfo
                ? screen : interestBounds(targetViewport, targetInfo, minX, minZ, maxX, maxZ);
        view.viewport(screen.x(), screen.z(), screen.width(), screen.height(),
                target.x(), target.z(), target.width(), target.height(),
                screenInfo.worldScale() * guiScale, targetInfo.worldScale() * guiScale, lodThreshold);
    }

    private record InterestBounds(double x, double z, double width, double height) {}

    private static InterestBounds interestBounds(MapViewport viewport, MapCoordinateSystem.MapRenderInfo info,
            double minX, double minZ, double maxX, double maxZ) {
        double x = clampWorld(info.worldX(viewport.clipX()), minX, maxX);
        double z = clampWorld(info.worldZ(viewport.clipY()), minZ, maxZ);
        return new InterestBounds(x, z,
                clampWorld(info.worldX(viewport.clipX() + viewport.clipWidth()), minX, maxX) - x,
                clampWorld(info.worldZ(viewport.clipY() + viewport.clipHeight()), minZ, maxZ) - z);
    }

    private static double clampWorld(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private boolean prepareCompose(Frame frame, boolean[] flags, WorldUniformState[] uniformStateOut) {
        if (frame.epoch() != ClientMapManager.getInstance().epoch()) return false;
        var selection = view.select(frame.plane(), frame.viewport(), frame.area(), frame.targetLevel());
        uploadPageTable(selection);
        uniformStateOut[0] = sampleWorldUniformState(frame);
        flags[0] = scene != null && !scene.lines().isEmpty();
        flags[1] = scene != null && !scene.clearings().isEmpty();
        return true;
    }

    // Legacy callers already own the offscreen state scope.
    private void renderCoverage(Frame frame, boolean hasPaths, boolean hasClearings) {
        MapStyle appearance = frame.style();
        if (hasPaths) {
            pathOverlay.render(frame.plane(), frame.pathProgress(), maxWaves, appearance.clearingDistance(), appearance.lineColor());
        }
        if (hasClearings) clearingMask.render(frame.plane(), 1.0f, 1, appearance.clearingDistance(), 0);
    }

    //? if >=26.1 {
    /*private boolean compose(Frame frame) {
        boolean[] flags = new boolean[2];
        WorldUniformState[] uniformState = new WorldUniformState[1];
        if (!prepareCompose(frame, flags, uniformState)) return false;
        boolean hasPaths = flags[0];
        boolean hasClearings = flags[1];
        renderCoverage(frame, hasPaths, hasClearings);
        if ((hasPaths && pathOverlay.textureView() == null) || (hasClearings && clearingMask.textureView() == null)) {
            return false;
        }
        composeModern(frame, hasPaths, hasClearings, uniformState[0]);
        composedPlane = frame.plane();
        return true;
    }
    *///?}

    /** Include two guard texels for filtering in map_blit. */
    private static CompositeScissor compositeScissor(Frame frame, int width, int height) {
        MapSubplane.Uv uv = frame.plane().uv(frame.viewport());
        int x0 = Math.max(0, (int) Math.floor(uv.x() * width) - 2);
        int x1 = Math.min(width, (int) Math.ceil((uv.x() + uv.width()) * width) + 2);
        int y0 = Math.max(0, (int) Math.floor(uv.y() * height) - 2);
        int y1 = Math.min(height, (int) Math.ceil((uv.y() + uv.height()) * height) + 2);
        // Both legacy GL and modern RenderPass use bottom-left scissor coordinates.
        return new CompositeScissor(x0, height - y1, x1 - x0, y1 - y0);
    }

    private static boolean useScaledClouds(Frame frame, WorldUniformState state) {
        return frame.style().cloudRenderScale() < 0.999f
                && frame.style().cloudDensity() > 0.0f
                && state.atmosphere().hasClouds();
    }

    private void uploadPageTable(TerrainTileRegistry.Selection selection) {
        var tiles = ClientMapManager.getInstance().tiles();
        long rev = tiles.revision();
        if (pageTableLayer != null && selection == uploadedSelection && rev == uploadedTilesRevision) {
            return;
        }
        List<TerrainTileRegistry.Slice> slices = new ArrayList<>(selection.slices().size());
        for (var slice : selection.slices()) {
            if (tiles.current(slice)) slices.add(slice);
        }
        TerrainPageTable.Table built = TerrainPageTable.build(slices);
        pageTableRootLevel = built.rootLevel();
        if (!Arrays.equals(built.nodes(), uploadedPageTable)) {
            pageTableLayer = uploadLayer(pageTableLayer, "Map page table",
                    TerrainPageTable.WIDTH, built.nodes().length / TerrainPageTable.WIDTH, built.nodes(), false);
            uploadedPageTable = built.nodes();
        }
        uploadedSelection = selection;
        uploadedTilesRevision = rev;
    }

    private record CompositeScissor(int x, int y, int width, int height) {}

    private record Backdrop(MapParchment.Grid grid, int x, int y, int width, int height) {
        float pixelWidth() {
            return grid == null ? 1 : Math.max(0.0001f, (float) width / (grid.wide() * grid.tiles().tilePixels()));
        }

        float pixelHeight() {
            return grid == null ? 1 : Math.max(0.0001f, (float) height / (grid.high() * grid.tiles().tilePixels()));
        }
    }

    private Backdrop backdrop(Frame frame) {
        if (frame.background() instanceof MapViewportConfig.Background.Tiled tiled) {
            var base = frame.baseInfo();
            var layout = MapParchment.BackgroundLayout.forMap(frame.area(), tiled.tiles());
            var grid = new MapParchment.Grid(tiled.tiles(), layout.tilesWide(), layout.tilesHigh(), frame.area().tileSeed());
            return new Backdrop(grid, base.x(), base.y(), base.width(), base.height());
        }
        MapParchment.Grid grid = frame.background() instanceof MapViewportConfig.Background.FixedTiles fixed
                ? new MapParchment.Grid(fixed.tiles(), fixed.count(), fixed.count(), 0L) : null;
        return new Backdrop(grid, frame.x(), frame.y(), frame.width(), frame.height());
    }

    private MapStyle updateView(MapViewportConfig config) {
        MapStyle appearance = style.get();
        if (config.camera() instanceof MapViewportConfig.Camera.World) {
            view.showWorld(metadata.dimension());
        } else {
            view.show(metadata);
        }
        return appearance;
    }

    boolean ensureReady(GuiGraphics graphics, MapScene scene, MapViewportConfig config, ViewState viewState,
                        int x, int y, int width, int height) {
        if (!setScene(scene)) {
            return false;
        }
        MapStyle appearance = updateView(config);
        if (view.isWorldSpace() || view.ready()) return true;
        Frame frame = planFrame(x, y, width, height, 1.0f, config, viewState, appearance, false);
        if (frame == null) {
            return false;
        }
        //? if <26.1 {
        GuiCompat.flush(graphics);
        //?}
        view.select(frame.plane(), frame.viewport(), frame.area(), frame.targetLevel());
        return view.ready();
    }

    boolean isClosed() { return isClosed; }

    public void suspend() {
        view.suspend();
    }

    void resetScreen() {
        metadata = null;
        scene = null;
        lastViewport = null;
        composedPlane = null;
        nodesByWave = null;
        cachedRevealedNodes.clear();
        pathOverlay.setScene(null);
        clearingMask.setScene(null);
        uploadedSelection = null;
        clearOverlayTints();
        clearLightCache();
        audit.suspend();
    }

    MapViewport renderFrame(GuiGraphics graphics, MapScene unpreparedScene, ViewState viewState, int x, int y, int width, int height,
            float progress, MapViewportConfig config, BiConsumer<GuiGraphics, MapViewport> overlays) {
        if (isClosed || unpreparedScene != null && !setScene(unpreparedScene)) {
            return null;
        }
        return render(graphics, viewState, x, y, width, height, progress, config, overlays);
    }

    public MapViewport viewport() {
        return lastViewport;
    }

    MapViewport resolveViewport(int x, int y, int width, int height, MapViewportConfig config, ViewState viewState) {
        Layout layout = resolveLayout(x, y, width, height, config, viewState.camera(), viewState.topCutout(), viewState.bottomCutout());
        return layout == null ? null : layout.viewport();
    }

    public boolean isReady() {
        return metadata != null && (view.isWorldSpace() || view.ready());
    }

    private float gradientRadius(int viewportWidth, int viewportHeight, boolean fixedOrCoverViewport, float gradientRadiusRatio, float baseScale) {
        float gradientSourceSize = fixedOrCoverViewport
                ? Math.min(viewportWidth, viewportHeight) / Math.max(0.001f, baseScale)
                : Math.min(metadata.worldWidth(), metadata.worldHeight());
        return Math.max(0.0f, gradientSourceSize * gradientRadiusRatio);
    }

    @FunctionalInterface
    private interface Uniforms {
        void set(String name, float x, float y, float z, float w);
    }

    private record WorldUniformState(MapAtmosphereSample atmosphere, float worldTime,
                                     float rain, float thunder, boolean weather) {}

    private WorldUniformState sampleWorldUniformState(Frame draw) {
        var level = Minecraft.getInstance().level;
        MapAtmosphereSample atmosphere = MapAtmosphereSample.sample(level);
        overlaySunset = atmosphere.sunset();
        boolean weather = atmosphere.hasClouds() && draw.style().weather() && level != null
                && level.dimensionType().hasSkyLight() && !level.dimensionType().hasCeiling();
        return new WorldUniformState(atmosphere, sampleWorldTimeSeconds(level),
                weather ? level.getRainLevel(1.0f) : 0.0f,
                weather ? level.getThunderLevel(1.0f) : 0.0f, weather);
    }

    private static boolean showLodGrid() {
        Minecraft minecraft = Minecraft.getInstance();
        //? if >=26.1 {
        /*return minecraft.debugEntries.isOverlayVisible();
        *///?} else if >=1.21 {
        return minecraft.getDebugOverlay().showDebugScreen();
        //?} else {
        /*return minecraft.options.renderDebug;
        *///?}
    }

    private void writeWorldUniforms(Uniforms uniforms, Frame draw,
                                    WorldUniformState state, float cloudMode) {
        MapSubplane plane = draw.plane();
        double density = plane.pixelsPerStep() / (double) plane.gridStep();
        MapAtmosphereSample atmosphere = state.atmosphere();
        float cloudDensity = atmosphere.hasClouds() ? draw.style().cloudDensity() : 0.0f;
        float worldTime = state.worldTime();
        // Each call writes one std140 vec4 on the pipeline backend.
        uniforms.set("TerrainParams", showLodGrid() ? 1 : 0, 1,
                worldTime, draw.style().lineOpacity());
        double pixelsPerBlock = plane.worldScale() * density;
        boolean worldSpace = draw.worldSpace();
        double scopeX = worldSpace ? (float) Math.floor(plane.worldX(0)) : draw.area().worldMinX();
        double scopeZ = worldSpace ? (float) Math.floor(plane.worldZ(0)) : draw.area().worldMinZ();
        double scopeOffsetX = scopeX * pixelsPerBlock;
        double scopeOffsetY = scopeZ * pixelsPerBlock;
        double scopePixelX = Math.floor(scopeOffsetX);
        double scopePixelY = Math.floor(scopeOffsetY);
        // Separate subpixel motion so the sample grid stays in phase during pans.
        uniforms.set("PlaneGrid", (float) (plane.originX() / plane.gridStep() * plane.pixelsPerStep() + scopePixelX),
                (float) (plane.originY() / plane.gridStep() * plane.pixelsPerStep() + scopePixelY),
                plane.textureWidth(), plane.textureHeight());
        uniforms.set("ScopeBounds", (float) scopeX, (float) scopeZ, worldSpace ? 0 : draw.area().worldWidth(), worldSpace ? 0 : draw.area().worldHeight());
        uniforms.set("PlaneUnits", (float) pixelsPerBlock, cloudDensity,
                (float) (scopeOffsetX - scopePixelX), (float) (scopeOffsetY - scopePixelY));
        uniforms.set("WeatherParams", state.rain(), state.thunder(),
                state.weather() ? worldTime : 0.0f, atmosphere.skyLightFactor());
        var cloud = atmosphere.cloud();
        var sunset = atmosphere.sunset();
        uniforms.set("CloudColorParams", cloud.red(), cloud.green(), cloud.blue(), cloud.alpha());
        uniforms.set("SunsetColorParams", sunset.red(), sunset.green(), sunset.blue(), sunset.alpha());
        MapViewport viewport = draw.viewport();
        var info = viewport.info();
        float cameraCenterX = (float) info.worldX(viewport.clipX() + viewport.clipWidth() * 0.5);
        float cameraCenterZ = (float) info.worldZ(viewport.clipY() + viewport.clipHeight() * 0.5);
        uniforms.set("CameraParams", cameraCenterX, cameraCenterZ, (float) pageTableRootLevel, cloudMode);
        var sun = atmosphere.sun();
        uniforms.set("SunParams", sun.dirX(), sun.dirZ(), sun.elevation(), sun.strength());
    }

    private float sampleWorldTimeSeconds(ClientLevel level) {
        long now = System.nanoTime();
        if (level == null) {
            return (float) ((now - startNanoTime) / 1_000_000_000.0);
        }
        long gameTime = level.getGameTime();
        if (gameTime != lastWorldGameTime) {
            lastWorldGameTime = gameTime;
            lastWorldTimeNanos = now;
        }
        double subTick = Math.min(0.05, Math.max(0.0, (now - lastWorldTimeNanos) / 1_000_000_000.0));
        return (float) (Math.floorMod(gameTime, 240000L) / 20.0 + subTick);
    }

    private void writeBlitUniforms(Uniforms uniforms, Frame frame, Backdrop backdrop) {
        MapViewport viewport = frame.viewport();
        var info = viewport.info();
        var uv = frame.plane().uv(viewport);
        int x = viewport.clipX();
        int y = viewport.clipY();
        int width = viewport.clipWidth();
        int height = viewport.clipHeight();
        int gridX = backdrop.x();
        int gridY = backdrop.y();
        float pixelWidth = backdrop.pixelWidth();
        float pixelHeight = backdrop.pixelHeight();

        uniforms.set("SourceUV", (float) uv.x(), (float) uv.y(), (float) uv.width(), (float) uv.height());
        uniforms.set("BackgroundGrid", (x - gridX) / pixelWidth, (y - gridY) / pixelHeight,
                width / pixelWidth, height / pixelHeight);
        boolean worldSpace = view.isWorldSpace();
        uniforms.set("FadeBounds",
                (float) ((worldSpace ? x : Math.max(x, info.screenX(metadata.worldMinX()))) - gridX) / pixelWidth,
                (float) ((worldSpace ? y : Math.max(y, info.screenY(metadata.worldMinZ()))) - gridY) / pixelHeight,
                (float) ((worldSpace ? x + width : Math.min(x + width, info.screenX(metadata.worldMaxX() + 1))) - gridX) / pixelWidth,
                (float) ((worldSpace ? y + height : Math.min(y + height, info.screenY(metadata.worldMaxZ() + 1))) - gridY) / pixelHeight);
        uniforms.set("BlitParams", viewport.edgeFadePixels() / pixelWidth, viewport.edgeFadePixels() / pixelHeight,
                frame.style().edgeGrain(), frame.style().opacity() * viewport.opacity());
        writeCutoutUniform(uniforms, "CutoutBounds", viewport.topCutout(), backdrop);
        writeCutoutUniform(uniforms, "BottomCutoutBounds", viewport.bottomCutout(), backdrop);
    }

    private void writeCutoutUniform(Uniforms uniforms, String name, MapViewport.EdgeCutout cutout, Backdrop backdrop) {
        float pixelWidth = backdrop.pixelWidth();
        float pixelHeight = backdrop.pixelHeight();
        boolean active = cutout.isActive();
        uniforms.set(name,
                active ? (cutout.centerX() - backdrop.x()) / pixelWidth : 0.0f,
                active ? (cutout.boundaryY() - backdrop.y()) / pixelHeight : 0.0f,
                active ? cutout.halfWidth() / pixelWidth : 0.0f,
                active ? cutout.cornerRadius() / Math.max(pixelWidth, pixelHeight) : 0.0f);
    }

    //? if <26.1 {
    private static final class CachedUniforms implements Uniforms {
        private ShaderInstance bound;
        private final com.mojang.blaze3d.shaders.AbstractUniform[] slots;
        private int index;

        CachedUniforms(int count) {
            this.slots = new com.mojang.blaze3d.shaders.AbstractUniform[count];
        }

        CachedUniforms begin(ShaderInstance shader) {
            if (bound != shader) {
                bound = shader;
                Arrays.fill(slots, null);
            }
            index = 0;
            return this;
        }

        @Override
        public void set(String name, float x, float y, float z, float w) {
            com.mojang.blaze3d.shaders.AbstractUniform uniform = slots[index];
            if (uniform == null) {
                uniform = bound.safeGetUniform(name);
                slots[index] = uniform;
            }
            index++;
            uniform.set(x, y, z, w);
        }
    }

    private static void drawStaticBuffer(VertexBuffer buffer, ShaderInstance shader) {
        buffer.bind();
        buffer.drawWithShader(RenderSystem.getModelViewMatrix(), RenderSystem.getProjectionMatrix(), shader);
        VertexBuffer.unbind();
    }

    private void renderLegacy(GuiGraphics graphics, Frame frame, Runnable drawOverlays) {
        Backdrop backdrop = backdrop(frame);
        if (backdrop.grid() != null && mapParchmentShader != null) {
            MapQuadDraw.enableAlphaBlend();
            RenderSystem.setShader(() -> mapParchmentShader);
            LightTint tint = frame.guiTint();
            if (lastParchmentShader != mapParchmentShader) {
                lastParchmentShader = mapParchmentShader;
                parchmentTintUniform = mapParchmentShader.safeGetUniform("GuiTint");
                parchmentOpacityUniform = mapParchmentShader.safeGetUniform("Opacity");
            }
            parchmentTintUniform.set(tint.red(), tint.green(), tint.blue());
            parchmentOpacityUniform.set(frame.viewport().opacity());
            RenderSystem.setShaderTexture(0, MapParchment.strip(backdrop.grid().tiles()).textureId());
            if (!backdrop.equals(cachedParchment) || parchmentBuffer == null) {
                parchmentBuffer = MapQuadDraw.uploadLegacyStatic(parchmentBuffer,
                        buffer -> backdrop.grid().emit(buffer, backdrop.x(), backdrop.y(), backdrop.width(), backdrop.height()));
                cachedParchment = backdrop;
            }
            try {
                drawStaticBuffer(parchmentBuffer, mapParchmentShader);
            } finally {
                RenderSystem.defaultBlendFunc();
            }
        }
        audit.mark(MapFrameAudit.P_PARCHMENT);
        if (mapBlitShader == null) {
            return;
        }
        MapViewport viewport = frame.viewport();
        boolean[] flags = new boolean[2];
        WorldUniformState[] uniformState = new WorldUniformState[1];
        boolean wantCompose = mapCompositeShader != null && prepareCompose(frame, flags, uniformState);
        audit.mark(MapFrameAudit.P_PREPARE);
        boolean wantOverlay = drawOverlays != null && viewport.opacity() > 0.0f;
        if (!wantCompose && !wantOverlay) return;
        TextureTarget[] overlayOut = new TextureTarget[1];
        LegacyRenderState.drawOffscreen(() -> {
            audit.mark(MapFrameAudit.P_OFFSCREEN_IN);
            if (wantCompose) {
                renderCoverage(frame, flags[0], flags[1]);
                composeLegacy(frame, flags[0], flags[1], uniformState[0]);
                composedPlane = frame.plane();
            }
            audit.mark(MapFrameAudit.P_COMPOSE);
            if (wantOverlay) {
                overlayOut[0] = overlayTarget.renderOffscreen(graphics, viewport, frame.guiScale(), () -> {
                    audit.mark(MapFrameAudit.P_OVERLAY_CLEAR);
                    drawOverlays.run();
                });
            }
            audit.mark(MapFrameAudit.P_OVERLAY_DRAW);
        });
        audit.mark(MapFrameAudit.P_OFFSCREEN_OUT);
        TextureTarget overlay = overlayOut[0];
        if (!wantCompose && overlay == null) return;
        MapQuadDraw.enableAlphaBlend();
        RenderSystem.setShader(() -> mapBlitShader);
        writeBlitUniforms(blitUniforms.begin(mapBlitShader), frame, backdrop);
        RenderSystem.setShaderTexture(0, wantCompose ? subplaneTarget.getColorTextureId() : placeholderLayer.textureId());
        RenderSystem.setShaderTexture(1, overlay == null ? placeholderLayer.textureId() : overlay.getColorTextureId());
        RenderSystem.setShaderTexture(2, NOISE_TEXTURE);
        float dim = frame.mapDim();
        float[] previousColor = RenderSystem.getShaderColor();
        float pr = previousColor[0];
        float pg = previousColor[1];
        float pb = previousColor[2];
        float pa = previousColor[3];
        RenderSystem.setShaderColor(dim, dim, dim, 1.0f);
        try {
            int cx = viewport.clipX();
            int cy = viewport.clipY();
            int cw = viewport.clipWidth();
            int ch = viewport.clipHeight();
            if (blitQuadBuffer == null || cx != blitClipX || cy != blitClipY || cw != blitClipW || ch != blitClipH) {
                blitQuadBuffer = MapQuadDraw.uploadLegacyStatic(blitQuadBuffer,
                        buffer -> MapQuadDraw.emitQuad(buffer, cx, cy, cx + cw, cy + ch, 0, 1, 0));
                blitClipX = cx;
                blitClipY = cy;
                blitClipW = cw;
                blitClipH = ch;
            }
            drawStaticBuffer(blitQuadBuffer, mapBlitShader);
        } finally {
            RenderSystem.setShaderColor(pr, pg, pb, pa);
            RenderSystem.defaultBlendFunc();
        }
        audit.mark(MapFrameAudit.P_BLIT);
    }

    private void composeLegacy(Frame frame, boolean hasPaths, boolean hasClearings,
                               WorldUniformState uniformState) {
        int width = frame.plane().textureWidth();
        int height = frame.plane().textureHeight();
        boolean scaledClouds = useScaledClouds(frame, uniformState);
        if (scaledClouds) {
            float scale = frame.style().cloudRenderScale();
            int cloudW = Math.max(1, Math.round(width * scale));
            int cloudH = Math.max(1, Math.round(height * scale));
            cloudTarget = MapQuadDraw.resizeTarget(cloudTarget, "Cartography clouds", cloudW, cloudH, false, true);
        } else if (cloudTarget != null) {
            cloudTarget.destroyBuffers();
            cloudTarget = null;
        }
        subplaneTarget = MapQuadDraw.resizeTarget(subplaneTarget, "Cartography overscan", width, height, false, true);
        RenderSystem.disableBlend();
        RenderSystem.setShader(() -> mapCompositeShader);
        bindLightmap();
        RenderSystem.setShaderTexture(1, hasClearings && clearingMask.textureId() >= 0 ? clearingMask.textureId() : placeholderLayer.textureId());
        AbstractTexture fbm = Minecraft.getInstance().getTextureManager().getTexture(FBM_TEXTURE);
        if (fbm != configuredFbmTexture) {
            TextureCompat.configure(fbm, true, true);
            configuredFbmTexture = fbm;
        }
        RenderSystem.setShaderTexture(3, fbm.getId());
        RenderSystem.setShaderTexture(4, hasPaths && pathOverlay.textureId() >= 0 ? pathOverlay.textureId() : placeholderLayer.textureId());
        var atlas = ClientMapManager.getInstance().tiles().atlas();
        for (int i = 0; i < ATLAS_SAMPLERS.length; i++) {
            MapRgbaTexture texture = atlas.plane(i);
            RenderSystem.setShaderTexture(ATLAS_SAMPLERS[i], texture == null ? placeholderLayer.textureId() : texture.textureId());
        }
        LegacyRenderState.setShaderTexture(8, pageTableLayer.textureId());
        if (fullscreenQuadBuffer == null) {
            fullscreenQuadBuffer = MapQuadDraw.uploadLegacyStatic(null,
                    buffer -> MapQuadDraw.emitQuad(buffer, -1, 1, 1, -1, 0, 1, 0));
        }
        try {
            if (scaledClouds) {
                cloudTarget.bindWrite(true);
                LegacyRenderState.setShaderTexture(9, placeholderLayer.textureId());
                writeWorldUniforms(compositeUniforms.begin(mapCompositeShader), frame, uniformState, 1.0f);
                CompositeScissor cloudScissor = compositeScissor(frame, cloudTarget.width, cloudTarget.height);
                RenderSystem.enableScissor(cloudScissor.x(), cloudScissor.y(), cloudScissor.width(), cloudScissor.height());
                drawStaticBuffer(fullscreenQuadBuffer, mapCompositeShader);
            }
            subplaneTarget.bindWrite(true);
            LegacyRenderState.setShaderTexture(9, scaledClouds ? cloudTarget.getColorTextureId() : placeholderLayer.textureId());
            writeWorldUniforms(compositeUniforms.begin(mapCompositeShader), frame, uniformState, scaledClouds ? 2.0f : 0.0f);
            CompositeScissor scissor = compositeScissor(frame, width, height);
            RenderSystem.enableScissor(scissor.x(), scissor.y(), scissor.width(), scissor.height());
            drawStaticBuffer(fullscreenQuadBuffer, mapCompositeShader);
        } finally {
            RenderSystem.disableScissor();
        }
    }

    private void bindLightmap() {
        Minecraft.getInstance().gameRenderer.lightTexture().turnOnLightLayer();
        int lightmapTextureId = RenderSystem.getShaderTexture(2);
        RenderSystem.setShaderTexture(7, lightmapTextureId > 0 ? lightmapTextureId : placeholderLayer.textureId());
    }

    //?}

    //? if >=26.1 {
    /*public void renderPictureInPicture(MapPictureInPictureState state, PictureInPictureCompat.Targets targets) {
        if (isClosed || state.frame().viewport() != lastViewport || targets == null || targets.color() == null) {
            return;
        }

        Frame frame = state.frame();
        Backdrop backdrop = backdrop(frame);
        int scale = frame.guiScale();
        if (backdrop.grid() != null) {
            drawParchmentImmediate(targets, backdrop, frame);
        }
        boolean composed = compose(frame);
        MapViewport viewport = frame.viewport();
        TextureTarget overlay = state.overlays() == null ? null : overlayTarget.render(state.overlays(), viewport, scale);
        if (!composed && overlay == null) return;
        var texture = composed ? subplaneTarget.getColorTextureView() : placeholderLayer.textureView();
        var noise = Minecraft.getInstance().getTextureManager().getTexture(NOISE_TEXTURE);
        GpuBufferSlice uniforms = quad.uploadUniforms(BLIT_UNIFORM_BYTES, data -> writeBlitUniforms((name, x, y, z, w) -> data.putFloat(x).putFloat(y).putFloat(z).putFloat(w), frame, backdrop));
        float dim = frame.mapDim();
        quad.drawModern(targets.color(), targets.depth(), MAP_BLIT_PIPELINE,
                (viewport.clipX() - frame.x()) * scale, (viewport.clipY() - frame.y()) * scale,
                viewport.clipWidth() * scale, viewport.clipHeight() * scale, new Vector4f(dim, dim, dim, 1.0f), uniforms, pass -> {
                    GpuCompat.bindTexture(pass, "Sampler0", texture, MapRgbaTexture.sampler(true));
                    GpuCompat.bindTexture(pass, "Sampler1",
                            overlay == null ? placeholderLayer.textureView() : overlay.getColorTextureView(), MapRgbaTexture.sampler(false));
                    GpuCompat.bindTexture(pass, "Sampler2", noise.getTextureView(), noise.getSampler());
                });
    }

    private void composeModern(Frame frame, boolean hasPaths, boolean hasClearings,
                               WorldUniformState uniformState) {
        int width = frame.plane().textureWidth();
        int height = frame.plane().textureHeight();
        boolean scaledClouds = useScaledClouds(frame, uniformState);
        if (scaledClouds) {
            float scale = frame.style().cloudRenderScale();
            cloudTarget = MapQuadDraw.resizeTarget(cloudTarget, "Cartography clouds",
                    Math.max(1, Math.round(width * scale)), Math.max(1, Math.round(height * scale)), false, true);
        } else if (cloudTarget != null) {
            cloudTarget.destroyBuffers();
            cloudTarget = null;
        }
        subplaneTarget = MapQuadDraw.resizeTarget(subplaneTarget, "Cartography overscan", width, height, false, true);

        AbstractTexture fbm = Minecraft.getInstance().getTextureManager().getTexture(FBM_TEXTURE);
        TextureCompat.configure(fbm, true, true);
        var atlas = ClientMapManager.getInstance().tiles().atlas();
        if (scaledClouds) {
            CompositeScissor cloudScissor = compositeScissor(frame, cloudTarget.width, cloudTarget.height);
            GpuBufferSlice cloudUniforms = quad.uploadUniforms(MAP_UNIFORM_BYTES, data -> writeWorldUniforms((name, x, y, z, w) -> data.putFloat(x).putFloat(y).putFloat(z).putFloat(w), frame, uniformState, 1.0f));
            quad.drawModern(cloudTarget.getColorTextureView(), null, MAP_COMPOSITE_PIPELINE,
                    -1, 1, 2, -2, null, cloudUniforms, pass -> {
                        pass.enableScissor(cloudScissor.x(), cloudScissor.y(), cloudScissor.width(), cloudScissor.height());
                        bindModernCompositeSamplers(pass, atlas, fbm, hasPaths, hasClearings, placeholderLayer.textureView(), placeholderLayer.sampler());
                    });
        }
        CompositeScissor scissor = compositeScissor(frame, width, height);
        GpuBufferSlice uniforms = quad.uploadUniforms(MAP_UNIFORM_BYTES, data -> writeWorldUniforms((name, x, y, z, w) -> data.putFloat(x).putFloat(y).putFloat(z).putFloat(w), frame, uniformState, scaledClouds ? 2.0f : 0.0f));
        quad.drawModern(subplaneTarget.getColorTextureView(), null, MAP_COMPOSITE_PIPELINE,
                -1, 1, 2, -2, null, uniforms, pass -> {
                    pass.enableScissor(scissor.x(), scissor.y(), scissor.width(), scissor.height());
                    bindModernCompositeSamplers(pass, atlas, fbm, hasPaths, hasClearings,
                            scaledClouds ? cloudTarget.getColorTextureView() : placeholderLayer.textureView(),
                            scaledClouds ? MapRgbaTexture.sampler(true) : placeholderLayer.sampler());
                });
    }

    private void bindModernCompositeSamplers(RenderPass pass, TerrainAtlas atlas, AbstractTexture fbm,
                                             boolean hasPaths, boolean hasClearings,
                                             GpuTextureView cloudView, com.mojang.blaze3d.textures.GpuSampler cloudSampler) {
        for (int i = 0; i < ATLAS_SAMPLERS.length; i++) {
            var texture = atlas.plane(i);
            GpuCompat.bindTexture(pass, "Sampler" + ATLAS_SAMPLERS[i], texture == null ? placeholderLayer.textureView() : texture.textureView(),
                    placeholderLayer.sampler());
        }
        GpuCompat.bindTexture(pass, "Sampler1", hasClearings ? clearingMask.textureView() : placeholderLayer.textureView(),
                hasClearings ? clearingMask.sampler() : placeholderLayer.sampler());
        GpuCompat.bindTexture(pass, "Sampler3", fbm.getTextureView(), fbm.getSampler());
        GpuCompat.bindTexture(pass, "Sampler4", hasPaths ? pathOverlay.textureView() : placeholderLayer.textureView(),
                hasPaths ? pathOverlay.sampler() : placeholderLayer.sampler());
        GpuCompat.bindTexture(pass, "Sampler8", pageTableLayer.textureView(), pageTableLayer.sampler());
        GpuCompat.bindTexture(pass, "Sampler9", cloudView, cloudSampler);
        bindLightmap(pass);
    }

    private void bindLightmap(RenderPass pass) {
        // GUI rendering uses its own lightmap, so bind the world view explicitly.
        GpuTextureView lightmap = Minecraft.getInstance().gameRenderer.levelLightmap();
        GpuCompat.bindTexture(pass, "Sampler7", lightmap != null ? lightmap : placeholderLayer.textureView(), MapRgbaTexture.sampler(true));
    }

    private void drawParchmentImmediate(PictureInPictureCompat.Targets targets, Backdrop backdrop, Frame frame) {
        int scale = frame.guiScale();
        var texture = MapParchment.strip(backdrop.grid().tiles());
        LightTint tint = frame.guiTint();
        quad.drawModern(targets.color(), targets.depth(), MAP_PARCHMENT_PIPELINE,
                new Vector4f(tint.red(), tint.green(), tint.blue(), frame.viewport().opacity()), null,
                pass -> GpuCompat.bindTexture(pass, "Sampler0", texture.textureView(), texture.sampler()),
                buffer -> backdrop.grid().emit(buffer, (backdrop.x() - frame.x()) * scale,
                        (backdrop.y() - frame.y()) * scale, backdrop.width() * scale, backdrop.height() * scale));
    }

    *///?}

    public float zoom() {
        return lastViewport == null ? 1.0f : lastViewport.info().zoomRatio();
    }

    @Override
    public void close() {
        this.isClosed = true;
        clearOverlayTints();
        //? if >=26.1 {
        /*if (!RenderSystem.isOnRenderThread()) {
            Minecraft.getInstance().execute(this::releaseResources);
            return;
        }
        *///?}
        releaseResources();
    }

    private void releaseResources() {
        if (resourcesReleased) return;
        resourcesReleased = true;
        if (subplaneTarget != null) {
            subplaneTarget.destroyBuffers();
            subplaneTarget = null;
        }
        if (cloudTarget != null) {
            cloudTarget.destroyBuffers();
            cloudTarget = null;
        }
        //? if <26.1 {
        if (parchmentBuffer != null) {
            parchmentBuffer.close();
            parchmentBuffer = null;
        }
        if (fullscreenQuadBuffer != null) {
            fullscreenQuadBuffer.close();
            fullscreenQuadBuffer = null;
        }
        if (blitQuadBuffer != null) {
            blitQuadBuffer.close();
            blitQuadBuffer = null;
        }
        cachedParchment = null;
        configuredFbmTexture = null;
        //?}
        composedPlane = null;
        quad.close();
        view.close();
        pathOverlay.close();
        clearingMask.close();
        vectorTargets.close();
        overlayTarget.close();
        audit.close();
        //? if <26.1
        RenderSystem.bindTexture(0);
        for (MapRgbaTexture texture : new MapRgbaTexture[] {placeholderLayer, pageTableLayer}) {
            if (texture != null) {
                texture.close();
            }
        }
        placeholderLayer = null;
        pageTableLayer = null;
        uploadedPageTable = null;
        uploadedSelection = null;
        uploadedTilesRevision = Long.MIN_VALUE;
        clearLightCache();
    }

    private void clearLightCache() {
        blockLightCache.clear();
        groupLightCache.clear();
        cachedLightRevision = Long.MIN_VALUE;
    }

    private MapRgbaTexture uploadLayer(MapRgbaTexture texture, String label, int width, int height,
            int[] pixels, boolean linear) {
        try (PerformanceEvent event = PerformanceEvent.start("map.texture upload")) {
            return MapRgbaTexture.update(texture, label + sessionSuffix, width, height, pixels, linear);
        }
    }

    private void ensureRasterPlaceholder() {
        if (placeholderLayer == null) {
            placeholderLayer = uploadLayer(null, "Map placeholder", 1, 1, new int[]{0}, true);
        }
    }

    private void updateAnimationData(Map<BlockPos, Integer> waves) {
        nodesByWave = new TreeMap<>();
        waves.forEach((pos, wave) -> nodesByWave.computeIfAbsent(Math.max(0, wave), key -> new ArrayList<>()).add(pos));
        maxWaves = nodesByWave.isEmpty() ? 1 : Math.max(1, nodesByWave.lastKey());
        cachedRevealedNodes.clear();
        lastWaveThreshold = -1;
    }

}
