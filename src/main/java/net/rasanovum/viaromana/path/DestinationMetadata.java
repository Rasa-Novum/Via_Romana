package net.rasanovum.viaromana.path;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.rasanovum.rosetta.nbt.NbtCompat;
import org.jetbrains.annotations.Nullable;

public record DestinationMetadata(long signPos, @Nullable UUID privateOwner, DestinationSettings settings) {
    public DestinationMetadata {
        Objects.requireNonNull(settings);
    }

    public static DestinationMetadata fromNbt(CompoundTag tag) {
        return new DestinationMetadata(
                NbtCompat.getLong(tag, "signPos", 0L),
                NbtCompat.getUUID(tag, "owner"),
                DestinationSettings.fromNbt(tag));
    }

    public CompoundTag toNbt() {
        CompoundTag tag = settings.toNbt();
        tag.putLong("signPos", signPos);
        if (privateOwner != null) {
            NbtCompat.putUUID(tag, "owner", privateOwner);
        }
        return tag;
    }

    public boolean isAccessibleBy(UUID playerId) {
        return settings.linkType().isAccessibleBy(this, playerId);
    }
}
