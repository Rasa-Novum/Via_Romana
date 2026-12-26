package net.rasanovum.viaromana.path;

import net.minecraft.resources.ResourceLocation;
import net.rasanovum.nexus.minecraft.BufferCodec;
import net.rasanovum.rosetta.util.RegistryCompat;

/** Saves and packets identify each type by its namespaced key. */
public record NodeType(ResourceLocation key, boolean canTeleport, boolean canPathfind) {
    private static final KeyedRegistry<NodeType> BY_KEY = new KeyedRegistry<>("NodeType", NodeType::key);

    public static final NodeType TELEPORT = register(RegistryCompat.getLocation("via_romana:teleport"), true, true);
    public static final NodeType CHARTING_PREVIEW =
            register(RegistryCompat.getLocation("via_romana:charting_preview"), false, true);
    public static final BufferCodec<NodeType> CODEC = new BufferCodec<>(
            (buffer, type) -> buffer.writeResourceLocation(type.key()), buffer -> byKey(buffer.readResourceLocation()));

    public static NodeType register(ResourceLocation key, boolean canTeleport, boolean canPathfind) {
        return BY_KEY.retain(new NodeType(key, canTeleport, canPathfind), NodeType::equals);
    }

    public static NodeType byKey(ResourceLocation key) {
        return BY_KEY.getOrFallback(key, TELEPORT);
    }
}
