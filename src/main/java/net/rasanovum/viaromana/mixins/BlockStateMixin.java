package net.rasanovum.viaromana.mixins;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.rasanovum.cartography.map.MapColorManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class BlockStateMixin {

    @Inject(method = "getMapColor", at = @At("HEAD"), cancellable = true)
    private void viaromana_getMapColor(
            BlockGetter blockGetter, BlockPos blockPos, CallbackInfoReturnable<MapColor> cir) {
        BlockState state = (BlockState) (Object) this;
        MapColor override = MapColorManager.getOverride(state.getBlock());

        if (override != null) {
            cir.setReturnValue(override);
        }
    }
}
