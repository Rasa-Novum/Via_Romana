package net.rasanovum.viaromana.init;

import net.rasanovum.rosetta.registry.ModRegistrar;
import net.rasanovum.rosetta.registry.RegistrationContext;
import net.rasanovum.rosetta.registry.RegistryHandle;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.blocks.WarpBlock;
import net.rasanovum.viaromana.effect.TravellersFatigueEffect;
import net.rasanovum.viaromana.items.ChartingMap;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.state.BlockBehaviour;
//? if >=1.19.3 {
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Items;
//?}

public final class ContentInit {
    private static final ModRegistrar REGISTRAR = new ModRegistrar(ViaRomana.MODID);

    public static final RegistryHandle<TravellersFatigueEffect> TRAVELLERS_FATIGUE = REGISTRAR.register(
            BuiltInRegistries.MOB_EFFECT,
            "travellers_fatigue",
            TravellersFatigueEffect::new);

    public static final RegistryHandle<WarpBlock> WARP_BLOCK = REGISTRAR.blockWithItem(
            "warp_block",
            WarpBlock::new,
            BlockBehaviour.Properties.of().strength(1.0f),
            new Item.Properties()).block();

    public static final RegistryHandle<ChartingMap> CHARTING_MAP = REGISTRAR.item(
            "charting_map",
            ChartingMap::new,
            new Item.Properties());

    //? if >=1.19.3 {
    private static final ResourceKey<CreativeModeTab> TOOLS_AND_UTILITIES = ResourceKey.create(
            Registries.CREATIVE_MODE_TAB,
            RegistryCompat.getLocation("minecraft", "tools_and_utilities"));

    static {
        REGISTRAR.creativeTab(TOOLS_AND_UTILITIES).addAfter(Items.MAP, CHARTING_MAP);
    }
    //?} else {
    /*static {
        REGISTRAR.creativeTab(CreativeModeTab.TAB_TOOLS).add(CHARTING_MAP);
    }
    *///?}

    static final ResourceLocation DISTANCE_CHARTED = RegistryCompat.getLocation(ViaRomana.MODID, "distance_charted");
    static final ResourceLocation DISTANCE_WALKED = RegistryCompat.getLocation(ViaRomana.MODID, "distance_walked");

    static {
        REGISTRAR.register(BuiltInRegistries.CUSTOM_STAT, "distance_charted", () -> DISTANCE_CHARTED);
        REGISTRAR.register(BuiltInRegistries.CUSTOM_STAT, "distance_walked", () -> DISTANCE_WALKED);
    }

    private ContentInit() {}

    public static void register(RegistrationContext context) {
        REGISTRAR.register(context);
    }
}
