package net.rasanovum.viaromana.util;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.ByteArrayInputStream;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.rosetta.client.render.TextureCompat;
import net.rasanovum.rosetta.util.ClientCompat;
import net.rasanovum.viaromana.ViaRomana;
import org.jetbrains.annotations.Nullable;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public final class SyncedPngTextures {
    private static final long MAX_PIXELS = 64L * 1024 * 1024;
    private static final Map<SyncedPngChannel, Map<ResourceLocation, SyncedPngChannel.TextureEntry>> CHANNELS =
            new IdentityHashMap<>();

    private SyncedPngTextures() {}

    @Nullable
    static synchronized SyncedPngChannel.TextureEntry resolve(
            SyncedPngChannel channel, @Nullable ResourceLocation key) {
        return key == null ? null : CHANNELS.getOrDefault(channel, Map.of()).get(key);
    }

    static synchronized Collection<SyncedPngChannel.TextureEntry> values(SyncedPngChannel channel) {
        return CHANNELS.getOrDefault(channel, Map.of()).values();
    }

    static synchronized void replace(SyncedPngChannel channel, Map<ResourceLocation, byte[]> rawAssets) {
        TextureManager manager = Minecraft.getInstance().getTextureManager();
        Map<ResourceLocation, SyncedPngChannel.TextureEntry> previous = CHANNELS.getOrDefault(channel, Map.of());
        previous.values().forEach(entry -> ClientCompat.releaseTexture(manager, entry.texture()));

        Map<ResourceLocation, SyncedPngChannel.TextureEntry> replacements = new LinkedHashMap<>();
        long remaining = MAX_PIXELS;
        for (var active : CHANNELS.entrySet()) {
            if (active.getKey() == channel) continue;
            for (var entry : active.getValue().values()) remaining -= (long) entry.width() * entry.height();
        }
        int skipped = 0;
        for (var key : rawAssets.keySet().stream().filter(channel::isKey).sorted().toList()) {
            byte[] bytes = rawAssets.get(key);
            int pixels = SyncedPngChannel.pixelCount(bytes);
            if (pixels == 0 || pixels > remaining) {
                skipped++;
                continue;
            }
            SyncedPngChannel.TextureEntry uploaded = uploadBytes(manager, channel, key, bytes);
            if (uploaded != null) {
                remaining -= pixels;
                replacements.put(key, uploaded);
            }
        }
        if (skipped > 0) ViaRomana.LOGGER.warn("Skipped {} invalid or over-budget {} textures", skipped, channel.label());
        CHANNELS.put(channel, Collections.unmodifiableMap(replacements));
        channel.notifyClientReplaced(replacements);
    }

    public static boolean uploadDynamic(TextureManager manager, ResourceLocation id, NativeImage image) {
        DynamicTexture texture = null;
        try {
            texture = ClientCompat.dynamicTexture(id.getPath(), image);
            image = null;
            TextureCompat.configure(texture, false, false);
            ClientCompat.registerTexture(manager, id, texture);
            return true;
        } catch (RuntimeException error) {
            if (texture != null) {
                texture.close();
            } else if (image != null) {
                image.close();
            }
            ViaRomana.LOGGER.warn("Failed to upload dynamic texture {}", id, error);
            return false;
        }
    }

    /** NativeImage channel order varies by Minecraft version. */
    public static int nativeColor(int rgb, int alpha) {
        //? if >=26.1 {
        /*return (alpha << 24) | (rgb & 0xFFFFFF);
        *///?} else {
        return (alpha << 24) | ((rgb & 0xFF) << 16) | (rgb & 0xFF00) | ((rgb >>> 16) & 0xFF);
        //?}
    }

    public static synchronized void clearAll() {
        for (SyncedPngChannel channel : CHANNELS.keySet()) {
            replace(channel, Map.of());
        }
    }

    @Nullable
    private static SyncedPngChannel.TextureEntry uploadBytes(
            TextureManager manager, SyncedPngChannel channel, ResourceLocation key, byte[] bytes) {
        try {
            ResourceLocation id = channel.textureId(key);
            NativeImage image = NativeImage.read(new ByteArrayInputStream(bytes));
            int width = Math.max(1, image.getWidth());
            int height = Math.max(1, image.getHeight());
            return uploadDynamic(manager, id, image)
                    ? new SyncedPngChannel.TextureEntry(key, id, width, height)
                    : null;
        } catch (Exception error) {
            ViaRomana.LOGGER.warn("Failed to decode synced {} {}", channel.label(), key, error);
            return null;
        }
    }
}
