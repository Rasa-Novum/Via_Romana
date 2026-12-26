package net.rasanovum.cartography.mixins;

import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import org.spongepowered.asm.mixin.Mixin;
//? if <1.20 {
/*import org.spongepowered.asm.mixin.gen.Accessor;
*///?} else {
import org.spongepowered.asm.mixin.gen.Invoker;
//?}

@Mixin(MultiNoiseBiomeSource.class)
public interface MultiNoiseBiomeSourceAccessor {
    //? if <1.20 {
    /*@Accessor("parameters")
    Climate.ParameterList<Holder<Biome>> cartography$parameters();
    *///?} else {
    @Invoker("parameters")
    Climate.ParameterList<Holder<Biome>> cartography$parameters();
    //?}
}
