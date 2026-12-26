package net.rasanovum.viaromana.group;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BannerItem;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.api.group.GroupEmblem;
//? if >=1.21 {
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.level.block.entity.BannerPatternLayers;
//?} else {
/*import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.item.BlockItem;
import net.rasanovum.rosetta.nbt.NbtCompat;
*///?}

public final class BannerEmblemSupport {
    //? if <1.21 {
    /*private static final Map<String, String> LEGACY_PATTERN_CODES = Map.ofEntries(
            Map.entry("b", "base"),
            Map.entry("bs", "stripe_bottom"),
            Map.entry("ts", "stripe_top"),
            Map.entry("ls", "stripe_left"),
            Map.entry("rs", "stripe_right"),
            Map.entry("cs", "stripe_center"),
            Map.entry("ms", "stripe_middle"),
            Map.entry("drs", "stripe_downright"),
            Map.entry("dls", "stripe_downleft"),
            Map.entry("ss", "small_stripes"),
            Map.entry("cr", "cross"),
            Map.entry("sc", "straight_cross"),
            Map.entry("ld", "diagonal_left"),
            Map.entry("rud", "diagonal_right"),
            Map.entry("lud", "diagonal_up_left"),
            Map.entry("rd", "diagonal_up_right"),
            Map.entry("vh", "half_vertical"),
            Map.entry("vhr", "half_vertical_right"),
            Map.entry("hh", "half_horizontal"),
            Map.entry("hhb", "half_horizontal_bottom"),
            Map.entry("bl", "square_bottom_left"),
            Map.entry("br", "square_bottom_right"),
            Map.entry("tl", "square_top_left"),
            Map.entry("tr", "square_top_right"),
            Map.entry("bt", "triangle_bottom"),
            Map.entry("tt", "triangle_top"),
            Map.entry("bts", "triangles_bottom"),
            Map.entry("tts", "triangles_top"),
            Map.entry("mc", "circle"),
            Map.entry("mr", "rhombus"),
            Map.entry("bo", "border"),
            Map.entry("cbo", "curly_border"),
            Map.entry("gra", "gradient"),
            Map.entry("gru", "gradient_up"),
            Map.entry("bri", "bricks"),
            Map.entry("glb", "globe"),
            Map.entry("cre", "creeper"),
            Map.entry("sku", "skull"),
            Map.entry("flo", "flower"),
            Map.entry("moj", "mojang"),
            Map.entry("pig", "piglin"),
            Map.entry("flw", "flow"),
            Map.entry("gus", "guster"));
    *///?}

    public static void register() {
        GroupEmblem.registerItemExtractor(GroupEmblem.TYPE_BANNER, 0, BannerEmblemSupport::extractBanner);
    }

    private static Optional<GroupEmblem> extractBanner(ItemStack stack) {
        if (!(stack.getItem() instanceof BannerItem banner)) {
            return Optional.empty();
        }
        DyeColor baseColor = banner.getColor();
        List<GroupEmblem.BannerLayer> layers = new ArrayList<>();

        //? if >=1.21 {
        BannerPatternLayers patternLayers = stack.get(DataComponents.BANNER_PATTERNS);
        if (patternLayers != null) {
            for (BannerPatternLayers.Layer layer : patternLayers.layers()) {
                if (layers.size() >= GroupEmblem.MAX_BANNER_LAYERS) {
                    break;
                }
                if (layer.pattern().isBound()) {
                    layers.add(new GroupEmblem.BannerLayer(layer.pattern().value().assetId(), layer.color()));
                }
            }
        }
        //?} else {
        /*CompoundTag blockEntity = BlockItem.getBlockEntityData(stack);
        if (blockEntity != null) {
            ListTag rawPatterns = NbtCompat.getList(blockEntity, "Patterns", 10);
            int limit = Math.min(rawPatterns.size(), GroupEmblem.MAX_BANNER_LAYERS);
            for (int i = 0; i < limit; i++) {
                CompoundTag entry = NbtCompat.getCompound(rawPatterns, i);
                String code = NbtCompat.getString(entry, "Pattern", "");
                if (code.isBlank()) {
                    continue;
                }
                String resolved = LEGACY_PATTERN_CODES.get(code);
                ResourceLocation patternId = resolved != null
                        ? RegistryCompat.getLocation("minecraft", resolved)
                        : ResourceLocation.tryParse(code.contains(":") ? code : "minecraft:" + code);
                if (patternId == null) {
                    continue;
                }
                DyeColor layerColor = DyeColor.byId(NbtCompat.getInt(entry, "Color", 0));
                layers.add(new GroupEmblem.BannerLayer(patternId, layerColor));
            }
        }
        *///?}

        return Optional.of(GroupEmblem.banner(baseColor, layers));
    }

    private BannerEmblemSupport() {}
}
