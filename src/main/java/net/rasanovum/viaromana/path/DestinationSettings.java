package net.rasanovum.viaromana.path;

import net.rasanovum.rosetta.network.PacketCollections;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.rasanovum.nexus.minecraft.BufferCodec;
import net.rasanovum.rosetta.nbt.NbtCompat;
import net.rasanovum.rosetta.util.RegistryCompat;
import org.jetbrains.annotations.Nullable;

public record DestinationSettings(
        DestinationLinkType linkType,
        String name,
        DestinationIcon icon,
        @Nullable GroupRef group,
        @Nullable BlockPos directTarget) {
    public record GroupRef(UUID id, @Nullable String name) {
        public GroupRef {
            Objects.requireNonNull(id);
        }
    }

    public static final BufferCodec<DestinationSettings> CODEC = new BufferCodec<>(
            (buffer, settings) -> {
                buffer.writeResourceLocation(settings.linkType().key());
                buffer.writeUtf(settings.name(), 64);
                buffer.writeResourceLocation(settings.icon().key());
                PacketCollections.writeNullable(buffer, settings.group(), (out, group) -> {
                    out.writeUUID(group.id());
                    PacketCollections.writeNullable(out, group.name(), (nameBuffer, name) -> nameBuffer.writeUtf(name, 64));
                });
                PacketCollections.writeNullable(buffer, settings.directTarget(), (out, position) -> out.writeBlockPos(position));
            },
            buffer -> new DestinationSettings(
                    DestinationLinkType.byKey(buffer.readResourceLocation()),
                    buffer.readUtf(64),
                    DestinationIcon.byKey(buffer.readResourceLocation()),
                    PacketCollections.readNullable(buffer,
                            in -> new GroupRef(in.readUUID(), PacketCollections.readNullable(in, nameBuffer -> nameBuffer.readUtf(64)))),
                    PacketCollections.readNullable(buffer, in -> in.readBlockPos())));

    public DestinationSettings {
        Objects.requireNonNull(linkType);
        Objects.requireNonNull(name);
        Objects.requireNonNull(icon);
        directTarget = directTarget == null ? null : directTarget.immutable();
    }

    public DestinationSettings withName(String name) {
        return new DestinationSettings(linkType, name, icon, group, directTarget);
    }

    public DestinationSettings withGroup(@Nullable GroupRef group) {
        return new DestinationSettings(linkType, name, icon, group, directTarget);
    }

    public CompoundTag toNbt() {
        CompoundTag tag = new CompoundTag();
        tag.putString("linkType", linkType.key().toString());
        tag.putString("name", name);
        tag.putString("icon", icon.key().toString());
        if (group != null) {
            NbtCompat.putUUID(tag, "group", group.id());
            if (group.name() != null) {
                tag.putString("groupName", group.name());
            }
        }
        if (directTarget != null) {
            tag.putLong("directTarget", directTarget.asLong());
        }
        return tag;
    }

    public static DestinationSettings fromNbt(CompoundTag tag) {
        UUID group = NbtCompat.getUUID(tag, "group");
        return new DestinationSettings(
                DestinationLinkType.byKey(
                        RegistryCompat.getLocation(NbtCompat.getString(tag, "linkType", "via_romana:none"))),
                NbtCompat.getString(tag, "name", "Unknown"),
                DestinationIcon.byKey(
                        RegistryCompat.getLocation(NbtCompat.getString(tag, "icon", "via_romana:signpost"))),
                group == null ? null : new GroupRef(group, NbtCompat.getString(tag, "groupName", null)),
                tag.contains("directTarget") ? BlockPos.of(NbtCompat.getLong(tag, "directTarget", 0L)) : null);
    }
}
