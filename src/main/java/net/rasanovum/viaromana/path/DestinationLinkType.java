package net.rasanovum.viaromana.path;

import java.util.Collection;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.rosetta.util.RegistryCompat;

public record DestinationLinkType(
        ResourceLocation key,
        String translationKey,
        boolean selectable,
        boolean teleportTarget,
        boolean requiresOwner,
        AccessRule accessRule) {
    private static final KeyedRegistry<DestinationLinkType> BY_KEY = new KeyedRegistry<>("DestinationLinkType", DestinationLinkType::key);

    public static final DestinationLinkType NONE = register(
            RegistryCompat.getLocation("via_romana:none"), "none", false, false, false, (metadata, playerId) -> false);
    public static final DestinationLinkType ACCESS = register(
            RegistryCompat.getLocation("via_romana:access"),
            "access",
            true,
            false,
            false,
            (metadata, playerId) -> true);
    public static final DestinationLinkType DESTINATION = register(
            RegistryCompat.getLocation("via_romana:destination"),
            "destination",
            true,
            true,
            false,
            (metadata, playerId) -> true);
    public static final DestinationLinkType PRIVATE = register(
            RegistryCompat.getLocation("via_romana:private"),
            "private",
            true,
            true,
            true,
            (metadata, playerId) -> playerId != null && playerId.equals(metadata.privateOwner()));

    public static DestinationLinkType register(
            ResourceLocation key,
            String translationKey,
            boolean selectable,
            boolean teleportTarget,
            boolean requiresOwner,
            AccessRule accessRule) {
        return BY_KEY.retain(
                new DestinationLinkType(key, translationKey, selectable, teleportTarget, requiresOwner, accessRule),
                (previous, value) -> previous.selectable() == value.selectable()
                        && previous.teleportTarget() == value.teleportTarget()
                        && previous.requiresOwner() == value.requiresOwner()
                        && Objects.equals(previous.translationKey(), value.translationKey()));
    }

    public static DestinationLinkType byKey(ResourceLocation key) {
        return BY_KEY.getOrFallback(key, NONE);
    }

    public static Collection<DestinationLinkType> values() {
        return BY_KEY.values();
    }

    public boolean isAccessibleBy(DestinationMetadata metadata, UUID playerId) {
        return this.accessRule.allow(metadata, playerId);
    }

    public interface AccessRule {
        boolean allow(DestinationMetadata metadata, UUID playerId);
    }
}
