package net.rasanovum.viaromapa.client;

import java.awt.Point;
import java.util.*;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.rasanovum.cartography.client.gui.MapOverlay;
import net.rasanovum.cartography.client.gui.MapOverlayContext;
import net.rasanovum.cartography.client.gui.MapViewport;
import net.rasanovum.cartography.client.gui.MapSurface;
import net.rasanovum.cartography.client.map.MapStyle;
import net.rasanovum.cartography.client.map.MapViewportConfig;
import net.rasanovum.cartography.map.MapRegionVersion;
import net.rasanovum.cartography.map.storage.ClientMapManager;
import net.rasanovum.rosetta.client.gui.GuiCompat;
import net.rasanovum.rosetta.entrypoint.RosettaClientEntrypoint;
import net.rasanovum.rosetta.network.RosettaNetwork;
import net.rasanovum.rosetta.util.ClientCompat;
import net.rasanovum.viaromapa.ViaRomapaConfig;
import net.rasanovum.viaromapa.network.ViaRomapaRequestC2S;
import net.rasanovum.viaromapa.network.ViaRomapaResponseS2C;

public final class ViaRomapaClient implements RosettaClientEntrypoint {
    //? if >=26.1 {
    /*private static final KeyMapping OPEN_MAP = new KeyMapping("key.via_romapa.open", InputConstants.KEY_M, KeyMapping.Category.MISC);
    *///?} else {
    private static final KeyMapping OPEN_MAP = new KeyMapping("key.via_romapa.open", InputConstants.KEY_M, "key.categories.via_romapa");
    //?}
    public enum MapKind {
        WORLD_MAP,
        MINIMAP
    }

    private static final Map<MapKind, List<MapOverlay>> overlays = new EnumMap<>(MapKind.class);
    private static MapStyle style;
    private static final long REQUEST_INTERVAL_NANOS = 100_000_000L;
    private static final long RETRY_INTERVAL_NANOS = 500_000_000L;
    private static final long PENDING_TIMEOUT_NANOS = 15_000_000_000L;
    private record PendingRequest(Set<Long> keys, long sentAt) {}

    private static int remainingExploration = -1;
    private static final Map<Long, Long> requestedRegions = new HashMap<>();
    private static final Map<Integer, PendingRequest> pendingRegions = new HashMap<>();
    private static ResourceKey<Level> dimension;
    private static MapSurface surface;
    private static int requestId;
    private static int seenResets;
    private static long lastScan;
    private static long retryAfter;
    private static long requestRevision;

    public static KeyMapping openMapKey() {
        return OPEN_MAP;
    }

    public static MapStyle mapStyle() {
        float cloudDensity = MapStyle.sanitizeCloudDensity(ViaRomapaConfig.cloud_density);
        float cloudRenderScale = MapStyle.sanitizeCloudRenderScale(ViaRomapaConfig.cloud_render_scale);
        float lodThreshold = MapStyle.sanitizeLodThreshold(ViaRomapaConfig.map_lod_threshold);
        boolean weather = ViaRomapaConfig.weather_rendering;
        if (style == null
                || style.cloudDensity() != cloudDensity
                || style.cloudRenderScale() != cloudRenderScale
                || style.lodThreshold() != lodThreshold
                || style.weather() != weather) {
            style = new MapStyle(1.0f, cloudDensity, 0xffffff, 1.0f, 0.0f, weather, 0.0f,
                    cloudRenderScale, lodThreshold);
        }
        return style;
    }

    public static void addOverlay(MapOverlay overlay) {
        for (MapKind kind : MapKind.values()) {
            addOverlay(kind, overlay);
        }
    }

    public static void addOverlay(MapKind kind, MapOverlay overlay) {
        Objects.requireNonNull(overlay, "overlay");
        List<MapOverlay> registered = overlays.getOrDefault(kind, List.of());
        if (registered.stream().noneMatch(existing -> existing == overlay)) {
            var updated = new ArrayList<>(registered);
            updated.add(overlay);
            overlays.put(kind, List.copyOf(updated));
        }
    }

    public static void removeOverlay(MapOverlay overlay) {
        overlays.replaceAll((kind, registered) -> registered.stream().filter(existing -> existing != overlay).toList());
    }

    static MapOverlay overlays(MapKind kind) {
        return new MapOverlay() {
            @Override
            public void render(MapOverlayContext context) {
                for (MapOverlay overlay : overlays.getOrDefault(kind, List.of())) {
                    overlay.render(context);
                }
            }

            @Override
            public void renderUnclipped(MapOverlayContext context) {
                for (MapOverlay overlay : overlays.getOrDefault(kind, List.of())) {
                    overlay.renderUnclipped(context);
                }
            }

            @Override
            public boolean onClick(MapViewport viewport, double mouseX, double mouseY, int button, int modifiers) {
                List<MapOverlay> registered = overlays.getOrDefault(kind, List.of());
                for (int i = registered.size() - 1; i >= 0; i--) {
                    if (registered.get(i).onClick(viewport, mouseX, mouseY, button, modifiers)) {
                        return true;
                    }
                }
                return false;
            }
        };
    }

    static MapSurface createSurface(MapKind kind, MapViewportConfig config, float fadeDuration, MapOverlay playerMarker) {
        MapSurface result = new MapSurface(ViaRomapaClient::mapStyle, config, fadeDuration);
        result.addOverlay(overlays(kind));
        result.addOverlay(playerMarker);
        return result;
    }

    static MapSurface surface(MapViewportConfig config) {
        if (surface == null) {
            surface = createSurface(MapKind.WORLD_MAP, config, 0.0f, ViaRomapaClient::renderPlayer);
        }
        return surface;
    }

    static boolean isLoading() {
        return !requestedRegions.isEmpty() || !pendingRegions.isEmpty();
    }

    static int remainingExploration() {
        return remainingExploration;
    }

    private static void renderPlayer(MapOverlayContext context) {
        var player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }
        renderPlayer(context, player.getX(), player.getZ());
    }

    static void renderPlayer(MapOverlayContext context, double x, double z) {
        Point point = context.worldToScreen(x, z);
        GuiCompat.fill(context.graphics(), point.x - 4, point.y - 4, point.x + 5, point.y + 5, 0xFF18212D);
        GuiCompat.fill(context.graphics(), point.x - 2, point.y - 2, point.x + 3, point.y + 3, 0xFFFFFFFF);
    }

    static boolean requested(long region) {
        if (requestedRegions.containsKey(region)) return true;
        for (PendingRequest pending : pendingRegions.values()) {
            if (pending.keys().contains(region)) return true;
        }
        return false;
    }

    static boolean isKnown(int rx, int rz) {
        var manager = ClientMapManager.getInstance();
        return manager.isFullyPrepared(rx, rz) || requested(MapRegionVersion.key(rx, rz))
                || (remainingExploration == 0 && !manager.isAuthorized(rx, rz));
    }

    private static void expireRequests(long now) {
        requestedRegions.keySet().removeIf(ViaRomapaClient::prepared);
        if (requestedRegions.values().removeIf(time -> now - time >= PENDING_TIMEOUT_NANOS)) requestRevision++;
        if (pendingRegions.values().removeIf(pending -> now - pending.sentAt() >= PENDING_TIMEOUT_NANOS)) requestRevision++;
    }

    static long requestRevision() {
        return requestRevision;
    }

    static boolean canRequest(long now) {
        if (now - lastScan < REQUEST_INTERVAL_NANOS) return false;
        lastScan = now;
        expireRequests(now);
        return now >= retryAfter && pendingRegions.size() < 6;
    }

    static void request(long now, int minX, int minZ, int maxX, int maxZ) {
        if (++requestId == 0) {
            ++requestId;
        }
        int id = requestId;
        Set<Long> keys = new HashSet<>();
        for (int z = minZ; z <= maxZ; z++) {
            for (int x = minX; x <= maxX; x++) {
                keys.add(MapRegionVersion.key(x, z));
            }
        }
        pendingRegions.put(id, new PendingRequest(keys, now));
        RosettaNetwork.sendToServer(new ViaRomapaRequestC2S(id, dimension, minX, minZ, maxX, maxZ));
    }

    static void syncReset() {
        int resets = ClientMapManager.getInstance().resetCount();
        if (resets == seenResets) {
            return;
        }
        seenResets = resets;
        Minecraft mc = Minecraft.getInstance();
        resetState(ClientCompat.screen(mc) instanceof WorldMapScreen);
    }

    @Override
    public void onEndClientTick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null && !mc.level.dimension().equals(dimension)) {
            changeDimension(mc.level.dimension());
        }
        syncReset();
        if (isLoading() && !(ClientCompat.screen(mc) instanceof WorldMapScreen)) expireRequests(System.nanoTime());
        while (OPEN_MAP.consumeClick()) {
            if (mc.player != null && mc.level != null && ClientCompat.screen(mc) == null) {
                ClientCompat.setScreen(mc, new WorldMapScreen(mc.player.getX(), mc.player.getZ(), mc.level.dimension()));
            }
        }
    }

    public static void handleResponse(ViaRomapaResponseS2C packet) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !packet.dimension().equals(mc.level.dimension())) {
            return;
        }
        if (!packet.dimension().equals(dimension)) {
            changeDimension(packet.dimension());
        }
        syncReset();
        long now = System.nanoTime();
        expireRequests(now);
        PendingRequest pending = pendingRegions.remove(packet.requestId());
        // Request zero acknowledges server-initiated prewarming.
        if (pending == null && packet.requestId() != 0) return;
        requestRevision++;
        if (packet.remaining() >= 0) {
            remainingExploration = packet.remaining();
        }
        if (!packet.accepted()) {
            if (pending != null) {
                retryAfter = now + RETRY_INTERVAL_NANOS;
            }
            return;
        }
        // Admission can precede publication. Retry missing regions after the timeout.
        if (pending != null) {
            pending.keys().forEach(key -> trackAdmission(key, now));
        } else {
            int minX = packet.minX() >> 9;
            int minZ = packet.minZ() >> 9;
            int maxX = packet.maxX() >> 9;
            int maxZ = packet.maxZ() >> 9;
            if (maxX - minX >= 5 || maxZ - minZ >= 5) {
                return;
            }
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    trackAdmission(MapRegionVersion.key(x, z), now);
                }
            }
        }
    }

    private static boolean prepared(long key) {
        return ClientMapManager.getInstance().isFullyPrepared((int) key, (int) (key >> 32));
    }

    private static void trackAdmission(long key, long now) {
        if (!prepared(key)) requestedRegions.put(key, now);
    }

    private static void changeDimension(ResourceKey<Level> next) {
        Minecraft mc = Minecraft.getInstance();
        if (ClientCompat.screen(mc) instanceof WorldMapScreen) {
            ClientCompat.setScreen(mc, null);
        }
        resetState(false);
        seenResets = ClientMapManager.getInstance().resetCount();
        dimension = next;
    }

    private static void resetState(boolean keepSurface) {
        MinimapHud.clear();
        if (surface != null && !keepSurface) {
            surface.close();
            surface = null;
        }
        requestRevision++;
        requestedRegions.clear();
        pendingRegions.clear();
        lastScan = 0;
        retryAfter = 0;
        remainingExploration = -1;
    }

    @Override
    public void renderHud(GuiGraphics graphics, float tickDelta) {
        MinimapHud.render(graphics, tickDelta);
    }

    @Override
    public void onClientStopping() {
        changeDimension(null);
    }

    @Override
    public void onDisconnect() {
        changeDimension(null);
    }
}

