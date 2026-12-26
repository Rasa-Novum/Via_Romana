package net.rasanovum.viaromana.util;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.rasanovum.rosetta.loaders.Platform;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.rosetta.util.ResourceCompat;
import net.rasanovum.runeweaver.rosetta.AssetChannel;
import net.rasanovum.viaromana.ViaRomana;
import org.jetbrains.annotations.Nullable;

public final class SyncedPngChannel {
    public record TextureEntry(ResourceLocation key, ResourceLocation texture, int width, int height) {}

    public static final SyncedPngChannel GROUP_EMBLEMS =
            new SyncedPngChannel("group_emblems", "group emblem", null, null);

    private static final String EXTENSION = ".png";
    private static final int MAX_DIMENSION = 1024;
    private static final int MAX_BYTES = 64 * 1024;
    private static final int MAX_COUNT = 4096;
    private static final long MAX_TOTAL_BYTES = 32L * 1024 * 1024;
    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

    private final ResourceLocation channelId;
    private final String folder;
    private final String label;
    @Nullable
    private final Consumer<Map<ResourceLocation, ResourceLocation>> onServerLoaded;
    @Nullable
    private final Consumer<Map<ResourceLocation, ResourceLocation>> onClientReplaced;

    public SyncedPngChannel(
            String folder,
            String label,
            @Nullable Consumer<Map<ResourceLocation, ResourceLocation>> onServerLoaded,
            @Nullable Consumer<Map<ResourceLocation, ResourceLocation>> onClientReplaced) {
        this.channelId = RegistryCompat.getLocation(ViaRomana.MODID, folder);
        this.folder = folder;
        this.label = label;
        this.onServerLoaded = onServerLoaded;
        this.onClientReplaced = onClientReplaced;
    }

    public void register() {
        AssetChannel.register(
                channelId, folder, EXTENSION, MAX_BYTES, MAX_TOTAL_BYTES, MAX_COUNT,
                (channel, assets) -> receive(assets));
    }

    public void load(MinecraftServer server) {
        if (onServerLoaded == null) return;
        var manager = server.getResourceManager();
        Map<ResourceLocation, ResourceLocation> loaded = new LinkedHashMap<>();
        for (ResourceLocation key : ResourceCompat.list(manager, folder, this::isKey).stream().sorted().toList()) {
            try (InputStream stream = ResourceCompat.open(manager, key)) {
                byte[] bytes = stream.readNBytes(MAX_BYTES + 1);
                if (pixelCount(bytes) > 0) {
                    loaded.put(key, textureId(key));
                } else {
                    ViaRomana.LOGGER.warn("Skipping invalid or oversized {} {}", label, key);
                }
            } catch (IOException error) {
                ViaRomana.LOGGER.warn("Skipping unreadable {} {}", label, key, error);
            }
        }
        onServerLoaded.accept(loaded);
    }

    public void clearServerState() {
        if (onServerLoaded != null) {
            onServerLoaded.accept(Map.of());
        }
    }

    public boolean isKey(@Nullable ResourceLocation key) {
        return key != null
                && ViaRomana.MODID.equals(key.getNamespace())
                && key.getPath().startsWith(folder + "/")
                && key.getPath().endsWith(EXTENSION);
    }

    public ResourceLocation textureId(ResourceLocation key) {
        return RegistryCompat.getLocation(ViaRomana.MODID, "dynamic/" + key.getPath());
    }

    public String label() {
        return label;
    }

    @Nullable
    public TextureEntry clientTexture(@Nullable ResourceLocation key) {
        return Platform.INSTANCE.isClientSide() ? SyncedPngTextures.resolve(this, key) : null;
    }

    public Collection<TextureEntry> clientTextures() {
        return Platform.INSTANCE.isClientSide() ? SyncedPngTextures.values(this) : java.util.List.of();
    }

    void notifyClientReplaced(Map<ResourceLocation, TextureEntry> entries) {
        if (onClientReplaced == null) return;
        Map<ResourceLocation, ResourceLocation> textures = new LinkedHashMap<>();
        entries.forEach((key, entry) -> textures.put(key, entry.texture()));
        onClientReplaced.accept(Collections.unmodifiableMap(textures));
    }

    private void receive(Map<ResourceLocation, byte[]> assets) {
        if (Platform.INSTANCE.isClientSide()) {
            SyncedPngTextures.replace(this, assets);
        }
    }

    static int pixelCount(byte[] bytes) {
        if (bytes == null || bytes.length < 33 || bytes.length > MAX_BYTES
                || !Arrays.equals(bytes, 0, PNG_SIGNATURE.length, PNG_SIGNATURE, 0, PNG_SIGNATURE.length)) return 0;
        ByteBuffer header = ByteBuffer.wrap(bytes);
        if (header.getInt(8) != 13 || header.getInt(12) != 0x49484452) return 0; // IHDR
        int width = header.getInt(16);
        int height = header.getInt(20);
        return width > 0 && width <= MAX_DIMENSION && height > 0 && height <= MAX_DIMENSION ? width * height : 0;
    }
}
