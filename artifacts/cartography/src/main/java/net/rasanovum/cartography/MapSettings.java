package net.rasanovum.cartography;

import java.util.List;

public record MapSettings(String storageNamespace, boolean allBlocks, int refreshSeconds, List<String> colorOverrides) {
    public static final MapSettings DEFAULT = new MapSettings("cartography", false, 5, List.of());

    public MapSettings {
        if (storageNamespace == null || !storageNamespace.matches("[a-z0-9_-]+") || refreshSeconds < 0) {
            throw new IllegalArgumentException("Invalid map settings");
        }
        colorOverrides = List.copyOf(colorOverrides);
    }
}
