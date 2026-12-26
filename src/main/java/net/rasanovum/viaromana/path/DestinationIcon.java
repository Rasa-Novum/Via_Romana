package net.rasanovum.viaromana.path;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.ViaRomana;

public record DestinationIcon(ResourceLocation key, ResourceLocation texture) {
    private static final Map<ResourceLocation, DestinationIcon> REGISTERED_ICONS = new LinkedHashMap<>();
    private static Map<ResourceLocation, DestinationIcon> serverIcons = Map.of();
    private static Map<ResourceLocation, DestinationIcon> clientIcons = Map.of();
    private static volatile Map<ResourceLocation, DestinationIcon> icons = Map.of();

    public static final DestinationIcon SIGNPOST =
            register(RegistryCompat.getLocation("via_romana:signpost"), marker("signpost"));
    public static final DestinationIcon HOUSE =
            register(RegistryCompat.getLocation("via_romana:house"), marker("house"));
    public static final DestinationIcon SHOP = register(RegistryCompat.getLocation("via_romana:shop"), marker("shop"));
    public static final DestinationIcon TOWER =
            register(RegistryCompat.getLocation("via_romana:tower"), marker("tower"));
    public static final DestinationIcon CAVE = register(RegistryCompat.getLocation("via_romana:cave"), marker("cave"));
    public static final DestinationIcon CROP = register(RegistryCompat.getLocation("via_romana:crop"), marker("crop"));
    public static final DestinationIcon PORTAL =
            register(RegistryCompat.getLocation("via_romana:portal"), marker("portal"));
    public static final DestinationIcon BOOK = register(RegistryCompat.getLocation("via_romana:book"), marker("book"));

    public static synchronized DestinationIcon register(ResourceLocation key, ResourceLocation texture) {
        DestinationIcon existing = REGISTERED_ICONS.get(key);
        if (existing != null) {
            if (!existing.texture.equals(texture)) {
                ViaRomana.LOGGER.warn(
                        "Duplicate DestinationIcon registration for {} with a different texture: existing {}, attempted {}. Keeping existing instance.",
                        key,
                        existing.texture,
                        texture);
            }
            return existing;
        }

        DestinationIcon icon = new DestinationIcon(key, texture);
        REGISTERED_ICONS.put(key, icon);
        publish();
        return icon;
    }

    static synchronized void replaceServerIcons(Map<ResourceLocation, ResourceLocation> textures) {
        serverIcons = datapackIcons(textures);
        publish();
    }

    static synchronized void replaceClientIcons(Map<ResourceLocation, ResourceLocation> textures) {
        clientIcons = datapackIcons(textures);
        publish();
    }

    private static Map<ResourceLocation, DestinationIcon> datapackIcons(
            Map<ResourceLocation, ResourceLocation> textures) {
        Map<ResourceLocation, DestinationIcon> icons = new LinkedHashMap<>();
        textures.forEach((key, texture) -> icons.put(key, new DestinationIcon(key, texture)));
        return icons;
    }

    private static void publish() {
        Map<ResourceLocation, DestinationIcon> snapshot = new LinkedHashMap<>(REGISTERED_ICONS);
        snapshot.putAll(serverIcons);
        snapshot.putAll(clientIcons);
        icons = Collections.unmodifiableMap(snapshot);
    }

    public static DestinationIcon byKey(ResourceLocation key) {
        DestinationIcon icon = icons.get(key);
        if (icon != null) {
            return icon;
        }
        // Retain the key if graph metadata arrives before its texture.
        return DestinationIconAssets.isIconKey(key) ? new DestinationIcon(key, SIGNPOST.texture) : SIGNPOST;
    }

    @Override
    public ResourceLocation texture() {
        DestinationIcon current = icons.get(key);
        if (current != null) {
            return current.texture;
        }
        return DestinationIconAssets.isIconKey(key) ? SIGNPOST.texture : texture;
    }

    public static Collection<DestinationIcon> values() {
        return icons.values();
    }

    private static ResourceLocation marker(String name) {
        return RegistryCompat.getLocation("via_romana:textures/screens/marker_" + name + ".png");
    }
}
