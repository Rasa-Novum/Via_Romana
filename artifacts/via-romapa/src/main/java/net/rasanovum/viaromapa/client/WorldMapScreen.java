package net.rasanovum.viaromapa.client;

import java.util.function.BooleanSupplier;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.rasanovum.cartography.client.gui.*;
import net.rasanovum.cartography.client.map.*;
import net.rasanovum.cartography.map.storage.ClientMapManager;
import net.rasanovum.rosetta.client.gui.CompatScreen;
import net.rasanovum.rosetta.client.gui.GuiCompat;
import net.rasanovum.rosetta.client.gui.MouseInput;
import net.rasanovum.viaromapa.ViaRomapaConfig;
import net.rasanovum.viaromapa.ViaRomapaService;

public final class WorldMapScreen extends CompatScreen {
    private static final double MIN_SCALE = 0.00002;
    private static final double MAX_SCALE = MapCoordinateSystem.MAX_TOTAL_SCALE;
    private static final int MAX_GENERATION_RADIUS = 31;
    private static final int BUFFERED_VISIBLE_REGIONS = 144;
    private static final int BATCH_RADIUS = 3;
    private static final int MIN_REGION = ViaRomapaService.MIN_REGION_COORD;
    private static final int MAX_REGION = ViaRomapaService.MAX_REGION_COORD;

    private record Regions(int minX, int minZ, int maxX, int maxZ) {
        long count() {
            return (long) (maxX - minX + 1) * (maxZ - minZ + 1);
        }

        Regions buffered() {
            return new Regions(Math.max(MIN_REGION, minX - 1), Math.max(MIN_REGION, minZ - 1),
                    Math.min(MAX_REGION, maxX + 1), Math.min(MAX_REGION, maxZ + 1));
        }

        Regions missing() {
            int lowX = Integer.MAX_VALUE;
            int lowZ = Integer.MAX_VALUE;
            int highX = Integer.MIN_VALUE;
            int highZ = Integer.MIN_VALUE;
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    if (!ViaRomapaClient.isKnown(x, z)) {
                        lowX = Math.min(lowX, x);
                        lowZ = Math.min(lowZ, z);
                        highX = Math.max(highX, x);
                        highZ = Math.max(highZ, z);
                    }
                }
            }
            return lowX <= highX ? new Regions(lowX, lowZ, highX, highZ) : null;
        }
    }

    private final ResourceKey<Level> dimension;
    private final MapSurface surface;
    private final MapScene scene;
    private double cameraX;
    private double cameraZ;
    private double scale = 0.5;
    private double targetX;
    private double targetZ;
    private double targetScale = scale;
    private long lastFrame;
    private Regions covered;
    private long coveredRevision;
    private long coveredEpoch;
    private long recheckAt;

    public WorldMapScreen(double x, double z, ResourceKey<Level> dimension) {
        super(Component.translatable("screen.via_romapa.title"));
        this.dimension = dimension;
        cameraX = targetX = x;
        cameraZ = targetZ = z;
        scene = MapScene.world(dimension);
        surface = ViaRomapaClient.surface(config());
    }

    private MapViewportConfig config() {
        boolean easing = Math.abs(targetScale - scale) / Math.max(scale, 1e-6) > 0.002
                || Math.hypot(targetX - cameraX, targetZ - cameraZ) * scale > 0.25;
        return new MapViewportConfig(0,
                MapViewportConfig.Camera.world(cameraX, cameraZ, scale, targetX, targetZ, targetScale, easing),
                false, MapViewportConfig.Background.none(), 0.0f, false, 1.0f);
    }

    @Override
    protected void init() {
        super.init();
        surface.setBounds(0, 0, width, height);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (minecraft == null || minecraft.player == null || minecraft.level == null
                || !dimension.equals(minecraft.level.dimension())) {
            onClose();
            return;
        }
        long now = System.nanoTime();
        float delta = lastFrame == 0 ? 0.0f : Math.min(0.1f, (now - lastFrame) / 1_000_000_000.0f);
        lastFrame = now;
        easeCamera(delta);
        ViaRomapaClient.syncReset();
        requestRegions(now);

        GuiCompat.fill(graphics, 0, 0, width, height, 0xFF10141A);
        MapViewport viewport = surface.render(graphics, scene, config(), 1.0f, 1.0f, mouseX, mouseY, delta);
        drawLoading(graphics);
        if (ViaRomapaClient.remainingExploration() == 0) {
            Component quota = Component.translatable("screen.via_romapa.exploration_quota", ViaRomapaService.MAX_EXPLORED_REGIONS);
            GuiCompat.drawString(graphics, font, quota, 8, height - 18, 0xFFF0C878, true);
        }
        if (ViaRomapaConfig.show_coordinates_tooltip && viewport != null && viewport.contains(mouseX, mouseY)) {
            int worldX = (int) Math.floor(viewport.info().worldX(mouseX));
            int worldZ = (int) Math.floor(viewport.info().worldZ(mouseY));
            GuiCompat.renderTooltip(graphics, font,
                    Component.translatable("screen.via_romapa.coordinates", worldX, worldZ), mouseX, mouseY);
        }
    }

    private void easeCamera(float delta) {
        double blend = 1.0 - Math.exp(-delta * 15.0);
        cameraX += (targetX - cameraX) * blend;
        cameraZ += (targetZ - cameraZ) * blend;
        // Interpolate reciprocal scale with the centre to keep the zoom anchor fixed.
        scale = 1.0 / (1.0 / scale + (1.0 / targetScale - 1.0 / scale) * blend);
    }

    @Override
    protected boolean onMouseClick(MouseInput input, BooleanSupplier next) {
        return surface.click(input.x(), input.y(), input.button(), input.modifiers())
                || input.button() == 0 || next.getAsBoolean();
    }

    @Override
    protected boolean onMouseDrag(MouseInput input, double dragX, double dragY, BooleanSupplier next) {
        if (input.button() != 0) {
            return next.getAsBoolean();
        }
        cameraX = targetX = clampPosition(cameraX - dragX / scale);
        cameraZ = targetZ = clampPosition(cameraZ - dragY / scale);
        targetScale = scale;
        return true;
    }

    @Override
    protected boolean onMouseScroll(double mouseX, double mouseY, double scrollX, double scrollY, BooleanSupplier next) {
        if (!Double.isFinite(scrollY) || scrollY == 0.0) {
            return false;
        }
        double nextScale = Math.max(MIN_SCALE, Math.min(MAX_SCALE, targetScale * Math.pow(1.2, scrollY)));
        if (nextScale == targetScale) {
            return true;
        }
        double offsetX = mouseX - width * 0.5;
        double offsetZ = mouseY - height * 0.5;
        targetX = clampPosition(cameraX + offsetX / scale - offsetX / nextScale);
        targetZ = clampPosition(cameraZ + offsetZ / scale - offsetZ / nextScale);
        targetScale = nextScale;
        return true;
    }

    private static double clampPosition(double position) {
        return Math.max(-30_000_000, Math.min(30_000_000, position));
    }

    private static int clampRegion(double region) {
        return (int) Math.max(MIN_REGION, Math.min(MAX_REGION, region));
    }

    private static int region(double coordinate) {
        return clampRegion(Math.floor(coordinate / 512.0));
    }

    private Regions visible(double x, double z, double viewScale) {
        double halfWidth = width / (2.0 * viewScale);
        double halfHeight = height / (2.0 * viewScale);
        int minX = region(x - halfWidth);
        int minZ = region(z - halfHeight);
        int maxX = Math.max(minX, clampRegion(Math.ceil((x + halfWidth) / 512.0) - 1.0));
        int maxZ = Math.max(minZ, clampRegion(Math.ceil((z + halfHeight) / 512.0) - 1.0));
        return new Regions(minX, minZ, maxX, maxZ);
    }

    private Regions missing(double x, double z, double viewScale, long now) {
        Regions visible = visible(x, z, viewScale);
        Regions desired = visible.count() <= BUFFERED_VISIBLE_REGIONS ? visible.buffered() : visible;
        int centerRX = region(x);
        int centerRZ = region(z);
        desired = new Regions(Math.max(desired.minX(), centerRX - MAX_GENERATION_RADIUS),
                Math.max(desired.minZ(), centerRZ - MAX_GENERATION_RADIUS),
                Math.min(desired.maxX(), centerRX + MAX_GENERATION_RADIUS),
                Math.min(desired.maxZ(), centerRZ + MAX_GENERATION_RADIUS));
        long revision = ViaRomapaClient.requestRevision();
        long epoch = ClientMapManager.getInstance().epoch();
        if (desired.equals(covered) && revision == coveredRevision && epoch == coveredEpoch && now < recheckAt) return null;
        int bestX = centerRX;
        int bestZ = centerRZ;
        int bestDistance = Integer.MAX_VALUE;
        for (int rz = desired.minZ(); rz <= desired.maxZ(); rz++) {
            for (int rx = desired.minX(); rx <= desired.maxX(); rx++) {
                int dx = rx - centerRX;
                int dz = rz - centerRZ;
                int distance = dx * dx + dz * dz;
                if (distance < bestDistance && !ViaRomapaClient.isKnown(rx, rz)) {
                    bestX = rx;
                    bestZ = rz;
                    bestDistance = distance;
                }
            }
        }
        if (bestDistance == Integer.MAX_VALUE) {
            covered = desired;
            coveredRevision = revision;
            coveredEpoch = epoch;
            // A manifest delta can revoke terrain without changing the epoch.
            recheckAt = now + 2_000_000_000L;
            return null;
        }
        covered = null;
        int remaining = ViaRomapaClient.remainingExploration();
        if (remaining >= 0 && remaining < (2 * BATCH_RADIUS + 1) * (2 * BATCH_RADIUS + 1)) {
            return new Regions(bestX, bestZ, bestX, bestZ);
        }
        return new Regions(
                Math.max(desired.minX(), bestX - BATCH_RADIUS),
                Math.max(desired.minZ(), bestZ - BATCH_RADIUS),
                Math.min(desired.maxX(), bestX + BATCH_RADIUS),
                Math.min(desired.maxZ(), bestZ + BATCH_RADIUS)).missing();
    }

    private void requestRegions(long now) {
        if (!ViaRomapaClient.canRequest(now)) {
            return;
        }
        Regions missing = missing(cameraX, cameraZ, scale, now);

        if (missing != null) {
            ViaRomapaClient.request(now, missing.minX(), missing.minZ(), missing.maxX(), missing.maxZ());
        }
    }

    private void drawLoading(GuiGraphics graphics) {
        if (!ViaRomapaClient.isLoading()) return;
        String label = "Loading map...";
        GuiCompat.fill(graphics, 4, 4, font.width(label) + 12, font.lineHeight + 12, 0xB810141A);
        GuiCompat.drawString(graphics, font, label, 8, 8, 0xFFF0F4F8, false);
    }

    private boolean closeOnOpenMapKey(boolean matches) {
        if (matches) {
            onClose();
        }
        return matches;
    }

    //? if >=26.1 {
    /*@Override
    public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        return closeOnOpenMapKey(ViaRomapaClient.openMapKey().matches(event))
                || super.keyPressed(event);
    }
    *///?} else {
    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        return closeOnOpenMapKey(ViaRomapaClient.openMapKey().matches(keyCode, scanCode))
                || super.keyPressed(keyCode, scanCode, modifiers);
    }
    //?}

    @Override
    public void removed() {
        surface.suspend();
        super.removed();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
