package net.rasanovum.viaromana.api.group;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.rasanovum.nexus.minecraft.BufferCodec;
import net.rasanovum.rosetta.network.PacketBuffers;
import net.rasanovum.rosetta.nbt.NbtCompat;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.path.KeyedRegistry;
import org.jetbrains.annotations.Nullable;

public record GroupEmblem(ResourceLocation type, CompoundTag data) {
    public static final int MAX_SERIALIZED_BYTES = 8192;
    public static final int MAX_BANNER_LAYERS = 16;

    public static final ResourceLocation TYPE_DEFAULT = RegistryCompat.getLocation("via_romana:default");
    public static final ResourceLocation TYPE_ICON = RegistryCompat.getLocation("via_romana:icon");
    public static final ResourceLocation TYPE_BANNER = RegistryCompat.getLocation("via_romana:banner");

    public record BannerLayer(ResourceLocation pattern, DyeColor color) {
        public BannerLayer {
            Objects.requireNonNull(pattern, "pattern");
            Objects.requireNonNull(color, "color");
        }
    }

    public record BannerData(DyeColor baseColor, List<BannerLayer> layers) {
        public BannerData {
            Objects.requireNonNull(baseColor, "baseColor");
            layers = layers == null ? List.of() : List.copyOf(layers);
        }
    }

    @FunctionalInterface
    public interface ItemExtractor {
        Optional<GroupEmblem> extract(ItemStack stack);
    }

    public record ExtractedEmblem(ItemStack previewStack, GroupEmblem emblem) {}

    private record ExtractorEntry(ResourceLocation id, int priority, ItemExtractor extractor) {}

    private static final KeyedRegistry<ExtractorEntry> EXTRACTORS =
            new KeyedRegistry<>("emblem item extractor", ExtractorEntry::id);
    private static volatile List<ExtractorEntry> orderedExtractors = List.of();

    public static final BufferCodec<GroupEmblem> CODEC = new BufferCodec<>(
            (buffer, emblem) -> {
                int start = buffer.writerIndex();
                buffer.writeResourceLocation(emblem.type());
                buffer.writeNbt(emblem.data);
                if (buffer.writerIndex() - start > MAX_SERIALIZED_BYTES) {
                    throw new IllegalArgumentException("GroupEmblem exceeds " + MAX_SERIALIZED_BYTES + " bytes");
                }
            },
            buffer -> {
                FriendlyByteBuf input = new FriendlyByteBuf(buffer.slice(
                        buffer.readerIndex(), Math.min(buffer.readableBytes(), MAX_SERIALIZED_BYTES)));
                ResourceLocation type = input.readResourceLocation();
                CompoundTag tag = Objects.requireNonNull(input.readNbt(), "Missing group emblem");
                buffer.skipBytes(input.readerIndex());
                return new GroupEmblem(type, tag);
            });

    public GroupEmblem {
        type = type == null ? TYPE_DEFAULT : type;
        data = data == null ? new CompoundTag() : data.copy();
    }

    @Override
    public CompoundTag data() { return data.copy(); }

    public static GroupEmblem defaultEmblem() { return new GroupEmblem(TYPE_DEFAULT, new CompoundTag()); }

    public static GroupEmblem icon(ResourceLocation iconKey) {
        Objects.requireNonNull(iconKey, "iconKey");
        CompoundTag tag = new CompoundTag();
        tag.putString("icon", iconKey.toString());
        return new GroupEmblem(TYPE_ICON, tag);
    }

    public static int dyeRgb(DyeColor color) {
        return switch (color) {
            case WHITE -> 0xF9FFFE;
            case ORANGE -> 0xF9801D;
            case MAGENTA -> 0xC74EBD;
            case LIGHT_BLUE -> 0x3AB3DA;
            case YELLOW -> 0xFED83D;
            case LIME -> 0x80C71F;
            case PINK -> 0xF38BAA;
            case GRAY -> 0x474F52;
            case LIGHT_GRAY -> 0x9D9D97;
            case CYAN -> 0x169C9C;
            case PURPLE -> 0x8932B8;
            case BLUE -> 0x3C44AA;
            case BROWN -> 0x835432;
            case GREEN -> 0x5E7C16;
            case RED -> 0xB02E26;
            case BLACK -> 0x1D1D21;
        };
    }

    public static GroupEmblem banner(DyeColor baseColor, List<BannerLayer> layers) {
        Objects.requireNonNull(baseColor, "baseColor");
        CompoundTag tag = new CompoundTag();
        tag.putString("base", baseColor.getName());
        if (layers != null && !layers.isEmpty()) {
            ListTag patternList = new ListTag();
            int limit = Math.min(layers.size(), MAX_BANNER_LAYERS);
            for (int i = 0; i < limit; i++) {
                BannerLayer layer = layers.get(i);
                CompoundTag layerTag = new CompoundTag();
                layerTag.putString("pattern", layer.pattern().toString());
                layerTag.putString("color", layer.color().getName());
                patternList.add(layerTag);
            }
            tag.put("patterns", patternList);
        }
        return new GroupEmblem(TYPE_BANNER, tag);
    }

    public boolean isDefault() { return TYPE_DEFAULT.equals(type); }

    public Optional<ResourceLocation> iconKey() {
        if (!TYPE_ICON.equals(type)) return Optional.empty();
        String raw = NbtCompat.getString(data, "icon", "");
        return raw.isBlank() ? Optional.empty() : Optional.ofNullable(ResourceLocation.tryParse(raw));
    }

    public Optional<BannerData> bannerData() {
        if (!TYPE_BANNER.equals(type)) return Optional.empty();
        DyeColor base = DyeColor.byName(NbtCompat.getString(data, "base", "white"), DyeColor.WHITE);
        ListTag list = NbtCompat.getList(data, "patterns", 10);
        List<BannerLayer> layers = new ArrayList<>();
        int count = Math.min(list.size(), MAX_BANNER_LAYERS);
        for (int i = 0; i < count; i++) {
            CompoundTag layerTag = NbtCompat.getCompound(list, i);
            String patternRaw = NbtCompat.getString(layerTag, "pattern", "");
            ResourceLocation pattern = patternRaw.isBlank() ? null : ResourceLocation.tryParse(patternRaw);
            if (pattern == null) continue;
            DyeColor layerColor = DyeColor.byName(NbtCompat.getString(layerTag, "color", "black"), DyeColor.BLACK);
            layers.add(new BannerLayer(pattern, layerColor));
        }
        return Optional.of(new BannerData(base, layers));
    }

    public CompoundTag toNbt() {
        CompoundTag tag = new CompoundTag();
        tag.putString("type", type.toString());
        if (!data.isEmpty()) tag.put("data", data.copy());
        return tag;
    }

    public static GroupEmblem fromNbt(CompoundTag tag) {
        if (tag == null) return defaultEmblem();
        String typeRaw = NbtCompat.getString(tag, "type", TYPE_DEFAULT.toString());
        ResourceLocation type = typeRaw.isBlank() ? TYPE_DEFAULT : ResourceLocation.tryParse(typeRaw);
        if (type == null) throw new IllegalArgumentException("Invalid emblem type");
        GroupEmblem emblem = new GroupEmblem(type, NbtCompat.getCompound(tag, "data"));
        PacketBuffers.encodedSize(MAX_SERIALIZED_BYTES, buffer -> CODEC.write(buffer, emblem));
        if (!emblem.validSchema()) throw new IllegalArgumentException("Invalid group emblem");
        return emblem;
    }

    /** Only built-in types have a canonical schema. Player requests also check the inventory. */
    public boolean validSchema() {
        if (isDefault()) return data.isEmpty();
        if (TYPE_ICON.equals(type)) return iconKey().map(key -> equals(icon(key))).orElse(false);
        if (TYPE_BANNER.equals(type)) {
            return bannerData().map(value -> equals(banner(value.baseColor(), value.layers()))).orElse(false);
        }
        return true;
    }

    public static synchronized void registerItemExtractor(
            ResourceLocation id, int priority, ItemExtractor extractor) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(extractor, "extractor");
        EXTRACTORS.register(new ExtractorEntry(id, priority, extractor));
        orderedExtractors = EXTRACTORS.ordered(Comparator.comparingInt(ExtractorEntry::priority).reversed());
    }

    public static Optional<GroupEmblem> extractFromItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return Optional.empty();
        for (ExtractorEntry entry : orderedExtractors) {
            Optional<GroupEmblem> extracted = entry.extractor().extract(stack);
            if (extracted.isPresent()) return extracted;
        }
        return Optional.empty();
    }

    public static List<ExtractedEmblem> extractFromPlayer(Player player) {
        Map<GroupEmblem, ExtractedEmblem> found = new LinkedHashMap<>();
        scanInventory(player, (stack, emblem) ->
                found.computeIfAbsent(emblem, key -> new ExtractedEmblem(stack.copy(), key)));
        return List.copyOf(found.values());
    }

    private static void scanInventory(@Nullable Player player, BiConsumer<ItemStack, GroupEmblem> found) {
        if (player == null) return;
        collectItem(player.getMainHandItem(), found);
        collectItem(player.getOffhandItem(), found);
        Inventory inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            collectItem(inventory.getItem(slot), found);
        }
    }

    public static List<GroupEmblem> catalog(
            @Nullable Player player, Iterable<ResourceLocation> iconKeys, @Nullable GroupEmblem selected) {
        Set<GroupEmblem> ordered = new LinkedHashSet<>();
        ordered.add(defaultEmblem());
        scanInventory(player, (stack, emblem) -> ordered.add(emblem));
        if (iconKeys != null) {
            for (ResourceLocation key : iconKeys) {
                if (key != null) ordered.add(icon(key));
            }
        }
        if (selected != null) ordered.add(selected);
        return List.copyOf(ordered);
    }

    private static void collectItem(ItemStack stack, BiConsumer<ItemStack, GroupEmblem> found) {
        extractFromItem(stack).ifPresent(emblem -> found.accept(stack, emblem));
    }
}
