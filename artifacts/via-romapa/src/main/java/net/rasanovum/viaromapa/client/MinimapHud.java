package net.rasanovum.viaromapa.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import net.rasanovum.cartography.client.gui.MapCoordinateSystem;
import net.rasanovum.cartography.client.gui.MapOverlayContext;
import net.rasanovum.cartography.client.gui.MapSurface;
import net.rasanovum.cartography.client.map.MapScene;
import net.rasanovum.cartography.client.map.MapViewportConfig;
import net.rasanovum.rosetta.client.gui.GuiCompat;
import net.rasanovum.rosetta.util.ClientCompat;
import net.rasanovum.viaromapa.ViaRomapaConfig;
import net.rasanovum.viaromapa.ViaRomapaConfig.MinimapCorner;

public final class MinimapHud {
    private static final int MARGIN = 10;
    private static MapSurface surface;
    private static MapScene scene;

    private MinimapHud() {}

    public record Bounds(int x, int y, int size) {}

    public static Bounds bounds(int screenWidth, int screenHeight, int configuredSize, MinimapCorner corner) {
        if (corner == null) corner = MinimapCorner.TOP_RIGHT;
        int size = Mth.clamp(configuredSize, 64, 256);
        int x = switch (corner) {
            case TOP_LEFT, BOTTOM_LEFT -> MARGIN;
            case TOP_RIGHT, BOTTOM_RIGHT -> screenWidth - size - MARGIN;
        };
        int y = switch (corner) {
            case TOP_LEFT, TOP_RIGHT -> MARGIN;
            case BOTTOM_LEFT, BOTTOM_RIGHT -> screenHeight - size - MARGIN;
        };
        return new Bounds(x, y, size);
    }

    public static void render(GuiGraphics graphics, float tickDelta) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!ViaRomapaConfig.minimap_enabled || minecraft.player == null || minecraft.level == null) {
            clear();
            return;
        }
        if (ClientCompat.screen(minecraft) != null) {
            suspend();
            return;
        }
        ViaRomapaClient.syncReset();
        double focusX = Mth.lerp(tickDelta, minecraft.player.xo, minecraft.player.getX());
        double focusZ = Mth.lerp(tickDelta, minecraft.player.zo, minecraft.player.getZ());
        float configured = ViaRomapaConfig.minimap_zoom_level;
        float zoom = Mth.clamp(Float.isFinite(configured) ? configured : 1.25f, 0.5f, MapCoordinateSystem.MAX_TOTAL_SCALE);
        MapViewportConfig config = new MapViewportConfig(0, MapViewportConfig.Camera.world(focusX, focusZ, zoom),
                false, MapViewportConfig.Background.none(), 0.0f, false, 1.0f);
        if (surface == null) {
            surface = ViaRomapaClient.createSurface(ViaRomapaClient.MapKind.MINIMAP, config, 0.25f, MinimapHud::renderPlayer);
        }

        Bounds bounds = bounds(minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getGuiScaledHeight(),
                ViaRomapaConfig.minimap_size, ViaRomapaConfig.minimap_corner);
        int x = bounds.x();
        int y = bounds.y();
        int size = bounds.size();
        GuiCompat.fill(graphics, x - 1, y - 1, x + size + 1, y + size + 1, 0xFF2B3544);
        GuiCompat.fill(graphics, x, y, x + size, y + size, 0xFF10141A);
        surface.setBounds(x, y, size, size);
        if (scene == null || !scene.area().dimension().equals(minecraft.level.dimension())) {
            scene = MapScene.world(minecraft.level.dimension());
        }
        surface.render(graphics, scene, config, 1.0f, 1.0f);
    }

    private static void renderPlayer(MapOverlayContext context) {
        var camera = (MapViewportConfig.Camera.World) context.surface().config().camera();
        ViaRomapaClient.renderPlayer(context, camera.x(), camera.z());
    }

    public static void suspend() {
        if (surface != null) surface.suspend();
    }

    public static void clear() {
        scene = null;
        if (surface != null) {
            surface.close();
            surface = null;
        }
    }
}
