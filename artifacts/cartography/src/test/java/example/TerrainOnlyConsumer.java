package example;

import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.rasanovum.cartography.client.gui.MapSurface;
import net.rasanovum.cartography.client.gui.MapViewport;
import net.rasanovum.cartography.client.map.MapScene;
import net.rasanovum.cartography.client.map.MapViewportConfig;
import net.rasanovum.cartography.map.MapArea;
import net.rasanovum.cartography.map.MapSource;
import net.rasanovum.cartography.map.ServerMaps;
import net.rasanovum.cartography.map.TerrainStreamService;

/** Compile-only consumer fixture: a coords-first terrain map with custom overlay and coloured line, no Via Romana classes. */
public final class TerrainOnlyConsumer {
    private static final MapArea AREA = new MapArea(Level.OVERWORLD, -128, -128, 127, 127);

    public static void initialize() {
        TerrainStreamService.setSource(MapSource.allPrepared());
    }

    public static void prepare(ServerLevel level) {
        ServerMaps.prepare(level, List.of(AREA.coverage()));
    }

    public static final class View implements AutoCloseable {
        public final MapScene scene = new MapScene(
                AREA,
                List.of(new MapScene.Line(new BlockPos(-32, 0, 0), new BlockPos(32, 0, 0), 0, 1).withColor(0xFFAA00)),
                List.of(),
                java.util.Map.of());
        public final MapSurface surface = new MapSurface(MapViewportConfig.fitted());

        public View() {
            surface.addOverlay(context -> {
                var center = context.worldToScreen(BlockPos.ZERO);
                context.viewport().contains(center.x, center.y);
            });
        }

        public MapViewport render(GuiGraphics graphics, int x, int y, int width, int height) {
            surface.setBounds(x, y, width, height);
            return surface.render(graphics, scene, surface.config(), 1.0f, 1.0f);
        }

        @Override
        public void close() {
            surface.close();
        }
    }
}
