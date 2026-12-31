package net.rasanovum.viaromana.api.client;

import java.util.*;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.viaromana.path.KeyedRegistry;
import net.rasanovum.viaromana.path.PathGraph;

/** Providers run on the client thread before the map worker receives its snapshot. */
public final class MapStyleApi {
    public interface Provider {
        ResourceLocation id();

        default int priority() {
            return 0;
        }
        /** Return null to defer or false to force a solid line. */
        Boolean dashed(PathGraph graph, long a, long b);
    }

    private static final KeyedRegistry<Provider> PROVIDERS = new KeyedRegistry<>("map style", Provider::id);
    private static List<Provider> orderedProviders = List.of();

    public static void register(Provider provider) {
        PROVIDERS.register(provider);
        orderedProviders = PROVIDERS.ordered(Comparator.comparingInt(Provider::priority).reversed());
    }

    public static boolean hasProviders() { return !orderedProviders.isEmpty(); }

    public static boolean dashed(PathGraph graph, long a, long b) {
        for (Provider provider : orderedProviders) {
            Boolean dashed = provider.dashed(graph, Math.min(a, b), Math.max(a, b));
            if (dashed != null) {
                return dashed;
            }
        }
        return false;
    }

    private MapStyleApi() {}
}
