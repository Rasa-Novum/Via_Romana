package net.rasanovum.viaromana.tags;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.rosetta.util.ResourceCompat;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.rasanovum.runeweaver.Runeweaver;
import net.rasanovum.runeweaver.RuneweaverEventBuilder;
import net.rasanovum.runeweaver.RuneweaverCodecs;
import net.rasanovum.runeweaver.enums.ErrorPolicy;
import net.rasanovum.runeweaver.enums.Lifetime;
import net.rasanovum.runeweaver.util.Index;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.rosetta.loaders.Platform;

import java.util.List;
import java.util.function.Supplier;

public class TagGenerator {
    public static final TagKey<Block> PATH_BLOCK_TAG = TagKey.create(Registries.BLOCK, RegistryCompat.getLocation("via_romana:path_block"));
    public static final TagKey<Block> WARP_BLOCK_TAG = TagKey.create(Registries.BLOCK, RegistryCompat.getLocation("via_romana:warp_block"));

    public static void registerRuneweaverEvents() {
        registerBlockTagEvent(
                PATH_BLOCK_TAG,
                "Via Romana path block tag",
                () -> buildBlockTagJson(ViaRomanaConfig.path_block_ids, ViaRomanaConfig.path_block_tags, ViaRomanaConfig.path_block_strings)
        );

        registerBlockTagEvent(
                WARP_BLOCK_TAG,
                "Via Romana warp block tag",
                () -> buildBlockTagJson(ViaRomanaConfig.warp_block_ids, ViaRomanaConfig.warp_block_tags, null)
        );
    }

    private static void registerBlockTagEvent(TagKey<Block> tagKey, String eventName, Supplier<JsonObject> supplier) {
        Index tagIndex = blockTagIndex(tagKey.location());

        Runeweaver.registerEvent(new RuneweaverEventBuilder<JsonElement>()
                .setCodec(RuneweaverCodecs.JSON_ELEMENT)
                .setPriority(Runeweaver.DEFAULT_PRIORITY)
                .setLifetime(Lifetime.PERSISTENT)
                .setErrorPolicy(ErrorPolicy.LOG)
                .setEventName(eventName)
                .setResourceId(tagIndex.id())
                .setEvent(context -> {
                    context.setFile(supplier.get());
                    ViaRomana.LOGGER.debug("Regenerated dynamic tag {}", tagKey.location());
                }));
    }

    private static JsonObject buildBlockTagJson(List<String> explicitIds, List<String> tagStrings, List<String> searchStrings) {
        JsonObject tag = new JsonObject();
        tag.addProperty("replace", false);

        JsonArray values = new JsonArray();

        for (String blockId : explicitIds) {
            if (isConfiguredValue(blockId)) {
                try {
                    ResourceLocation id = RegistryCompat.getLocation(blockId);
                    if (!isAvailableNamespace(id)) continue;
                    if (BuiltInRegistries.BLOCK.containsKey(id)) {
                        values.add(id.toString());
                    } else {
                        ViaRomana.LOGGER.warn("Skipping unregistered block ID in config: {}", blockId);
                    }
                } catch (Exception e) {
                    ViaRomana.LOGGER.warn("Invalid block ID in config: {}", blockId);
                }
            }
        }

        for (String tagString : tagStrings) {
            if (isConfiguredValue(tagString)) {
                try {
                    ResourceLocation id = RegistryCompat.getLocation(tagString);
                    if (!isAvailableNamespace(id)) continue;
                    //? if <1.20 {
                    /*// Before hanging signs, the combined vanilla sign tag was named signs.
                    if (id.equals(RegistryCompat.getLocation("minecraft:all_signs"))) {
                        id = RegistryCompat.getLocation("minecraft:signs");
                    }
                    *///?}
                    values.add("#" + id);
                } catch (Exception e) {
                    ViaRomana.LOGGER.warn("Invalid tag reference in config: {}", tagString);
                }
            }
        }

        if (searchStrings != null && !searchStrings.isEmpty()) {
            for (Block block : BuiltInRegistries.BLOCK) {
                ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(block);
                String blockIdString = blockId.toString();

                if (isBlacklistedBlock(blockIdString)) continue;

                for (String searchString : searchStrings) {
                    if (!searchString.isEmpty() && blockIdString.contains(searchString.toLowerCase())) {
                        values.add(blockIdString);
                        break;
                    }
                }
            }
        }

        tag.add("values", values);
        return tag;
    }

    private static Index blockTagIndex(ResourceLocation tagId) {
        return new Index(tagId.getNamespace() + ":" + ResourceCompat.blockTagDirectory() + "/" + tagId.getPath());
    }

    private static boolean isConfiguredValue(String value) {
        return !value.isEmpty() && !isBlacklistedBlock(value);
    }

    private static boolean isAvailableNamespace(ResourceLocation id) {
        String modId = id.getNamespace();
        return "minecraft".equals(modId) || "via_romana".equals(modId) || Platform.INSTANCE.isModLoaded(modId);
    }

    private static boolean isBlacklistedBlock(String blockIdString) {
        for (String blacklistString : ViaRomanaConfig.block_string_blacklist) {
            if (!blacklistString.isEmpty() && blockIdString.contains(blacklistString.toLowerCase())) {
                return true;
            }
        }
        return false;
    }
}
