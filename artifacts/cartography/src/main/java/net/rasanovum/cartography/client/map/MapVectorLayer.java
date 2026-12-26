package net.rasanovum.cartography.client.map;

import java.util.Objects;

public record MapVectorLayer(MapVectorPath path, MapVectorStyle style) {
    public MapVectorLayer {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(style, "style");
    }
}
