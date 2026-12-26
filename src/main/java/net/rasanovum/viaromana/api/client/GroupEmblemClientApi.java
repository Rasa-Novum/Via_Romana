package net.rasanovum.viaromana.api.client;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.api.group.GroupEmblem;
import org.jetbrains.annotations.Nullable;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public final class GroupEmblemClientApi {
    public static final ResourceLocation DEFAULT_TEXTURE =
            RegistryCompat.getLocation("via_romana:textures/screens/marker_town.png");

    public record Dimensions(int width, int height) {}

    public record ResolvedTexture(ResourceLocation texture, int width, int height) {
        public ResolvedTexture {
            Objects.requireNonNull(texture, "texture");
            width = Math.max(1, width);
            height = Math.max(1, height);
        }

        public static ResolvedTexture square(ResourceLocation texture, int size) {
            return new ResolvedTexture(texture, size, size);
        }

        public Dimensions fitWithin(int maxSize, int minSide) {
            if (width == height) {
                return new Dimensions(maxSize, maxSize);
            }
            if (width > height) {
                return new Dimensions(maxSize, Math.max(minSide, Math.round(maxSize * (height / (float) width))));
            }
            return new Dimensions(Math.max(minSide, Math.round(maxSize * (width / (float) height))), maxSize);
        }
    }

    @FunctionalInterface
    public interface Renderer {
        @Nullable
        ResolvedTexture resolve(GroupEmblem emblem);
    }

    private static final Map<ResourceLocation, Renderer> RENDERERS = new ConcurrentHashMap<>();
    private static final ResolvedTexture FALLBACK = ResolvedTexture.square(DEFAULT_TEXTURE, 16);

    public static void register(ResourceLocation emblemType, Renderer renderer) {
        Objects.requireNonNull(emblemType, "emblemType");
        Objects.requireNonNull(renderer, "renderer");
        RENDERERS.put(emblemType, renderer);
    }

    public static ResolvedTexture resolve(@Nullable GroupEmblem emblem) {
        if (emblem == null) {
            return FALLBACK;
        }
        Renderer renderer = RENDERERS.get(emblem.type());
        ResolvedTexture resolved = renderer == null ? null : renderer.resolve(emblem);
        return resolved != null ? resolved : FALLBACK;
    }

    private GroupEmblemClientApi() {}
}
