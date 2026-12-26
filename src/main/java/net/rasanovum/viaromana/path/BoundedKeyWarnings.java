package net.rasanovum.viaromana.path;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;

final class BoundedKeyWarnings {
    private static final int MAX_KEYS = 64;
    private final Set<ResourceLocation> warned = new HashSet<>();

    synchronized boolean shouldWarn(ResourceLocation key) {
        return warned.size() < MAX_KEYS && warned.add(key);
    }
}
