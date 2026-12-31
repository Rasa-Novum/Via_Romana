package net.rasanovum.viaromana.api.group;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.nexus.minecraft.BufferCodec;
import net.rasanovum.rosetta.nbt.NbtCompat;
import net.rasanovum.rosetta.network.PacketCollections;
import net.rasanovum.rosetta.util.RegistryCompat;
import org.jetbrains.annotations.Nullable;

public record Group(UUID id, @Nullable UUID parentId, String name, GroupEmblem emblem,
        @Nullable UUID owner, Governance governance, @Nullable BlockPos capital,
        @Nullable ExternalRef external, @Nullable GroupTerritory territory, @Nullable Integer color) {
    public static final int DEFAULT_COLOR = 0x5C3A21;
    public static final int MAX_NAME_LENGTH = 64;
    public static final String LINEAGE_SEPARATOR = " › ";

    public enum Governance {
        OPEN("open"), PROTECTED("protected"), CLOSED("closed");

        private final String key;

        Governance(String key) { this.key = key; }

        public String key() { return key; }

        public static Governance byKey(@Nullable String key) {
            if (key == null || key.isBlank()) return CLOSED;
            String normalized = key.trim().toLowerCase(Locale.ROOT);
            for (Governance value : values()) {
                if (value.key.equals(normalized)) return value;
            }
            return CLOSED;
        }
    }

    public record ExternalRef(ResourceLocation provider, String key) {
        public static final int MAX_KEY_LENGTH = 128;

        public static final BufferCodec<ExternalRef> CODEC = new BufferCodec<>(
                (buffer, ref) -> {
                    buffer.writeResourceLocation(ref.provider());
                    buffer.writeUtf(ref.key(), MAX_KEY_LENGTH);
                },
                buffer -> new ExternalRef(buffer.readResourceLocation(), buffer.readUtf(MAX_KEY_LENGTH)));

        public ExternalRef {
            Objects.requireNonNull(provider, "provider");
            Objects.requireNonNull(key, "key");
            key = key.trim();
            if (key.isEmpty()) throw new IllegalArgumentException("ExternalRef key cannot be blank");
            if (key.length() > MAX_KEY_LENGTH) key = key.substring(0, MAX_KEY_LENGTH);
        }

        public CompoundTag toNbt() {
            CompoundTag tag = new CompoundTag();
            tag.putString("provider", provider.toString());
            tag.putString("key", key);
            return tag;
        }

        @Nullable
        public static ExternalRef fromNbt(CompoundTag tag) {
            String provider = NbtCompat.getString(tag, "provider", "");
            String key = NbtCompat.getString(tag, "key", "");
            return (provider.isBlank() || key.isBlank())
                    ? null
                    : new ExternalRef(RegistryCompat.getLocation(provider), key);
        }
    }

    /** Omitted fields survive an update. Explicit null clears a nullable field. */
    public static final class Draft {
        private static final int PARENT = 1;
        private static final int NAME = 2;
        private static final int EMBLEM = 4;
        private static final int OWNER = 8;
        private static final int GOVERNANCE = 16;
        private static final int CAPITAL = 32;
        private static final int EXTERNAL = 64;
        private static final int TERRITORY = 128;
        private static final int COLOR = 256;

        private int mask;
        private @Nullable UUID id;
        private @Nullable UUID parentId;
        private @Nullable String name;
        private @Nullable GroupEmblem emblem;
        private @Nullable UUID owner;
        private @Nullable Governance governance;
        private @Nullable BlockPos capital;
        private @Nullable ExternalRef external;
        private @Nullable GroupTerritory territory;
        private @Nullable Integer color;

        private Draft() {}

        public Draft id(@Nullable UUID id) { this.id = id; return this; }
        public Draft parent(@Nullable UUID parentId) { this.parentId = parentId; mask |= PARENT; return this; }
        public Draft name(String name) {
            Objects.requireNonNull(name, "name");
            if (name.trim().isEmpty()) throw new IllegalArgumentException("Group name cannot be blank");
            this.name = normalizeName(name);
            mask |= NAME;
            return this;
        }
        public Draft emblem(@Nullable GroupEmblem emblem) { this.emblem = emblem; mask |= EMBLEM; return this; }
        public Draft owner(@Nullable UUID owner) { this.owner = owner; mask |= OWNER; return this; }
        public Draft governance(@Nullable Governance governance) { this.governance = governance; mask |= GOVERNANCE; return this; }
        public Draft capital(@Nullable BlockPos capital) { this.capital = normalizeCapital(capital); mask |= CAPITAL; return this; }
        public Draft external(@Nullable ExternalRef external) { this.external = external; mask |= EXTERNAL; return this; }
        public Draft external(ResourceLocation provider, String key) { return external(new ExternalRef(provider, key)); }
        public Draft territory(@Nullable GroupTerritory territory) { this.territory = territory; mask |= TERRITORY; return this; }
        public Draft color(@Nullable Integer color) { this.color = normalizeColor(color); mask |= COLOR; return this; }

        @Nullable
        UUID id() { return id; }
        @Nullable
        ExternalRef external() { return external; }
        private boolean has(int bit) { return (mask & bit) != 0; }

        Group build(UUID resolvedId, boolean forceParent, @Nullable UUID forcedParent) {
            if (!has(NAME)) throw new IllegalArgumentException("Group name cannot be blank");
            return new Group(
                    resolvedId, forceParent ? forcedParent : parentId, name, emblem, owner,
                    governance, capital, external, territory, color);
        }

        Group applyTo(Group existing, boolean forceParent, @Nullable UUID forcedParent) {
            return new Group(
                    existing.id(),
                    forceParent ? forcedParent : (has(PARENT) ? parentId : existing.parentId()),
                    has(NAME) ? name : existing.name(),
                    has(EMBLEM) ? emblem : existing.emblem(),
                    has(OWNER) ? owner : existing.owner(),
                    has(GOVERNANCE) ? governance : existing.governance(),
                    has(CAPITAL) ? capital : existing.capital(),
                    has(EXTERNAL) ? external : existing.external(),
                    has(TERRITORY) ? territory : existing.territory(),
                    has(COLOR) ? color : existing.color());
        }
    }

    public static final BufferCodec<Group> CODEC = new BufferCodec<>(
            (buffer, group) -> {
                buffer.writeUUID(group.id());
                PacketCollections.writeNullable(buffer, group.parentId(), (out, id) -> out.writeUUID(id));
                buffer.writeUtf(group.name(), MAX_NAME_LENGTH);
                GroupEmblem.CODEC.write(buffer, group.emblem());
                PacketCollections.writeNullable(buffer, group.owner(), (out, owner) -> out.writeUUID(owner));
                buffer.writeEnum(group.governance());
                PacketCollections.writeNullable(buffer, group.capital(), (out, pos) -> out.writeBlockPos(pos));
                PacketCollections.writeNullable(buffer, group.external(), ExternalRef.CODEC::write);
                PacketCollections.writeNullable(buffer, group.territory(), GroupTerritory.CODEC::write);
                PacketCollections.writeNullable(buffer, group.color(), (out, rgb) -> out.writeInt(rgb));
            },
            buffer -> new Group(
                    buffer.readUUID(),
                    PacketCollections.readNullable(buffer, in -> in.readUUID()),
                    buffer.readUtf(MAX_NAME_LENGTH),
                    GroupEmblem.CODEC.read(buffer),
                    PacketCollections.readNullable(buffer, in -> in.readUUID()),
                    buffer.readEnum(Governance.class),
                    PacketCollections.readNullable(buffer, in -> in.readBlockPos()),
                    PacketCollections.readNullable(buffer, ExternalRef.CODEC::read),
                    PacketCollections.readNullable(buffer, GroupTerritory.CODEC::read),
                    PacketCollections.readNullable(buffer, in -> in.readInt())));

    public Group {
        Objects.requireNonNull(id, "id");
        if (id.equals(parentId)) throw new IllegalArgumentException("Group cannot be its own parent");
        name = normalizeName(name);
        emblem = emblem == null ? GroupEmblem.defaultEmblem() : emblem;
        governance = governance == null ? Governance.OPEN : governance;
        capital = normalizeCapital(capital);
        color = normalizeColor(color);
    }

    public static Draft draft() { return new Draft(); }
    public static Draft draft(String name) { return new Draft().name(name); }

    public Group with(Consumer<Draft> edit) {
        Draft draft = new Draft();
        edit.accept(draft);
        return draft.applyTo(this, false, null);
    }

    public int resolveColor() {
        if (color != null) return color;
        if (territory != null && !territory.polygons().isEmpty()) return territory.color() & 0xFFFFFF;
        return emblem.bannerData().map(banner -> GroupEmblem.dyeRgb(banner.baseColor())).orElse(DEFAULT_COLOR);
    }

    public static Group fallback(UUID id, @Nullable String name) {
        return new Group(id, null, name, GroupEmblem.defaultEmblem(), null, Governance.OPEN, null, null, null, null);
    }

    static @Nullable BlockPos normalizeCapital(@Nullable BlockPos capital) {
        return capital == null ? null : capital.immutable();
    }

    static @Nullable Integer normalizeColor(@Nullable Integer color) { return color == null ? null : color & 0xFFFFFF; }

    public static String normalizeName(@Nullable String raw) {
        if (raw == null) return "Unnamed Group";
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return "Unnamed Group";
        return trimmed.length() <= MAX_NAME_LENGTH ? trimmed : trimmed.substring(0, MAX_NAME_LENGTH);
    }

    public static String formatLineage(List<Group> lineage) {
        return String.join(LINEAGE_SEPARATOR, lineage.stream().map(Group::name).toList());
    }

    public CompoundTag toNbt() {
        CompoundTag tag = new CompoundTag();
        NbtCompat.putUUID(tag, "id", id);
        if (parentId != null) NbtCompat.putUUID(tag, "parent", parentId);
        tag.putString("name", name);
        if (!emblem.isDefault()) tag.put("emblem", emblem.toNbt());
        if (owner != null) NbtCompat.putUUID(tag, "owner", owner);
        tag.putString("governance", governance.key());
        if (capital != null) tag.putLong("capital", capital.asLong());
        if (external != null) tag.put("external", external.toNbt());
        if (territory != null) tag.put("territory", territory.toNbt());
        if (color != null) tag.putInt("color", color);
        return tag;
    }

    public static Group fromNbt(CompoundTag tag) {
        UUID id = NbtCompat.getUUID(tag, "id");
        if (id == null) throw new IllegalArgumentException("Missing group id");
        UUID parentId = NbtCompat.getUUID(tag, "parent");
        String name = NbtCompat.getString(tag, "name", "Unnamed Group");
        GroupEmblem emblem = NbtCompat.contains(tag, "emblem")
                ? GroupEmblem.fromNbt(NbtCompat.getCompound(tag, "emblem"))
                : GroupEmblem.defaultEmblem();
        UUID owner = NbtCompat.getUUID(tag, "owner");
        Governance governance = Governance.byKey(NbtCompat.getString(tag, "governance", "closed"));
        BlockPos capital = NbtCompat.contains(tag, "capital")
                ? BlockPos.of(NbtCompat.getLong(tag, "capital", 0L))
                : null;
        ExternalRef external = NbtCompat.contains(tag, "external")
                ? ExternalRef.fromNbt(NbtCompat.getCompound(tag, "external"))
                : null;
        GroupTerritory territory = NbtCompat.contains(tag, "territory")
                ? GroupTerritory.fromNbt(NbtCompat.getCompound(tag, "territory"))
                : null;
        Integer color = NbtCompat.contains(tag, "color") ? NbtCompat.getInt(tag, "color", DEFAULT_COLOR) : null;
        return new Group(id, parentId, name, emblem, owner, governance, capital, external, territory, color);
    }
}
