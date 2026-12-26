package net.rasanovum.cartography.client.gui;

/** Draw in registration order so the last overlay gets the first click. */
@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
@FunctionalInterface
public interface MapOverlay {
    /** This pass shares the terrain's clip, fade, grain and cutouts. */
    void render(MapOverlayContext context);

    default void renderUnclipped(MapOverlayContext context) {}

    default boolean onClick(MapViewport viewport, double mouseX, double mouseY, int button, int modifiers) {
        return false;
    }
}
