package net.rasanovum.viaromana.client.group;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.rasanovum.rosetta.client.gui.GuiCompat;
import net.rasanovum.rosetta.util.ClientCompat;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.rosetta.util.ResourceCompat;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.api.client.GroupEmblemClientApi;
import net.rasanovum.viaromana.api.client.GroupEmblemClientApi.Dimensions;
import net.rasanovum.viaromana.api.client.GroupEmblemClientApi.ResolvedTexture;
import net.rasanovum.viaromana.api.group.GroupEmblem;
import net.rasanovum.viaromana.path.DestinationIcon;
import net.rasanovum.viaromana.util.SyncedPngChannel;
import net.rasanovum.viaromana.util.SyncedPngTextures;
import org.jetbrains.annotations.Nullable;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public final class ClientEmblemManager {
    private static final int BANNER_WIDTH = 20;
    private static final int BANNER_HEIGHT = 40;
    private static final int CANVAS_WIDTH = BANNER_WIDTH + 2;
    private static final int CANVAS_HEIGHT = BANNER_HEIGHT + 2;
    private static final int FRAME_COLOR = 0x3F2A1B;
    private static final int MAX_BANNER_CACHE = 256;
    private static final AtomicLong BANNER_SEQUENCE = new AtomicLong();

    private static final Map<GroupEmblem, ResolvedTexture> BANNER_CACHE = new LinkedHashMap<>(32, 0.75f, true);

    private static boolean initialized;

    public static synchronized void initialize() {
        if (initialized) return;
        initialized = true;
        GroupEmblemClientApi.register(GroupEmblem.TYPE_DEFAULT, emblem ->
                ResolvedTexture.square(GroupEmblemClientApi.DEFAULT_TEXTURE, 16));
        GroupEmblemClientApi.register(GroupEmblem.TYPE_ICON, ClientEmblemManager::resolveIcon);
        GroupEmblemClientApi.register(GroupEmblem.TYPE_BANNER, ClientEmblemManager::resolveBanner);
    }

    public static void drawEmblem(GuiGraphics graphics, @Nullable GroupEmblem emblem, int x, int y, int maxSize) {
        ResolvedTexture resolved = GroupEmblemClientApi.resolve(emblem);
        Dimensions dims = resolved.fitWithin(maxSize, 1);
        int drawX = x + (maxSize - dims.width()) / 2;
        int drawY = y + (maxSize - dims.height()) / 2;
        GuiCompat.blit(graphics, resolved.texture(), drawX, drawY, 0, 0, dims.width(), dims.height(), dims.width(), dims.height());
    }

    /** Trim between frames because queued marker draws still reference these textures. */
    public static void trimCache() {
        synchronized (BANNER_CACHE) {
            var entries = BANNER_CACHE.values().iterator();
            while (BANNER_CACHE.size() > MAX_BANNER_CACHE) {
                releaseTexture(entries.next().texture());
                entries.remove();
            }
        }
    }

    public static void clear() {
        synchronized (BANNER_CACHE) {
            BANNER_CACHE.values().forEach(entry -> releaseTexture(entry.texture()));
            BANNER_CACHE.clear();
        }
    }

    private static ResolvedTexture resolveIcon(GroupEmblem emblem) {
        ResourceLocation key = emblem.iconKey().orElse(null);
        if (key == null) return null;
        SyncedPngChannel.TextureEntry custom = SyncedPngChannel.GROUP_EMBLEMS.clientTexture(key);
        if (custom != null) return new ResolvedTexture(custom.texture(), custom.width(), custom.height());
        return ResolvedTexture.square(DestinationIcon.byKey(key).texture(), 16);
    }

    private static ResolvedTexture resolveBanner(GroupEmblem emblem) {
        synchronized (BANNER_CACHE) {
            return BANNER_CACHE.computeIfAbsent(emblem, key -> key.bannerData().map(ClientEmblemManager::bakeBanner).orElse(null));
        }
    }

    private static ResolvedTexture bakeBanner(GroupEmblem.BannerData data) {
        Minecraft minecraft = Minecraft.getInstance();
        ResourceManager resources = minecraft.getResourceManager();
        TextureManager textures = minecraft.getTextureManager();

        int[] pixels = new int[BANNER_WIDTH * BANNER_HEIGHT];
        Arrays.fill(pixels, (0xFF << 24) | GroupEmblem.dyeRgb(data.baseColor()));

        for (GroupEmblem.BannerLayer layer : data.layers()) {
            ResourceLocation patternTex = RegistryCompat.getLocation(
                    layer.pattern().getNamespace(),
                    "textures/entity/banner/" + layer.pattern().getPath() + ".png");
            compositePattern(resources, patternTex, GroupEmblem.dyeRgb(layer.color()), pixels);
        }

        NativeImage image = new NativeImage(CANVAS_WIDTH, CANVAS_HEIGHT, true);
        int frameNative = SyncedPngTextures.nativeColor(FRAME_COLOR, 255);
        for (int y = 0; y < CANVAS_HEIGHT; y++) {
            for (int x = 0; x < CANVAS_WIDTH; x++) {
                boolean border = x == 0 || x == CANVAS_WIDTH - 1 || y == 0 || y == CANVAS_HEIGHT - 1;
                int pixel = border ? frameNative
                        : SyncedPngTextures.nativeColor(pixels[(y - 1) * BANNER_WIDTH + x - 1], 255);
                ClientCompat.nativeImageSetPixel(image, x, y, pixel);
            }
        }

        ResourceLocation id = RegistryCompat.getLocation(
                ViaRomana.MODID, "dynamic/banner_emblem_" + BANNER_SEQUENCE.incrementAndGet());
        return SyncedPngTextures.uploadDynamic(textures, id, image)
                ? new ResolvedTexture(id, CANVAS_WIDTH, CANVAS_HEIGHT)
                : null;
    }

    private static void compositePattern(
            ResourceManager resources, ResourceLocation textureLocation, int tintRgb, int[] targetPixels) {
        try (InputStream stream = ResourceCompat.open(resources, textureLocation);
                NativeImage pattern = NativeImage.read(stream)) {
            int texW = pattern.getWidth();
            int texH = pattern.getHeight();

            for (int y = 0; y < BANNER_HEIGHT; y++) {
                int sy = Math.min(texH - 1, ((1 + y) * texH) / 64);
                for (int x = 0; x < BANNER_WIDTH; x++) {
                    int sx = Math.min(texW - 1, ((1 + x) * texW) / 64);
                    int raw = ClientCompat.nativeImageGetPixel(pattern, sx, sy);
                    int srcA = (raw >>> 24) & 0xFF;
                    if (srcA == 0) continue;
                    // The native RGB conversion is its own inverse (identity or red/blue swap).
                    int rgb = SyncedPngTextures.nativeColor(raw, srcA);
                    int dst = targetPixels[y * BANNER_WIDTH + x];
                    int outR = blendChannel(rgb, tintRgb, dst, srcA, 16);
                    int outG = blendChannel(rgb, tintRgb, dst, srcA, 8);
                    int outB = blendChannel(rgb, tintRgb, dst, srcA, 0);
                    targetPixels[y * BANNER_WIDTH + x] = (0xFF << 24) | (outR << 16) | (outG << 8) | outB;
                }
            }
        } catch (IOException ignored) {
            // A resource pack may omit an individual banner pattern.
        }
    }

    private static int blendChannel(int rgb, int tint, int dst, int alpha, int shift) {
        int src = (((rgb >>> shift) & 0xFF) * ((tint >>> shift) & 0xFF)) / 255;
        return (src * alpha + ((dst >>> shift) & 0xFF) * (255 - alpha)) / 255;
    }

    private static void releaseTexture(ResourceLocation id) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft != null) {
            minecraft.execute(() -> ClientCompat.releaseTexture(minecraft.getTextureManager(), id));
        }
    }

    private ClientEmblemManager() {}
}
