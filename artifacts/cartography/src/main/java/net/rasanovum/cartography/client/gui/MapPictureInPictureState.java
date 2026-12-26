package net.rasanovum.cartography.client.gui;

//? if >=26.1 {
/*import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState;

public record MapPictureInPictureState(
        MapRenderer renderer,
        MapRenderer.Frame frame,
        GuiRenderState overlays,
        ScreenRectangle bounds
) implements PictureInPictureRenderState {
    MapPictureInPictureState(MapRenderer renderer, MapRenderer.Frame frame, GuiRenderState overlays) {
        this(renderer, frame, overlays, PictureInPictureRenderState.getBounds(
                frame.x(), frame.y(), frame.x() + frame.width(), frame.y() + frame.height(), null));
    }

    @Override
    public int x0() { return frame.x(); }

    @Override
    public int y0() { return frame.y(); }

    @Override
    public int x1() { return frame.x() + frame.width(); }

    @Override
    public int y1() { return frame.y() + frame.height(); }

    @Override
    public ScreenRectangle scissorArea() { return null; }

    @Override
    public float scale() { return 1.0F; }
}
*///?}
