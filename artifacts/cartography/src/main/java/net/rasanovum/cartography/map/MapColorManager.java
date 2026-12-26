package net.rasanovum.cartography.map;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.material.MapColor;
import net.rasanovum.cartography.Cartography;
import net.rasanovum.rosetta.util.RegistryCompat;

public class MapColorManager {
    private static volatile Map<Block, MapColor> colorOverrides = Map.of();

    public static void refresh() {
        Map<Block, MapColor> overrides = new HashMap<>();
        for (String override : Cartography.settings().colorOverrides()) {
            String[] parts = override.split("=");
            if (parts.length == 2) {
                try {
                    ResourceLocation blockId = RegistryCompat.getLocation(parts[0].trim());
                    int colorId = Integer.parseInt(parts[1].trim());
                    if (!BuiltInRegistries.BLOCK.containsKey(blockId)) continue;
                    Block block = RegistryCompat.registryGet(BuiltInRegistries.BLOCK, blockId);
                    MapColor color = MapColor.byId(colorId);

                    if (color != null) overrides.put(block, color);
                } catch (Exception ignored) {
                }
            }
        }
        colorOverrides = Map.copyOf(overrides);
    }

    public static MapColor getOverride(Block block) {
        return colorOverrides.get(block);
    }
}
